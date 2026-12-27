# GitHub 正式版与测试版分发

安装包、更新清单与精品源清单统一放在 `moercat/legado` 的 GitHub Releases。

## 两个安装通道

| 通道 | 包名 | Release 标签 | 发布类型 |
| --- | --- | --- | --- |
| 正式版 | `com.legado.app.release` | `formal-vc<versionCode>` | 普通发行版，设为 Latest |
| 测试版 | `com.legado.app.debug` | `test-vc<versionCode>` | Prerelease |

两个应用可以分别安装，数据独立；两边的「关于」都提供检查正式版、测试版更新。检查时比较目标应用已安装的 versionCode，未安装时可首次安装另一版本，已安装时禁止降级。

更新入口直接读取本仓库最新正式 Release 中的正式版、测试版清单附件，不依赖匿名 GitHub API。清单只能指向本仓库对应通道、对应版本标签下的安装包，并绑定完整 SHA-256、包名和版本号；下载后继续核对 APK 签名。测试版单独发布时，会同步更新最新正式 Release 中的测试版清单指针。

旧安装包仍使用旧更新入口，迁移时需要先安装一次新渠道安装包。同包名且签名一致时可以覆盖安装并保留数据。源码历史脱敏不等于旧 APK 自动更换更新地址。

## 发布

要求 Python 3.9+、Java 21、Android SDK、GitHub CLI，并登录有 `moercat/legado` 发布权限的账号。

先完成代码评审、提交和推送，再运行：

```sh
python3 .github/scripts/publish-github-apks.py \
  --channel both --notes app/src/main/assets/updateLog.md
```

脚本会：

1. 核实 `origin` 和发布目标都为 `moercat/legado`。
2. 按现有 Release、本机构建清单生成递增 versionCode，执行单元测试并构建 ARM 安装包。
3. 验证包名、版本、签名，生成不可变文件名和完整 SHA-256 清单。
4. 创建草稿 Release，上传附件并重新下载核对 SHA-256。
5. 核对成功后公开 Release；正式版标记 Latest，测试版标记 Prerelease。

可用参数：`--channel formal`、`--channel test`、`--version-code`、`--version-name`、`--universal`。`--prepare-only` 只生成项目内的 `app/build/github-distribution/` 产物；确认后通过 `--publish-prepared app/build/github-distribution/release-plan.json` 发布。

脚本只发布已准备的通道，不覆盖已存在的版本标签。历史 APK 保留在对应 Release 中。旧的 `publish-test-apk.py` 入口改为调用 GitHub 测试版发布脚本。

## 签名

测试版沿用本机的 Android debug keystore，正式版沿用现有正式版密钥。脚本严格检查这两个通道的证书指纹，不以新签名替换旧签名。

正式版构建可通过 Gradle 的 `RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 属性或对应 `ORG_GRADLE_PROJECT_*` 环境变量提供签名。换机器构建测试版时，需要安全迁移原 debug keystore。不要把个人签名材料写入公开源码。

## 精品源

正式 Release 同时附带 `legado-premium-books.json` 和 `legado-premium-rss.json`，App 默认通过 GitHub 最新正式版附件导入，仍保留导入预览与确认。发布正式版时需准备：

- `tools/source-governance/out/源列表.json`
- `tools/source-governance/out/订阅源列表.json`

这两份生成物不提交 Git，可用 `--book-sources`、`--rss-sources` 指定替代文件。治理方法见 [书源治理工具](../tools/source-governance/README.md)。

## 可选配置

默认不需要部署服务器。`distribution.properties.example` 可复制为被 Git 忽略的 `distribution.properties`，按需覆盖精品源地址；`testUpdateUrl` / `formalUpdateUrl` 留空表示使用 GitHub Release 目录，非空则使用自定义清单，主要用于本地测试或其他自托管部署。

配置优先级为 Gradle `-P` 参数、对应 `LEGADO_*_URL` 环境变量、本地配置。公开安装包构建会显式选择 GitHub 更新和精品源地址，避免带入本机私有配置。
