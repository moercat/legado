# 书源治理（yckceo 源仓库 → legado 可用集）

用 **legado 自己的规则引擎**（真实 App + 真实网络）判定每个书源能不能走完
「搜索 → 详情 → 目录 → 正文」，而不是静态看字段。产出可直接导入的可用源清单。

## 判定标准（对齐 App 内 `CheckSourceService`）

一个源必须同时满足才会被判 `PASSED`：

1. `WebBook.searchBookAwait` 能搜到书（`searchUrl` / JS 源二者其一）
2. `getBookInfoAwait` 能拿到详情
3. `getChapterListAwait` 目录非空
4. `getContentAwait` 正文非空

至少一个入口路径完成所选检查，且没有规则错误才会 `PASSED`。网络、HTTP 限流/登录、超时、空搜索结果都归为需复查，避免把临时波动当作永久失效；真实规则错误、目录空、正文空才判 `FAILED`。搜索失败后仍会独立尝试发现，并会在有限范围内换关键词、书籍和免费章节。

## 流程

```
crawl_list.py       # 61 页单源 + 9 页合集 → items.jsonl
batch_fetch.py      # 单源：走站方合并接口 /yuedu/shuyuan/jsons?id=a-b-c（绕开单文件限流）
                    # 合集：逐条 /yuedu/shuyuans/json/id/{id}.json（302 到 jsDelivr，快）
expand.py           # 展开单源+合集 → 按 bookSourceUrl 去重 → candidates.jsonl
check_sources.py    # 送进模拟器里的 legado，跑真实校验 → check_results.jsonl
report.py           # → out/可用书源.json、out/治理明细.csv、out/合集评分.csv
```

## 关键实现细节

- 站方单文件接口会被限流（长连接挂起），批量合并接口稳定。
- App 侧通过 Web 服务（1122）驱动：
  - `POST /saveBookSources`（body 必须是 `Content-Type: text/plain` 的裸 JSON）
  - `POST /startBookSourceCheck`
  - `GET /getBookSourceCheckStates`
- 需要在设备上配置 `js_source_api_credentials.xml` 的 `token`，请求头 `x-legado-token`。
- 校验批次最多 8 路并发，同站点串行；同域候选会交错排队，取消仍沿用 App 的会话生命周期。
- `CheckSource.timeout` 存在 `caches` 表 `checkSourceTimeout`（毫秒）。

## 磁盘占用（已清理）

原始下载的 `sources/`（4.0GB，主要是 819 个合集 JSON）已删除，全部信息压缩进：

| 保留 | 大小 | 作用 |
|---|---|---|
| `candidates.jsonl` | 160MB | 27692 个唯一书源的完整定义 + 元数据（去重后的全量，可重算/重送检） |
| `state/rss_all.jsonl` | 12MB | 3126 个唯一订阅源的完整定义 |
| `check_results.jsonl` | 3.2MB | 逐条校验结论（续跑用） |
| `items.jsonl` / `items_prev.jsonl` | 6MB | 站点清单，用于增量 diff |
| `out/` | 49MB | 最终产物与快照 |

总计 **约 242MB**。`expand.py` 已改成**增量合并**：即使 `sources/` 不存在，
也会以 `candidates.jsonl` 为基线，不会清空结果；需要重新下载原始文件时跑
`batch_fetch.py` / `rss_fetch.py` 即可（文件会重新出现在 `sources/`，用完可再删）。

## 与 App 的对接（精品源）

App 只内置「精品书源」订阅，指向文件服务上的书源清单：

```
http://124.220.71.133:8081/var/legado-premium-books.json   # 书源
```

- 入口：书源管理 → 菜单「同步精品书源」，或规则订阅页里的「精品源 · 书源」。
- 首次启动会 `ensureDefaults()` 自动创建书源订阅（`autoUpdate=true, interval=24h`），
  与 yckceo 默认项分开记账（`premiumSourceRepository:1`），不会影响用户对默认项的增删。
- 普通 yckceo 书源、合集和订阅源入口保留为手动订阅，默认不后台拉取；需要时可在规则订阅页单独开启。
- 更新清单后执行 `./maintain.sh --upload` 覆盖上传，App 下次同步即生效。
- 精品订阅源（RSS）已移除：维护脚本不再抓取、探测或上传 RSS 清单；App 升级后清理旧清单订阅，并阻止备份恢复的旧订阅重新拉取。已经导入的 RSS 规则、文章及收藏保留，普通订阅源仍可手动接入。
- `rss_fetch.py`、`rss_expand_check.py` 作为独立工具保留，需要时手动运行，不参与精品书源维护。

## 产物

| 文件 | 说明 |
|---|---|
| `out/可用书源.json` | 实测 PASSED，且按站点去重（同站保留字段最完整的一条），可直接导入 |
| `out/治理明细.csv` | 全量逐一 verdict + 失败原因 |
| `out/合集评分.csv` | 每个合集按成员实测通过率打分 |
| `check_results.jsonl` | 原始结果（可续跑） |

## 注意

- 校验结果依赖**运行时的网络环境**。需复查表示这次无法可靠判定；不可直接用它清理源。
- 「内容异常」目前只覆盖**正文为空**；广告插入、乱码、防盗替换需要正文抽样才能判定，
  未纳入本流程。
