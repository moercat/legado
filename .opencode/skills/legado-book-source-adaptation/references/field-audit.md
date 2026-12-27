# 书源字段实测记录

## 模拟器准备

1. 启动 Android 模拟器，安装 debug APK。
2. 在 App 的「我的 → Web service」打开 Web 服务，端口默认 1122。
3. 在 App 私有目录配置 `js_source_api_credentials.xml` 的本地访问 token（不要写入仓库）。
4. 执行 `adb forward tcp:1122 tcp:1122`。

校验配置在 `databases/legado.db` 的 `caches` 表：

- `checkSourceTimeout`：单源超时毫秒
- `checkDomain=false`
- `wSourceComment=false`
- `checkSearch=true/false`
- `checkDiscovery=true/false`
- `checkInfo=true`
- `checkCategory=true`
- `checkContent=true/false`

## 字段日志采集

Debug 包可以把 `Debug.log` 的消息临时写入 logcat，并加源 URL 前缀；HTML body 要截断避免日志爆炸：

```kotlin
if (BuildConfig.DEBUG) {
    Log.d("sourceDebug", "${sourceUrl ?: ""}\t${msg.replace("\n", "\\n").take(400)}")
}
```

用 `adb logcat -v raw -s sourceDebug` 采集，按 `\t` 拆出源 URL，再解析：

- 搜索：`≡获取成功:`、`┌获取书籍列表`、`└列表大小:N`、每项字段
- 详情：`┌获取书名/作者/分类/字数/最新章节/简介/封面链接/目录链接`
- 目录：`┌获取目录列表`、`└列表大小:N`、`◇章节名称:`、`◇目录总数:`
- 正文：`┌获取章节名称`、`┌获取正文内容`

测完记得还原 `Debug.kt`，不要把临时日志改动留在仓库。

## 质量分级建议

- `信息完整`：核心元数据 + 目录 + 章节名 + 正文齐全，且无明显语义错解析
- `信息一般`：核心链路可用，少量元数据缺失
- `信息缺失`：核心字段/目录/正文缺失
- `搜索异常`：搜索结果字段有明显错解析
- `解析异常`：详情/目录/章节/正文存在语义错误
- `待复查`：超时/403/网络失败，不能直接判死

## 常见修复

- 名称后缀噪声：给规则加 `##最新章节.*`、`##免费阅读.*`、`##[（(]作者[:：].*[）)]`
- 作者前缀：`##^(书籍)?作者\s*[:：]?\s*`
- 多作者换行：保留首行或清理上传者尾行
- 章节名更新时间：`##\s*更新时间[:：].*`
- 缺失字段兜底：`meta[property="og:title"]@content`、`meta[property="og:description"]@content`、`meta[property="og:image"]@content` 等
- 发现页优先直接请求 JSON API，避免依赖 HTML 内嵌 JSON 正则
