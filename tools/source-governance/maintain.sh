#!/usr/bin/env bash
# 维护流程：重爬清单 -> 找出新增 -> 抓新源 -> 重新生成列表 -> 打快照
#
#   ./maintain.sh            # 更新书源清单和汇总（不需要模拟器）
#   ./maintain.sh --books    # 额外把新增书源送去模拟器里的 legado 真跑校验
set -euo pipefail
cd "$(dirname "$0")"

echo "== 1. 重爬清单 =="
cp items.jsonl items_prev.jsonl 2>/dev/null || true
python3 crawl_list.py shuyuan shuyuans

echo "== 2. 订阅读表 diff =="
python3 - <<'PY'
import json
prev, cur = {}, {}
for p, d in (("items_prev.jsonl", prev), ("items.jsonl", cur)):
    try:
        for line in open(p, encoding="utf-8"):
            it = json.loads(line)
            d[(it["section"], it["id"])] = it
    except FileNotFoundError:
        pass
new_books = [it for k, it in cur.items() if k not in prev and k[0] == "shuyuan"]
json.dump(new_books, open("new_books.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(f"新增书源条目 {len(new_books)}")
PY

echo "== 3. 抓新增书源 json =="
python3 - <<'PY'
import json, os, requests, time
UA = {"User-Agent": "Mozilla/5.0"}
new = json.load(open("new_books.json", encoding="utf-8"))
if new:
    ids = "-".join(str(x["id"]) for x in new)
    r = requests.get("https://www.yckceo.com/yuedu/shuyuan/jsons?id=" + ids, headers=UA, timeout=300)
    if r.ok:
        os.makedirs("sources/batch", exist_ok=True)
        open(f"sources/batch/new_{int(time.time())}.json", "w").write(r.text)
        print("新书源已落盘", len(json.loads(r.text)))
else:
    print("无新增书源")
PY

if [[ "${1:-}" == "--books" ]]; then
  echo "== 5. 书源：静态复核 + 设备校验（需先启动模拟器与 App Web 服务）=="
  python3 expand.py
  python3 check_sources.py stage1 150 6000
fi

echo "== 6. 汇总 =="
python3 report.py
echo "提示：report.py 产物为 out/可用书源.json 等候选结果，不会覆盖人工维护的 out/源列表.json"
python3 snapshot.py --books-only

if [[ "${*:-}" == *"--upload"* ]]; then
  echo "== 7. 上传到文件服务（App 的精品源清单）=="
  curl -sS -X POST --data-binary @out/源列表.json \
    "http://124.220.71.133:8081/var/upload?filename=legado-premium-books.json" -w ' books %{http_code}\n'
fi
echo "完成：out/源列表.json ($(python3 -c "import json;print(len(json.load(open('out/源列表.json'))))" 2>/dev/null) 条)"
