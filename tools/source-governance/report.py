#!/usr/bin/env python3
"""生成治理结果：可用书源.json / 治理明细.csv / 合集评分.csv / 汇总.md"""
import csv
import json
import os
import collections

OUT = "out"
os.makedirs(OUT, exist_ok=True)


def classify(status, detail, has_search=True, has_explore=True):
    d = (detail or "").lower()
    if status == "PASSED":
        return "可用"
    if status == "UNCHECKABLE":
        return "无法判定"
    if "超时" in d or "timed out" in d or "timeout" in d:
        return "待复核(超时)"
    if status == "FAILED":
        has_search = "搜索" in d
        has_explore = "发现" in d
        if has_search != has_explore and ("失效" in d):
            if has_explore and not has_search:
                # 仅有发现失效 → 搜索路径已验过正文，才叫部分可用
                return "部分可用(仅发现失效)" if has_search else "搜索失效"
            if has_search and not has_explore:
                # 仅有搜索失效 → 必须确实有发现入口，探索路径才可能验过
                return "部分可用(仅搜索失效)" if has_explore else "搜索失效"
    if "正文" in d and ("空" in d or "失效" in d):
        return "正文不可用"
    if "目录" in d:
        return "目录不可用"
    if "js失效" in d or "ecmaerror" in d or "scriptexception" in d:
        return "脚本失效"
    if "搜索失效" in d or "搜索" in d:
        return "搜索失效"
    if "网站失效" in d or "connection" in d or "ssl" in d or "protocol" in d:
        return "网站不可达"
    if status == "MISSING":
        return "未入库"
    return "其他失败"


def main():
    cands = {}
    for line in open("candidates.jsonl", encoding="utf-8"):
        c = json.loads(line)
        cands[c["url"]] = c
    results = {}
    for line in open("check_results.jsonl", encoding="utf-8"):
        r = json.loads(line)
        results[r["url"]] = r

    rows = []
    for url, c in cands.items():
        r = results.get(url)
        status = r["status"] if r else ("REJECT_STATIC" if c["static_reject"] else "UNCHECKED")
        detail = (r["detail"] if r else " | ".join(c["issues"])) or ""
        src = c.get("source") or {}
        _hs = bool((src.get("searchUrl") or "").strip()) or bool(c.get("has_js"))
        _he = bool((src.get("exploreUrl") or "").strip())
        rows.append({
            "verdict": classify(status, detail, _hs, _he) if status not in ("REJECT_STATIC", "UNCHECKED") else
                       ("静态淘汰" if status == "REJECT_STATIC" else "未校验"),
            "status": status,
            "name": c["name"], "url": url, "site": c["site"],
            "type": {0: "文本", 1: "音频", 2: "图片", 3: "文件"}.get(c["type"], str(c["type"])),
            "has_js": c["has_js"], "group": c["group"], "fill": c["fill"],
            "appear_in": c["origin_count"], "origins": ",".join(c["origins"][:5]),
            "static_issues": "|".join(c["issues"]), "detail": detail[:300],
        })

    print("== 总览 ==")
    print(f"唯一书源 {len(rows)}")
    for k, v in collections.Counter(r["verdict"] for r in rows).most_common():
        print(f"  {k}: {v}")
    print("\n== 可用书源的类型分布 ==")
    print(collections.Counter(r["type"] for r in rows if r["verdict"] == "可用").most_common())

    passed = [r for r in rows if r["verdict"] == "可用"]
    by_site = collections.defaultdict(list)
    for r in passed:
        by_site[r["site"]].append(r)
    keep = []
    for site, group in by_site.items():
        group.sort(key=lambda x: -x["fill"])
        keep.append(group[0])
    print(f"\n可用 {len(passed)} 条，按站点去重后 {len(keep)} 个站点")

    with open(os.path.join(OUT, "可用书源.json"), "w", encoding="utf-8") as f:
        json.dump([cands[r["url"]]["source"] for r in keep], f, ensure_ascii=False, indent=1)
    retry = [r for r in rows if r["verdict"] == "待复核(超时)"]
    with open(os.path.join(OUT, "待复核书源.json"), "w", encoding="utf-8") as f:
        json.dump([cands[r["url"]]["source"] for r in retry], f, ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "可用书源_全部变体.json"), "w", encoding="utf-8") as f:
        json.dump([cands[r["url"]]["source"] for r in passed], f, ensure_ascii=False, indent=1)

    with open(os.path.join(OUT, "治理明细.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        order = {"可用": 0, "待复核(超时)": 1}
        for r in sorted(rows, key=lambda x: (order.get(x["verdict"], 5), -x["fill"])):
            w.writerow(r)

    # 合集评分
    colls = {}
    for line in open("items.jsonl", encoding="utf-8"):
        it = json.loads(line)
        if it["section"] == "shuyuans":
            colls[it["id"]] = it
    chk = {r["url"]: r for r in rows}
    crows = []
    for cid, it in colls.items():
        path = f"sources/shuyuans_{cid}.json"
        if not os.path.exists(path):
            continue
        try:
            data = json.load(open(path, encoding="utf-8"))
        except Exception:  # noqa: BLE001
            continue
        urls = [(s.get("bookSourceUrl") or "").strip() for s in data if isinstance(s, dict)]
        urls = [u for u in urls if u]
        if not urls:
            continue
        ok = sum(1 for u in urls if chk.get(u, {}).get("verdict") == "可用")
        retry = sum(1 for u in urls if chk.get(u, {}).get("verdict") == "待复核(超时)")
        pen = sum(1 for u in urls if chk.get(u, {}).get("verdict") in
                  ("部分可用(仅搜索失效)", "部分可用(仅发现失效)"))
        bad = sum(1 for u in urls if chk.get(u, {}).get("verdict") not in
                  ("可用", "待复核(超时)", "部分可用(仅搜索失效)", "部分可用(仅发现失效)")
                  and chk.get(u, {}).get("verdict") != "未校验"
                  and u in chk)
        checked = len([u for u in urls if u in chk and chk[u].get("verdict") != "未校验"])
        crows.append({
            "合集ID": cid, "名称": it["name"], "下载量": it["downloads"], "更新时间": it["time"],
            "作者": it["user"], "源数量": len(urls), "已实测": checked,
            "实测可用": ok, "部分可用": pen, "待复核": retry, "淘汰": bad,
            "可用率%(已实测)": round(ok / checked * 100, 1) if checked else 0,
        })
    crows = [c for c in crows if c["已实测"] >= 10]
    crows.sort(key=lambda x: (-x["可用率%(已实测)"], -x["实测可用"]))
    if crows:
        with open(os.path.join(OUT, "合集评分.csv"), "w", encoding="utf-8-sig", newline="") as f:
            w = csv.DictWriter(f, fieldnames=list(crows[0].keys()))
            w.writeheader()
            w.writerows(crows)
        print(f"\n合集 {len(crows)} 个（按实测可用数前 5）")
        for c in crows[:5]:
            print(f"  {c['名称'][:26]:28s} 源{c['源数量']:5d} 实测{c['已实测']:4d} 可用{c['实测可用']:4d} ({c['可用率%(已实测)']}%)")


if __name__ == "__main__":
    main()
