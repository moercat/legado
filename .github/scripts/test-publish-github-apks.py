#!/usr/bin/env python3
"""Exercise publication ordering and repository boundaries without GitHub writes."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import subprocess

spec = importlib.util.spec_from_file_location("publisher", Path(__file__).with_name("publish-github-apks.py"))
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)


class PublicationTest(unittest.TestCase):
    def test_existing_channel_selection_ignores_drafts_and_wrong_release_type(self):
        items = [
            dict(tag_name="test-vc900", draft=False, prerelease=True),
            dict(tag_name="test-vc901", draft=False, prerelease=True),
            dict(tag_name="test-vc902", draft=True, prerelease=True),
            dict(tag_name="formal-vc903", draft=False, prerelease=True),
            dict(tag_name="formal-vc899", draft=False, prerelease=False),
        ]
        with patch.object(publisher, "releases", return_value=[items]):
            self.assertEqual("test-vc901", publisher.latest_channel("test")["tag_name"])
            self.assertEqual("formal-vc899", publisher.latest_channel("formal")["tag_name"])

    def test_full_update_log_publishes_only_the_first_section(self):
        with tempfile.TemporaryDirectory(dir=publisher.ROOT / "app/build") as temporary:
            path = Path(temporary) / "notes.md"
            path.write_text("# 更新日志\n\n**New version**\n- migration\n\n**Old version**\n- previous notes\n")
            self.assertEqual("**New version**\n- migration", publisher.read_notes(path))
            path.write_text(" ")
            with self.assertRaises(RuntimeError):
                publisher.read_notes(path)

    def test_wrong_origin_is_rejected_before_repository_api(self):
        with patch.object(publisher, "capture", return_value="https://github.com/other/legado.git") as capture:
            with self.assertRaises(RuntimeError):
                publisher.verify_repository()
            self.assertEqual(1, capture.call_count)

    def test_manifest_hashes_are_checked_before_release_becomes_public(self):
        with tempfile.TemporaryDirectory(dir=publisher.ROOT / "app/build") as temporary:
            output = Path(temporary)
            apk = output / "installer.apk"
            apk.write_bytes(b"fixture APK")
            notes = output / "notes.md"
            notes.write_text("notes")
            plan = output / "plan.json"
            plan.write_text(json.dumps(dict(repository="moercat/legado", commit="a" * 40,
                channels=[dict(channel="test", tag="test-vc900", versionName="fixture", notes=str(notes),
                    assets=[dict(path=str(apk), sha256=publisher.digest(apk), size=apk.stat().st_size)])])))
            calls = []

            def capture(*args):
                return "a" * 40 if args[:2] == ("git", "rev-parse") else (
                    "" if args[:2] == ("git", "status") else "a" * 40 + "\trefs/heads/master")

            def run(*args, **kwargs):
                calls.append(args)
                if args[:3] == ("gh", "release", "download"):
                    dest = Path(args[args.index("--dir") + 1]) / apk.name
                    dest.write_bytes(apk.read_bytes())

            with patch("builtins.print"), patch.object(publisher, "OUTPUT", output), patch.object(publisher, "capture", side_effect=capture), \
                 patch.object(publisher, "run", side_effect=run), \
                 patch.object(publisher, "update_test_pointer") as pointer_update, \
                 patch.object(publisher.subprocess, "run", return_value=subprocess.CompletedProcess([], 1)):
                publisher.publish(plan)
                pointer_update.assert_called_once()
            create, download, edit = calls
            self.assertEqual(("gh", "release", "create"), create[:3])
            self.assertIn("--draft", create)
            self.assertIn("--prerelease", create)
            self.assertIn("--target", create)
            for call in calls:
                self.assertEqual("moercat/legado", call[call.index("--repo") + 1])
            self.assertEqual(("gh", "release", "download"), download[:3])
            self.assertEqual(("gh", "release", "edit"), edit[:3])
            self.assertIn("--draft=false", edit)
            self.assertIn("--latest=false", edit)

    def test_tampered_asset_never_creates_a_release(self):
        with tempfile.TemporaryDirectory(dir=publisher.ROOT / "app/build") as temporary:
            output = Path(temporary)
            apk = output / "installer.apk"
            apk.write_bytes(b"tampered")
            plan = output / "plan.json"
            plan.write_text(json.dumps(dict(repository="moercat/legado", commit="a" * 40,
                channels=[dict(channel="formal", tag="formal-vc900", assets=[dict(path=str(apk), sha256="0" * 64)])])))
            with patch.object(publisher, "OUTPUT", output), \
                 patch.object(publisher, "capture", side_effect=["a" * 40, "", "a" * 40 + "\trefs/heads/master"]), \
                 patch.object(publisher, "run") as run:
                with self.assertRaises(RuntimeError):
                    publisher.publish(plan)
                run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
