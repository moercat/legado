#!/usr/bin/env python3
"""用站方合并接口 /yuedu/shuyuan/jsons?id=a-b-c 批量拿单源（绕开单文件限流）

每批 100 条，4 并发，落盘 sources/batch/bch_{idx}.json（内含多个书源）
"""
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor

import requests

UA = {"User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"}
OUT = "sources/batch"
os.makedirs(OUT, exist_ok=True)
CHUNK = 100


def ids_of(section):
    ids, seen = [], set()
    for line in open("items.jsonl", encoding="utf-8"):
        it = json.loads(line)
        if it["section"] == section and it["id"] not in seen:
            seen.add(it["id"])
            ids.append(it["id"])
    return ids


def fetch_chunk(idx, ids):
    path = os.path.join(OUT, f"bch_{idx}.json")
    if os.path.exists(path) and os.path.getsize(path) > 10:
        try:
            json.load(open(path, encoding="utf-8"))
            return f"{idx}:skip"
        except Exception:  # noqa: BLE001
            pass
    url = "https://www.yckceo.com/yuedu/shuyuan/jsons?id=" + "-".join(map(str, ids))
    for attempt in range(4):
        try:
            r = requests.get(url, headers=UA, timeout=300)
            if r.status_code == 200 and r.text.strip().startswith("["):
                data = json.loads(r.text)
                if isinstance(data, list) and data:
                    tmp = path + ".tmp"
                    with open(tmp, "w", encoding="utf-8") as f:
                        json.dump(data, f, ensure_ascii=False)
                    os.replace(tmp, path)
                    return f"{idx}:ok {len(data)}/{len(ids)}"
        except Exception as e:  # noqa: BLE001
            err = repr(e)[:80]
        time.sleep(5 * (attempt + 1))
    return f"{idx}:FAIL"


def main():
    section = sys.argv[1] if len(sys.argv) > 1 else "shuyuan"
    ids = ids_of(section)
    chunks = [ids[i:i + CHUNK] for i in range(0, len(ids), CHUNK)]
    print(f"{section}: {len(ids)} ids -> {len(chunks)} chunks", flush=True)
    with ThreadPoolExecutor(max_workers=4) as ex:
        for msg in ex.map(lambda p: fetch_chunk(*p), enumerate(chunks)):
            print(" ", msg, flush=True)


if __name__ == "__main__":
    main()
