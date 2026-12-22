#!/usr/bin/env python3
"""爬 yckceo 源仓库列表页 -> items.jsonl

只做清单，不下载 json。分栏目 section: shuyuan(单源) / shuyuans(合集) / rss / rsss
"""
import json
import re
import sys
import time
from concurrent.futures import ThreadPoolExecutor

import requests

BASE = "https://www.yckceo.com"
UA = {
    "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                  "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    "Accept-Language": "zh-CN,zh;q=0.9",
}

SECTIONS = {
    "shuyuan": "/yuedu/shuyuan/index.html",
    "shuyuans": "/yuedu/shuyuans/index.html",
    "rss": "/yuedu/rss/index.html",
    "rsss": "/yuedu/rsss/index.html",
}

BLOCK_RE = re.compile(r'<div class="ylist"[^>]*>(.*?)</div>\s*</div>', re.S)
ID_RE = re.compile(r'name="ids\[\]"\s+value="(\d+)"')
LINK_RE = re.compile(r'<a href="/yuedu/(\w+)/content/id/(\d+)\.html">(.*?)</a>', re.S)
TIME_RE = re.compile(r'<p class="m-right"[^>]*>(.*?)</p>', re.S)
BADGE_RE = re.compile(r'<span class="layui-badge-rim[^"]*"[^>]*>(.*?)</span>', re.S)
UID_RE = re.compile(r'title="UID:(\d+)"')
TOTAL_RE = re.compile(r'共有\s*(\d+)\s*条数据')
PAGE_RE = re.compile(r'index\.html\?page=(\d+)')


def clean(s):
    return re.sub(r"\s+", " ", re.sub(r"<[^>]+>", "", s)).strip()


def fetch(session, url, tries=3):
    last = None
    for i in range(tries):
        try:
            r = session.get(BASE + url, headers=UA, timeout=25)
            if r.status_code == 200:
                return r.text
            last = f"HTTP {r.status_code}"
        except Exception as e:  # noqa: BLE001
            last = repr(e)
        time.sleep(1.5 * (i + 1))
    raise RuntimeError(f"{url} failed: {last}")


def parse_page(html, section):
    items = []
    for blk in BLOCK_RE.findall(html):
        m = LINK_RE.search(blk)
        if not m:
            continue
        _sec, sid, title = m.group(1), m.group(2), clean(m.group(3))
        # 标题里常带 "名称 https://站点" —— 拆开
        site = ""
        mm = re.search(r'(https?://\S+)$', title)
        if mm:
            site = mm.group(1)
            title = title[: mm.start()].strip()
        badges = [clean(b) for b in BADGE_RE.findall(blk)]
        ver = next((b for b in badges if b in ("2.X", "3.X")), "")
        flags = next((b for b in badges if any(k in b for k in ("发", "搜", "图")) and "用户" not in b), "")
        dl = next((re.sub(r"\D", "", b) for b in badges if b.startswith("下载")), "")
        cnt = next((re.sub(r"\D", "", b) for b in badges if b.startswith("源数量")), "")
        user = next((b for b in badges if b.startswith("用户")), "")
        uid_m = UID_RE.search(blk)
        tm = TIME_RE.search(blk)
        items.append({
            "section": section,
            "id": int(sid),
            "name": title,
            "site": site,
            "ver": ver,
            "flags": flags,
            "downloads": int(dl) if dl else None,
            "source_count": int(cnt) if cnt else None,
            "user": user,
            "uid": int(uid_m.group(1)) if uid_m else None,
            "time": clean(tm.group(1)) if tm else "",
            "url": f"{BASE}/yuedu/{section}/content/id/{sid}.html",
            "json": f"{BASE}/yuedu/{section}/json/id/{sid}.json",
        })
    return items


def crawl_section(session, section):
    path = SECTIONS[section]
    html = fetch(session, path)
    total = int(TOTAL_RE.search(html).group(1)) if TOTAL_RE.search(html) else 0
    pages = max([int(p) for p in PAGE_RE.findall(html)] or [1])
    print(f"[{section}] total={total} pages={pages}", flush=True)
    allitems = parse_page(html, section)
    with ThreadPoolExecutor(max_workers=4) as ex:
        futs = {ex.submit(fetch, session, f"{path}?page={p}"): p for p in range(2, pages + 1)}
        for f, p in sorted(futs.items(), key=lambda kv: kv[1]):
            allitems.extend(parse_page(f.result(), section))
            print(f"  [{section}] page {p}/{pages} -> {len(allitems)}", flush=True)
    return allitems


def main():
    session = requests.Session()
    out = []
    for sec in sys.argv[1:] or SECTIONS:
        out.extend(crawl_section(session, sec))
    with open("items.jsonl", "w", encoding="utf-8") as f:
        for it in out:
            f.write(json.dumps(it, ensure_ascii=False) + "\n")
    from collections import Counter
    print("total items:", len(out), dict(Counter(i["section"] for i in out)))


if __name__ == "__main__":
    main()
