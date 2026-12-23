#!/usr/bin/env python3
"""按人工精选清单规范化订阅源 -> out/订阅源列表.json / out/订阅源明细.csv

- 输入：out/订阅源原始列表.json（缺失时回退到 out/订阅源列表.json）
- 只保留人工确认可用的订阅源，并修正名称、分组和必要规则
- 图片/视频类订阅源适配封面规则与封面卡片布局（articleStyle 3/2）
- 分组规范：`内容类型,精品/普通[,R18]`
- 单页源统一 singleUrl=true 并清理无效规则字段
"""
import argparse
import copy
import csv
import json
import os
import re

BASE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(BASE, "out")

# (原始 sourceUrl / 前缀, 新名称, 内容类型, 质量, 配置)
# 配置项：single=True 作为单页源；url=覆盖地址；r18=R18 标记；set/remove=规则修正
SELECTIONS = [
    # ---------- 非 R18：小说 / 漫画 / 软件（只保留大站与热门站） ----------
    ("https://m.qidian.com", "起点中文网", "小说", "普通", {"single": True}),
    ("https://m.jjwxc.net/", "晋江文学城", "小说", "普通", {"single": True}),
    ("https://ubook.reader.qq.com/", "QQ阅读", "小说", "普通", {"single": True}),
    ("https://t.shuqi.com/", "书旗小说", "小说", "普通", {"single": True}),
    ("https://m.hongxiu.com/", "红袖添香", "小说", "普通", {"single": True}),
    ("https://m.xxsy.net/", "潇湘书院", "小说", "普通", {"single": True}),
    ("https://m.zhangyue.com", "掌阅小说网", "小说", "普通", {"single": True}),
    ("https://wap.faloo.com", "飞卢小说", "小说", "普通", {"single": True}),
    ("https://h5.17k.com", "17K小说网", "小说", "普通", {"single": True}),
    ("https://wenxue.m.iqiyi.com", "爱奇艺文学", "小说", "普通", {"single": True}),
    ("https://m.tadu.com/", "塔读文学", "小说", "普通", {"single": True}),
    ("https://m.sfacg.com/", "SF轻小说", "小说", "普通", {"single": True}),
    ("https://www.ihuaben.com", "话本小说", "小说", "普通", {"single": True}),
    ("https://m.readnovel.com/", "小说阅读网", "小说", "普通", {"single": True}),
    ("https://www.duokan.com/store/v0/android/feed?", "多看阅读", "小说", "精品", {}),

    ("http://m.kuaikanmanhua.com", "快看漫画", "漫画", "普通", {"single": True, "url": "https://m.kuaikanmanhua.com/"}),
    ("https://mm.sfacg.com", "SF漫画", "漫画", "普通", {
        "set": {
            "ruleArticles": "ul.tuijian_list > li", "ruleTitle": "p@text",
            "ruleLink": "a@href", "ruleImage": "img@src",
        },
        "remove": ["ruleContent", "ruleNextPage", "rulePubDate", "ruleDescription", "sortUrl"],
    }),
    ("https://www.mkzhan.com", "漫画客栈", "漫画", "普通", {
        "set": {
            "ruleArticles": "div.in-comic--type-b", "ruleTitle": "p.comic__title@text",
            "ruleLink": "p.comic__title@a@href", "ruleImage": "img@data-src||img@src",
        },
        "remove": ["ruleContent", "ruleNextPage", "rulePubDate", "ruleDescription", "sortUrl"],
    }),

    ("https://www.appinn.com", "小众软件", "软件", "精品", {}),
    ("http://feed.iplaysoft.com", "异次元软件世界", "软件", "精品", {}),
    ("https://www.ghxi.com", "果核剥壳", "软件", "精品", {
        "set": {
            "ruleArticles": "div.article-item", "ruleTitle": "h3.article-item__title@text",
            "ruleLink": "h3.article-item__title@a@href",
            "ruleImage": "a.article-item__thumb@img@src",
            "rulePubDate": ".article-item__date@text",
        },
        "remove": ["ruleContent", "ruleNextPage", "ruleDescription"],
    }),

    # ---------- R18 小说 ----------
    ("https://sspwk.me/booksort/6/{{page}}.html", "辣文文学", "小说", "普通", {"r18": True}),
    ("https://m.po18sf.com", "十八全本", "小说", "普通", {"single": True, "r18": True}),
    ("https://www.basequan.com/", "芭时圈", "小说", "普通", {"single": True, "r18": True}),

    # ---------- R18 漫画 ----------
    ("https://www.san449.com/", "快乐图书", "漫画", "普通", {
        "r18": True,
        "set": {
            "ruleArticles": "div.pb > div.box", "ruleTitle": "h2@a@text",
            "ruleLink": "h2@a@href", "ruleImage": "img@src",
        },
        "remove": ["ruleContent", "ruleDescription"],
    }),
    ("https://www.mwkk.cc/", "漫蛙", "漫画", "普通", {"single": True, "r18": True}),

    # ---------- R18 图片 ----------
    ("https://siwake.cc/", "丝袜客", "图片", "精品", {"r18": True}),
    ("https://tukuku.cc/", "图库库", "图片", "精品", {"r18": True}),
    ("http://ciyuandao.com/photo", "次元岛图集", "图片", "精品", {"r18": True}),
    ("https://www.24ao.cc/", "凸凹吧", "图片", "精品", {"r18": True}),
    ("https://qikzj.com", "QikZ", "图片", "精品", {"r18": True}),
    ("http://service.picasso.adesk.com/v1/lightwp/category", "壁纸喵", "图片", "精品", {"r18": True, "keepComment": True}),
    ("http://www.everiaclub.com/", "EveriaClub", "图片", "精品", {"r18": True}),
    ("https://cn.cosblay.com/##@Mengteen", "Cos波蕾", "图片", "精品", {"r18": True}),
    ("https://crtys.net/##@Mengteen", "人体艺术", "图片", "精品", {"r18": True}),
    ("https://m.51miz.com/api/SearchList/?keyword=美女素材", "觅知美图", "图片", "普通", {"r18": True}),
    ("https://pashalism.com/##@Mengteen", "工口画像", "图片", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://m.tuiimg.com", "推图尤物", "图片", "精品", {"r18": True, "remove": ["ruleContent"]}),
    ("https://www.q10drfc.com/category/mntp", "福利网", "图片", "精品", {"r18": True, "remove": ["ruleContent"]}),
    ("http://www.sytuk.com/", "艺图语", "图片", "精品", {"r18": True, "remove": ["ruleContent"]}),
    ("https://mitaku.net", "Mitaku", "图片", "精品", {
        "r18": True, "remove": ["ruleContent"],
        "set": {"ruleImage": "class.featured-image.0@tag.a.0@tag.img@src||class.featured-image.0@tag.a.0@tag.img@data-src"},
    }),
    ("http://www.sftuku.com/##@Mengteen", "私房图库", "图片", "精品", {"r18": True, "remove": ["ruleContent", "sortUrl"]}),
    ("http://www.sfxzt.com/", "私房写真", "图片", "精品", {"r18": True, "remove": ["ruleContent", "sortUrl"]}),
    ("https://www.xiurendao.net", "秀人岛", "图片", "精品", {"r18": True, "remove": ["ruleContent"]}),
    ("http://8h.xiu01.top##平静", "秀人集", "图片", "普通", {"r18": True, "remove": ["ruleContent"]}),
    ("https://ssimg.xyz/", "绅士俱乐部", "图片", "精品", {"r18": True, "remove": ["ruleContent"]}),
    ("https://3zx4.023vcc.com/#@Mengteen", "网友自拍", "图片", "普通", {"r18": True, "remove": ["ruleContent"]}),
    ("https://dimtown.com/", "次元小镇", "图片", "普通", {
        "r18": True,
        "set": {
            "ruleArticles": "div.grid > article.card", "ruleTitle": "h3@text",
            "ruleLink": "a.0@href", "ruleImage": "img.0@src",
        },
        "remove": ["ruleContent", "ruleNextPage", "ruleDescription", "rulePubDate"],
    }),

    # ---------- R18 视频 ----------
    ("https://slapibf.com/api.php/provide/vod/?ac=list", "森林资源", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://jable02.net/rss/", "Jable", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://blind.nxnmihyk.cc", "51短剧", "视频", "精品", {"r18": True}),
    ("https://youzidj.com", "柚子短剧", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://huangguoai.world", "黄果剧场", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://dys18.com/", "抖阴", "视频", "普通", {"r18": True, "remove": ["sortUrl"]}),
    ("https://boboporn.com/", "BoboPorn", "视频", "普通", {
        "r18": True, "remove": ["ruleContent", "sortUrl"],
        "set": {"ruleLink": "a.0@href"},
    }),
    ("https://www.hentaicloud.com", "HentaiCloud", "视频", "普通", {"r18": True, "remove": ["ruleContent"]}),
    ("https://www.ncnc12.xyz/", "嫩草影院", "视频", "普通", {
        "r18": True, "articleStyle": 0,
        "set": {
            "ruleArticles": "div.video-wrapper.index_M > div.col-style",
            "ruleTitle": ".mytle@text", "ruleLink": "a.videoBox@href",
            "ruleImage": ".videoBox-cover@data-original",
        },
        "remove": ["ruleContent", "ruleDescription", "sortUrl"],
    }),
    ("https://wm.0t04.com", "在线影院", "视频", "普通", {
        "r18": True,
        "set": {
            "ruleArticles": "div.entry-cards > div.entry-card",
            "ruleTitle": "div.entry-title@a@text",
            "ruleLink": "a.entry-thumb@href", "ruleImage": "img@src",
        },
        "remove": ["ruleContent", "ruleNextPage", "ruleDescription", "rulePubDate"],
    }),
]

# 规则适配：单页源清理列表规则和旧排序规则
SINGLE_CLEAR_KEYS = (
    "ruleArticles", "ruleTitle", "ruleLink", "rulePubDate", "ruleDescription",
    "ruleImage", "ruleContent", "ruleNextPage", "nextContentUrl", "sortUrl",
    "searchUrl", "startHtml", "startJs", "startStyle",
)

# 封面布局：图片用瀑布流大图卡片，视频用两列网格封面
COVER_ARTICLE_STYLE = {"图片": 3, "视频": 2}
FALLBACK_COVER_RULE = "img@data-original||img@data-src||img@src"


def clean_name(name):
    name = (name or "").replace("\r", "").replace("\n", " ")
    name = re.sub(r"[\U00010000-\U0010ffff\u2600-\u27bf\u2300-\u23ff\ufe0f]", "", name)
    name = re.sub(r"\s+", " ", name).strip()
    return name


def load_raw(path):
    data = json.load(open(path, encoding="utf-8"))
    if not isinstance(data, list):
        raise SystemExit("raw list must be a JSON array")
    index = {}
    for item in data:
        index.setdefault(item.get("sourceUrl", ""), []).append(item)
    return data, index


def find_source(index, prefix):
    exact = index.get(prefix)
    if exact:
        return exact[0]
    candidates = []
    for url, items in index.items():
        if url.startswith(prefix):
            candidates.extend(items)
    if not candidates:
        raise SystemExit(f"missing source for seed: {prefix}")
    # 多看阅读优先级：带 header 的旧规则适配版本可能被保留在 url 后缀里；
    # 统一在下面用 clean URL + header 字段适配。
    return candidates[0]


def curate(raw, index):
    chosen = []
    used_urls = set()
    for seed, name, kind, quality, opts in SELECTIONS:
        src = copy.deepcopy(find_source(index, seed))
        if opts.get("url"):
            src["sourceUrl"] = opts["url"]
        url = src["sourceUrl"].strip()
        if url in used_urls:
            raise SystemExit(f"duplicate curated url: {url}")
        used_urls.add(url)
        src["sourceName"] = clean_name(name)
        parts = [kind, quality]
        if opts.get("r18"):
            parts.append("R18")
        src["sourceGroup"] = ",".join(parts)
        src["enabled"] = True
        src["sourceIcon"] = ""
        if not opts.get("keepComment"):
            src.pop("sourceComment", None)
        src.pop("variableComment", None)
        if opts.get("single"):
            src["singleUrl"] = True
            for key in SINGLE_CLEAR_KEYS:
                src.pop(key, None)
        else:
            src["singleUrl"] = False
        for key in opts.get("remove", []):
            src.pop(key, None)
        for key, value in opts.get("set", {}).items():
            src[key] = value
        if seed.startswith("https://www.duokan.com/store/v0/android/feed?"):
            # 原始源把 User-Agent 放在 URL 后缀/畸形 header 中，显式改写成标准 header
            src["sourceUrl"] = "https://www.duokan.com/store/v0/android/feed?_t=1573971619&_c=21630&start=0&count=100&withid=1"
            src["header"] = json.dumps({
                "User-Agent": "Mozilla/5.0 (Linux; Android 4.4; Nexus 5 Build/_BuildID_) "
                              "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 "
                              "Chrome/30.0.0.0 Mobile Safari/537.36 XiaoMi/MiuiBrowser/2.1.1"
            }, ensure_ascii=False, indent=2)
        # 封面适配：图片/视频列表源默认展示封面卡片，并兜底补齐懒加载图片属性
        if not src.get("singleUrl") and kind in COVER_ARTICLE_STYLE:
            src["articleStyle"] = opts.get("articleStyle", COVER_ARTICLE_STYLE[kind])
            if not (src.get("ruleImage") or "").strip():
                src["ruleImage"] = FALLBACK_COVER_RULE
        else:
            src["articleStyle"] = opts.get("articleStyle", 0)
        # 清理旧版本时间戳，按精选顺序统一
        src["lastUpdateTime"] = 0
        if "type" not in src:
            src["type"] = 0
        chosen.append(src)
    for i, src in enumerate(chosen):
        src["customOrder"] = i
    return chosen


def audit_rows(raw, chosen):
    kept = {}
    for src in chosen:
        kept.setdefault(src["sourceUrl"], src)
    chosen_urls = set(kept)
    rows = []
    for src in raw:
        url = src.get("sourceUrl", "")
        if url in chosen_urls:
            cur = kept[url]
            rows.append({
                "verdict": "保留",
                "name": cur["sourceName"],
                "url": url,
                "group": cur["sourceGroup"],
                "reason": "",
                "original_name": src.get("sourceName", ""),
                "original_url": url,
                "original_group": src.get("sourceGroup") or "",
            })
        else:
            rows.append({
                "verdict": "剔除",
                "name": "",
                "url": url,
                "group": "",
                "reason": "未进入精选：重复/同站/低质/失效/手机网络打不开",
                "original_name": src.get("sourceName", ""),
                "original_url": url,
                "original_group": src.get("sourceGroup") or "",
            })
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--raw", default=os.path.join(OUT, "订阅源原始列表.json"))
    parser.add_argument("--output", default=os.path.join(OUT, "订阅源列表.json"))
    parser.add_argument("--audit", default=os.path.join(OUT, "订阅源明细.csv"))
    args = parser.parse_args()
    raw_path = args.raw
    if not os.path.isfile(raw_path):
        raw_path = os.path.join(OUT, "订阅源列表.json")
    raw, index = load_raw(raw_path)
    chosen = curate(raw, index)
    with open(args.output, "w", encoding="utf-8") as f:
        json.dump(chosen, f, ensure_ascii=False, indent=2)
    rows = audit_rows(raw, chosen)
    with open(args.audit, "w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    from collections import Counter
    print(f"原始 {len(raw)} 条 -> 精选 {len(chosen)} 条")
    print("分组：", Counter(x["sourceGroup"] for x in chosen))
    print("单页：", sum(1 for x in chosen if x.get("singleUrl")), "列表源：", sum(1 for x in chosen if not x.get("singleUrl")))
    print("封面卡片：", sum(1 for x in chosen if x.get("articleStyle") in (2, 3)))


if __name__ == "__main__":
    main()
