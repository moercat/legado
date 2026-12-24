# 书源治理（yckceo 源仓库 → legado 精品书源 / 订阅源）

用 **legado 自己的规则引擎**（真实 App + 真实网络）校验书源和订阅源，筛选出可直接导入的精品清单。
当前对外发布的清单托管在：

```
http://124.220.71.133:8081/var/legado-premium-books.json   # 精品书源
http://124.220.71.133:8081/var/legado-premium-rss.json     # 精品订阅源
```

## 当前产物

| 文件 | 说明 |
|---|---|
| `out/源列表.json` | 当前精品书源清单，**478 条**，可直接导入；也是上传到文件服务的文件 |
| `out/订阅源列表.json` | 精品订阅源清单，**62 条**（小说 21 / 图片 21 / 视频 15 / 漫画 5；含 6 条书荒推书源），全部内嵌图标、列表源统一卡片流布局；已在模拟器逐源真实刷新与文章正文/视频地址实测；也是上传到文件服务的文件 |
| `out/订阅源明细.csv` | 原始 1361 条订阅源的保留/剔除逐条明细 |
| `out/合集评分.csv` | yckceo 合集按实测可用率评分快照 |
| `out/manifest.json` | 当前清单条数与生成信息 |
| `out/使用说明.md` | 导入、发布与维护说明 |

当前 `源列表.json` 的构成：

- 类型：小说 427、漫画 40、听书 9、影视 2
- 质量：精品 362、普通 116
- 付费属性：正版付费 35、免费阅读 397
- 实测清理失效书源 19 条（域名超时/连接重置/证书过期/404/反诈拦截页/接口改为必须登录），包括废文网、息壤中文网、飞机小说、成人小说、楠楠漫画、夜天连看、无遮韩漫、盗文阁、biqugehxs、星际漫画、色友小说、民间故事、疯情书库、色情001、quanwenyuedu、日本漫画、星光书苑、爱看书免费小说、xbqgxs.net
- 分组规范：`小说/漫画/听书/影视` + `精品/普通` + `正版付费/免费阅读`（必要时 `仅搜书`、`验证码`）
- 其中 5 条「验证码」源（希望中文系五站）搜索时需要图形验证码，导入后手动搜索会弹出验证码输入框；书源校验和导入试读不会触发验证码弹窗

当前 `订阅源列表.json` 的构成：

- 内容类型：小说 21（14 个付费小说站 + 多看阅读 + 6 个书荒/推书/找书源）、图片 22、视频 15、漫画 5；不再保留软件类
- 名称去除 emoji 与无效描述；分组规范为 `内容类型,精品/普通[,R18]`，书荒/推书源使用 `小说,推书`
- 全部 62 条源均带有内嵌小图标（`icons.json` 由 `rss_icons.py` 生成，优先保留源仓库自带图标，失败时取站点 favicon 或按名称生成字母图标）
- 列表源 48 条统一为 `articleStyle=3` 卡片流：App 侧统一卡片封面比例（4:5 ~ 16:10 收口，无封面用默认占位图）并限制标题 2 行/时间 1 行；单页源 14 条
- 封面与正文适配：44 条列表源带 `ruleContent`（图片套图、短剧/视频播放页或直链），已逐源打开首篇文章验证抽取出非空内容；视频类 18 条（含源仓库新增的 x影视、蜜橘视频、夜果短剧、绿果短剧、XP天堂），其中森林资源/在线影院/BoboPorn/嫩草影院/Jable 为 `type=2` 直链播放，51短剧/柚子短剧/黄果剧场/抖阴/绿果短剧/夜果短剧/蜜橘视频/x影视/XP天堂为内置播放页
- 清理：移除全站不可达的 EveriaClub，删除夜果短剧「情节·重生」、秀人岛「随机」、秀人集「随机/花漾」等死分类；壁纸喵接口改走 HTTPS
- 翻页：补齐多看阅读、工口画像、Mitaku、森林资源、在线影院、人体艺术等源的 `ruleNextPage`；App 在规则缺失或失效时会自动识别 `rel=next`、`.next`、`下一页` 等常见翻页链接兜底
- 实测：47 个列表源在 Android 模拟器用真实 App 逐个启动 `RssSortActivity` 刷新，均解析出非空列表；42 条带正文规则的列表源逐篇打开验证正文/图片/视频地址非空；快看漫画（固定移动 UA，12 部作品）与漫蛙（48 部作品）已改为列表源并适配详情页章节列表，点击章节在 App 内打开移动阅读页；在线影院按官网导航重建 10 个分类（每类 40 条，修复旧分类页空列表）；SF漫画、漫画客栈、快乐图书、次元小镇、推书君子走 App 内 WebView 打开原站页面

`out/可用书源.json`、`out/可用书源_全部变体.json`、`out/待复核书源.json`、`out/治理明细.csv`、`out/订阅源原始列表.json`、`out/202*/` 属于旧筛选流程、原始候选或日期快照的本地中间产物，已写入 `.gitignore`，可按需重建，不是当前发布清单。

## 与 App 的对接（精品源）

- 入口：书源管理 → 菜单「精品源导入」，直接打开原有网络导入预览，确认后导入。
- 不再自动写入规则订阅表，也没有后台自动同步；规则订阅页保持 fork 原样，只保留用户手动添加的规则订阅。
- 数据库升级到 115 时，114→115 迁移会清理旧定制写入的源仓库/精品源订阅记录（兼容空格、尾部斜杠、query/fragment、http/https 等变体）。
- 订阅源入口：订阅界面/订阅源管理 → 菜单「精品源导入」（在线拉取 `legado-premium-rss.json`），也可本地导入 `out/订阅源列表.json`；订阅界面顶部支持按 全部/小说/漫画/图片/视频/R18 类型筛选（已隐藏软件分类标签）。
- 不自动写入规则订阅，也没有后台自动同步；订阅源清单沿用已废弃旧地址 `legado-premium-rss.json` 重新发布为人工精编的 62 条清单。
- 更新清单后上传并回读校验：

```bash
curl -sS -X POST --data-binary @out/源列表.json \
  "http://124.220.71.133:8081/var/upload?filename=legado-premium-books.json" \
  -w '\nHTTP %{http_code}\n'

curl -sS -X POST --data-binary @out/订阅源列表.json \
  "http://124.220.71.133:8081/var/upload?filename=legado-premium-rss.json" \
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
- `rss_fetch.py`、`rss_expand_check.py` 作为独立抓取/初筛工具保留；`rss_curate.py` 负责把原始订阅源清单与 `yck_selected.json` 源仓库精选源合并为当前 62 条精品订阅清单（含统一卡片流、内嵌图标、正文/翻页规则适配）并生成保留/剔除明细。
