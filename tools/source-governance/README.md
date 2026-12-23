# 书源治理（yckceo 源仓库 → legado 精品书源）

用 **legado 自己的规则引擎**（真实 App + 真实网络）校验书源，筛选出可直接导入的精品清单。
当前对外发布的精品书源清单为 `out/源列表.json`，托管在：

```
http://124.220.71.133:8081/var/legado-premium-books.json   # 书源
```

## 当前产物

| 文件 | 说明 |
|---|---|
| `out/源列表.json` | 当前精品书源清单，**497 条**，可直接导入；也是上传到文件服务的文件 |
| `out/订阅源列表.json` | 订阅源（RSS/资讯）清单，**1361 条**，按 URL 可达性筛选，保留备用 |
| `out/订阅源明细.csv` | 订阅源逐条判定明细 |
| `out/合集评分.csv` | yckceo 合集按实测可用率评分快照 |
| `out/manifest.json` | 当前清单条数与生成信息 |
| `out/使用说明.md` | 导入、发布与维护说明 |

当前 `源列表.json` 的构成：

- 类型：小说 442、漫画 44、听书 9、影视 2
- 质量：精品 375、普通 122
- 付费属性：正版付费 36、免费阅读 413、仅搜书 1
- 分组规范：`小说/漫画/听书/影视` + `精品/普通` + `正版付费/免费阅读`（必要时 `仅搜书`、`验证码`）
- 其中 5 条「验证码」源（希望中文系五站）搜索时需要图形验证码，导入后手动搜索会弹出验证码输入框；书源校验和导入试读不会触发验证码弹窗

`out/可用书源.json`、`out/可用书源_全部变体.json`、`out/待复核书源.json`、`out/治理明细.csv`、`out/202*/` 属于旧筛选流程或日期快照的本地中间产物，已写入 `.gitignore`，可按需重建，不是当前发布清单。

## 与 App 的对接（精品源）

- 入口：书源管理 → 菜单「精品源导入」，直接打开原有网络导入预览，确认后导入。
- 不再自动写入规则订阅表，也没有后台自动同步；规则订阅页保持 fork 原样，只保留用户手动添加的规则订阅。
- 数据库升级到 115 时，114→115 迁移会清理旧定制写入的源仓库/精品源订阅记录（兼容空格、尾部斜杠、query/fragment、http/https 等变体）。
- 旧的精品订阅源地址 `legado-premium-rss.json` 已废弃；`out/订阅源列表.json` 仍可作为普通订阅源清单手动导入，不参与自动订阅。
- 更新清单后上传并回读校验：

```bash
curl -sS -X POST --data-binary @out/源列表.json \
  "http://124.220.71.133:8081/var/upload?filename=legado-premium-books.json" \
  -w '\nHTTP %{http_code}\n'
```

## 判定标准（对齐 App 内 `CheckSourceService`）

一个源必须同时满足才会被判 `PASSED`：

1. `WebBook.searchBookAwait` 能搜到书（`searchUrl` / JS 源二者其一）
2. `getBookInfoAwait` 能拿到详情
3. `getChapterListAwait` 目录非空
4. `getContentAwait` 正文非空

至少一个入口路径完成所选检查，且没有规则错误才会 `PASSED`。网络、HTTP 限流/登录、超时、空搜索结果都归为需复查，避免把临时波动当作永久失效；真实规则错误、目录空、正文空才判 `FAILED`。搜索失败后仍会独立尝试发现，并会在有限范围内换关键词、书籍和免费章节。

除自动校验外，当前清单还做过字段级语义校验、发现页单独实测、命名与分组规范化，以及无法适配/弹窗/非目标类型源的剔除。适配与字段实测经验见项目 Skill：

```
.opencode/skills/legado-book-source-adaptation/
```

## 旧 yckceo 自动筛选流程

```
crawl_list.py       # 61 页单源 + 9 页合集 → items.jsonl
batch_fetch.py      # 单源：走站方合并接口 /yuedu/shuyuan/jsons?id=a-b-c（绕开单文件限流）
                    # 合集：逐条 /yuedu/shuyuans/json/id/{id}.json（302 到 jsDelivr，快）
expand.py           # 展开单源+合集 → 按 bookSourceUrl 去重 → candidates.jsonl
check_sources.py    # 送进模拟器里的 legado，跑真实校验 → check_results.jsonl
report.py           # → out/可用书源.json、out/待复核书源.json、out/治理明细.csv、out/合集评分.csv
maintain.sh         # 增量重爬 + 校验 + 汇总 + 可选上传
```

> 注意：`report.py` 生成的是旧自动筛选结果 `out/可用书源.json`，**不会覆盖**人工筛选维护的 `out/源列表.json`；`maintain.sh` 也不会再把两者互相拷贝。需要更新发布清单时，先复核/合并候选结果，再核对条数、MD5 和关键分组后上传。

### 关键实现细节

- 站方单文件接口会被限流（长连接挂起），批量合并接口稳定。
- App 侧通过 Web 服务（1122）驱动：
  - `POST /saveBookSources`（body 必须是 `Content-Type: text/plain` 的裸 JSON）
  - `POST /startBookSourceCheck`
  - `GET /getBookSourceCheckStates`
- 需要在设备上配置 `js_source_api_credentials.xml` 的 `token`，请求头 `x-legado-token`。
- 校验批次最多 8 路并发，同站点串行；同域候选会交错排队，取消仍沿用 App 的会话生命周期。
- `CheckSource.timeout` 存在 `caches` 表 `checkSourceTimeout`（毫秒）。

## 中间数据

原始下载的 `sources/`、`candidates.jsonl`、`check_results.jsonl`、`items.jsonl`、`state/` 等大文件按需生成并已被 `.gitignore` 忽略。`expand.py` 采用增量合并：即使 `sources/` 不存在，也会以已有 `candidates.jsonl` 为基线；需要重新下载原始文件时运行 `batch_fetch.py` / `rss_fetch.py` 即可。

## 注意

- 校验结果依赖**运行时的网络环境**。需复查表示这次无法可靠判定；不可直接用它清理源。
- 「内容异常」自动流程目前只覆盖**正文为空**；广告插入、乱码、防盗替换需要正文抽样才能判定，未纳入自动流程。
- 发现页需要单独实测；发现失败或待复查时关闭 `enabledExplore` 并清空 `exploreUrl`，保留书源本身。
- `rss_fetch.py`、`rss_expand_check.py` 作为独立工具保留，需要时手动运行，不参与精品书源发布。
