#!/usr/bin/env python3
"""Build, verify and publish both APK channels to moercat/legado GitHub Releases."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time

ROOT = Path(__file__).resolve().parents[2]
REPOSITORY = "moercat/legado"
OUTPUT = ROOT / "app/build/github-distribution"
CHANNELS = {
    "formal": dict(variant="release", package="com.legado.app.release",
                   signer="93a28468b0f69e8d14c8a99ab45841cef902bbba3761bbfee02e67cba801563e"),
    "test": dict(variant="debug", package="com.legado.app.debug",
                 signer="3bd5f9f720d5429ac89aa079ccb3613b3ca320c2fc4c92dfec93b93ae20f4f8a"),
}


def run(*args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, **kwargs)


def capture(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True).strip()


def digest(path):
    value = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def verify_repository():
    for flags in ([], ["--push"]):
        urls = capture("git", "remote", "get-url", *flags, "--all", "origin").splitlines()
        if urls != ["https://github.com/" + REPOSITORY + ".git"]:
            raise RuntimeError("origin must point only to moercat/legado")
    repo = json.loads(capture("gh", "repo", "view", REPOSITORY, "--json", "nameWithOwner,isPrivate"))
    if repo["nameWithOwner"] != REPOSITORY or repo["isPrivate"]:
        raise RuntimeError("Expected the public moercat/legado repository")


def releases():
    return json.loads(capture("gh", "api", "--paginate", "--slurp",
                             f"repos/{REPOSITORY}/releases?per_page=100"))


def latest_channel(channel):
    candidates = []
    for page in releases():
        for release in page:
            match = re.fullmatch(channel + r"-vc([1-9][0-9]{0,9})", release["tag_name"])
            if match and not release["draft"] and release["prerelease"] == (channel == "test"):
                candidates.append((int(match[1]), release))
    return max(candidates, key=lambda item: item[0])[1] if candidates else None


def download_manifest(release, channel):
    directory = OUTPUT / "previous" / release["tag_name"]
    directory.mkdir(parents=True, exist_ok=True)
    run("gh", "release", "download", release["tag_name"], "--repo", REPOSITORY,
        "--pattern", f"legado-{channel}-latest.json", "--dir", str(directory), "--clobber")
    return directory / f"legado-{channel}-latest.json"


def next_code():
    codes = [int(time.time() // 60)]
    for page in releases():
        for release in page:
            match = re.fullmatch(r"(?:formal|test)-vc([1-9][0-9]{0,9})", release["tag_name"])
            if match:
                codes.append(int(match[1]) + 1)
    for path in (ROOT / "app/build").glob("*distribution/*latest.json"):
        try:
            codes.append(int(json.loads(path.read_text())["versionCode"]) + 1)
        except (OSError, ValueError, KeyError, TypeError):
            continue
    code = max(codes)
    if code > 2_100_000_000:
        raise RuntimeError("versionCode exceeds Android's supported range")
    return code


def read_notes(path):
    notes = path.read_text(encoding="utf-8").strip()
    if notes.startswith("# 更新日志"):
        notes = notes.partition("\n")[2].strip()
        notes = re.split(r"\n(?=\*\*[^\n]+\*\*\s*\n)", notes, maxsplit=1)[0].strip()
    if not notes or len(notes) > 32_000:
        raise RuntimeError("Release notes must contain between 1 and 32000 characters")
    return notes


def prepare(args):
    if capture("git", "status", "--porcelain"):
        raise RuntimeError("Commit the reviewed source before building a publishable APK")
    notes = read_notes(args.notes)
    if args.channels == ["test"] and latest_channel("formal") is None:
        raise RuntimeError("Publish both channels once before test-only updates")
    minimum_code = next_code()
    code = args.version_code or minimum_code
    if code < minimum_code:
        raise RuntimeError("versionCode must exceed all existing channel versions")
    version = args.version_name or f"3.github.{code}"
    env = os.environ.copy()
    env.setdefault("ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))
    env.setdefault("ANDROID_SDK_ROOT", env["ANDROID_HOME"])
    if "formal" in args.channels:
        # Same formal key as the existing installed channel; never alter the debug key.
        env.setdefault("ORG_GRADLE_PROJECT_RELEASE_STORE_FILE", str(ROOT / ".github/workflows/legado.jks"))
        env.setdefault("ORG_GRADLE_PROJECT_RELEASE_STORE_PASSWORD", "gedoor_legado")
        env.setdefault("ORG_GRADLE_PROJECT_RELEASE_KEY_ALIAS", "legado")
        env.setdefault("ORG_GRADLE_PROJECT_RELEASE_KEY_PASSWORD", "gedoor_legado")
    build = [str(ROOT / "gradlew"), "--no-daemon", "--console=plain",
             "-I", str(ROOT / ".github/scripts/source-browser-test.init.gradle"),
             "-PtestUpdateUrl=", "-PformalUpdateUrl=",
             "-PpremiumBooksUrl=https://github.com/moercat/legado/releases/latest/download/legado-premium-books.json",
             "-PpremiumRssUrl=https://github.com/moercat/legado/releases/latest/download/legado-premium-rss.json"]
    if not args.skip_tests:
        build.append(":app:testAppDebugUnitTest")
    if not args.universal:
        build.append("-ParmOnly=true")
    for channel in args.channels:
        build.extend([":app:assembleApp" + CHANNELS[channel]["variant"].capitalize(),
                      f"-P{channel}VersionCode={code}", f"-P{channel}VersionName={version}"])
    run(*build, env=env)
    tools = Path(env["ANDROID_HOME"]) / "build-tools/36.1.0"
    OUTPUT.mkdir(parents=True, exist_ok=True)
    plan = dict(repository=REPOSITORY, commit=capture("git", "rev-parse", "HEAD"),
                versionCode=code, channels=[])
    for channel in args.channels:
        config = CHANNELS[channel]
        directory = ROOT / f"app/build/outputs/apk/app/{config['variant']}"
        metadata = json.loads((directory / "output-metadata.json").read_text())
        if len(metadata["elements"]) != 1:
            raise RuntimeError("Expected one APK per channel")
        apk = directory / metadata["elements"][0]["outputFile"]
        certs = capture(str(tools / "apksigner"), "verify", "--print-certs", str(apk))
        signer = re.search(r"Signer #1 certificate SHA-256 digest: ([a-fA-F0-9]+)", certs)
        if not signer or signer[1].lower() != config["signer"]:
            raise RuntimeError(f"{channel}: signing key differs from the established channel")
        badging = capture(str(tools / "aapt"), "dump", "badging", str(apk))
        identity = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
        sdk = re.search(r"sdkVersion:'(\d+)'", badging)
        if not identity or identity[1] != config["package"] or int(identity[2]) != code or not sdk:
            raise RuntimeError(f"{channel}: unexpected APK package, version or SDK")
        sha = digest(apk)
        name = (f"legado-test-{code}-{sha[:12]}.apk" if channel == "test" else
                f"legado-formal-release-vc{code}-{sha[:12]}.apk")
        target = OUTPUT / channel
        target.mkdir(exist_ok=True)
        installer = target / name
        shutil.copy2(apk, installer)
        tag = f"{channel}-vc{code}"
        base = f"https://github.com/{REPOSITORY}/releases/download/{tag}/"
        manifest = dict(schemaVersion=1, packageName=config["package"], versionCode=code,
                        versionName=identity[3], fileName=name, downloadUrl=base + name,
                        sha256=sha, size=installer.stat().st_size, minSdk=int(sdk[1]),
                        createdAt=int(time.time() * 1000), changelog=notes,
                        signerSha256=config["signer"],
                        packageVariant="universal" if args.universal else "arm64-v8a,armeabi-v7a")
        manifest_path = target / f"legado-{channel}-latest.json"
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if manifest_path.stat().st_size > 128 * 1024:
            raise RuntimeError("Update manifest exceeds the app's size limit")
        notes_path = target / "release-notes.md"
        notes_path.write_text(notes + "\n", encoding="utf-8")
        assets = [installer, manifest_path]
        if channel == "formal":
            for source, destination in [(args.book_sources, "legado-premium-books.json"),
                                        (args.rss_sources, "legado-premium-rss.json")]:
                if not source.is_file() or not isinstance(json.loads(source.read_text()), list):
                    raise RuntimeError("Formal releases require the curated book and RSS JSON lists")
                published_source = target / destination
                shutil.copy2(source, published_source)
                assets.append(published_source)
        plan["channels"].append(dict(channel=channel, tag=tag, versionName=identity[3],
                                     notes=str(notes_path), assets=[dict(path=str(p), sha256=digest(p),
                                     size=p.stat().st_size) for p in assets]))
    formal = next((item for item in plan["channels"] if item["channel"] == "formal"), None)
    if formal is not None:
        test = next((item for item in plan["channels"] if item["channel"] == "test"), None)
        previous = None if test else latest_channel("test")
        test_manifest = (OUTPUT / "test/legado-test-latest.json" if test else
                         download_manifest(previous, "test") if previous else None)
        if test_manifest is not None:
            pointer = OUTPUT / "formal/legado-test-latest.json"
            shutil.copy2(test_manifest, pointer)
            formal["assets"].append(dict(path=str(pointer), sha256=digest(pointer), size=pointer.stat().st_size))
    path = OUTPUT / "release-plan.json"
    path.write_text(json.dumps(plan, ensure_ascii=False, indent=2) + "\n")
    print("Prepared release plan:", path, flush=True)
    return path


def update_test_pointer():
    # Keep the fixed test manifest in the current formal release up to date.
    formal = json.loads(capture("gh", "api", f"repos/{REPOSITORY}/releases/latest"))
    pointer = OUTPUT / "test/legado-test-latest.json"
    run("gh", "release", "upload", formal["tag_name"], str(pointer), "--clobber", "--repo", REPOSITORY)
    if digest(download_manifest(formal, "test")) != digest(pointer):
        raise RuntimeError("Published test-channel pointer readback mismatch")


def publish(path):
    plan = json.loads(path.read_text())
    if plan["repository"] != REPOSITORY or plan["commit"] != capture("git", "rev-parse", "HEAD"):
        raise RuntimeError("Release plan does not match this repository and source commit")
    if capture("git", "status", "--porcelain"):
        raise RuntimeError("Source changed after building; refusing to publish")
    remote = capture("git", "ls-remote", "--heads", "origin", "refs/heads/master").split()[0]
    if remote != plan["commit"]:
        raise RuntimeError("Push the reviewed source to origin/master before publishing")
    for item in sorted(plan["channels"], key=lambda value: value["channel"] == "formal"):
        assets = [Path(asset["path"]) for asset in item["assets"]]
        for asset, metadata in zip(assets, item["assets"]):
            if not asset.is_relative_to(OUTPUT) or digest(asset) != metadata["sha256"]:
                raise RuntimeError("Prepared release asset changed")
        if subprocess.run(["gh", "release", "view", item["tag"], "--repo", REPOSITORY],
                          cwd=ROOT, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
            raise RuntimeError("Release tag already exists; use a new version instead of overwriting it")
        label = "测试版" if item["channel"] == "test" else "正式版"
        command = ["gh", "release", "create", item["tag"], *map(str, assets),
                   "--repo", REPOSITORY, "--target", plan["commit"], "--draft", "--latest=false",
                   "--title", f"{label} {item['versionName']}", "--notes-file", item["notes"]]
        if item["channel"] == "test":
            command.append("--prerelease")
        run(*command)
        downloaded = OUTPUT / "verification" / item["tag"]
        downloaded.mkdir(parents=True, exist_ok=True)
        for asset, metadata in zip(assets, item["assets"]):
            run("gh", "release", "download", item["tag"], "--repo", REPOSITORY,
                "--pattern", asset.name, "--dir", str(downloaded), "--clobber")
            if digest(downloaded / asset.name) != metadata["sha256"]:
                raise RuntimeError("GitHub upload checksum mismatch; release remains a draft")
        run("gh", "release", "edit", item["tag"], "--repo", REPOSITORY, "--draft=false",
            "--latest=" + ("true" if item["channel"] == "formal" else "false"))
        print("Published:", f"https://github.com/{REPOSITORY}/releases/tag/{item['tag']}", flush=True)
    if not any(item["channel"] == "formal" for item in plan["channels"]):
        update_test_pointer()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--channel", choices=["both", "formal", "test"], default="both")
    parser.add_argument("--notes", type=Path)
    parser.add_argument("--version-code", type=int)
    parser.add_argument("--version-name")
    parser.add_argument("--universal", action="store_true", help="Include x86 architectures as well as ARM")
    parser.add_argument("--skip-tests", action="store_true", help="Use only after testing this exact source tree")
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--publish-prepared", type=Path)
    parser.add_argument("--book-sources", type=Path, default=ROOT / "tools/source-governance/out/源列表.json")
    parser.add_argument("--rss-sources", type=Path, default=ROOT / "tools/source-governance/out/订阅源列表.json")
    args = parser.parse_args()
    if not args.publish_prepared and (not args.notes or not args.notes.is_file()):
        parser.error("--notes must refer to a UTF-8 Markdown file")
    verify_repository()
    args.channels = list(CHANNELS) if args.channel == "both" else [args.channel]
    path = args.publish_prepared or prepare(args)
    if not args.prepare_only:
        publish(path)


if __name__ == "__main__":
    main()
