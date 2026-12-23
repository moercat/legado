#!/usr/bin/env python3
"""为精选订阅源生成内嵌小图标 icons.json（sourceName -> data:image/...;base64,...）

优先使用原始 sourceIcon，其次抓站点 favicon/首页 icon 声明，最后回退到按名称生成的字母图标。
统一压缩到 128px 以内，避免外链失效/防盗链导致订阅源列表没有图标。
"""
import base64
import concurrent.futures
import hashlib
import io
import json
import os
import re
from urllib.parse import urljoin, urlparse

import requests
import urllib3
from PIL import Image, ImageDraw, ImageFont

urllib3.disable_warnings()
BASE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(BASE, "out")
ICONS_PATH = os.path.join(BASE, "icons.json")
UA = (
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
)
HDR = {"User-Agent": UA, "Accept": "image/avif,image/webp,image/*,*/*;q=0.8"}
PROX = {"http": None, "https": None}
COLORS = [
    (38, 110, 255), (0, 150, 136), (233, 30, 99), (255, 111, 0),
    (103, 58, 183), (0, 172, 193), (76, 175, 80), (244, 67, 54),
]


def site_root(url: str) -> str:
    u = (url or "").split("##")[0].split("#@")[0].split("{{")[0]
    p = urlparse(u)
    return f"{p.scheme}://{p.netloc}" if p.scheme and p.netloc else ""


def fetch(url: str, timeout: int = 8, headers=None, referer=None):
    h = dict(HDR)
    if headers:
        h.update(headers)
    if referer:
        h["Referer"] = referer
    r = requests.get(url, timeout=timeout, headers=h, proxies=PROX, verify=False, allow_redirects=True)
    if r.status_code == 200 and r.content:
        return r.content, r.headers.get("Content-Type", ""), r.url
    return None


def to_data_uri(raw: bytes, size: int = 128) -> str | None:
    try:
        img = Image.open(io.BytesIO(raw))
        img.load()
    except Exception:
        return None
    if img.mode in ("RGBA", "LA", "P"):
        img = img.convert("RGBA")
        bg = Image.new("RGBA", img.size, (255, 255, 255, 255))
        img = Image.alpha_composite(bg, img).convert("RGB")
    else:
        img = img.convert("RGB")
    w, h = img.size
    if w <= 0 or h <= 0:
        return None
    if max(w, h) > size:
        scale = size / max(w, h)
        img = img.resize((max(1, int(w * scale)), max(1, int(h * scale))), Image.LANCZOS)
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=86, optimize=True)
    b64 = base64.b64encode(buf.getvalue()).decode("ascii")
    return f"data:image/jpeg;base64,{b64}"


def letter_icon(name: str, size: int = 128) -> str:
    color = COLORS[int(hashlib.md5(name.encode("utf-8")).hexdigest(), 16) % len(COLORS)]
    img = Image.new("RGB", (size, size), color)
    draw = ImageDraw.Draw(img)
    ch = (name.strip() or "?")[0].upper()
    font = None
    for path in (
        "/System/Library/Fonts/PingFang.ttc",
        "/System/Library/Fonts/STHeiti Medium.ttc",
        "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        "/System/Library/Fonts/Helvetica.ttc",
    ):
        if os.path.exists(path):
            try:
                font = ImageFont.truetype(path, int(size * 0.55))
                break
            except Exception:
                continue
    if font is None:
        font = ImageFont.load_default()
    box = draw.textbbox((0, 0), ch, font=font)
    tw, th = box[2] - box[0], box[3] - box[1]
    draw.text(((size - tw) / 2 - box[0], (size - th) / 2 - box[1]), ch, fill=(255, 255, 255), font=font)
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=86, optimize=True)
    return "data:image/jpeg;base64," + base64.b64encode(buf.getvalue()).decode("ascii")


def resolve_icons(cands, root):
    for kind, url, ref in cands:
        try:
            res = fetch(url, referer=ref)
            if res:
                uri = to_data_uri(res[0])
                if uri:
                    return kind, uri
        except Exception:
            pass
    # 解析首页 <link rel=icon / apple-touch-icon / og:image>
    if root:
        try:
            res = fetch(root + "/", timeout=10)
            if res:
                html = res[0].decode("utf-8", "ignore")
                pats = [
                    r'<link[^>]+rel=["\'][^"\']*icon[^"\']*["\'][^>]*href=["\']([^"\']+)["\']',
                    r'<link[^>]+href=["\']([^"\']+)["\'][^>]*rel=["\'][^"\']*icon[^"\']*["\']',
                    r'<meta[^>]+property=["\']og:image["\'][^>]+content=["\']([^"\']+)["\']',
                ]
                for pat in pats:
                    for m in re.finditer(pat, html, re.I):
                        u = urljoin(root + "/", m.group(1))
                        try:
                            r2 = fetch(u, referer=root + "/")
                            if r2:
                                uri = to_data_uri(r2[0])
                                if uri:
                                    return "html", uri
                        except Exception:
                            pass
        except Exception:
            pass
    return "letter", None


def build_one(item):
    name = item["sourceName"]
    raw = RAW_BY_URL.get(item["sourceUrl"], {})
    raw_icon = str(raw.get("sourceIcon") or "").strip()
    if raw_icon.startswith("data:image/") and ";base64," in raw_icon:
        try:
            uri = to_data_uri(base64.b64decode(raw_icon.split(",", 1)[1]))
            if uri:
                return name, "raw-data", uri
        except Exception:
            pass
    root = site_root(item.get("sourceUrl", ""))
    cands = []
    if raw_icon.startswith("http") and raw_icon != name:
        cands.append(("raw", raw_icon, root))
    if root:
        cands.append(("favicon", root + "/favicon.ico", root))
    kind, uri = resolve_icons(cands, root)
    if not uri:
        kind, uri = "letter", letter_icon(name)
    return name, kind, uri


if __name__ == "__main__":
    raw_list = json.load(open(os.path.join(OUT, "订阅源原始列表.json"), encoding="utf-8"))
    RAW_BY_URL = {x.get("sourceUrl", ""): x for x in raw_list}
    cur = json.load(open(os.path.join(OUT, "订阅源列表.json"), encoding="utf-8"))
    # 兼容初始 raw=data URI 的简易路径
    # 先跑一轮简单抓取
    result = {}
    stats = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=10) as ex:
        for name, kind, uri in ex.map(build_one, cur):
            result[name] = uri
            stats[kind] = stats.get(kind, 0) + 1
    with open(ICONS_PATH, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    total = sum(len(v) for v in result.values())
    print("icons:", len(result), "total bytes:", total, "stats:", stats)
