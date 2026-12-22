#!/usr/bin/env python3
"""展开单源 + 合集 -> 去重 -> 候选池 candidates.json / candidates.jsonl"""
import hashlib
import json
import os
import re
import collections

SRC = "sources"
JS_MARK = ("@js:", "<js>", "java.", "{{java")
REQ = {
    "ruleSearch": ["bookList", "name", "bookUrl"],
    "ruleToc": ["chapterList", "chapterName", "chapterUrl"],
    "ruleContent": ["content"],
}
BROKEN_COMMENT = ("error:", "unable to resolve", "ioexception", "sockettimeout",
                  "connection refused", "unknownhost", "sslhandshake")


def _rule(v):
    return v if isinstance(v, dict) else {}


def host_of(url):
    s = (url or "").strip()
    s = re.sub(r"^[a-zA-Z][\w+.-]*://", "", s)
    s = re.sub(r"^www\.", "", s)
    s = re.sub(r"[/?#].*$", "", s)
    return s.lower()


def variant_of(url):
    return url.split("#", 1)[1] if "#" in (url or "") else ""


def has_js(src):
    s = json.dumps(src, ensure_ascii=False)
    return any(m in s for m in JS_MARK)


def jsnorm(s):
    if not isinstance(s, str):
        s = json.dumps(s, ensure_ascii=False, sort_keys=True)
    s = re.sub(r"//[^\n]*", "", s)
    s = re.sub(r"/\*.*?\*/", "", s, flags=re.S)
    s = re.sub(r"\s+", "", s)
    return s


def rule_fp(src):
    core = {k: src.get(k) for k in ("searchUrl", "exploreUrl", "ruleSearch", "ruleExplore",
                                    "ruleBookInfo", "ruleToc", "ruleContent")}
    raw = "|".join(jsnorm(core[k]) for k in core)
    return hashlib.sha1(raw.encode()).hexdigest()[:12]


def fill_score(src):
    n = 0
    for k, v in src.items():
        if isinstance(v, str) and v.strip():
            n += 1
        elif isinstance(v, (dict, list)) and v:
            n += len([x for x in (v.values() if isinstance(v, dict) else v) if str(x).strip()])
    return n


def static_issues(src):
    iss = []
    if not (src.get("bookSourceName") or "").strip():
        iss.append("无名称")
    if not (src.get("searchUrl") or "").strip() and not (src.get("exploreUrl") or "").strip():
        iss.append("无搜索URL且无发现")
    if not (src.get("searchUrl") or "").strip():
        iss.append("无搜索URL")
    for block, keys in REQ.items():
        r = _rule(src.get(block))
        for k in keys:
            if not str(r.get(k) or "").strip():
                iss.append(f"{block}.{k}空")
    c = (src.get("bookSourceComment") or "").lower()
    if any(b in c for b in BROKEN_COMMENT):
        iss.append("备注含报错")
    if "." not in host_of(src.get("bookSourceUrl")):
        iss.append("bookSourceUrl非URL")
    return iss


HARD = ("无搜索URL且无发现", "ruleSearch.bookList空", "ruleSearch.bookUrl空",
        "ruleToc.chapterList空", "ruleContent.content空")


def main():
    items = {}
    for line in open("items.jsonl", encoding="utf-8"):
        it = json.loads(line)
        items[(it["section"], it["id"])] = it

    origin = collections.defaultdict(list)   # bookSourceUrl -> [item ids]
    best = {}                                # bookSourceUrl -> (score, source)
    # 增量：以已有结果作为基线，避免删除 sources/ 后丢数据
    if os.path.exists("candidates.jsonl"):
        for line in open("candidates.jsonl", encoding="utf-8"):
            old = json.loads(line)
            u = old.get("url")
            if not u:
                continue
            best[u] = (old.get("fill", 0), old["source"])
            origin[u] = list(old.get("origins") or [])
    total_entries = 0
    broken_files = 0

    files = []
    src_names = sorted(os.listdir(SRC)) if os.path.isdir(SRC) else []
    for fn in src_names:
        if fn.endswith(".json"):
            try:
                sec, rid = fn[:-5].rsplit("_", 1)
                int(rid)
            except ValueError:
                continue
            files.append((os.path.join(SRC, fn), f"{sec}:{rid}"))
    bdir = os.path.join(SRC, "batch")
    if os.path.isdir(bdir):
        for fn in sorted(os.listdir(bdir)):
            if fn.endswith(".json"):
                files.append((os.path.join(bdir, fn), f"batch:{fn[:-5]}"))

    for path, tag in files:
        try:
            data = json.load(open(path, encoding="utf-8"))
        except Exception:  # noqa: BLE001
            broken_files += 1
            continue
        if isinstance(data, dict):
            data = [data]
        if not isinstance(data, list):
            broken_files += 1
            continue
        for s in data:
            if not isinstance(s, dict):
                continue
            url = (s.get("bookSourceUrl") or "").strip()
            if not url:
                continue
            total_entries += 1
            origin[url].append(tag)
            sc = fill_score(s)
            if url not in best or sc > best[url][0]:
                best[url] = (sc, s)

    print(f"文件 {len(files)} 个, 坏文件 {broken_files}")
    if not files and not best:
        print("sources/ 为空且无历史 candidates.jsonl，退出（不覆盖）")
        raise SystemExit(1)
    print(f"源条目总数 {total_entries}, 唯一 bookSourceUrl {len(best)}")

    out = []
    for url, (sc, s) in best.items():
        iss = static_issues(s)
        hard = any(i in HARD for i in iss) or len(iss) >= 5
        out.append({
            "url": url,
            "key": url,
            "site": host_of(url),
            "variant": variant_of(url),
            "name": (s.get("bookSourceName") or "").strip(),
            "type": s.get("bookSourceType"),
            "group": s.get("bookSourceGroup") or "",
            "has_js": has_js(s),
            "rule_fp": rule_fp(s),
            "fill": sc,
            "origins": origin[url][:20],
            "origin_count": len(origin[url]),
            "issues": iss,
            "static_reject": hard,
            "source": s,
        })

    with open("candidates.jsonl", "w", encoding="utf-8") as f:
        for r in out:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    # 不再单独产出 candidates_meta.json（与 candidates.jsonl 重复，省 16MB）

    # 统计
    sites = collections.Counter(r["site"] for r in out)
    print("唯一站点 host:", len(sites))
    print("静态判死:", sum(1 for r in out if r["static_reject"]))
    print("JS 源:", sum(1 for r in out if r["has_js"]))
    print("多版本站点(>1 唯一URL):", sum(1 for h, c in sites.items() if c > 1))
    print("每站点最多源:", sites.most_common(5))
    print("出现在多个条目里的源:", sum(1 for r in out if r["origin_count"] > 1))
    # 规则指纹碰撞
    fps = collections.Counter(r["rule_fp"] for r in out)
    dup = {k: v for k, v in fps.items() if v > 1}
    print("规则指纹重复组:", len(dup), "涉及源:", sum(dup.values()))


if __name__ == "__main__":
    main()
