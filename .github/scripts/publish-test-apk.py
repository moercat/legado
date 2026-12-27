#!/usr/bin/env python3
"""Compatibility entry point: test APKs are now published to GitHub Releases."""
from pathlib import Path
import subprocess
import sys

if __name__ == "__main__":
    root = Path(__file__).resolve().parents[2]
    raise SystemExit(subprocess.call([sys.executable, str(root / ".github/scripts/publish-github-apks.py"),
                                     "--channel", "test", *sys.argv[1:]], cwd=root))
