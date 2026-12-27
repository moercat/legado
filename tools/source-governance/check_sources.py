#!/usr/bin/env python3
"""送检：默认按站点选最优一条（stage1）；可选全部变体（stage2）

用法: python3 check_sources.py [stage1|stage2] [batch_size]
结果追加写 check_results.jsonl（可断点续跑）
"""
import json
import sys
import time
import collections

import requests

BASE = "http://127.0.0.1:1122"
HDR = {"x-legado-token": "govtoken", "Content-Type": "text/plain; charset=utf-8"}
STAGE = sys.argv[1] if len(sys.argv) > 1 else "stage1"
BATCH = int(sys.argv[2]) if len(sys.argv) > 2 else 100
LIMIT_SITES = int(sys.argv[3]) if len(sys.argv) > 3 else 6000


def post(path, payload):
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    last = None
    for i in range(4):
        try:
            r = requests.post(BASE + path, headers=HDR, data=body, timeout=300)
            return r.json()
        except Exception as e:  # noqa: BLE001
            last = e
            time.sleep(5 * (i + 1))
    raise RuntimeError(f"post {path} failed: {last!r}")


def get_states():
    for i in range(4):
        try:
            r = requests.get(BASE + "/getBookSourceCheckStates", headers=HDR, timeout=90)
            return r.json().get("data") or {}
        except Exception:  # noqa: BLE001
            time.sleep(3 * (i + 1))
    return {}


def load_done():
    done = {}
    try:
        for line in open("check_results.jsonl", encoding="utf-8"):
            r = json.loads(line)
            if r.get("status") in ("PASSED", "FAILED", "UNCHECKABLE"):
                done[r["url"]] = r
    except FileNotFoundError:
        pass
    return done


def select(cands, done):
    ok = [c for c in cands if not c["static_reject"] and c["name"].strip() and c["url"].strip()]
    if STAGE == "retry":
        timeout_urls = {r["url"] for r in done.values()
                        if r["status"] == "FAILED" and ("超时" in (r.get("detail") or "")
                                                        or "Timed out" in (r.get("detail") or ""))}
        return [c for c in ok if c["url"] in timeout_urls]
    if STAGE == "stage2":
        # 已验证站点的其余变体
        alive = {r["site"] for r in done.values() if r["status"] == "PASSED"}
        return [c for c in ok if c["site"] in alive and c["url"] not in done]
    groups = collections.defaultdict(list)
    for c in ok:
        groups[c["site"]].append(c)
    # 按站点被引用次数排序（越多人用越优先），取前 LIMIT_SITES 个站点
    order = sorted(groups.items(),
                   key=lambda kv: -max(y["origin_count"] for y in kv[1]))[:LIMIT_SITES]
    picked = []
    for site, g in order:
        g.sort(key=lambda x: (not any("备注含报错" in i for i in x["issues"]), x["fill"]), reverse=True)
        if g[0]["url"] in done:
            continue
        picked.append(g[0])
    return picked


def main():
    cands = [json.loads(l) for l in open("candidates.jsonl", encoding="utf-8")]
    done = load_done()
    todo = select(cands, done)
    print(f"[{STAGE}] 候选 {len(cands)} 已完成 {len(done)} 待送检 {len(todo)}", flush=True)
    out = open("check_results.jsonl", "a", encoding="utf-8")
    t0 = time.time()
    n_batch = (len(todo) + BATCH - 1) // BATCH
    for bi in range(n_batch):
        chunk = todo[bi * BATCH:(bi + 1) * BATCH]
        sources = [c["source"] for c in chunk]
        r = post("/saveBookSources", sources)
        if not r.get("isSuccess"):
            print("save fail:", r.get("errorMsg"), flush=True)
            time.sleep(30)
            continue
        r = post("/startBookSourceCheck", {"sources": sources})
        if not r.get("isSuccess"):
            print("start fail:", r.get("errorMsg"), flush=True)
            time.sleep(30)
            continue
        token = (r.get("data") or {}).get("sessionToken")
        urls = {c["url"] for c in chunk}
        deadline = time.time() + 300
        while time.time() < deadline:
            time.sleep(8)
            s = get_states()
            cur = {x["bookSourceUrl"]: x for x in (s.get("states") or [])}
            if not [u for u in urls if cur.get(u, {}).get("status") == "NEEDS_CHECK"]:
                break
        s = get_states()
        cur = {x["bookSourceUrl"]: x for x in (s.get("states") or [])}
        for c in chunk:
            x = cur.get(c["url"], {})
            out.write(json.dumps({
                "url": c["url"], "site": c["site"], "name": c["name"], "type": c["type"],
                "has_js": c["has_js"], "origins": c["origins"][:10],
                "origin_count": c["origin_count"], "issues": c["issues"],
                "status": x.get("status", "MISSING"), "detail": (x.get("detail") or "")[:400],
                "checkedAt": x.get("checkedAt", 0),
            }, ensure_ascii=False) + "\n")
        out.flush()
        st = collections.Counter(x.get("status") for x in cur.values())
        print(f"  {bi+1}/{n_batch} 用时{(time.time()-t0)/60:.1f}min 累计 {dict(st)}", flush=True)
    out.close()
    print("done", flush=True)


if __name__ == "__main__":
    main()
