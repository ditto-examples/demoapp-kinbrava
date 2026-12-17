"""Tests for build.ensure_dotnet. No network: fakes stand in for the runner and the download."""
import os
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build  # noqa: E402


class FakeRunner:
    """Answers `<dotnet> --version` from a table keyed by the executable's path; records every call."""

    def __init__(self, versions=None, after_install=None):
        self.versions = dict(versions or {})
        self.after_install = after_install
        self.calls = []

    def run(self, args, **kwargs):
        args = [str(a) for a in args]
        self.calls.append(args)
        if args[-1] == "--version" and Path(args[0]).name.startswith("dotnet") and "install" not in args[0]:
            version = self.versions.get(args[0])
            if version is None:
                raise FileNotFoundError(args[0])
            return SimpleNamespace(returncode=0, stdout=version + "\n", stderr="")
        if "--install-dir" in args and self.after_install:
            self.after_install(args)
        return SimpleNamespace(returncode=0, stdout="", stderr="")


class FakeResponse:
    def __init__(self, body):
        self.body = body

    def read(self):
        return self.body

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class EnsureDotnetTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.build = self.root / "build"
        self.build.mkdir()
        self.dir = self.build / "dotnet-11.0.101"
        self.exe = str(self.dir / ("dotnet.exe" if os.name == "nt" else "dotnet"))
        for patch in [mock.patch.object(build, "BUILD", self.build),
                      mock.patch.object(build, "DOTNET_DIR", self.dir),
                      mock.patch.dict(os.environ, {}, clear=False)]:
            patch.start()
            self.addCleanup(patch.stop)

    def host_root(self, version="11.0.101"):
        host = self.root / "host"
        (host / "sdk" / version).mkdir(parents=True)
        return host

    def test_usesTheLocalSdk(self):
        runner = FakeRunner({self.exe: "11.0.101"})
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            found = build.ensure_dotnet(runner=runner, fetch=lambda *a, **k: self.fail("downloaded"))
        self.assertEqual(Path(self.exe), found)
        self.assertEqual("1", os.environ["DOTNET_CLI_TELEMETRY_OPTOUT"])
        self.assertEqual(str(self.dir), os.environ["DOTNET_ROOT"])

    def test_linksAHostSdkThatHasTheVersion(self):
        host = self.host_root()
        fake = FakeRunner()
        original = fake.run

        def run(args, **kwargs):
            # the link exists once ensure_dotnet made it; the SDK then answers from the host root
            if str(args[0]) == self.exe and self.dir.is_symlink():
                fake.versions[self.exe] = "11.0.101"
            return original(args, **kwargs)

        fake.run = run
        with mock.patch.object(build, "known_dotnet_roots", return_value=[self.root / "none", host]):
            found = build.ensure_dotnet(runner=fake, fetch=lambda *a, **k: self.fail("downloaded"))
        self.assertEqual(Path(self.exe), found)
        self.assertTrue(self.dir.is_symlink())
        self.assertEqual(host.resolve(), self.dir.resolve())

    def test_ignoresAHostSdkWithAnotherVersion(self):
        host = self.host_root("10.0.102")
        seen = []

        def after_install(args):
            seen.append(args)
            self.dir.mkdir()
            runner.versions[self.exe] = "11.0.101"

        runner = FakeRunner(after_install=after_install)
        with mock.patch.object(build, "known_dotnet_roots", return_value=[host]):
            build.ensure_dotnet(runner=runner, fetch=lambda *a, **k: FakeResponse(b"#!/bin/sh\n"))
        self.assertEqual(1, len(seen))
        self.assertFalse(self.dir.is_symlink())

    def test_installsWhenNoneHasIt(self):
        requests = []

        def fetch(request, *a, **k):
            requests.append(request)
            return FakeResponse(b"#!/bin/sh\necho install\n")

        def after_install(args):
            self.dir.mkdir()
            runner.versions[self.exe] = "11.0.101"

        runner = FakeRunner(after_install=after_install)
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            found = build.ensure_dotnet(runner=runner, fetch=fetch)
        self.assertEqual(Path(self.exe), found)
        self.assertEqual(1, len(requests))
        self.assertIn("dot.net/v1/dotnet-install", requests[0].full_url)
        self.assertEqual("runeraid-build", requests[0].get_header("User-agent"))
        install = [c for c in runner.calls if "--install-dir" in c][0]
        text = " ".join(install)
        self.assertIn("--version 11.0.101 --install-dir " + str(self.dir), text)
        self.assertIn("--no-path", install)
        self.assertTrue(any(f.name.startswith("dotnet-install") for f in self.build.iterdir()))

    def test_refusesAWrongVersionAfterInstall(self):
        def after_install(args):
            self.dir.mkdir()
            runner.versions[self.exe] = "10.0.102"

        runner = FakeRunner(after_install=after_install)
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            with self.assertRaises(SystemExit) as raised:
                build.ensure_dotnet(runner=runner, fetch=lambda *a, **k: FakeResponse(b"#!/bin/sh\n"))
        self.assertIn("10.0.102", str(raised.exception))
        self.assertIn("install", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
