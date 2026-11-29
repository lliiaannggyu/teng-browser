# TENG 浏览器

一只给 Wear OS 手表用的完整浏览器。UI 是 Kotlin + Jetpack Compose for Wear OS（Material 3 Expressive），
网页引擎是 Firefox 同款 **GeckoView 161**——不是 WebView，能跑现代前端、能装用户脚本。

## 为什么内核要单独装

GeckoView 的原生库加起来 130MB 以上，直接打进 APK 会让每次改 UI 都要重传一遍。
所以拆成两个包：

| 包 | 内容 | 体积 |
|---|---|---|
| 主包 `app-release.apk` | 全部代码 + UI + `libmozglue.so` | ~6 MB |
| 内核包 `kernel.apk` | `libxul.so` 等 15 个 .so + `assets/omni.ja` | ~90 MB |

内核包是与主包**同包名、同签名的 feature split**，用户在应用里导入后由系统装成本应用的 split，
`.so` 落到应用自己的 `nativeLibraryDir`，GeckoView 才能 `findLibrary("xul")` 成功。

> Android 10 起 SELinux 禁止执行应用数据目录里的文件（W^X），把 .so 解压到 filesDir 再 `System.load` 是行不通的；
> linker namespace 也只认本 APK 或随 split 安装的库。所以「内核包必须是 split APK」不是偷懒，是唯一可行解。

## 功能

- 多标签页（每个标签独立 `GeckoSession`，切换时挂到同一个 `GeckoView`）
- 地址栏、前进后退、刷新、桌面/手机 UA 切换
- 收藏、历史、下载（文件 / 网页快照两栏）
- 内置文件管理器：Wear OS 没有系统文件管理器，下载的文件、内核包、脚本都在这里浏览和导入
- 用户脚本管理（链接导入 / 文本粘贴 / 本地文件导入）
- 搜索引擎管理（内置 + 自定义）
- 资源嗅探（抓页面里的图片 / 视频）
- 页内查找、阅读模式、看图、查看源码
- 主题：Material You 种子色，内置 Google 四色

## 构建

需要 JDK 17、Android SDK（compileSdk 37，build-tools 34.0.0）。

```bash
# 主包
./gradlew :app:assembleRelease

# 内核包（会从 gradle 缓存里取 geckoview aar，注入 .so 和 omni.ja）
tools/build-kernel.sh armeabi-v7a 1 1.0
```

产物：
- `app/build/outputs/apk/release/app-release.apk`
- `app/build/outputs/kernel/kernel.apk`

### 签名

签名信息从根目录的 `keystore.properties` 读取（**不进版本库**）：

```properties
storeFile=D:/path/to/your.jks
storePassword=******
keyAlias=your_alias
keyPassword=******
```

参考 `keystore.properties.example`。没有这个文件时 release 会退回 debug 签名，只够本机自测。

> PKCS12 的别名大小写敏感，`keyAlias` 写错一个字母就会报 `Alias <X> does not exist`。

主包和内核包**必须用同一个密钥签名**，否则 split 装不进去。

## 目录

```
app/src/main/java/com/tengwear/browser/
  MainActivity.kt      界面与交互（Compose）
  KernelPack.kt        内核包检测 / 导入（PackageInstaller + MODE_INHERIT_EXISTING）
  FileBrowser.kt       内置文件管理器的文件系统操作
  DownloadEngine.kt    下载
  ScriptStore.kt       用户脚本存储
  SearchEngines.kt     搜索引擎
  SavedPages.kt        网页快照
  ResourceSniffer.kt   资源嗅探
  WebTools.kt          阅读模式等网页侧脚本
  TonalScheme.kt       种子色生成 Material 3 色阶
tools/
  build-kernel.sh      打内核包
  pack_kernel.py       往空壳 split APK 里注入 .so 与 omni.ja
```

## 已知问题

主包剔除了 `assets/omni.ja`（15MB），运行时靠 `-greomni <split 路径>` 把资源包指到内核包上。
GeckoView 内部会先塞一个 `-greomni <base.apk>`，如果 Gecko 的命令行解析取首个匹配，
后置参数会被忽略、启动失败。真机若出现启动即崩，把 `app/build.gradle.kts` 里的
`androidResources { ignoreAssetsPatterns.add("omni.ja") }` 去掉、重新打包即可回到「omni.ja 留在主包」的形态。

## 许可

代码以 MIT 发布，见 [LICENSE](LICENSE)。GeckoView 本身是 Mozilla 的 MPL 2.0 项目。
