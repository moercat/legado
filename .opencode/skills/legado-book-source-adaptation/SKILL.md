---
name: legado-book-source-adaptation
description: 适配、修复、去重和验证 Legado 书源，包括搜索/详情/目录/正文/发现页实测、字段语义校验、命名与分组规范，以及更新精品书源清单。
---

# Legado 书源适配

用于处理 Legado 书源 JSON 的筛选、修复、字段级实测和精品源发布。适用于“书源打不开”“正文拿不到”“搜索字段解析错”“发现页不可用”“整理精品源”等任务。

## 工作流

1. **先看原始 JSON 和网站真实接口**
   - 确认 `bookSourceUrl`、`searchUrl`、`ruleSearch`、`ruleBookInfo`、`ruleToc`、`ruleContent`、`exploreUrl`、`jsLib`、`header`、`loginCheckJs`。
   - 用真实网络请求核对网站结构：优先找站点自己的 JSON API；不要假设 HTML 结构不变。
   - 遇到 SPA/Next.js 页面，抓 HTML 通常只有壳，正文/目录要跟真实 API 或前端 JS 找接口。
   - 需要登录/加密接口时，检查 `reader/ticket`、token 刷新、`content_encoded` 等字段，不要只判断页面 200。

2. **静态去重与可达性筛选**
   - 规范化 `bookSourceUrl`：去 `#` 变体后缀、去尾部斜杠，再按站点 host 分组。
   - 同站多版本保留字段更完整/更新时间更新的；能实测时优先保留实测通过版本。
   - 先排除 DNS 失败、连接失败、TLS 失败、404/410 等明显不可达站点；超时/403/限流不要直接当永久失效，标 `待复查`。
   - 不要只凭空字段删除书源：部分站点本来不提供字数/最新章节，或 App 会沿用搜索页字段。

3. **用真实 App 做链路校验**
   - 可用模拟器 debug 包 + App Web 服务：
     - `POST /saveBookSources` 保存待测书源
     - `POST /startBookSourceCheck` 启动校验
     - `GET /getBookSourceCheckStates` 读取结果
   - 校验配置保存在 `caches` 表：`checkSourceTimeout`、`checkSearch`、`checkDiscovery`、`checkInfo`、`checkCategory`、`checkContent`、`checkDomain`、`wSourceComment`。
   - 只测搜索链路时关闭 discovery；只测发现页时 `checkSearch=false, checkDiscovery=true`。
   - 超时源、网络失败源单独标记，不能当作规则永久失效。
   - 需要字段级日志时，可临时在 debug 包把 `Debug.log` 的 logcat 输出加上 `sourceUrl` 前缀并截断 HTML body；测完恢复源码。

4. **字段级语义校验，不只看非空**
   - 搜索/详情检查：书名、作者、分类、字数、最新章节、简介、封面、目录链接。
   - 目录检查：目录数量、首章名是否为空、是否混入“上一章/目录/首页/展开全部”等导航。
   - 正文检查：正文是否为空、是否只是付费提示/书评/免责声明/视频链接/`[object Object]`，是否带站点广告。
   - 语义误解析重点识别：
     - 书名里拼入作者、`最新章节`、`免费阅读`、站点名
     - 作者解析成整句话、`书籍作者：xxx` 前缀未清理、多行 HTML
     - 字数解析成日期、`连载中/已完结`、点击/收藏等统计
     - 章节名混入更新时间、APP 推广、导航文字
   - 同时避免误报：作者名本来就是书名一部分、日文长标题、多作者/译者列表、章节名里的“求推荐票”、单篇作品章节名等于标题，不一定是解析错误。

5. **修复规则优先级**
   - 优先修明确规则问题：
     - 给字段规则追加 `##正则` 清理前缀/后缀
     - 修正错误的正则捕获组
     - 把依赖页面内嵌 JSON 正则的发现页改为直接调用站点 JSON API
     - 修正 `enabledExplore` 与 `exploreUrl` 一致
   - 缺失字段可补 `og:*` / `meta[name=author]` / `meta[name=description]` 等通用兜底；兜底后产生脏值的字段要回退。
   - 站点限制导致无法适配的才标 `无法适配`：如正文实际是书评/免责声明/视频链接、纯图片 JS 报错、全站章节付费/验证码。
   - 可继续改规则的源标记 `需改规则`，不要直接删除。

6. **发现页单独适配**
   - 有 `exploreUrl` 的源必须单独实测发现页。
   - `exploreUrl` JS 常见坑：`forEach(([a,b]) => ...)` 括号缺失、依赖 HTML 内嵌 JSON 正则、站点改版后匹配不到。
   - 发现失败/待复查时清空 `exploreUrl`、`enabledExplore=false`，保留书源本身。

7. **命名与分组规范**
   - 书名源名称去掉 emoji、图标、版本号、修复说明、来源/仓库前缀、无意义括号；例如 `🎉起点中文网(修复搜索只有一页的问题)` → `起点小说网`。
   - 品牌统一：`起点小说网`、`番茄小说`、`飞卢小说网`、`息壤中文网`、`纵横中文网`、`17K小说网`、`晋江文学城`、`百度小说`、`QQ阅读`、`七猫小说网`。
   - 同名源用域名区分时使用简短域名，不保留 `www.`。
   - 分组面向用户：`小说/漫画/听书/影视` + `精品/普通` + `正版付费/免费阅读`（必要时 `仅搜书`、`验证码`）。不要把内部质量字段名直接暴露给用户。
   - 图形验证码源：在搜索规则 JS 中调用 `java.getVerificationCode(图片地址)` 弹窗让用户输入验证码后提交搜索；需要开启 `enabledCookieJar`，保留会话 Cookie。滑块/Cloudflare 可用 `java.startBrowser` 或 `java.startBrowserAwait`。验证码源须标记 `验证码` 分组，且不能把自动校验失败直接当源失效。

8. **发布与验证**
   - 上传到文件服务：
     `curl -sS -X POST --data-binary @源列表.json "http://124.220.71.133:8081/var/upload?filename=legado-premium-books.json"`
   - 核对响应 MD5、文件大小、下载后 JSON 条数和关键源分组。
   - 同步本地 `tools/source-governance/out/源列表.json` 与 `manifest.json`，避免后续维护脚本用旧列表覆盖。
   - 旧 `legado-premium-rss.json` 如已废弃可删除。

## 参考

- 详细字段实测与模拟器操作记录见 `references/field-audit.md`。
