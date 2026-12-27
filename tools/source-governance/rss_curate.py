#!/usr/bin/env python3
"""按人工精选清单规范化订阅源 -> out/订阅源列表.json / out/订阅源明细.csv

- 输入：out/订阅源原始列表.json（缺失时回退到 out/订阅源列表.json）
- 只保留人工确认可用的订阅源，并修正名称、分组和必要规则
- 所有列表型订阅源统一使用封面卡片布局（articleStyle=3），图片/视频类兜底补齐懒加载封面规则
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
ICONS_PATH = os.path.join(BASE, "icons.json")
ICONS = json.load(open(ICONS_PATH, encoding="utf-8")) if os.path.exists(ICONS_PATH) else {}

SELECTIONS = [
    # ---------- 非 R18：小说 / 漫画（只保留大站与热门站） ----------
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
    ("https://www.duokan.com/store/v0/android/feed?", "多看阅读", "小说", "精品", {
        "set": {
            "ruleNextPage": r"""@js:
(function(){
  var u=String(baseUrl||'');
  var m=/start=(\d+)/.exec(u);
  if(m){
    var n=parseInt(m[1],10)+100;
    return u.replace(/start=\d+/, 'start='+n);
  }
  return '';
})()""",
        },
    }),

    # ---------- 书荒 / 推书 / 找书 ----------
    ("http://www.tuishujun.com/", "推书君子", "小说", "推书", {}),
    ("https://app.jjwxc.org", "晋江书单", "小说", "推书", {}),
    ("https://www.douban.com/group/658662/discussion?start=0", "豆瓣打分", "小说", "推书", {}),
    ("http://api.zhuishushenqi.com/book-list?duration=all&sort=created&start=0&limit=50&gender=male", "追书神器推书", "小说", "推书", {
        "set": {
            "ruleContent": r"""@js:
(function(){
  try{
    var d=JSON.parse(String(result||''));
    var j=d.bookList||d;
    var esc=function(s){return String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');};
    var out=['<h3>[书单] '+esc(j.title)+'</h3>'];
    var au=(j.author&&j.author.nickname)?j.author.nickname:'';
    out.push('<p>创建者：'+esc(au)+'</p><p>说明：'+esc(j.desc||'')+'</p>');
    if(j.tags&&j.tags.length) out.push('<p>标签：'+esc(j.tags.join(' / '))+'</p>');
    var bs=j.books||[];
    for(var i=0;i<bs.length;i++){
      var b=bs[i].book||{}, c=bs[i].comment||'';
      var cover=String(b.cover||''); if(cover&&cover.indexOf('http')!==0) cover='https://statics.zhuishushenqi.com'+cover;
      out.push('<hr/><h4>No.'+(i+1)+' '+esc(b.title||'')+'</h4>');
      if(cover) out.push('<img src="'+esc(cover)+'" style="width:120px"/>');
      out.push('<p>作者：'+esc(b.author||'')+' ｜ 分类：'+esc(b.majorCate||'')+'</p>');
      if(c) out.push('<p>推荐：'+esc(c)+'</p>');
    }
    return out.join('\n');
  }catch(e){return '<p>书单解析失败：'+String(e)+'</p>';}
})()""",
        },
    }),
    ("http://api.17k.com/sns/group/thread?num=100&typeId=5&id=2519733&page=1&type=0&clientType=1&cpsOpid=17Kxiaomi&_filterData=1&channel=0&_versions=1041&merchant=17Kxiaomi&appKey=4037465544&cpsSource=0&platform=2", "十七找书", "小说", "推书", {}),
    ("http://www.jintiankansha.me/column/qOcZgyKfdi", "赤戟的书荒救济所", "小说", "推书", {
        "set": {
            "ruleContent": r"""@js:
(function(){
  var h=String(result||'').replace(/data-src=/g,'src=');
  var doc=org.jsoup.Jsoup.parse(h);
  var c=doc.selectFirst('#js_content, .rich_media_content, .article-content, .topic-content, .content');
  var body=c?c.html():(doc.body()?doc.body().html():h);
  return '<style>img{max-width:100%!important;height:auto}</style>'+body;
})()""",
        },
    }),

    ("http://m.kuaikanmanhua.com", "快看漫画", "漫画", "普通", {
        "url": "https://m.kuaikanmanhua.com/",
        "remove": ["ruleDescription", "sortUrl"],
        "set": {
            "header": json.dumps({"User-Agent": "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}, ensure_ascii=False),
            "ruleArticles": "a.comic-item",
            "ruleTitle": "@js: String(result.attr('title'))",
            "ruleLink": "@js: String(result.attr('data-href'))",
            "ruleImage": "img@src",
            "ruleNextPage": "",
            "ruleContent": r"""@js:
(function(){
  try{
    var doc=org.jsoup.Jsoup.parse(String(result||''));
    var as=doc.select('a.chapter');
    var out=['<style>body{margin:0;padding:8px;background:#fff;font-family:sans-serif}.ch{display:block;padding:12px 10px;border-bottom:1px solid #eee;color:#222;text-decoration:none;font-size:15px}</style>'];
    for(var i=0;i<as.size();i++){
      var a=as.get(i);
      var href=String(a.attr('href')||'');
      var t=String(a.attr('title')||a.text()||'').trim();
      if(href&&t) out.push('<a class="ch" href="'+href+'">'+t+'</a>');
    }
    if(out.length===1) out.push('<p>未找到章节列表</p>');
    return out.join('');
  }catch(e){return '<p>章节列表解析失败：'+String(e)+'</p>';}
})()""",
        },
    }),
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

    # ---------- R18 漫画 ----------
    ("https://www.san449.com/", "快乐图书", "漫画", "普通", {
        "r18": True,
        "set": {
            "ruleArticles": "div.pb > div.box", "ruleTitle": "h2@a@text",
            "ruleLink": "h2@a@href", "ruleImage": "img@src",
        },
        "remove": ["ruleContent", "ruleDescription"],
    }),
    ("https://www.mwkk.cc/", "漫蛙", "漫画", "普通", {
        "r18": True,
        "remove": ["ruleDescription", "sortUrl"],
        "set": {
            "ruleArticles": "#comicList .item, #gufengList .item, #vipList .item, #xuanhuanList .item",
            "ruleTitle": ".title@text",
            "ruleLink": "a.0@href",
            "ruleImage": ".thumb_img@data-src",
            "ruleNextPage": "",
            "ruleContent": r"""@js:
(function(){
  try{
    var doc=org.jsoup.Jsoup.parse(String(result||''));
    var as=doc.select('a.chapter-item');
    var out=['<style>body{margin:0;padding:8px;background:#fff;font-family:sans-serif}.ch{display:block;padding:11px 10px;border-bottom:1px solid #eee;color:#222;text-decoration:none;font-size:15px}.m{color:#999;font-size:12px;margin-left:8px}</style>'];
    for(var i=0;i<as.size();i++){
      var a=as.get(i);
      var href=String(a.attr('href')||'');
      var t=String(a.attr('data-title')||'').trim();
      if(!t){var n=a.select('.chapter-name'); t=n.isEmpty()?'':n.text().trim();}
      var meta=a.select('.chapter-meta');
      var ms=meta.isEmpty()?'':meta.text().trim();
      if(href&&t) out.push('<a class="ch" href="'+href+'">'+t+'<span class="m">'+ms+'</span></a>');
    }
    if(out.length===1) out.push('<p>未找到章节列表</p>');
    return out.join('');
  }catch(e){return '<p>章节列表解析失败：'+String(e)+'</p>';}
})()""",
        },
    }),

    # ---------- R18 图片 ----------
    ("https://siwake.cc/", "丝袜客", "图片", "精品", {"r18": True}),
    ("https://tukuku.cc/", "图库库", "图片", "精品", {"r18": True}),
    ("http://ciyuandao.com/photo", "次元岛图集", "图片", "精品", {"r18": True}),
    ("https://www.24ao.cc/", "凸凹吧", "图片", "精品", {"r18": True}),
    ("https://qikzj.com", "QikZ", "图片", "精品", {"r18": True}),
    ("http://service.picasso.adesk.com/v1/lightwp/category", "壁纸喵", "图片", "精品", {"r18": True, "keepComment": True}),
    ("https://cn.cosblay.com/##@Mengteen", "Cos波蕾", "图片", "精品", {"r18": True}),
    ("https://crtys.net/##@Mengteen", "人体艺术", "图片", "精品", {
        "r18": True, "remove": ["sortUrl"],
        "set": {
            "header": json.dumps({"User-Agent": "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}, ensure_ascii=False),
            "ruleNextPage": ".v.next@href||a.next@href",
        },
    }),
    ("https://m.51miz.com/api/SearchList/?keyword=美女素材", "觅知美图", "图片", "普通", {"r18": True}),
    ("https://pashalism.com/##@Mengteen", "工口画像", "图片", "精品", {
        "r18": True, "remove": ["sortUrl"],
        "set": {"ruleNextPage": ".page-numbers.next@href"},
    }),
    ("https://m.tuiimg.com", "推图尤物", "图片", "精品", {"r18": True}),
    ("https://www.q10drfc.com/category/mntp", "福利网", "图片", "精品", {
        "r18": True,
        "set": {
            "ruleContent": r"""@js:
(function(){
  var doc=org.jsoup.Jsoup.parse(String(result||''));
  var imgs=doc.select('.entry-content img, article img, .content img');
  var out=[], seen={};
  for(var i=0;i<imgs.size();i++){
    var el=imgs.get(i);
    var u=el.attr('data-original');
    if(!u||u.indexOf('lazy')>=0) u=el.attr('data-src');
    if(!u||u.indexOf('lazy')>=0) u=el.attr('src');
    if(!u||!/^https?:\/\//.test(u)||u.indexOf('logo')>=0||u.indexOf('lazy.png')>=0||seen[u]) continue;
    seen[u]=1;
    out.push('<img src="'+u+'" style="max-width:100%;height:auto"/>');
  }
  return out.join('\n');
})()""",
        },
    }),
    ("http://www.sytuk.com/", "艺图语", "图片", "精品", {"r18": True}),
    ("https://mitaku.net", "Mitaku", "图片", "精品", {
        "r18": True,
        "set": {
            "ruleImage": "class.featured-image.0@tag.a.0@tag.img@src||class.featured-image.0@tag.a.0@tag.img@data-src",
            "ruleNextPage": "a.page.larger@href",
        },
    }),
    ("http://www.sftuku.com/##@Mengteen", "私房图库", "图片", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("http://www.sfxzt.com/", "私房写真", "图片", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://www.xiurendao.net", "秀人岛", "图片", "精品", {"r18": True}),
    ("http://8h.xiu01.top", "秀人集", "图片", "普通", {
        "r18": True,
        "set": {"header": json.dumps({"User-Agent": "Dalvik/2.1.0 (Linux; U; Android 10; BAH3-W09 Build/HUAWEIBAH3-W09)"}, ensure_ascii=False)},
    }),
    ("https://ssimg.xyz/", "绅士俱乐部", "图片", "精品", {"r18": True}),
    ("https://3zx4.023vcc.com/#@Mengteen", "网友自拍", "图片", "普通", {"r18": True}),
    ("https://dimtown.com/", "次元小镇", "图片", "普通", {
        "r18": True, "remove": ["sortUrl", "ruleContent", "ruleNextPage", "ruleDescription", "rulePubDate"], "set": {
            "header": json.dumps({"User-Agent": "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}, ensure_ascii=False),
            "ruleArticles": "article.card", "ruleTitle": "h3@text",
            "ruleLink": "a.0@href", "ruleImage": "img.0@src",
        },
    }),

    # ---------- R18 视频 ----------
    ("https://slapibf.com/api.php/provide/vod/?ac=list", "森林资源", "视频", "精品", {
        "r18": True, "remove": ["sortUrl"],
        "set": {
            "type": 2,
            "ruleNextPage": r"""@js:
(function(){
  var u=String(baseUrl||'');
  var m=/[?&]pg=(\d+)/.exec(u);
  if(m){
    var n=parseInt(m[1],10)+1;
    return u.replace(/([?&]pg=)\d+/, '$1'+n);
  }
  return u + (u.indexOf('?')>=0 ? '&' : '?') + 'pg=2';
})()""",
            "ruleContent": r"""@js:
(function(){
  try{
    var j=JSON.parse(String(result||''));
    var l=j.list&&j.list[0];
    if(!l) return '';
    var p=String(l.vod_play_url||'');
    var groups=p.split('$$');
    for(var i=0;i<groups.length;i++){
      var parts=groups[i].split('$');
      var u=parts[parts.length-1]||'';
      if(/^https?:\/\//.test(u)){
        return u+',{"headers":{"Referer":"https://slapibf.com/","User-Agent":"Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}}';
      }
    }
    return '';
  }catch(e){return '';}
})()""",
        },
    }),
    ("https://jable02.net/rss/", "Jable", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://blind.nxnmihyk.cc", "51短剧", "视频", "精品", {"r18": True}),
    ("https://youzidj.com", "柚子短剧", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://huangguoai.world", "黄果剧场", "视频", "精品", {"r18": True, "remove": ["sortUrl"]}),
    ("https://dys18.com/", "抖阴", "视频", "普通", {"r18": True, "remove": ["sortUrl"]}),
    ("https://boboporn.com/", "BoboPorn", "视频", "普通", {
        "r18": True, "remove": ["sortUrl"],
        "set": {
            "type": 2,
            "ruleLink": "a.0@href",
            "ruleContent": r"""@js:
(function(){
  var h=String(result||'');
  var m=h.match(/video_url:\s*'([^']+)'/);
  if(!m) return '';
  return m[1]+',{"headers":{"Referer":"https://boboporn.com/","User-Agent":"Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}}';
})()""",
        },
    }),
    ("https://www.hentaicloud.com", "HentaiCloud", "视频", "普通", {"r18": True}),
    ("https://www.ncnc12.xyz/", "嫩草影院", "视频", "普通", {
        "r18": True,
        "set": {
            "type": 2,
            "ruleArticles": "div.video-wrapper.index_M > div.col-style",
            "ruleTitle": ".mytle@text", "ruleLink": "a.videoBox@href",
            "ruleImage": ".videoBox-cover@data-original",
            "ruleContent": r"""@js:
(function(){
  try{
    var h=String(result||'');
    var m=h.match(/downurl\s*=\s*'([^']+)'/);
    if(!m||!m[1]) return '';
    var u=m[1];
    try{
      var js=String(java.ajax('https://www.ncnc12.xyz/js/player/v.js'));
      var pm=js.match(/var\s+players\s*=\s*\[([\s\S]*?)\]/);
      if(pm){
        var hosts=pm[1].match(/https?:\/\/[^"']+/g)||[];
        if(hosts.length){
          u=u.replace(/^https?:\/\/[^/]+/, hosts[0].replace(/\/+$/,''));
        }
      }
    }catch(e){}
    return u+',{"headers":{"Referer":"https://www.ncnc12.xyz/","User-Agent":"Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}}';
  }catch(e){return '';}
})()""",
        },
        "remove": ["ruleDescription", "sortUrl"],
    }),
    ("https://wm.0t04.com", "在线影院", "视频", "普通", {
        "r18": True,
        "set": {
            "type": 2,
            "sortUrl": "首页::https://wm.0t04.com\n中文字幕::https://wm.0t04.com/vbssf/\n无码::https://wm.0t04.com/mjmny/\n有码::https://wm.0t04.com/pyytt/\n国产精品::https://wm.0t04.com/rmkcc/\n欧美精品::https://wm.0t04.com/xhwud/\n动漫精品::https://wm.0t04.com/hcmjn/\n抖阴短片::https://wm.0t04.com/tdhif/\n女优明星::https://wm.0t04.com/ljnvj/\n自拍偷拍::https://wm.0t04.com/ffqtu/",
            "ruleArticles": "div.entry-cards > div.entry-card",
            "ruleTitle": "div.entry-title@a@text",
            "ruleLink": "a.entry-thumb@href", "ruleImage": "img@src",
            "ruleNextPage": ".page-numbers@href||.pagination a.next@href||a[rel=next]@href",
            "ruleContent": r"""@js:
(function(){
  var h=String(result||'');
  var m=h.match(/sources:\s*\[\s*\{\s*src:\s*'([^']+)'/);
  if(!m) m=h.match(/"contentUrl":\s*"([^"]+)"/);
  if(!m) return '';
  return m[1]+',{"headers":{"Referer":"https://wm.0t04.com/","User-Agent":"Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"}}';
})()""",
        },
        "remove": ["ruleDescription", "rulePubDate"],
    }),
]

# 规则适配：单页源清理列表规则和旧排序规则
SINGLE_CLEAR_KEYS = (
    "ruleArticles", "ruleTitle", "ruleLink", "rulePubDate", "ruleDescription",
    "ruleImage", "ruleContent", "ruleNextPage", "nextContentUrl", "sortUrl",
    "searchUrl", "startHtml", "startJs", "startStyle",
)

# 列表型订阅源统一布局：卡片流（图片/视频/小说/漫画一致）
LIST_ARTICLE_STYLE = 3
COVER_KINDS = ("图片", "视频")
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
        return exact[0], prefix
    for url, items in index.items():
        if url.startswith(prefix):
            return items[0], url
    raise SystemExit(f"missing source for seed: {prefix}")


def curate(raw, index):
    chosen = []
    used_urls = set()
    origin_by_final = {}
    for seed, name, kind, quality, opts in SELECTIONS:
        raw_src, origin_url = find_source(index, seed)
        src = copy.deepcopy(raw_src)
        if opts.get("url"):
            src["sourceUrl"] = opts["url"]
        url = src["sourceUrl"].strip()
        if url in used_urls:
            raise SystemExit(f"duplicate curated url: {url}")
        used_urls.add(url)
        origin_by_final[url] = origin_url
        src["sourceName"] = clean_name(name)
        parts = [kind, quality]
        if opts.get("r18"):
            parts.append("R18")
        src["sourceGroup"] = ",".join(parts)
        src["enabled"] = True
        src["sourceIcon"] = ICONS.get(name) or str(src.get("sourceIcon") or "").strip()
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
        # 统一展示：所有列表型订阅源都用卡片流布局；图片/视频缺封面规则时兜底懒加载属性
        if not src.get("singleUrl"):
            src["articleStyle"] = opts.get("articleStyle", LIST_ARTICLE_STYLE)
            if kind in COVER_KINDS and not (src.get("ruleImage") or "").strip():
                src["ruleImage"] = FALLBACK_COVER_RULE
        else:
            src["articleStyle"] = 0
        # 清理旧版本时间戳，按精选顺序统一
        src["lastUpdateTime"] = 0
        if "type" not in src:
            src["type"] = 0
        chosen.append(src)
    yck_path = os.path.join(BASE, "yck_selected.json")
    if os.path.exists(yck_path):
        for item in json.load(open(yck_path, encoding="utf-8")):
            src = copy.deepcopy(item)
            name = clean_name(src.get("sourceName", ""))
            if not name or src.get("sourceUrl") in used_urls:
                continue
            src["sourceName"] = name
            src["enabled"] = True
            src["singleUrl"] = False
            src["articleStyle"] = LIST_ARTICLE_STYLE
            src["sourceIcon"] = ICONS.get(name) or str(src.get("sourceIcon") or "").strip()
            src["lastUpdateTime"] = 0
            src.setdefault("type", 0)
            src.pop("sourceComment", None)
            src.pop("variableComment", None)
            used_urls.add(src["sourceUrl"])
            chosen.append(src)
    # 站点修订：壁纸喵接口改走 HTTPS（HTTP 403），并清理已失效的分类标签
    drop_cats = {
        "秀人岛": {"随机"},
        "秀人集": {"随机", "花漾"},
        "夜果短剧": {"情节·重生"},
    }
    for src in chosen:
        name = src.get("sourceName")
        if name == "壁纸喵":
            src["sourceUrl"] = src["sourceUrl"].replace("http://", "https://")
            if src.get("sortUrl"):
                src["sortUrl"] = src["sortUrl"].replace("http://", "https://")
        dropped = drop_cats.get(name)
        if dropped and src.get("sortUrl"):
            lines = src["sortUrl"].splitlines()
            kept = [l for l in lines if not any(l.strip().startswith(k + "::") for k in dropped)]
            src["sortUrl"] = "\n".join(kept)
    for i, src in enumerate(chosen):
        src["customOrder"] = i
    return chosen, origin_by_final


def audit_rows(raw, chosen, origin_by_final):
    kept = {}
    for src in chosen:
        origin = origin_by_final.get(src["sourceUrl"], src["sourceUrl"])
        kept.setdefault(origin, src)
    rows = []
    for src in raw:
        url = src.get("sourceUrl", "")
        if url in kept:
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
        raise SystemExit(
            f"缺少原始订阅源清单: {raw_path}；请先运行 rss_fetch.py + rss_expand_check.py 生成，"
            "或显式传 --raw 指定原始清单"
        )
    raw, index = load_raw(raw_path)
    chosen, origin_by_final = curate(raw, index)
    with open(args.output, "w", encoding="utf-8") as f:
        json.dump(chosen, f, ensure_ascii=False, indent=2)
    rows = audit_rows(raw, chosen, origin_by_final)
    with open(args.audit, "w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)
    from collections import Counter
    print(f"原始 {len(raw)} 条 -> 精选 {len(chosen)} 条")
    print("分组：", Counter(x["sourceGroup"] for x in chosen))
    print("单页：", sum(1 for x in chosen if x.get("singleUrl")), "列表源：", sum(1 for x in chosen if not x.get("singleUrl")))
    print("统一卡片流：", sum(1 for x in chosen if x.get("articleStyle") == LIST_ARTICLE_STYLE))


if __name__ == "__main__":
    main()
