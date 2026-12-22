#!/usr/bin/env python3
"""展开订阅源 -> 去重 -> 网络探测 -> out/订阅源列表.json / 订阅源明细.csv

订阅源判定（legado RssSource）：
  - 结构：sourceUrl / sourceName 非空，ruleArticles 非空
  - 网络：sourceUrl 能 200 返回，且内容像 feed（xml/json/html 有列表）
  - JS 源额外标记 has_js（解析依赖 JS，只能设备内验证）
"""
import csv
import json
import os
import re
import threading
import time
import collections
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

SRC = "sources"
OUT = "out"
os.makedirs(OUT, exist_ok=True)
UA = {"User-Agent": "Mozilla/5.0 (Linux; Android 13; Pixel) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"}
_tls = threading.local()
JS_MARK = ("@js:", "<js>", "java.", "{{java", "js:")


def sess():
    s = getattr(_tls, "s", None)
    if s is None:
        s = requests.Session()
        s.mount("https://", requests.adapters.HTTPAdapter(pool_connections=8, pool_maxsize=8))
        s.mount("http://", requests.adapters.HTTPAdapter(pool_connections=8, pool_maxsize=8))
        _tls.s = s
    return s


def has_js(src):
    s = json.dumps(src, ensure_ascii=False)
    return any(m in s for m in JS_MARK)


def fill(src):
    return sum(1 for v in src.values() if isinstance(v, str) and v.strip())


FEED_HINT = re.compile(r"<(item|entry|channel|rss|feed)\b|[\"'](items|data|list|articles)[\"']\s*:", re.I)


def probe(src):
    url = (src.get("sourceUrl") or "").strip()
    headers = {"User-Agent": UA["User-Agent"]}
    hd = src.get("header")
    if isinstance(hd, str) and hd.strip() and not hd.strip().startswith("{") and "{{" not in hd:
        for line in hd.splitlines():
            if ":" in line:
                k, v = line.split(":", 1)
                if k.strip().lower() == "user-agent":
                    headers["User-Agent"] = v.strip()
    if not url.startswith(("http://", "https://")):
        return "无法判定", "sourceUrl 不是 http 链接", 0
    for i in range(1):
        try:
            r = sess().get(url, headers=headers, timeout=10, allow_redirects=True)
            body = r.text or ""
            if r.status_code != 200:
                if r.status_code in (401, 403):
                    return "淘汰", f"HTTP {r.status_code} 拒绝访问", len(body)
                return "待复核", f"HTTP {r.status_code}", len(body)
            if len(body) < 200:
                return "淘汰", f"内容过短 {len(body)}B", len(body)
            if not FEED_HINT.search(body[:200000]):
                # 没有 feed 标记：页面能打开，但需要 App 内按规则解析
                return "可达", "页面可达, feed结构待设备解析", len(body)
            return "可用", "", len(body)
        except requests.exceptions.Timeout:
            msg = "请求超时"
        except requests.exceptions.SSLError:
            msg = "TLS 错误"
        except requests.exceptions.ConnectionError:
            msg = "连接失败"
        except Exception as e:  # noqa: BLE001
            msg = f"{type(e).__name__}"
        time.sleep(2)
    return "淘汰", msg, 0


def main():
    best = {}
    origins = collections.defaultdict(list)
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith(".json"):
            continue
        sec = fn.split("_")[0]
        if sec not in ("rss", "rsss"):
            continue
        try:
            data = json.load(open(os.path.join(SRC, fn), encoding="utf-8"))
        except Exception:  # noqa: BLE001
            continue
        if isinstance(data, dict):
            data = [data]
        for s in data:
            if not isinstance(s, dict):
                continue
            u = (s.get("sourceUrl") or "").strip()
            if not u:
                continue
            origins[u].append(fn[:-5])
            if u not in best or fill(s) > fill(best[u]):
                best[u] = s
    print("唯一订阅源:", len(best), flush=True)

    rows = []
    with ThreadPoolExecutor(max_workers=48) as ex:
        futs = {ex.submit(probe, s): u for u, s in best.items()}
        for n, f in enumerate(as_completed(futs), 1):
            u = futs[f]
            verdict, reason, size = f.result()
            s = best[u]
            rows.append({
                "verdict": verdict, "name": s.get("sourceName", ""), "url": u,
                "has_js": has_js(s), "single_url": bool(s.get("singleUrl")),
                "group": s.get("sourceGroup") or "", "appear_in": len(origins[u]),
                "size": size, "reason": reason,
                "static": "" if (s.get("ruleArticles") or "").strip() else "ruleArticles空",
            })
            if n % 100 == 0:
                print(f"  {n}/{len(best)}", flush=True)

    print(collections.Counter(r["verdict"] for r in rows).most_common())
    ok = [r for r in rows if r["verdict"] in ("可用", "可达")]
    ok.sort(key=lambda r: -r["appear_in"])
    json.dump([best[r["url"]] for r in ok],
              open(os.path.join(OUT, "订阅源列表.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "订阅源明细.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        rows.sort(key=lambda r: (0 if r["verdict"] == "可用" else (1 if r["verdict"] == "可达" else 2),
                                 -r["appear_in"]))
        w.writerows(rows)
    print("可用订阅源:", len(ok))


if __name__ == "__main__":
    main()
