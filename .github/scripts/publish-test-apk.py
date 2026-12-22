#!/usr/bin/env python3
"""Build and publish the custom debug APK to the user's Tencent filedown service."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from datetime import datetime, timezone, timedelta
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
BASE = "http://124.220.71.133:8081/var/"
LATEST = "legado-test-latest.json"
PACKAGE = "com.legado.app.debug"


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def sha256(stream):
    digest = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(chunk)
    return digest.hexdigest()


def latest():
    try:
        with urllib.request.urlopen(urllib.request.Request(BASE + LATEST,
                headers={"Cache-Control": "no-cache"}), timeout=20) as response:
            value = json.load(response)
        if value["packageName"] != PACKAGE or value["schemaVersion"] != 1:
            raise ValueError("Unexpected update channel")
        return value
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--notes", type=Path, required=True, help="UTF-8 Markdown release notes")
    parser.add_argument("--prepare-only", action="store_true", help="Build locally without publishing")
    parser.add_argument("--arm-only", action="store_true",
                        help="Build only arm64-v8a and armeabi-v7a; smaller package for physical phones")
    args = parser.parse_args()
    notes = args.notes.read_text(encoding="utf-8").strip()
    if not notes:
        parser.error("Release notes are required")
    old = latest()
    code = max(int(time.time() // 60), (old or {}).get("versionCode", 0) + 1)
    version = "3." + datetime.now(timezone(timedelta(hours=8))).strftime("%y%m%d%H%M")
    env = os.environ.copy()
    env.setdefault("JAVA_HOME", "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home")
    env.setdefault("ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))
    # Never let local release signing properties change the established debug channel key.
    gradle_props = [ROOT / "app/gradle.properties", ROOT / "gradle.properties",
                    Path(env.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "gradle.properties"]
    if any(p.exists() and re.search(r"(?m)^\s*RELEASE_STORE_FILE\s*[=:]", p.read_text())
           for p in gradle_props) or "ORG_GRADLE_PROJECT_RELEASE_STORE_FILE" in env:
        raise RuntimeError("Release signing properties are present; use the existing debug key for test updates")
    build_args = [str(ROOT / "gradlew"), ":app:assembleAppDebug", "--console=plain", "-I",
        str(ROOT / ".github/scripts/source-browser-test.init.gradle"),
        "-PtestUpdateUrl=" + BASE + LATEST, "-PtestVersionCode=" + str(code),
        "-PformalUpdateUrl=" + BASE + "legado-formal-latest.json",
        "-PtestVersionName=" + version]
    if args.arm_only:
        build_args.append("-ParmOnly=true")
    run(*build_args, cwd=ROOT, env=env)
    apk = ROOT / "app/build/outputs/apk/app/debug/app-app-debug.apk"
    tools = Path(env["ANDROID_HOME"]) / "build-tools/36.1.0"
    signature_output = subprocess.check_output([str(tools / "apksigner"), "verify",
        "--print-certs", str(apk)], env=env, text=True)
    signature = re.search(r"Signer #1 certificate SHA-256 digest: ([a-fA-F0-9]+)", signature_output)
    if not signature:
        raise RuntimeError("Cannot read APK signing certificate")
    signer = signature[1].lower()
    if signer != "3bd5f9f720d5429ac89aa079ccb3613b3ca320c2fc4c92dfec93b93ae20f4f8a":
        raise RuntimeError("APK does not use the established test-channel signing key")
    if old and old.get("signerSha256") != signer:
        raise RuntimeError("Signing key changed; refusing to publish an incompatible update")
    badging = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(apk)], text=True)
    package = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    sdk = re.search(r"sdkVersion:'(\d+)'", badging)
    if not package or package[1] != PACKAGE or int(package[2]) != code or not sdk:
        raise RuntimeError("APK identity does not match the update channel")
    with apk.open("rb") as stream:
        digest = sha256(stream)
    name = f"legado-test-{code}-{digest[:12]}.apk"
    output = ROOT / "app/build/test-distribution"
    output.mkdir(parents=True, exist_ok=True)
    installer = output / name
    shutil.copy2(apk, installer)
    manifest = dict(schemaVersion=1, packageName=PACKAGE, versionCode=code,
                    versionName=package[3], downloadUrl=BASE + name, fileName=name,
                    size=installer.stat().st_size, sha256=digest, minSdk=int(sdk[1]),
                    createdAt=int(time.time() * 1000), changelog=notes,
                    packageVariant="arm64-v8a,armeabi-v7a" if args.arm_only else "universal",
                    signerSha256=signer)
    metadata = output / LATEST
    metadata.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    shutil.copy2(installer, Path.home() / "Downloads" / name)
    print("Prepared: " + str(installer), flush=True)
    if args.prepare_only:
        return
    # APK first; advertise only after upload has been read back and hashed.
    with installer.open("rb") as stream:
        run("curl", "--fail", "--show-error", "--retry", "3", "--connect-timeout", "15",
            "--max-time", "900", "-X", "POST", "--data-binary", "@-",
            BASE + "upload?filename=" + name, stdin=stream)
    with urllib.request.urlopen(BASE + name, timeout=120) as response:
        remote_hash = sha256(response)
    if remote_hash != digest:
        raise RuntimeError("Uploaded APK checksum mismatch; latest manifest was not changed")
    remote_latest = latest()
    if remote_latest and remote_latest["versionCode"] >= code:
        raise RuntimeError("A newer test build was published concurrently; latest was not changed")
    # Same filesystem rename publishes the small manifest atomically, without exposing partial JSON.
    remote_tmp = f"/opt/filedown/var/.legado-test-latest-{code}.tmp"
    run("ssh", "-o", "BatchMode=yes", "tx",
        "sudo tee " + remote_tmp + " > /dev/null", input=metadata.read_bytes())
    run("ssh", "-o", "BatchMode=yes", "tx",
        "sudo chmod 644 " + remote_tmp + " && sudo mv " + remote_tmp + " /opt/filedown/var/" + LATEST)
    if latest() != manifest:
        raise RuntimeError("Published manifest readback mismatch")
    print("\nPublished: " + manifest["downloadUrl"])
    print("Manifest: " + BASE + LATEST)


if __name__ == "__main__":
    main()
