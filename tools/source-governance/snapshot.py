#!/usr/bin/env python3
"""把当前产物打成日期快照，并刷新 latest 副本 + manifest

用法: python3 snapshot.py [--books-only]
"""
import argparse
import json
import os
import shutil
import time

OUT = "out"


def count(path):
    try:
        return len(json.load(open(path, encoding="utf-8")))
    except Exception:  # noqa: BLE001
        return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--books-only", action="store_true", help="只生成书源快照和清单")
    args = parser.parse_args()
    stamp = time.strftime("%Y%m%d")
    snap = os.path.join(OUT, stamp)
    os.makedirs(snap, exist_ok=True)
    books = os.path.join(OUT, "源列表.json")
    rss = os.path.join(OUT, "订阅源列表.json")
    for src in (books,) if args.books_only else (books, rss):
        if os.path.exists(src):
            shutil.copy2(src, os.path.join(snap, os.path.basename(src)))
    manifest = {
        "generated_at": time.strftime("%Y-%m-%d %H:%M:%S"),
        "source_list": {"file": f"{stamp}/源列表.json", "count": count(books)},
    }
    if not args.books_only:
        manifest["rss_list"] = {"file": f"{stamp}/订阅源列表.json", "count": count(rss)}
    json.dump(manifest, open(os.path.join(OUT, "manifest.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print(json.dumps(manifest, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
