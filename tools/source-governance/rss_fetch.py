#!/usr/bin/env python3
"""抓订阅源（rss 单源 + rsss 合集）的 json"""
import json
import os
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

UA = {"User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"}
OUT = "sources"
os.makedirs(OUT, exist_ok=True)
_tls = threading.local()


def sess():
    s = getattr(_tls, "s", None)
    if s is None:
        s = requests.Session()
        ad = requests.adapters.HTTPAdapter(pool_connections=4, pool_maxsize=4)
        s.mount("https://", ad)
        s.mount("http://", ad)
        _tls.s = s
    return s


def work(it):
    path = os.path.join(OUT, f"{it['section']}_{it['id']}.json")
    if os.path.exists(path) and os.path.getsize(path) > 2:
        return "skip"
    for i in range(3):
        try:
            r = sess().get(it["json"], headers=UA, timeout=60)
            if r.status_code == 200 and r.text.strip().startswith("["):
                open(path, "w", encoding="utf-8").write(r.text)
                return "ok"
        except Exception:  # noqa: BLE001
            pass
        time.sleep(1.5 * (i + 1))
    return "fail"


def main():
    items = []
    for line in open("items.jsonl", encoding="utf-8"):
        it = json.loads(line)
        if it["section"] in ("rss", "rsss"):
            items.append(it)
    print("订阅源条目:", len(items), flush=True)
    stat = {}
    with ThreadPoolExecutor(max_workers=8) as ex:
        for n, f in enumerate(as_completed([ex.submit(work, it) for it in items]), 1):
            st = f.result()
            stat[st] = stat.get(st, 0) + 1
            if n % 100 == 0:
                print(f"  {n}/{len(items)} {stat}", flush=True)
    print("done", stat, flush=True)


if __name__ == "__main__":
    main()
