#!/usr/bin/env python3
"""Build DeepKey arm64-v8a APK (debug by default, or pass 'release') and copy
the output into dist/.

Usage:
    python tools/build_apk.py          # debug arm64-v8a APK
    python tools/build_apk.py release  # signed release arm64-v8a APK + signature verify
"""

from __future__ import annotations

import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VERSION_CATALOG = ROOT / "gradle" / "libs.versions.toml"


def version_key(name: str) -> tuple[tuple[int, int | str], ...]:
    """Natural version sort key comparable to `sort -V`."""
    parts = re.split(r"(\d+)", name)
    return tuple((0, int(p)) if p.isdigit() else (1, p) for p in parts if p)


def read_version_name() -> str:
    if not VERSION_CATALOG.is_file():
        return "0.0.0"
    data = tomllib.loads(VERSION_CATALOG.read_text(encoding="utf-8"))
    return str(data.get("versions", {}).get("appVersionName") or "0.0.0")


def gradle_wrapper() -> str:
    name = "gradlew.bat" if os.name == "nt" else "gradlew"
    return str(ROOT / name)


def find_apksigner(sdk_root: str | None) -> Path | None:
    if not sdk_root:
        return None
    build_tools = Path(sdk_root) / "build-tools"
    if not build_tools.is_dir():
        return None
    versions = sorted((p for p in build_tools.iterdir() if p.is_dir()), key=lambda p: version_key(p.name))
    if not versions:
        return None
    latest = versions[-1]
    candidates = ("apksigner.bat", "apksigner") if os.name == "nt" else ("apksigner", "apksigner.bat")
    for name in candidates:
        cand = latest / name
        if cand.is_file():
            return cand
    return None


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def run_command(cmd: list[str], env: dict[str, str]) -> None:
    result = subprocess.run(cmd, cwd=ROOT, env=env)
    if result.returncode != 0:
        raise SystemExit(result.returncode)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Build DeepKey arm64-v8a debug or signed release APK.")
    parser.add_argument(
        "mode",
        nargs="?",
        default="debug",
        choices=("debug", "release"),
        help="Build variant (default: debug).",
    )
    args = parser.parse_args(argv)

    env = os.environ.copy()
    sdk_root = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT") or ""
    if sdk_root:
        env["ANDROID_HOME"] = sdk_root
        env["ANDROID_SDK_ROOT"] = sdk_root

    version_name = read_version_name()
    dist_dir = ROOT / "dist"
    dist_dir.mkdir(parents=True, exist_ok=True)
    gradlew = gradle_wrapper()

    if args.mode == "debug":
        run_command([gradlew, ":app:assembleDebug", "--console=plain"], env)
        src = ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
        dst = dist_dir / "deepkey-arm64-v8a-debug.apk"
        shutil.copy2(src, dst)
        print(f"APK: {dst}")
        return 0

    run_command([gradlew, ":app:assembleRelease", "--console=plain"], env)

    apksigner = find_apksigner(sdk_root)
    if apksigner is None:
        print(
            "apksigner not found under $ANDROID_HOME/build-tools; cannot verify release signature.",
            file=sys.stderr,
        )
        return 1

    src = ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
    if not src.is_file():
        print(f"Signed release APK not found: {src}", file=sys.stderr)
        print(
            "Configure keystore.properties (see keystore.properties.example) or DEEPKEY_STORE_* env vars.",
            file=sys.stderr,
        )
        return 1

    dst = dist_dir / f"deepkey-v{version_name}-arm64-v8a-release.apk"
    shutil.copy2(src, dst)
    run_command([str(apksigner), "verify", "--print-certs", str(dst)], env)
    print(f"APK: {dst}")
    print(f"{sha256_file(dst)}  {dst.relative_to(ROOT).as_posix()}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
