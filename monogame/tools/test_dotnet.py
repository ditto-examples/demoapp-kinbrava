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

NAME = "dotnet.exe" if os.name == "nt" else "dotnet"


def make_sdk(root, *versions):
    for version in versions:
        (root / "sdk" / version).mkdir(parents=True, exist_ok=True)
    (root / NAME).write_text("")
    return root


def make_junction(link, target):
    """What `mklink /J link target` leaves behind. Windows makes a real junction (no privilege needed, as with mklink);
    elsewhere, where only the tests take build's Windows branch, a directory symlink stands in."""
    if os.name == "nt":
        import _winapi
        _winapi.CreateJunction(str(target), str(link))
    else:
        Path(link).symlink_to(target, target_is_directory=True)


class FakeRunner:
    """Records every call; plays `mklink /J`; `on_install` plays the installer."""

    def __init__(self, on_install=None):
        self.on_install = on_install
        self.calls = []

    def run(self, args, **kwargs):
        args = [str(a) for a in args]
        self.calls.append(args)
        if args[:4] == ["cmd", "/c", "mklink", "/J"]:
            make_junction(args[4], args[5])
        if self.on_install and ("--install-dir" in args or "-InstallDir" in args):
            self.on_install(args)
        return SimpleNamespace(returncode=0, stdout="", stderr="")

    def installs(self):
        return [c for c in self.calls if "--install-dir" in c or "-InstallDir" in c]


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
        self.fetches = []
        for patch in [mock.patch.object(build, "BUILD", self.build),
                      mock.patch.object(build, "DOTNET_DIR", self.dir),
                      mock.patch.dict(os.environ, {}, clear=False)]:
            patch.start()
            self.addCleanup(patch.stop)

    def fetch(self, request, timeout=None):
        self.fetches.append((request, timeout))
        return FakeResponse(b"#!/bin/sh\n")

    def no_fetch(self, *a, **k):
        self.fail("downloaded")

    def test_usesTheLocalSdk(self):
        make_sdk(self.dir, "11.0.101")
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            found = build.ensure_dotnet(runner=FakeRunner(), fetch=self.no_fetch)
        self.assertEqual(self.dir / NAME, found)
        self.assertEqual("1", os.environ["DOTNET_CLI_TELEMETRY_OPTOUT"])
        self.assertEqual(str(self.dir), os.environ["DOTNET_ROOT"])

    def test_linksAHostSdkThatHasTheVersion(self):
        host = make_sdk(self.root / "host", "11.0.101")
        with mock.patch.object(build, "known_dotnet_roots", return_value=[self.root / "none", host]):
            found = build.ensure_dotnet(runner=FakeRunner(), fetch=self.no_fetch)
        self.assertEqual(self.dir / NAME, found)
        self.assertEqual(host.resolve(), self.dir.resolve())

    def test_linksAHostRootThatAlsoHasANewerSdk(self):
        host = make_sdk(self.root / "host", "11.0.101", "11.0.200")
        with mock.patch.object(build, "known_dotnet_roots", return_value=[host]):
            found = build.ensure_dotnet(runner=FakeRunner(), fetch=self.no_fetch)
        self.assertEqual(self.dir / NAME, found)
        self.assertEqual(host.resolve(), self.dir.resolve())

    def test_windowsLinksAHostSdkWithAJunction(self):
        host = make_sdk(self.root / "host", "11.0.101")
        runner = FakeRunner()
        with mock.patch.object(build, "known_dotnet_roots", return_value=[host]), \
                mock.patch.object(build, "_windows", return_value=True), \
                mock.patch.object(build, "_dotnet_name", return_value=NAME):
            found = build.ensure_dotnet(runner=runner, fetch=self.no_fetch)
        self.assertEqual([["cmd", "/c", "mklink", "/J", str(self.dir), str(host)]], runner.calls)
        self.assertEqual(self.dir / NAME, found)
        self.assertEqual(host.resolve(), self.dir.resolve())

    def test_ignoresAHostSdkWithAnotherVersion(self):
        host = make_sdk(self.root / "host", "10.0.102")
        runner = FakeRunner(lambda args: make_sdk(self.dir, "11.0.101"))
        with mock.patch.object(build, "known_dotnet_roots", return_value=[host]):
            build.ensure_dotnet(runner=runner, fetch=self.fetch)
        self.assertEqual(1, len(runner.installs()))
        self.assertFalse(self.dir.is_symlink())

    def test_installsWhenNoneHasIt(self):
        runner = FakeRunner(lambda args: make_sdk(self.dir, "11.0.101"))
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]), \
                mock.patch.object(build, "_windows", return_value=False), \
                mock.patch.object(build, "_dotnet_name", return_value=NAME):
            found = build.ensure_dotnet(runner=runner, fetch=self.fetch)
        self.assertEqual(self.dir / NAME, found)
        request, timeout = self.fetches[0]
        self.assertIn("dot.net/v1/dotnet-install", request.full_url)
        self.assertEqual("runeraid-build", request.get_header("User-agent"))
        self.assertEqual(60, timeout)
        install = runner.installs()[0]
        self.assertIn("--version 11.0.101 --install-dir " + str(self.dir), " ".join(install))
        self.assertIn("--no-path", install)

    def test_windowsInstallUsesThePowerShellFlags(self):
        runner = FakeRunner(lambda args: make_sdk(self.dir, "11.0.101"))
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]), \
                mock.patch.object(build, "_windows", return_value=True), \
                mock.patch.object(build, "_dotnet_name", return_value=NAME):
            build.ensure_dotnet(runner=runner, fetch=self.fetch)
        script = str(self.build / "dotnet-install.ps1")
        self.assertEqual(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script,
                          "-Version", "11.0.101", "-InstallDir", str(self.dir), "-NoPath"], runner.installs()[0])

    def test_removesAStaleLinkBeforeInstalling(self):
        host = self.root / "host"
        host.mkdir()
        (host / "keep").write_text("x")
        self.dir.symlink_to(host, target_is_directory=True)
        seen = []

        def install(args):
            seen.append(self.dir.is_symlink())
            make_sdk(self.dir, "11.0.101")

        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            build.ensure_dotnet(runner=FakeRunner(install), fetch=self.fetch)
        self.assertEqual([False], seen)
        self.assertFalse(self.dir.is_symlink())
        self.assertEqual(["keep"], sorted(p.name for p in host.iterdir()))

    def test_refusesAnInstallWithoutTheSdk(self):
        runner = FakeRunner(lambda args: make_sdk(self.dir, "10.0.102"))
        with mock.patch.object(build, "known_dotnet_roots", return_value=[]):
            with self.assertRaises(SystemExit) as raised:
                build.ensure_dotnet(runner=runner, fetch=self.fetch)
        self.assertIn("after install", str(raised.exception))
        self.assertIn("11.0.101", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
