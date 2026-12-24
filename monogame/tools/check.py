#!/usr/bin/env python3
"""Build and check the desktop client without a private Ditto checkout or database."""
import argparse
import os
import subprocess
import sys
from build import BUILD, ROOT, accesskit, ensure_dotnet, game_libraries, host_rid, run


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--graphics", action="store_true", help="Also exercise rendering on a graphical desktop.")
    options = parser.parse_args()
    subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", str(ROOT / "monogame/tools"), "-p", "test_*.py"], check=True)
    rid = host_rid()
    directory = BUILD / "desktop-check" / rid
    native = directory / "native"
    game_libraries(rid, native, directory / "fx", directory / "rules", directory / "sfx")
    accesskit(native, rid, staged=False)
    game = directory / "game"
    run(ensure_dotnet(), "publish", "Game/RuneRaid.csproj", "-c", "Release", "-r", rid,
        "--self-contained", "--artifacts-path", directory / "artifacts", "-o", game,
        f"-p:DesktopCheckNativeDir={native}", cwd=ROOT / "monogame")
    binary = game / ("RuneRaid.exe" if os.name == "nt" else "RuneRaid")
    run(binary, "--check-fixtures", ROOT / "proto/fixtures")
    for check in ["profile", "peer-rules", "event-rpc", "practice", "mesh-lines", "shell", "mesh-graph", "sound", "card-flight"]:
        run(binary, f"--check-{check}")
    if options.graphics:
        for check in ["screen-layout", "duel-input", "duel-look", "raid-results", "raid-fight", "raid-menu", "navigation", "splash", "shell-window", "mesh-view", "tournament-ui", "event-ui", "settings"]:
            run(binary, f"--check-{check}")


if __name__ == "__main__":
    main()
