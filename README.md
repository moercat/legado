# Legado · moercat 定制版

基于 [LegadoTeam/legado](https://github.com/LegadoTeam/legado) 的 Android 阅读器二次开发，保留原项目的 GPL-3.0 许可和上游历史。

本分支主要围绕三个使用流程改进：

- **书源导入**：规则去重、冲突预览、导入前试读、清理外部分组，以及复用原有导入预览的精品源入口。
- **搜索优化**：默认搜索小说，按最近成功搜索和正文阅读记录调整书源优先级，首轮并发跟随设置。
- **本地藏书**：独立保存详情、目录和正文；支持本地目录重命名、删除、批量移动与整体拖动，整理不同来源的已存章节。

另保留正式版与测试版分别安装、更新，以及订阅源的媒体类型筛选。具体变更见 [更新日志](app/src/main/assets/updateLog.md)，书源治理工具见 [tools/source-governance](tools/source-governance/README.md)。

## 构建与分发配置

需要 Java 21 和 Android SDK。配置 SDK 路径后，在项目根目录运行：

```sh
./gradlew :app:testAppDebugUnitTest :app:assembleAppDebug
```

正式版和测试版均通过本仓库的 [GitHub Releases](https://github.com/moercat/legado/releases) 下载和更新，可分别安装。精品源清单随正式版作为附件发布，默认不需要自建服务器。

发布者可运行 `.github/scripts/publish-github-apks.py`，完成双通道构建、签名校验、草稿上传与回读校验后发布。使用方法见 [分发说明](docs/test-apk-updates.md)。

需要自定义地址时，可把 [distribution.properties.example](distribution.properties.example) 复制为被 Git 忽略的 `distribution.properties`；该文件、`distribution.env` 和构建产物不入库。

## 上游说明与致谢

[![icon_android](https://github.com/gedoor/gedoor.github.io/blob/master/static/img/legado/icon_android.png)](https://play.google.com/store/apps/details?id=io.legado.play.release)
<a href="https://jb.gg/OpenSourceSupport" target="_blank">
<img width="24" height="24" src="https://resources.jetbrains.com/storage/products/company/brand/logos/jb_beam.svg?_gl=1*135yekd*_ga*OTY4Mjg4NDYzLjE2Mzk0NTE3MzQ.*_ga_9J976DJZ68*MTY2OTE2MzM5Ny4xMy4wLjE2NjkxNjMzOTcuNjAuMC4w&_ga=2.257292110.451256242.1669085120-968288463.1639451734" alt="idea"/>
</a>

<div align="center">
  
Legado 是一款免费的 Android 平台开源小说阅读器。
</div>

# AI 使用规范

欢迎使用 AI 辅助开发和写作。采用 AI 提出的具体方案或生成的内容时，请在 PR 或 Issue 正文中简要说明用途。没有关联 PR 的直接提交，请在提交信息中说明。

请在发布前亲自检查每项改动，如实说明验证结果，并用自己的话参与讨论。禁止让 AI 自行发布贡献或代写评审回复。

哪些情况可以免于说明、如何验证改动，请参阅[贡献者 AI 使用规范](AI_POLICY.md)。

# Sponsor

> 感谢 [PiPio 中转站](https://pipio.io/offer/miaogongzi) 对项目的赞助支持。

# Grateful-感谢 [![](https://img.shields.io/badge/-Grateful-F5F5F5.svg)](#Grateful-感谢-)
> * org.jsoup:jsoup
> * cn.wanghaomiao:JsoupXpath
> * com.jayway.jsonpath:json-path
> * com.github.gedoor:rhino-android
> * com.squareup.okhttp3:okhttp
> * com.github.bumptech.glide:glide
> * org.nanohttpd:nanohttpd
> * org.nanohttpd:nanohttpd-websocket
> * cn.bingoogolapple:bga-qrcode-zxing
> * com.jaredrummler:colorpicker
> * org.apache.commons:commons-text
> * io.noties.markwon:core
> * io.noties.markwon:image-glide
> * com.hankcs:hanlp
> * com.positiondev.epublib:epublib-core
> * com.github.Moriafly:LyricViewX
> * io.github.rosemoe:editor
