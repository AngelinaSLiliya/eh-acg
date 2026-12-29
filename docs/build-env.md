# 本机构建环境与复现命令

记录时间：2026-12-29（Asia/Shanghai）；最近更新：1.1.2（合并 1.1.1 测试版全部内容）。本文件只描述 **开发机**；APK 自身不包含代理/环境信息。

## 1. 环境概览

| 项 | 值 |
|---|---|
| OS | Windows（Workstation，AMD Ryzen 9 5900X） |
| JDK | 17，`C:\Program Files\Microsoft\jdk-17.0.8.101-hotspot` |
| Android SDK | `<workspace>\.tools\android-sdk` |
| SDK 组件 | `cmdline-tools;latest`（19.0）、`platform-tools` 37.0.3、`platforms;android-35` rev2、`build-tools;35.0.0`、`build-tools;34.0.0`（AGP 探测时自动装） |
| Gradle | 8.11.1，`...\.tools\android-sdk\gradle-8.11.1`；仓库已带 wrapper（Gradle 8.11.1） |
| Gradle 用户目录 | `<workspace>\.analysis\build-probe\.gradle-home` |
| Android 用户目录 | `...\.tools\android-sdk\.android-user`（**必须**设置 `ANDROID_USER_HOME`，否则 SDK/AGP 尝试写 `<user>\.android` 会被沙盒拒绝） |
| 本机 HTTP 代理 | `http://<local-proxy>`（仅用于依赖下载与线上调研/测试）；**1.0.7、1.1、1.1.1 与 1.1.2 轮次该代理关闭**，依赖下载改为直连 Maven Central（可用），e-hentai.org 直连超时 |
| 项目 | `...\default-workspace\eh-gallery` |
| Gradle 根项目名 | `EH Acg`（`settings.gradle.kts`；源码目录仍为 `eh-gallery`，`applicationId = com.ehgallery.app` 与签名文件 `signing/eh-gallery-release.jks` 保持不变，以保证覆盖安装） |

> 本机沙盒/环境中 PowerShell 自带 `curl.exe` 与部分 .NET TLS 调用有 schannel 凭据错误；下载/调研用 Python urllib 或 Node fetch。Gradle 的代理配置放在 `GRADLE_USER_HOME/gradle.properties`（不是项目里）。**1.0.7、1.1、1.1.1 与 1.1.2 轮次**该文件中的 4 行 `systemProp.*.proxy*` 已注释（备份在同目录 `gradle.properties.proxy-backup`），因为 7897 未运行导致依赖下载失败、而直连 Maven Central 可用；代理恢复后可还原备份并重跑实时测试：
> ```
> # systemProp.http.proxyHost=127.0.0.1
> # systemProp.http.proxyPort=7897
> # systemProp.https.proxyHost=127.0.0.1
> # systemProp.https.proxyPort=7897
> systemProp.http.nonProxyHosts=localhost|127.0.0.1
> systemProp.org.gradle.internal.repository.max.retries=8
> systemProp.org.gradle.internal.repository.initial.backoff=1000
> org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8
> ```
> 依赖直连下载：`io.coil-kt:coil-gif:2.7.0` 从 Maven Central 下载成功并进入缓存（Google Maven 没有该坐标）。`docs/build-env` 记录仅用于复现；APK 本身不含任何代理配置。

## 2. 可直接复制的构建命令

```powershell
$env:JAVA_HOME='C:\Program Files\Microsoft\jdk-17.0.8.101-hotspot'
$env:GRADLE_USER_HOME='<workspace>\.analysis\build-probe\.gradle-home'
$env:ANDROID_USER_HOME='<workspace>\.tools\android-sdk\.android-user'
Set-Location '<repo>'

# 编译校验
& '..\.tools\android-sdk\gradle-8.11.1\bin\gradle.bat' --no-daemon --no-watch-fs --console=plain :app:compileDebugKotlin

# 单元测试（不含实时站点）
& '..\.tools\android-sdk\gradle-8.11.1\bin\gradle.bat' --no-daemon --no-watch-fs --console=plain :app:testDebugUnitTest

# 实时站点解析测试（只读、公开 Non-H；需要代理）
# 环境变量不算 Gradle 输入，必须加 --rerun-tasks 才会真正重跑
$env:EH_LIVE_TEST='1'
& '..\.tools\android-sdk\gradle-8.11.1\bin\gradle.bat' --no-daemon --no-watch-fs --console=plain :app:testDebugUnitTest --rerun-tasks

# 1.0.7、1.1、1.1.1 与 1.1.2 轮次：代理 7897 不可用、e-hentai.org 直连超时，实时测试未运行（5 个跳过）。
# 若网络可直连站点，可设 LIVE_PROXY_HOST=none 让 LiveSiteTest 不设代理：
# $env:LIVE_PROXY_HOST='none'

# APK（debug + 签名 release）
Remove-Item Env:EH_LIVE_TEST -ErrorAction SilentlyContinue
& '..\.tools\android-sdk\gradle-8.11.1\bin\gradle.bat' --no-daemon --no-watch-fs --console=plain :app:assembleDebug :app:assembleRelease

# 交付到 dist/ 时统一按应用名 EH Acg 命名（不再用 eh-gallery 前缀）：
# Copy-Item app\build\outputs\apk\release\app-release.apk 'dist\EH Acg-1.1.2-release.apk' -Force
# Copy-Item app\build\outputs\apk\debug\app-debug.apk 'dist\EH Acg-1.1.2-debug.apk' -Force

# Lint
& '..\.tools\android-sdk\gradle-8.11.1\bin\gradle.bat' --no-daemon --no-watch-fs --console=plain :app:lintDebug

# 可选：从 branding/icon-source.png 重新生成各密度图标前景（需要 Pillow）
# 本机把 Pillow wheel 解压到 .analysis\pylibs 后通过 PYTHONPATH 使用：
$env:PYTHONPATH='<workspace>\.analysis\pylibs'
& python -X utf8 'tools\make_icon.py'

# 可选：重新生成中文标签联想数据（EhTagTranslation release -> app/src/main/assets/tags_zh.tsv）
# 需要网络访问 GitHub；本机通过代理，或先用 --input 指定本地 db.text.json.gz
# 1.0.7 / 1.1 / 1.1.1 / 1.1.2 轮次未重新生成标签库（沿用 1.0.6 数据）
& python -X utf8 'tools\build_tag_db.py' --proxy http://<local-proxy>
```

说明：
- 项目 `local.properties` 记录 `sdk.dir=.../.tools/android-sdk`（不提交）。
- 首次 Gradle 构建约 1–3 分钟；后续增量 30–60 秒。依赖已预热到上面的 `GRADLE_USER_HOME` 缓存（约 0.9 GB）。
- 不设置 `GRADLE_USER_HOME` 时，本机沙盒曾出现 `native-platform.dll` 加载失败；设置到工作区后正常。
- 不设置 `ANDROID_USER_HOME` 时，AGP 会尝试写 `<user>\.android` 并在某些步骤失败（构建日志中会有 analytics 警告）；设置后正常。
- Wrapper：`gradlew.bat` / `gradlew` 已由 Gradle 8.11.1 生成。未在本机用 wrapper 实际下载发行包（直接使用已安装的 Gradle 二进制）；普通网络环境下 wrapper 可直接使用。

## 3. 实测结果

最终结果（1.1.2，versionCode 12；对应 build4 最终包）：

| 步骤 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | 成功（1.1.2 多次：build1 / build2 / build3 / build4；最终通过） |
| `:app:testDebugUnitTest`（普通，不设 `EH_LIVE_TEST`） | 成功；**168 个单元测试通过**（1.1.1 的 141 个 + 1.1.2 新增 27 个：`SearchCollapseTest` 5、`TagFilterSelectionTest` 2、`SearchSortTest` 5、`SearchDedupeTest` 8、`DisplayNameTest` 3、`ProfileParserTest` 2、`ProfileFallbackTest` 2），5 个实时测试被跳过，0 失败；合计 **173 个测试** |
| `:app:testDebugUnitTest`（`EH_LIVE_TEST=1`，`--rerun-tasks`） | **1.1.2 本轮未运行**：代理 7897 关闭、直连 e-hentai.org 超时（`WinError 10060`），5 个实时测试全部跳过；1.0.6 轮次为 39 单元 + 5 实时 = 44 个全部通过 |
| `:app:assembleDebug` | 成功；`app/build/outputs/apk/debug/app-debug.apk`（versionName `1.1.2-debug`，20,769,309 字节） |
| `:app:assembleRelease` | 成功；`app/build/outputs/apk/release/app-release.apk`（versionName `1.1.2`，13,814,315 字节）；v2 签名证书 `CN=EH Gallery, OU=Personal, O=EH Gallery, C=CN` |
| `:app:lintDebug` | 成功；**0 Error / 30 Warning / 2 Information**（Warning：依赖/AGP 更新提示 24 条、`ModifierParameter` 2、`DataExtractionRules` 1、`ObsoleteSdkInt` 1、`MonochromeLauncherIcon` 2；Information：`AutoboxingStateCreation` 2；均非阻断） |
| 最终整包命令 | `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` 成功（最终构建，1m48s；日志 `.analysis/eh-1.1.2-build4.log`；lint 报告 07:03 生成，build4 的 lintReportDebug 为 UP-TO-DATE、结果不变） |

1.1.2 构建过程（供复现）：
- **build1**：整包全绿（165 = 160 单元 + 5 跳过；lint 0/30/2；日志 `.analysis/eh-1.1.2-build1.log`）。含合并后的 1.1.1 测试版内容 + 本轮新增：跟手折叠/自动弹键盘、内联高频标签面板与方案 B、未登录推荐提示、EH 账号标识、登录用户名显示、搜索结果排序、历史 5 条目/1.1.2 公告。
- **build2**：按用户截图反馈把收藏面板收藏夹选项改为整行大卡片（`FavoriteSheet.kt`：≥56dp、行间 6dp、选中高亮+Check、头部“已选：…”）+ 把注册并入 EH 账号条目、新增“收藏面板更易点按”公告/历史；整包全绿（`.analysis/eh-1.1.2-build2.log`），测试/lint 数量不变。
- **build3**：reviewer 高/中风险修复 + 用户新提示“刷新不要太快”。
  1. 用户名账号隔离：`EhRepository` 增 `authEpoch`（`AtomicLong`）+ `sessionLock` + `displayNameTrust`（0 输入回退/无、1 通用 DOM、2 可信捕获/登录响应、3 profile）；`login` 入口/失败、`completeWebLogin`、`onSignedIn`、`logout` 自增 epoch；`refreshProfileInBackground`/`refreshProfileNow` 发起时捕获 epoch、回写前在锁内校验 `epoch == currentSessionEpoch() && hasSignedIn()`（profile 写 trust=3），`refreshProfileNow` 失败/过期返回 null；`completeWebLogin(cookieHeaders, displayName=null, displayNameTrust=2)` 无论是否捕获到名字都**显式覆盖**（空名清旧名）；`rememberDisplayName(name, expectedEpoch=null, trust=1)` 锁内校验已登录、epoch 匹配、`trust >= displayNameTrust` 才写；`refreshAuth` 未登录时二次确认后清名/trust。
  2. `USERNAME_JS` 可信来源（“You are now logged in as:”/`#profilename`）返回 `T:`，`#userlinks` 的 showuser/通用链接返回 `U:`，两者都过滤 `My Profile`/`View New Posts`/`Sign Out` 等导航词与 `act=` 等操作链接；`WebLoginViewModel` 解析前缀、维护 `capturedUsername`/`capturedTrust`/`sessionEpoch`，捕获早/中/晚统一 `rememberDisplayName(name, expectedEpoch = sessionEpoch, trust)`（去掉“已有名字就跳过”守卫：低可信可被更可信纠正、profile 名不被覆盖、旧账号迟到回调被 epoch 忽略）；`LoginScreen` 空名新增“重新获取用户名”重试（与设置账号卡一致）。
  3. 搜索：紧凑栏 Tune 仅在 `isRecommendationHome && recBatch != null` 时 toggle 内联面板，推荐首页 `batch == null`（生成中/失败/取消）回退 `showFilters = true` 打开原筛选；全高 `SearchHeader` 的 Tune 仍打开原筛选（加注释）；`onHomeResumed` 的 FALLBACK 分支若 `settings.enabled && loggedIn && (needsLogin || fallbackFavoritesRevision == null || favoritesRevision 变化)` 直接 `enterRecommendationHome(settings)`；`expandHeader(focusSearch=true)` 以 `onFocusChanged` 实际焦点状态判定，失败/异常等一帧重试一次（最多 2 次；Compose 1.7.6 的 `requestFocus()` 返回 Unit）。
  4. 刷新提示（用户新要求）：`RecommendationRefreshWarningCard`（设置 → 推荐子页，`errorContainer` 圆角卡 + `Icons.Outlined.Warning`，标题“刷新不要太快”）+ Guide“刷新与缓存”提醒；`RecommendationFeed` 头部常驻 Info 提示“请勿频繁刷新：推荐生成会读取收藏页并搜索多个标签，刷新太快可能触发站点临时封禁（建议间隔数分钟以上）。”；`RecommendationLogic.RECOMMENDATION_REFRESH_COOLDOWN_MS = 180_000L`；`SearchViewModel` 记录 `lastRecommendationRefreshAtMs`（不持久化），手动刷新/重新生成/重试生成在距上次不足 3 分钟时先置 `recommendationRefreshConfirmation` 发确认框（“刷新不要太快”，正文含 `temporarily banned` / `opening pages too fast`，“仍要刷新”继续并更新时间，“取消”不发请求）；换一批/自动生成/24h 自动刷新/设置变更不弹不计时。
  5. 整包通过（165 = 160 单元 + 5 跳过，0 失败；lint 0/30/2；日志 `.analysis/eh-1.1.2-build3.log`）。
- **build4（最终）**：用户新需求“搜索内容自动合并、隐藏多语种重复结果”。① 新增 `ui/search/SearchDedupe.kt`（纯 JVM）：`SearchDedupeResult(items, hiddenCount)`、`dedupeSearchItems`（保序先到先留、不改输入；同 gid 隐藏；否则 `searchDedupeTitleKey` 非空且 pages 严格相等才合并；不靠 tags/uploader/rating/模糊相似度）、`searchDedupeTitleKey`（NFKC+小写；开头连续括号组的作者/社团前缀保留；其余 `[]`/`【】` 组移除、普通 `()` 内容保留；ASCII 语言/版本标记按 token、CJK 标记按子串长优先移除（中文/汉化/漢化/中国翻訳/中国語/繁體中文/簡體中文/中文字幕/英文/日文/韩文/日本語/英語/無修正/無碼/dl版/サンプル 等）；裸 `版/翻譯/翻译/翻訳` 后缀丢弃；全括标题兜底；key<2 返回空）。② `SearchScreen.SearchResults`：排序后 `remember(sortedItems){ dedupeSearchItems(sortedItems) }`，列表用去重后 `displayItems`；排序菜单小字 hidden>0 时追加“· 已自动合并隐藏 M 条重复”；结果头部下方 hidden>0 时显示 Info 提示“已自动合并隐藏 N 条重复结果（同作品多语种）”；footer“共 X 部”用去重后展示数；`state.items`/`totalCount`/`shouldLoadMore`/加载更多/历史/criteria 不变；切换排序保留该排序下第一条、加载更多自动重算；仅显示层、不持久化、新搜索重置。③ 新增 `SearchDedupeTest` **8**（`sameGidIsHiddenEvenWhenTitleAndPagesDiffer`、`commonLanguageVersionAndTranslatorVariantsMergeKeepingFirst`、`sameTitleWithDifferentPageCountsDoesNotMerge`、`differentTitlesWithSamePagesAndTagsDoNotMerge`、`differentLeadingAuthorPrefixesDoNotMerge`、`fullyBracketedTitlesUseBracketAwareFallbackAndMerge`、`emptySingleAndInputListAreSafe`、`preservesOrderHiddenCountAndAppliesNormalizationRules`）。④ 整包全绿（**173 = 168 单元 + 5 跳过，0 失败**；lint 0/30/2；日志 `.analysis/eh-1.1.2-build4.log`），为最终交付包。
- 实时站点测试本轮仍跳过（代理关闭、直连超时）；测试新增 8 个（`SearchDedupeTest`），刷新提示/epoch/trust/WebLoginViewModel 时序仍无新增 JVM 测试（见风险）。

APK 核对：
- `aapt2 dump badging`：release 为 `package: com.ehgallery.app`、`versionCode=12`、`versionName=1.1.2`、`application-label='EH Acg'`；debug 为 `package: com.ehgallery.app.debug`、`versionCode=12`、`versionName=1.1.2-debug`、`application-label='EH Acg Debug'`；minSdk=26、targetSdk=35；权限仅 `INTERNET`、`ACCESS_NETWORK_STATE`（以及 AndroidX 自动生成的 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`）。
- `apksigner verify`：release 通过校验，v2 签名方案；证书 SHA-256 `cf346f26dbd9a929e6ec908abe4f4ba69c193d63d83ea7b4a36e8c109ff847be`，与 1.0.0–1.1/1.1.1 相同，可直接覆盖安装 1.0.0–1.1（含 versionCode 10/11 的 1.1.1 测试包）。
- APK 为 universal，含 `arm64-v8a / armeabi-v7a / x86_64 / x86`。
- 交付 APK 在 `dist/`，统一以应用名 **EH Acg** 命名：`EH Acg-1.1.2-release.apk`（13,814,315 字节 = 13.17 MB，SHA-256 `F33A17DC934F5BD7360E20272E3E8C514622116CBA8CE8336A5C11D7B5F2FE0B`）、`EH Acg-1.1.2-debug.apk`（20,769,309 字节 = 19.81 MB，SHA-256 `A23465477F491004657AF7AD9EBA1751C527E51A79AA3CB9E85AFF68A27FDCEB`）。此前 1.1.1 交付物（`EH Acg-1.1.1-*.apk`）已从 `dist` 移除；当前 `dist` 中仅这 2 个 1.1.2 文件；`EH Acg-1.1.2-*.apk` 与 build3 产物哈希一致。后续版本沿用 `EH Acg-<versionName>-release.apk` / `EH Acg-<versionName>-debug.apk`，不再使用 `eh-gallery-` 文件名前缀。
- 图标未改（沿用 1.0.5 铺满自适应版）；`badging` 的 `application-icon-{160,240,320,480,640,65534}` 仍指向自适应 XML `res/BW.xml`。
- 标签库：release APK 含 `assets/tags_zh.tsv`（1,569,995 字节，sha256 `930a97f992b6611e0b169b820514b7f7ce603e58dcd4b1716f52c535b7c3797e`，与源文件一致）；`TagTranslationIndexTest` 7 个全部通过。
- 1.1.2 dex 核对：release 的 dex 中确认存在 `ui/search/SearchCollapseKt`、`TagFilterChipsKt`、`SearchSortKt`、`data/DisplayNameKt`、`ui/UpdateHistory`、`ui/WhatsNewDialogKt`、`ui/search/RecommendationLogicKt`、`ui/gallery/FavoriteSheetKt`、`ui/login/WebLoginViewModel` 等；1.1 已有推荐/阅读器/历史/下载/`coil-gif` 类仍在。
- 测试分类：`RecommendationEngineTest` 30、`RecommendationCacheTest` 9、`RecommendationLogicTest` 22、`ParserTests` 16、`ReaderStartPageTest` 11、`DownloadManagerTest` 7、`DownloadStoreTest` 5、`ReaderOfflineNoticeTest` 5、`SearchCollapseTest` 5、`SearchSortTest` 5、`RecommendationUrlsTest` 4、`ReaderSettingsTest` 3、`ReaderPrefetchTest` 3、`DiagnosticExplanationsTest` 3、`DiagnosticClassifierTest` 3、`SearchQueryBuilderTest` 9、`SearchThrottleTest` 2、`HistoryTimeTest` 2、`TagTranslationIndexTest` 7、`SearchDedupeTest` 8、`DisplayNameTest` 3、`ProfileParserTest` 2、`ProfileFallbackTest` 2、`TagFilterSelectionTest` 2 等（合计 168 单元 + `LiveSiteTest` 5 跳过 = 173）。
- 未做真机验证：1.1.2 全部新 UI/交互（跟手折叠手感/无空白/fling 不收起、FocusRequester 自动弹键盘/重试、内联面板与方案 B 配色/间距、未登录提示与登录后进入推荐、EH 标识、登录页/账号卡用户名三态与重试、WebView T:/U: 捕获与迟到纠正、资料页/UID 备用、收藏面板整行卡片、排序 DropdownMenu、设置“刷新不要太快”提示卡/推荐流提示/3 分钟确认框、历史 5 条目/公告 10 条）只做了编译、JVM 单元测试与静态核对；真实账号 DOM/Cloudflare、账号切换竞态、刷新频率/限流等均需真机/真实账号验收。

## 4. 模拟器/真机结论

- **无可用模拟器**：CPU 虚拟化固件（`PF_VIRT_FIRMWARE_ENABLED`）为 False，HvHost 未运行，无 WHPX/AEHD；x86_64 镜像无法加速，ARM 镜像以纯软件方式运行不具备可用性，因此没有安装模拟器/系统镜像。
- **无真机/adb**：`platform-tools` 已随 SDK 安装，但 `adb` 不在 PATH，且其依赖 `<user>\.android` 的写入在本机沙盒不可用；未能枚举/连接真机。
- 结论：本次交付**未做真机运行、点击、截图或真实账号登录/收藏写入验证**；1.1.2 的全部新增/修复功能只做了编译、JVM 单元测试与静态核对，1.1/1.0.x 的真机项同样未完成。真实账号与真机验收清单见 `docs/real-account-checklist.md`（1.1.2 见第 11 节 A–K；1.1 见第 9 节 A–H；1.1.1 见第 10 节，已合并测试版）；**1.1.2 轮次的只读实时站点解析测试因网络环境未运行（5 个跳过）**。

## 5. 调研/构建过程中遇到并解决的问题（供维护参考）

1. **AGP/Gradle 版本**：先用最小探测工程验证 AGP 8.7.3 + Kotlin 2.0.21 + Compose BOM 2024.12.01 + Gradle 8.11.1 + compileSdk 35 可编译；探测工程首次构建时因代理 TLS 握手偶发失败，在 Gradle 用户目录加下载重试/退避参数后成功。
2. **probe 工程的 Build-Tools 34 自动安装**：本项目在 `app/build.gradle.kts` 显式固定 `buildToolsVersion = "35.0.0"`，避免再次触发下载。
3. **TLS/代理**：应用代码完全不读取上述代理参数；测试/调研通过 `LIVE_PROXY_*` 或 Python 代理脚本显式使用。正式 APK 依赖手机系统网络。
4. **登录环境**：当前出口访问 `forums.e-hentai.org` 登录页/接口会收到 Cloudflare challenge；WebView 兜底使用 WebView 自身完成挑战，原生失败时提示切换网页登录。详见 `docs/eh-api-notes.md` §5。
5. **只读测试不写站点**：实时测试只访问公开 Non-H 的搜索、标签搜索（`artist:koizumi` + Non-H 过滤）、详情、阅读页与图片；没有登录、没有发起收藏或其他写请求。
6. **1.0.1 导航栈核对**：用 `navigation-runtime-2.8.5` / `navigation-common-2.8.5` 源码确认两件事：`popUpTo(...){saveState=true}` + `restoreState=true` 会在搜索 Tab 下压有画廊/标签搜索页时保存整个子栈；查询参数会经 `Uri.decode` 解码后再作为 `String` 参数传入。因此“搜索”Tab 与历史页“重新搜索”改为 `popBackStack(SEARCH, false)`，始终回到搜索根页面。（核对用的 sources jar 在 `.analysis/`，不属于交付物。）
7. **图标生成（1.0.2 → 1.0.3 → 1.0.4 → 1.0.5）**：1.0.2 用 1254×1254 带粉色圆角徽章底的源图做自适应图标（72dp 居中 + 粉色渐变外圈）。1.0.3 改为 1254×1254 透明整幅插画 + 透明自适应背景（`@android:color/transparent`，66dp 居中）。1.0.4 因 MIUI 把透明自适应背景显示成黑色，按用户参考改回传统 PNG 图标（10 张 PNG：方形徽章 + 圆形裁切，48…192 px）。**1.0.5 因 MIUI 对传统 PNG 图标缩放偏小、用户又提供了裁得更紧的 1175×1125 圆角徽章新图**：恢复自适应图标，背景用不透明粉色渐变（`drawable/ic_launcher_background.xml`，`#FC72A8 → #F04688`，取自新图边缘），前景为新图按高 72dp 铺满可见视口（宽约 75.2dp，左右各裁约 1.6dp）居中；透明圆角处露出同色背景，徽章填满桌面遮罩。`branding/icon-source.png` 现为 1175×1125 新图（sha256 `b0947e67…d775a`，圆角外透明）；1.0.3 透明整幅插画保留在 `branding/alternate-transparent-illustration.png`（不用于图标）。`tools/make_icon.py` 同时生成自适应前景 PNG（108/162/216/324/432 px）与回退 PNG（方形=居中裁方、圆形=圆形裁切，48…192 px）。预览在 `.analysis/icon-preview/v5-final-{squircle,circle}-{light,dark}.png`、`v5-newart-sheet.png`，不属于交付物。本机 Pillow：`pip install` 因沙盒不允许写系统 Temp 失败（设置 TMP/TEMP 到工作区后仍失败），改为从 PyPI 下载 `pillow-13.0.0-cp313-cp313-win_amd64.whl` 解压到 `.analysis/pylibs` 后使用。
8. **1.0.2 移除启动确认页**：删除 `ui/AgeGateScreen.kt`，`MainActivity` 直接显示 `AppRoot`，`AppPreferences` 删除 `ageConfirmed`/`setAgeConfirmed`/`KEY_AGE_CONFIRMED`；旧版本已写入的 `age_confirmed` 键不再读取（无害残留）。启动流程不再依赖该状态，主题直接按用户设置/系统决定。
9. **1.0.3 连接诊断增强**：新增 `EhException.RateLimited`；`ParserUtils.detectError` 识别 `opening pages too fast` / `searching too fast` / `temporarily banned` / `excessive pageloads` 等限流/封禁页并抛 `RateLimited`（不再落入泛化的 `.d p` 错误或“解析失败”）；`SearchParser` 移除重复的搜索过快判断。新增 `data/net/DiagnosticClassifier.kt`（DNS / 超时 / 无法连接 / TLS / 断线 / Cloudflare / 登录页 / HTTP 401/403/429/5xx/其他 / 限流页 / 解析失败 / 站点提示 / 封面非图片 / 未知；并定义可重试的瞬态类别）与 `core/DiagnosticExplanations.kt`（每类“含义 + 解决办法”）。`EhApi.diagnose()` 对站点请求与封面探测做失败分类，并对瞬态失败（DNS/超时/连接/TLS/断线/5xx）自动重试 1 次；站点重试仍走 3 秒节流，封面重试间隔 800ms；Cloudflare、403、429、限流页不重试。`ConnectionDiagnostic` 新增 `siteIssue` / `coverIssue` / `siteRetried`。设置页在诊断结果下显示“含义 + 解决办法”卡片，并新增可展开的“诊断说明：含义、常见原因与解决办法”（测什么、常见原因、浏览器对照、提示文字对照）。测试新增：`ParserTests` +3（限流页 2、普通站点错误页 1）、`DiagnosticClassifierTest` 3、`DiagnosticExplanationsTest` 3；共 33 单元 + 5 实时 = 38 个测试全部通过。
10. **1.0.4 黑底图标问题**：1.0.3 的自适应图标背景层为透明；用户桌面把透明自适应背景渲染为黑色，导致图标黑底。按用户提供的参考（传统 PNG 图标方案）停用自适应图标：移除 `mipmap-anydpi-v26`，把带粉色圆角徽章底的原插画以 48/72/96/144/192 px 的 `ic_launcher.png` / `ic_launcher_round.png` 放入五个 `mipmap-*` 目录。注意：桌面可能缓存旧图标，升级后若未刷新，需要重启启动器/手机，必要时卸载重装（会清除 App 本地数据）；不同桌面也可能给传统图标加白底/圆角/圆形处理，属桌面行为。
11. **1.0.5 图标偏小问题**：1.0.4 的传统 PNG 图标在 MIUI 上被显示得比其他应用小（用户截图确认），参考建议改为“铺满的自适应图标”。1.0.5 恢复自适应图标，但背景改为**不透明粉色渐变**（避免 1.0.3 的透明自适应背景变黑），前景为新提供的 1175×1125 圆角徽章图、按高 72dp 铺满可见视口居中，使徽章填满整个遮罩（不再是四周留白的 72dp 方块）；同时重新生成传统回退 PNG。桌面若缓存旧图标，升级后需重启启动器/手机。
12. **1.0.6 阅读器标题与状态栏重叠**：图库/阅读器在沉浸模式里通过 `WindowInsetsControllerCompat` 隐藏系统栏；隐藏期间 Compose 的 `WindowInsets.statusBars` / `navigationBars` 为 0，`statusBarsPadding()` 得到 0，导致点按显示 chrome 时标题/页码栏瞬间（或持续）叠在状态栏图标上。修复：在 `ReaderRoute` 用 `remember { mutableIntStateOf(...) }` 记录系统栏可见时测到的 `statusBars.top` / `navigationBars.bottom`（`LaunchedEffect` 只增不减），顶部标题栏、底部控制栏、加载/错误页返回键都改用该稳定留白，不再依赖会变 0 的 `statusBarsPadding()` / `navigationBarsPadding()`。真机上待验收（无设备）。
13. **1.0.6 中文标签联想**：数据来自 EhTagTranslation/Database release `v7.30812.1` 的 `db.text.json.gz`（CC BY-NC-SA 3.0 CN）。本机通过代理直接下载该 gz 到 `.analysis/tagdb/`，`tools/build_tag_db.py --input .analysis/tagdb/db.text.json.gz` 生成 `app/src/main/assets/tags_zh.tsv`（排除 rows/reclass；45,275 条、11 个命名空间；1,569,995 字节；文件头记录来源/版本/许可）。解析/匹配为纯 Kotlin 的 `data/tag/TagTranslationIndex`（精确 > 前缀 > 包含；命名空间优先级；大小写/空白归一；`exact` 支持中文名、英文名、`ns:name`），`TagTranslationStore` 首次输入时懒加载；`SearchViewModel` 新增 `tagSuggestions` 状态、`onFieldChange` 防抖式取消旧查询、`selectTagSuggestion`（保留非文本筛选、清空关键词/标题/作者/旧标签、写历史）、`submitKeyword` 先查精确标签再决定标签搜索或关键词搜索；`SearchScreen` 在搜索框下方显示最多 6 条建议（底部标注许可）。新增 `TagTranslationIndexTest` 6 个测试（含真实打包数据校验）。搜索框占位文字改为“搜索标题、关键词或中文标签”。
14. **1.0.7 新功能实现记录**：
    - 阅读器内收藏：`ReaderViewModel` 复用 `FavoriteSheetUiState`、`FavoriteSheet` 与 `EhApi.MAX_FAVORITE_NOTE_BYTES`；`ReaderEvent`（`Message` / `MessageAndOpenLogin`）驱动阅读器 Snackbar 与跳登录；收藏成功后写回站点收藏缓存并 bump `favoritesRevision`；`GalleryDetailViewModel` 监听 `favoritesRevision.drop(1)`，用新增的 `EhRepository.cachedGalleryDetail` 更新详情（`sheet.busy` 时跳过），返回详情自动同步。未登录点红心走 `onOpenLogin` 导航到登录页。
    - 可调预加载：`ReaderSettings.preloadCount` 默认 10、常量 0/30、`clampPreloadCount`；`AppPreferences` 读写钳制并兼容旧 JSON；设置页 Slider（0–30、steps=29）；`ReaderPrefetch.shouldPrefetchImage` 纯函数；`ReaderViewModel` 紧邻页（+1、+2、−1）先取、其余 offset 3..preload 在初始 300ms 后每批 2 页（批间 120ms）取页数据并由 `prefetchImage` 并发取图；监听 `prefs.readerSettings.preloadCount` 变化重排；0 时仅当前页。新增 `ReaderSettingsTest` 3 + `ReaderPrefetchTest` 3 = 6 个单测。
    - 纵向整体缩放：`ReaderVerticalPageItem` 以 `requiredWidth(viewportWidth * zoom)` 布局、高度按页面 `width/height` 比例（未知时 0.72 估算）；`VerticalReader` 用 `awaitEachGesture`（Initial pass）计算 zoom 1–4x 与 panX，双击 1x↔2.2x，放大后水平拖动平移、垂直滚动不消费交给 `LazyColumn`；`PagedReader` 保留旧单页缩放。
    - 复制标题：详情页原文/日文标题旁 `IconButton(Icons.Outlined.ContentCopy)` → `LocalClipboardManager.setText(AnnotatedString(...))` + Snackbar。
    - GIF：`coil-gif:2.7.0`；`EhHttp.createImageLoader` 在 API 28+ 注册 `ImageDecoderDecoder.Factory()`、26–27 注册 `GifDecoder.Factory()`（实际类名以 AAR 核对为 `ImageDecoderDecoder`，不是 `AnimatedImageDecoder`）。
    - 拖动页码：`ReaderBottomChrome` 用 `sliderValue` 与 `dragging` 在 Slider 上方显示琥珀色“跳转到第 N 页 / 共 M 页 · 松手跳转”，`onValueChangeFinished` 才 `onPageJump`。
    - 更新公告：`WhatsNewDialog` + `AppPreferences.lastSeenAnnouncementVersion`（键 `announcement_version`）；`MainActivity` 在 `seen != BuildConfig.VERSION_NAME` 时显示，关闭（知道了/返回/点外）写入当前版本名；每版仅一次，无手动重看入口。
15. **1.0.7 环境变化（代理关闭）**：本轮开始时 `<local-proxy>` 已不可连接（无代理进程），Gradle 下载 `coil-gif` 失败；确认直连 Maven Central / GitHub 可用后，注释 `GRADLE_USER_HOME/gradle.properties` 的 4 行代理配置（原文件备份 `gradle.properties.proxy-backup`）再构建成功。`LiveSiteTest` 新增 `LIVE_PROXY_HOST=none` 直连开关，但 e-hentai.org 直连超时（`WinError 10060`），故 1.0.7 的 5 个实时测试本轮跳过未运行；1.0.6 轮次同组曾全部通过。代理恢复后：还原 `gradle.properties.proxy-backup`，设置 `EH_LIVE_TEST=1`（默认 <local-proxy>）并加 `--rerun-tasks` 重跑即可。
16. **1.0.7 追加：下载/离线缓存与回看重载修复（用户后加需求）**：
    - 现象与根因：用户反馈长画廊“看完下面回到上面要重新加载”。Coil 默认 `respectCacheHeaders(true)`，而图片服务器可能返回 `no-store/max-age=0` 一类响应头，导致看过的图不写入磁盘缓存；内存缓存（原 25%）淘汰后回看只能重新下载。修复：`EhHttp.createImageLoader` 增加 `.respectCacheHeaders(false)`（强制落盘）、`.memoryCache maxSizePercent(0.30)`、`.diskCache maxSizeBytes(512MB)`；`ReaderViewModel.prefetchAheadJob` 不再对已 `Ready` 的页反复 `prefetchImage`（之前每停一页会对窗口内 Ready 页重复入队，造成冗余解码/缓存抖动）。
    - 离线下载：新增 `data/download/DownloadStore.kt`（`filesDir/downloads/<gid>_<safeToken>/pages/` + `meta.json`；原图字节保留 GIF/WebP；`.tmp` 原子重命名；按魔数识别扩展名；启动过滤缺失/空文件；`localImagePath/delete/deleteAll/dirSize`）与 `data/download/DownloadManager.kt`（`states: StateFlow<Map<String, GalleryDownloadState>>`，键 `"$gid/$token"`；`start/cancel/delete/deleteAll`；顺序逐页下载、每页最多 2 次尝试、页间 300ms、失败不中断；generation+锁防止旧任务覆盖/复活已删 meta）。`EhApi.galleryImage(url)` 下载原始字节（非 HTML、≤96MB、429/非 2xx 异常）。`EhRepository` 暴露 `downloads/downloadState/startDownload/cancelDownload/deleteDownload/deleteAllDownloads/downloadMeta/localPagePath`，并以 lambda 注入 `DownloadManager` 便于单测。
    - 阅读器：`PageUiState.Ready(page, localPath)`、`ReaderUiState.offline`；`loadDetail` 成功后 `applyLocalDownloadedPages()`；详情失败但本地有下载时 `loadOfflineDownload(meta)`（标题、总页数、离线标记、起始页优先本地）；`ensurePageLoaded` 优先本地文件（force 时走网络）；`ReaderPage` 以 `File` 作为 Coil 模型。`ReaderTopChrome` 显示“离线”，菜单新增下载/继续下载/取消下载/删除下载项；提示 Toast 后跳登录（避免 Snackbar 随路由消失）。
    - UI 与设置：`GalleryDetailScreen` 新增 `DownloadCard`（下载全部/进度/取消/继续/删除+确认）；`GalleryDetailViewModel` 新增下载方法、`pendingForceReload` 排队与 revision 合并；`Settings` 存储区新增离线下载汇总与“全部删除”确认（`SettingsViewModel.deleteAllDownloads`，不清除离线下载的“清除图片缓存”仍保留）。
    - 测试：新增 `DownloadStoreTest` 5 个、`DownloadManagerTest` 4 个，共 54 个单元测试（+5 实时跳过 = 59），0 失败。**过程中测试发现并修复**：`DownloadStore.writePage` 清理旧文件时误删正在写入的 `.tmp`，导致所有下载失败；已排除 `.tmp` 并加回归断言。
    - 评审（reviewer 只读审查）修复汇总（同轮）：阅读器登录后 favorite 刷新失败重试 + editor 优先（`favoriteStale`）；`EhRepository.getGalleryDetail`/`GalleryDetailViewModel.load` 按 revision 合并、登录态中途变化重取；`GalleryDetailViewModel` 强制刷新排队；纵向放大手势从全屏 Box 移到 `LazyColumn`，避免拖 Slider 被 panX 抢走；视口宽度变化重新 clamp panX；`scrubbing`/收藏面板打开时推迟自动隐藏；预加载滑块去掉旧值比较守卫；`WhatsNewDialog` 版本号去掉 `-debug` 后缀；`ReaderViewModel` 旧注释同步修正。以上均为代码/单测/静态核对，未真机验证。
17. **1.1 推荐数据层/引擎（新增）**：
    - `data/recommendation/RecommendationModels.kt`：`RecommendationSettings(enabled=false, chineseOnly=false, allowAi=true, minRating=0)`；`RecommendationTag`/`RecommendedGallery`/`RecommendationBatch`/`RecommendationResult`（`Success`/`NotLoggedIn`/`NoFavorites`/`Failure`，均 `@Serializable`）。
    - `RecommendationEngine.kt`：`TasteProfile`/`FavoriteSample`；`RecommendationEngine`（`SAMPLE_LIMIT=30`、`TOP_TAGS_LIMIT=12`、`MAX_SEEDS=5`、`MAX_SEEDS_PER_NAMESPACE=2`、`MAX_ITEMS=120`；命名空间权重、覆盖率≥0.7 泛标签 ×0.6（高特异性除外）、`other:ai generated` 标签不计数/不加权/不种子/不计分、`language` 只过滤、reclass/temp 忽略；种子按权重/阈值/每命名空间≤2/高特异性保障；候选按画像权重和（同分 rating→gid→title）排序、按 gid 去重并累计 `seedTags`；`chineseOnly` 客户端校验 `language:chinese`、`allowAi=false` 丢弃 AI 候选）；`FavoriteSampler` 最多读 2 页、样本前 30、`allReadGids` 为两页全部去重 gid。
    - `RecommendationCache.kt`：`filesDir/recommendation_cache.json`，`Files.move(ATOMIC_MOVE|REPLACE_EXISTING)`（失败回退 rename/copy），损坏/空/类型不符返回 null，写前剥离 `favoriteNote`。
    - 收藏采样：`EhUrls.recommendationFavorites()` = `/favorites.php?favcat=all&inline_set=fs_f`；`recommendationFavoritesNext()` 仅校验 https e-hentai `/favorites.php`、不注入 `inline_set`；`CookieStore.withTemporaryCookies(mapOf("sl" to "dm_0", "fs" to "f"))` 覆盖采样全程（忽略站点 Set-Cookie、finally 恢复并持久化原值）；普通 `favorites()` 请求与采样共用同一 cookie 互斥；第二页非取消/非登录失败降级为仅用第一页。**风险**：`fs_f`/`sl`/`#unext` 排序与 compact DOM、空收藏页结构、生成耗时/限流均未真机/真账号验证。
    - `EhRepository`：`generateRecommendations`（独立 `appScope.async(Dispatchers.IO)`，新调用取消旧任务；`clearRecommendationCache` 取消在途+递增 epoch；写回在 `recommendationWriteLock` 内再校验 epoch 与登录态，防登出/换账号瞬间旧结果回写）；`cachedRecommendationBatch`、`clearRecommendationCache`、`tagTranslations`；`login()`/`onSignedIn()`/`logout()`/`completeWebLogin()` 清缓存；`knownFavoritedGids`（会话内收藏/取消 gid，登录态变化清空）；`isNetworkOnline()` 委托 `NetworkStatus.isOnline(context)`。
    - 测试：`RecommendationEngineTest` 21、`RecommendationCacheTest` 7、`RecommendationUrlsTest` 4、`ParserTests` +2、`TagTranslationIndexTest` +1。
18. **1.1 阅读器/详情/历史下载/搜索/设置实现记录**：
    - 阅读器纵向继续阅读修复：根因 `VerticalReader` 的 `viewportWidthPx` 初值 0 → 未加载页占位高度 0 → `LazyColumn` 首次测量把初始定位抹成第 0 项并回写历史（旧 `snapshotFlow` 立即 `onSetCurrentPage(0)`）→ 旧 `LaunchedEffect(ui.currentPage,totalPages){scrollToItem}` 再拉回 0，预取也从 0 附近开始。修复：`BoxWithConstraints` 取 `maxWidth`；`LaunchedEffect(listState,totalPages)` 先 `scrollToItem(restorePage)`、成功后才 `initialPositioned=true` 并启动回写；删除旧 `currentPage→scrollToItem`；新增 `jumpToPage`（递增 `jumpId`/`jumpPage`，滑块/上下页/点击分区/RTL 使用），`setCurrentPage` 仅用户滚动回写；`PagedReader` 同样用 `jumpId` 解耦。`ReaderStartPage.resolve/resolveOffline/shouldRecordOfflineStart`；`loadOfflineDownload` 仅在请求页确实已下载时 `recordReading`；首屏预热 220ms→100ms（`PREFETCH_FIRST_DELAY_MS=100`）。
    - 离线：`ReaderRoute(..., offlineDirect)`、`ReaderViewModel(..., offlineDirect)`；`offlineDirect` 且本地 meta 有页时跳过详情请求直接 `loadOfflineDownload(meta, direct=true)`；`loadDetail` 成功后若本地有下载且 `!repository.isNetworkOnline()` 也走 `loadOfflineDownload(meta, direct=false)`；`ReaderOfflineNotice` 生成一次性底部 Snackbar 文案（直入/自动回退/缺页说明）；`ReaderUiState` 新增 `offlineDirect/downloadedCount/jumpId/jumpPage`。
    - 详情：`GalleryDetailScreen` 有历史时“继续阅读 · 第 N 页”→`onRead(-1)`，次级“从头阅读”→`onRead(0)`，无历史“开始阅读”→`onRead(0)`；`loadDetail` 打开即 `recordReading(start)`，故“从头阅读”会把历史更新为第 1 页（已确认口径）；错误页本地有下载时显示“离线阅读（已下载）”按钮与已下载页数（不自动跳）；标签用 `repository.tagTranslations` 本地中文译名，未收录回退英文，点击仍用原 `GalleryTag`；分组标题仅中文。
    - 历史与下载：`HistoryScreen` 重写为“历史与下载 / 阅读记录·下载”，移除 Search 历史 UI/VM/依赖；`DownloadStore`/`DownloadManager` 的 `GalleryDownloadState` 增 `thumbUrl`/`updatedAt`；`NetworkStatus` 用 `NET_CAPABILITY_INTERNET+VALIDATED`；入口规则（有网→详情；无网+下载→`offline=true` reader；无网无下载→页内 Snackbar）；下载段封面/标题/状态/大小/相对时间/进度/取消/继续/删除确认；`DownloadManager.runDownload` catch 在 `meta==null` 时保留失败态（`IDLE`/`PARTIAL`+`error`）并可重试；详情 `DownloadCard` 显示失败/部分错误、“重试下载/继续下载/下载全部”、失败/部分可删除。
    - 搜索首页：`SearchViewModel` 三模式（DISABLED/ACTIVE/FALLBACK）、`RecommendationUiState`（loading/refreshing/batch/minRating/rotationOffset/eligibleCount/displayedItems/canRotate/errorMessage/cacheNotice/tagTranslations）、`onHomeResumed()` + `shouldStartStaleRecommendationRefresh` 自动刷新 attempt key、`enterRecommendationHome`、`refreshRecommendations`、`rotate`、`setMinRating`、`applyRecommendationView`、`recommendationPage(..., excludedGids)`（先排除已读/新收藏，再评分过滤/分页/offset 归一）；`fallbackFavoritesRevision` 收藏变化后从 FALLBACK 重新生成；`NotLoggedIn`/`NoFavorites` 清缓存后回退；`Failure` 保留旧缓存或显示错误+重试；`RecommendationFeed`（说明卡/加载/取消/错误/刷新中/头部摘要/评分 chips/刷新/换一批/高频标签/列表/页脚与三态空态）；`SearchHistoryPanel` 内联在搜索框下方（≤260dp、点击/删除/清空确认）；`SearchRoute` 新增 `onOpenSettings` 并用 `DisposableEffect(LifecycleEventObserver)` 接 `ON_RESUME`。
    - 设置：`SettingsScreen` 在“阅读”后、“网络”前加“推荐”区（总开关默认关/仅中文默认关/AI 默认开+逐项说明+完整 Guide）；`SettingsViewModel` 转发 `recommendSettings` 与三个 setter；Guide“候选与排序”已改为“本次读取到的收藏条目与本地阅读历史会被排除，更早已收藏但本次未读到的作品仍可能出现”。
    - 公告/版本/路由：`WhatsNewDialog` 6 条 1.1 公告；`app/build.gradle.kts` versionCode 9/versionName 1.1；`AppRoot` 接通 Search `onOpenSettings`、History 新入口、GalleryDetail `onOpenOfflineReader`、`reader/{gid}/{token}?page=&offline=`。
19. **1.1 reviewer 只读审查后的修复与保留项**：
    - 已修：① 推荐实时排除已读/新收藏（`knownFavoritedGids`+阅读历史 gid，`recommendationPage(excludedGids)`，空态三态文案）；② NoFavorites 回退后收藏变化经 `favoritesRevision` 在 `ON_RESUME` 自动重新生成；③ 离线部分下载回退不覆盖历史（`shouldRecordOfflineStart`）；④ 缓存详情命中时离线优先（`isNetworkOnline()`）；⑤ 首次下载 meta 前失败保留错误态+详情卡失败/重试/删除；⑥ 推荐缓存写入与清理共用 `recommendationWriteLock` 消除 epoch 竞态；⑦ 摘要高频标签数上限 10 与 UI 一致。
    - 保留为已知限制（写入 README 第 5 节、`docs/ui-contract.md` 已知限制、验收清单 9G/9H）：仅排除采样前 2 页收藏（约 ≤50 gid）；临时 `sl/fs` 为全局 CookieJar 覆盖，采样期间打开收藏页可能等待数秒；下载目录统计/删除在主线程、极大下载可能短暂卡顿，删除与在途写页存在小概率孤儿文件竞态；grid 回退布局不解析 tags（中文/AI 过滤可能失效）；`NetworkStatus` 用 VALIDATED，部分 VPN 可能误判离线；阅读器菜单对部分下载无删除入口；首次下载失败态仅内存（重启消失）；`knownFavoritedGids` 不持久化。
20. **1.1 构建/测试过程问题记录**：
    - 首次整包 `lintDebug` 报 2 条 `SuspiciousIndentation`（`SearchViewModel.kt:954/986`），原因是 lint 采集源码时 search-home 仍在写盘（中间态行 953 附近），并非最终代码问题；其停止编辑后重跑为 0 Error。
    - 测试数演进：118（新测试首跑，`ReaderStartPageTest` 有一处期望 20 应为 19，已修）→ 119（resume 修复后）→ 127（审查修复新增 `ReaderStartPage` 3、`RecommendationLogic` 3、`DownloadManager` 2）。最终 122 单元通过 + 5 实时跳过 = 127，0 失败。
    - `ReaderStartPageTest` 曾把末页断言写成 `resolve(19, …, 20) == 20`（越界），实际正确为 19；测试期望已修正，代码无需改。
21. **1.1 环境变化**：代理 7897 仍关闭、直连 e-hentai.org 超时；构建依赖已缓存/直连 Maven Central 可用，实时测试未运行（5 跳过）。`gradle.properties` 代理注释状态沿用上一轮（备份仍在）。release/debug APK 均由本机 Gradle 8.11.1 + JDK 17 + SDK 35 生成，签名证书未变。
22. **交付命名调整（2026-12-29，按用户要求）**：项目/交付产物统一称 **EH Acg**，dist APK 文件名不再使用 `eh-gallery-` 前缀（改为 `EH Acg-<版本>-release.apk` / `EH Acg-<版本>-debug.apk`）；`settings.gradle.kts` 的 `rootProject.name` 由 `EhGallery` 改为 `EH Acg`；README/验收清单/本文件引用已同步（`dist/EH Acg-1.1-release.apk`、`dist/EH Acg-1.1-debug.apk`），APK 内容与哈希不变。为保持可覆盖安装，源码目录 `eh-gallery/`、`applicationId=com.ehgallery.app`、签名文件 `signing/eh-gallery-release.jks` 与证书未改。
23. **1.1.1 实现记录（搜索滚动/设置改版/历史更新/推荐手动设置/简介卡/标签筛选/注册）**：
    - 搜索滚动收起：`SearchScreen` 根搜索页外层 Column `.statusBarsPadding().nestedScroll(connection)`；`onPostScroll` 以 `consumed.y` 累积 28dp 阈值（dy<0 内容向下滚→收起，dy>0 上拉→展开）；**用户真机反馈后修订为 `if (headerVisible) SearchHeader else CompactSearchTopBar`**（不再用 `AnimatedVisibility`，收起后无空白）：`CompactSearchTopBar` 高 48dp，标题为“为你推荐/搜索/搜索结果”，整行/搜索图标展开完整 `SearchHeader`（保留输入与列表位置），筛选图标（带活动筛选 Badge）先展开再 `showFilters=true` 直接打开筛选面板；**删除根页品牌行（品牌图标/EH Acg/e-hentai.org/头像）**，SearchHeader 顶行仅标签搜索页渲染（返回箭头+“标签搜索/按标签查找画廊”，无头像）；SearchRoute 的 `onOpenLogin` 保留但不再使用（`@Suppress("UNUSED_PARAMETER")`），移除 auth/displayName 收集；pinned=`isTagSearchPage || fieldFocused || showSuggestions || showHistory || showFilters || inputError!=null`；`criteria`/推荐状态变化恢复显示；内容区另挂 `contentFocusClearConnection`，`source==UserInput||Drag` 且 `consumed.y!=0 && fieldFocused` 时 `focusManager.clearFocus()`（不影响头部内联历史列表的独立滚动）；标签搜索页固定。Compose 1.7.6 `NestedScrollSource.Drag` 已废弃、实际拖动源为 `UserInput`（已查字节码）。
    - 设置改版：`SettingsRoute` 根页 `SettingsRootPage`（`SettingsHeader` + 账号卡 + `SettingsNavCard` 7 行导航）与 `SettingsSubPage` 子页（`SettingsPage` 枚举、`pageName` rememberSaveable + `BackHandler` + `key(page)`）；根页摘要实时来自 `themeMode/readerSettings/recommendSettings/downloads/currentVersion`；原各 Section 内容、退出/清下载 AlertDialog、Snackbar、诊断状态保留；切 Tab 再回保留子页（已知行为）；返回根页根列表重建回顶部。未登录账号卡新增“注册账号”（`EhUrls.REGISTER` + `Intent.ACTION_VIEW`，失败 Snackbar）。
    - 推荐新设置：`RecommendationSamplingMode(RECENT/RANDOM)`；`RecommendationSettings` 新字段；`AppPreferences` 新 key `recommend_include_favorited`/`recommend_sample_size`/`recommend_sampling_mode`（clamp 10–50、mode 安全解析）、`recommend_intro_dismissed`、`known_favorited_gids`（JSON Long 数组持久化已知收藏）；`RecommendationBatch` 新字段默认值；`buildBatch(allFavoriteGids)`：`favoritePool=profile.favoriteGids+allFavoriteGids`，includeFavorited=true → `excluded=readingGids-favoritePool`，false → `favoritePool+readingGids+extraExcludeGids`；`FavoriteSampler` MAX_PAGES=4、poolTarget（RECENT=N/RANDOM=max(50,2N)≤100）、uniqueCount、sample(随机/样本上限)、allReadGids=读取池；`EhRepository.sampleFavorites(settings)` 最多 4 页循环、后页失败降级、`buildProfile(sampleSize)`、生成时 `allFavoriteGids = sample.allReadGids + knownFavoritedGids`；`EhRepository` 初始化 known 自 prefs、`saveFavorite` 更新并持久化、`knownFavoritesEpoch` 防旧账号在途写入、`clearKnownFavoritedGids` 清 StateFlow+prefs（login/onSignedIn/completeWebLogin/logout）；`MIN_SAMPLE_FOR_REPEAT_SEEDS` 10→20。设置推荐子页 New：推送已收藏 Switch、样本数量 Slider（草稿值 + onValueChangeFinished 提交）、抽选方式 ChoicePill、Guide 更新。
    - 高频标签筛选/简介卡/历史更新/公告：`RecommendationUiState.tagFilter`（不持久化）；`recommendationPage(..., tagFilter)` 在排除+评分后再按规范化标签过滤；`toggleRecommendationTagFilter/clearRecommendationTagFilter` 只接受 topTags 前 10，切换/清除重置 offset 0，换一批/评分/实时排除保留，新批次重置；`RecommendationPage`/`UiState` 新 `afterExclusionCount`/`afterRatingCount` 与纯函数 `recommendationEmptyReason`（POOL_EMPTY/ALL_EXCLUDED/RATING_FILTERED/TAG_FILTERED），空态按真实原因给按钮；`RecommendationIntroCard` 右上角关闭 + 持久化；`UpdateHistory.kt` **5 个条目**（1.1.1、1.1、1.0.7、1.0.1 – 1.0.6 合并、1.0.0；无图标、当前版本徽标；用户反馈后把 1.0.1–1.0.6 重复内容合并概括）；`WhatsNewDialog` 1.1.1 七条（第 1 条同步为标题栏+移除品牌行）；`RecommendationFeed` FilterChip 可点击/选中/清除筛选/空态；生成/取消/空态文案更新。
    - 测试：`RecommendationEngineTest` 30、`RecommendationCacheTest` 9、`RecommendationLogicTest` 22；总 146（141 单元 + 5 跳过）。`AppPreferences` 新 key、`known_favorited_gids` 持久化、`sampleFavorites` 4 页循环无 JVM 测试（Android 依赖/假 API 未注入），靠静态核对与真机验收。
24. **1.1.1 reviewer 审查修复记录**：
    - 高1：开启推送已收藏时 UI 曾用 `reading - (batch.favoritePoolGids + knownFavoritedGids)` 而引擎只认读取池；修复为生成时 `allFavoriteGids = sample.allReadGids + knownFavoritedGids`，`batch.favoritePoolGids` 含读取池+本机已知收藏，两处规则一致（已知收藏含已读可保留；未收藏已读仍排除；更早未知旧收藏且已读仍按已读排除）。
    - 高2：`knownFavoritedGids` 原仅内存导致重启后刚收藏项在缓存有效期内复现；修复为 `known_favorited_gids` JSON 持久化，重启恢复、登录/登出/换账号清空，`knownFavoritesEpoch` 防旧账号在途收藏写入；生成时并入 `allFavoriteGids`。
    - 中3：搜索框聚焦后若仅按系统返回收键盘，焦点残留导致滚动永不清焦；修复为内容区独立 connection 在用户拖动时 `clearFocus()`（下帧可收起），不把清焦挂在头部内联历史列表路径上。
    - 中5：空态误把“被排除”当“评分过滤”；修复为 `afterExclusionCount`/`afterRatingCount` + `recommendationEmptyReason` 四类原因（池空→全排除→评分→标签）与对应有效按钮；评分+标签同空先提示评分。
    - 中6：样本 10 时旧阈值（≥10 需 count≥2）易无种子；`MIN_SAMPLE_FOR_REPEAT_SEEDS` 改为 20（10–19 可 count=1 作种子；≥20 维持 count≥2），新增测试。
    - 中4（仅文案）：生成/取消/设置/Guide 已注明随机或大样本更久；**保留限制**：采样期间临时 `sl/fs` 全局 CookieJar 覆盖且 `overrideMutex` 跨最多 4 页持有，打开收藏页可能等待约十余秒（未根治）。
    - 保留的旧限制：下载目录统计/删除仍在主线程（仅设置页全部删除走 IO）；`loadFavoriteEditor`/收藏页读取到的已收藏 gid 不写入 known；无 SearchViewModel/Compose/AppPreferences JVM 测试；`known_favorited_gids` 无上限。以上写入 README 第 5 节与验收清单 10J。
25. **1.1.1 交付/环境**：代理 7897 仍关闭、e-hentai.org 直连超时，实时测试未运行（5 跳过）；构建与依赖沿用缓存/直连 Maven Central，Gradle 8.11.1 + JDK 17 + SDK 35。`dist/` 仅保留 `EH Acg-1.1.1-release.apk` 与 `EH Acg-1.1.1-debug.apk`（旧 `EH Acg-1.1-*.apk` 已移除）；release SHA-256 `E729AF728FD4434AC72C8FB28D13D86C619A353358CD87A1F5C6E291A9B4DDF3`、debug `C9F4F4E3AA9D099B3C17C925201E1161EADE6727634E4080C85338D2293C6E15`；签名证书未变，可直接覆盖 1.0.0–1.1（含此前 versionCode 10 的 1.1.1 测试包）。
26. **1.1.1 真机反馈修订（versionCode 10→11）**：用户真机截图指出（1）搜索页收起后上方出现大块空白，应收起为保留标题栏、可随时点开切换筛选；（2）搜索页顶部“EH Acg / e-hentai.org + 头像”品牌行删除；（3）历史更新说明把 1.0.1–1.0.6 合并并概括重复内容（图标更新合为一句）。已按此重做 SearchScreen（48dp CompactSearchTopBar + 直切无动画 + 品牌行/头像删除 + 筛选图标直接打开搜索筛选面板）并合并 UpdateHistory 为 5 条目；`app/build.gradle.kts` versionCode 11，versionName 仍 1.1.1；APK 大小（release 13,781,547 / debug 20,392,982）与哈希更新，legacy build2 的 versionCode 10 被覆盖；146 tests / lint 结果不变。`docs/ui-contract.md`、`docs/real-account-checklist.md`、README 已同步；根搜索页不再有账号头像入口（登录通过其它入口/提示）。

27. **1.1.2 实现记录（跟手折叠/自动键盘/内联标签面板/方案 B/未登录提示/排序/EH 账号与用户名/收藏面板/历史公告）**：
    - 版本与合并：1.1.1 测试版（versionCode 10/11）全部并入 1.1.2；`app/build.gradle.kts` versionCode 12 / versionName 1.1.2；`UpdateHistory` 5 条目（1.1.2 十条、1.1、1.0.7、1.0.1–1.0.6 合并、1.0.0；无图标/日期、当前版本 v1.1.2）；`WhatsNewDialog` 1.1.2 公告 10 条（副标题自动 v1.1.2）；`dist/` 仅 1.1.2 两个 APK。
    - 搜索跟手折叠：`ui/search/SearchCollapse.kt`（`COLLAPSE_ANIMATION_DURATION_MS=220`、`COLLAPSE_SETTLE_THRESHOLD=0.5f`、`collapseFractionAfterScroll`、`collapseSettleTarget`）；`SearchScreen` `collapseFraction` + `CollapsibleSearchHeader`（仅 fraction≈0 时 `onSizeChanged` 用 `wrapContentHeight(unbounded=true)` 记录完整头高，容器高度连续插值到 48dp、`clipToBounds`、紧凑栏/完整头按 fraction 交叉淡入、fraction=1 移除完整头；无 AnimatedVisibility/无空白占位）；`nestedScroll` 的 `onPreScroll` 仅 `UserInput||Drag` 消费、`onPreFling` 0<f<1 时 220ms tween settle 到 0.5 阈值最近端、新拖动取消；`FocusRequester` + `expandHeader(focusSearch=true)`（动画后等帧 → 以 `onFocusChanged` 实际焦点为准，失败再等一帧重试一次）；pinned（聚焦/建议/内联历史/筛选/输入错误/标签页）强制展开；不再因 rotation/评分/tagFilter/batch 自动展开；标签页固定。`SearchCollapseTest` 5。
    - 内联面板/方案 B：`TagFilterChips.kt` 共用 `RecommendationTagFilterFlow`（未选 `surfaceContainerLow`+`outlineVariant`；选中 `secondaryContainer`+`secondary` 边框+`Check`+`onSecondaryContainer`；FlowRow 水平 6dp/垂直 3dp）；`RecommendationInlineTagFilterPanel` 位于标题栏下方 Column 内（非弹层），top10 标签、点标签不关面板；再点 Tune/收起/展开搜索/上拉/离开推荐/mode 非 ACTIVE/batch 空关闭；紧凑栏 Tune 在推荐首页 ACTIVE 且 `batch != null` 时切换面板，否则（含 batch==null）`showFilters=true` 打开原筛选；全高 `SearchHeader` Tune 仍打开原 `SearchFilterSheet`（Badge 仅收起态反映 tagFilter/面板）；`toggleRecommendationTagFilter` 用 `nextRecommendationTagFilter` 实现方案 B（已有筛选→点任意 top10 标签清空；否则选中点击标签；offset=0；换一批/评分/实时排除保留；新批次重置；不持久化）；`TagFilterSelectionTest` 2。
    - 未登录提示：`RecommendationUiState.needsLogin`；`showInactiveHome`（enabled && !loggedIn → FALLBACK+true；否则 DISABLED/false）；`fallbackToDefaultFeed(needsLogin)`（NotLoggedIn→true、NoFavorites→false）；`RecommendationLoginCard`（条件 `isHome && FALLBACK && needsLogin`，标题“推荐功能需要账号登录才可使用”+“去登录”→ `onOpenLogin` + 默认流，无关闭）；`RecommendationIntroCard` 含登录要求；登录后 auth collector 或 `onHomeResumed` 直接 `enterRecommendationHome`（reviewer 中5 修复：`needsLogin || fallbackFavoritesRevision == null || favoritesRevision 变化`）。
    - 搜索排序：`ui/search/SearchSort.kt`（`SearchSortOption` 4 项 + `sortSearchItems` 稳定排序、DEFAULT 原样、0 星/0 页保留、空安全）；`SearchUiState.sort`；`setSearchSort` 仅状态（不联网/不写历史/不持久化、跨新搜索/加载更多保持）；`SearchResults` 删除“已加载 N”，改“排序：{label}”+下箭头 + `DropdownMenu`（顶部小字说明、4 项、当前项 primary+Check、选后回顶）、`remember(items, sort)`、`LaunchedEffect(sort)` 回顶、加载更多自动重排；`SearchSortTest` 5。
    - 用户名与 EH 账号：`data/DisplayName.kt`（`sanitizeDisplayName` NBSP/空白折叠/trim/64、`loginDisplayName`）；`login` 响应名 trust=2、空则回退输入名 trust=0；`completeWebLogin(headers, displayName=null, displayNameTrust=2)` 显式覆盖（空名清旧名）+ `authEpoch++`；`rememberDisplayName(name, expectedEpoch=null, trust=1)` 锁内校验登录/epoch/trust；`refreshProfileInBackground`/`refreshProfileNow` 捕获 epoch 回写校验（profile trust=3），失败/过期返回 null；`currentSessionEpoch()`；`EhApi.fetchProfile` 原 forums 路径 + UID `showuser` 备用（`memberIdForProfileUrl` 纯 ASCII 数字、固定 URL、CE 重抛、不打印 Cookie）；`ProfileParser` 兼容 `#userlinks` showuser 与 `#profilename`；`USERNAME_JS` 返回 `T:`/`U:` 并过滤导航词/操作链接；`WebLoginViewModel` 前缀解析、`capturedTrust`/`sessionEpoch`/迟到纠正；`LoginScreen` 三态 + 自动刷新一次 + 空名重试按钮；`SettingsViewModel.retryProfile` + AccountSection 三态/重试；AccountSection/Login/WebLogin 的 EH 徽标/标题/按钮/注册/Keystore 文案。测试 `DisplayNameTest` 3、`ProfileParserTest` 2、`ProfileFallbackTest` 2。
    - 收藏面板：`FavoriteSheet.kt` `FavoriteCategoryRow` 整行大卡片（`heightIn(min=56dp)`、行间 6dp、圆角 14dp、未选 `surfaceContainerLow`+1dp `outlineVariant`、选中 `secondaryContainer`+1.5dp `secondary`+加粗+`Check`；整行 `selectable(role=RadioButton)`、`RadioButton(onClick=null)`、数量胶囊）；头部“已选：{分类名}”/“请点选一项”；详情页/阅读器共用自动生效；VM 未改。
    - 刷新提示：`SettingsScreen.RecommendationRefreshWarningCard`（推荐控件后、Guide 前；`errorContainer`+`Icons.Outlined.Warning`；标题“刷新不要太快”）+ Guide“刷新与缓存”提醒；`RecommendationFeed.RecommendationHeader` 常驻 Info 提示；`RecommendationLogic.RECOMMENDATION_REFRESH_COOLDOWN_MS=180_000L`；`SearchViewModel.lastRecommendationRefreshAtMs` + `recommendationRefreshConfirmation`；`refreshRecommendations()` 冷却内仅弹确认不发请求，`confirmRecommendationRefresh()` 继续并更新时间，`cancelRecommendationRefresh()` 取消不发；换一批/自动生成/24h 自动刷新/设置变更不弹；`SearchScreen` AlertDialog（“刷新不要太快”/“仍要刷新”/“取消”）。
    - 测试：新增 27 个（`SearchCollapseTest` 5、`TagFilterSelectionTest` 2、`SearchSortTest` 5、`SearchDedupeTest` 8、`DisplayNameTest` 3、`ProfileParserTest` 2、`ProfileFallbackTest` 2）；总计 173（168 单元 + 5 实时跳过）。
28. **1.1.2 reviewer 审查修复记录（task-32 → build3；build4 保留）**：
    - 高1（旧账号用户名写入新账号）：新增 `authEpoch`/`sessionLock`/`displayNameTrust`；资料请求与 `rememberDisplayName` 校验 epoch；`refreshProfileNow` 失败/过期返回 null；`refreshAuth` 未登录二次检查；`completeWebLogin` 显式覆盖/清旧名（同时修高3）。
    - 高2（WebView 导航词/错误早捕获不可纠正）：`USERNAME_JS` 对 showuser 与通用链接统一过滤 navLabels/操作 href，可信来源 `T:`、链接 `U:`；VM 解析前缀并按 trust 只升不降；`rememberLateUsername` 去掉“非空即跳过”，由仓库按 epoch/trust 决定；profile(3) 最高不被 DOM 覆盖；低可信可被可信/同可信新值纠正；旧账号迟到回调被 epoch 忽略。
    - 中4（推荐首页 batch==null 时紧凑栏 Tune 无响应）：回退 `showFilters=true`；全高头部 Tune 保持原筛选并在文档注明仅收起态标题栏切内联面板。中5（登录后恢复窗口）：`onHomeResumed` FALLBACK 已登录且 `needsLogin || fallbackRevision==null || favoritesRevision 变` 直接 `enterRecommendationHome`。中6（FocusRequester 失败静默）：改以 `onFocusChanged` 判定并最多重试 2 次（Compose 1.7.6 `requestFocus()` 返回 Unit）。
    - 低风险顺手：`LoginScreen` 空名新增“重新获取用户名”重试。保留未改：页数 0 在升序排最前；全高 Tune Badge 不反映内联 tagFilter；`RadioButton` 与父 selectable 可能重复播报；`displayNameTrust` 仅内存（进程重启初值 0，后台 profile 成功升 3）；生成页耗时文案仍为约 20–30 秒（正文已注明随机/大样本更久）；无仓库级 epoch/trust、WebLoginViewModel、Compose 测试。
29. **1.1.2 交付/环境**：代理 7897 仍关闭、e-hentai.org 直连超时，实时测试未运行（5 跳过）；构建依赖沿用缓存/直连 Maven Central，Gradle 8.11.1 + JDK 17 + SDK 35。`dist/` 仅保留 `EH Acg-1.1.2-release.apk`（13,814,315 字节 = 13.17 MB，SHA-256 `F33A17DC934F5BD7360E20272E3E8C514622116CBA8CE8336A5C11D7B5F2FE0B`）与 `EH Acg-1.1.2-debug.apk`（20,769,309 字节 = 19.81 MB，SHA-256 `A23465477F491004657AF7AD9EBA1751C527E51A79AA3CB9E85AFF68A27FDCEB`）；旧 `EH Acg-1.1.1-*.apk` 已移除；签名证书未变（`cf346f26…f847be`），可直接覆盖 1.0.0–1.1（含 versionCode 10/11 的 1.1.1 测试包）。最终日志 `.analysis/eh-1.1.2-build4.log`；测试 173（168 单元 + 5 跳过）；lint 0 Error / 30 Warning / 2 Information。README、`docs/ui-contract.md`、`docs/real-account-checklist.md` 同步到 build4 最终数据。
30. **1.1.2 用户反馈修订链**：1.1.1 测试版期间（versionCode 10→11）真机截图：搜索页收起空白→48dp 可点击标题栏、删除根页品牌行/头像、历史 1.0.1–1.0.6 合并为 5 条、公告同步。1.1.2（versionCode 11→12）：截图反馈未登录无推荐提示→`RecommendationLoginCard`+IntroCard 登录要求；账号界面不醒目→EH 徽标/两行标题/按钮文案；已登录不显示用户名→`DisplayName`+登录回退+WebView 捕获+资料页/UID 备用+三态/重试；找不到排序→搜索结果“已加载 N”改排序入口（本地稳定排序）；收藏面板难点中→整行大卡片/选中高亮/已选摘要；推荐刷新太快可能临时封禁→设置提示卡+Guide、推荐流常驻提示、3 分钟内重复刷新/重新生成确认框；reviewer 修复用户名账号隔离/可信度/导航词、Tune 兜底、登录后恢复、焦点重试；搜索多语种重复→自动合并隐藏（`SearchDedupe.kt` + `SearchDedupeTest` 8、头部/排序菜单提示、footer 展示数、保守标题键规则）。以上全部为最终包内容；尚未真机/真实账号验证。

---

## 31. **1.2.0 构建与交付记录（2026-12-29）**

- 版本：1.2.0 / versionCode 13（app/build.gradle.kts）。
- 构建命令（JDK 17 + Gradle 8.11.1 + SDK 35，离线缓存）：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（日志 `.analysis/eh-1.2-build1.log`）。
- 测试：249 项 = 244 通过 + 5 项实时站点测试按环境跳过；新增/重写：RecommendationEngineTest、RecommendationCacheTest、RecommendationLogicTest、FeedbackStoreTest、MyTagsTest、DedupeDataTest、DiagnosticProbeTest（原 TagFilterSelectionTest 随功能移除删除）。
- lint：0 Error / 31 Warning / 3 Information（新增 1 Warning/1 Info，来自依赖版本提示与新增状态；无阻断项）。
- 产物：release 14,126,263 字节（SHA-256 `6BF932A76CD5C781001A36E0A3EBDDF9A102FDBB9C9ADAA445C78066151B06A1`）；debug 21,283,505 字节（SHA-256 `87E929701E654A652FEE12C934E6507411E9030EFF646378DA8CDF0F9D282E25`）。`dist/` 当前为 1.2.0 两个 APK + SHA256SUMS.txt + update.json（Release 只上传 release APK，不上传 debug）；1.1.2 旧 APK 移出到 `.analysis/old-dist/`。`release/` 为 GitHub Release 用的 ASCII 命名资产。
- 1.2 实现范围：去重（data/dedupe、DedupeRepository、Search/Recommendation UI、全局 NetworkPauseGate）、推荐重做（data/recommendation 新引擎/FeedbackStore/MyTags、RecommendationFeed/SearchViewModel/EhRepository 接入）、诊断四目标（data/net/diagnostic + Settings 网络页 + 启动检查）、开屏/弹窗队列（ui/startup、AppRoot/MainActivity）、更新器（data/update + Manifest/FileProvider + 设置关于与更新 + 启动弹窗）、#3/#4/#6/#9/#10 修复、UpdateHistory/WhatsNew 1.2.0、README/docs 同步。
- 未验证：真机/模拟器与真实账号（开屏/弹窗队列/My Tags DOM/推荐效果/去重折叠率/系统安装器与更新闭环）；GitHub 远端推送与 Release 需仓库凭据（本地 git 已初始化并提交）。
---

## 32. **1.2.0 发布后自查补修（2026-12-29，build3）**

子代理在构建期间多次 429，审查由 lead 手工完成。发现并修复：
1. **去重设置入口缺失**：设置 → 推荐 新增“合并重复（去重）”区块：合并重复总开关（默认开；关闭后不折叠、不请求 gdata、不算封面哈希）、“推荐中过滤已读作品组”（默认开，可关）、已屏蔽组数量与“取消全部屏蔽”、站点请求暂停状态与“立即恢复请求”。
2. **屏蔽整组未生效**：搜索（SearchResults）与推荐（RecommendationFeed）在规划折叠前按 `blockedGroupIds` 整组过滤。
3. **已读组过滤开关未接线**：`EhRepository.generateRecommendationsInternal` 在 `filterReadGroups=false` 时不再把阅读历史作为排除集；`SearchViewModel.currentRecommendationExcludedGids` 同步；推荐页在去重设置变化时本地重算（0 网络）。
4. **暂停原因未展示**：搜索页顶部显示“站点请求已暂停：<原因>（约 N 分钟后恢复；可在 设置 → 推荐 → 合并重复 提前恢复）”；`ErrorMessages` 对 `PauseException` 映射为可读的暂停说明。
5. **冷启动无法自动恢复**：`NoProfile` 回退后，`SearchViewModel` 观察 `repository.feedback`，用户添加标签偏好/产生反馈后自动重新生成；`onHomeResumed` 同时比较 favoritesRevision 与 profileVersion。
6. **反馈采集细节**：`getGalleryDetail` 10 分钟缓存命中路径也记录浏览反馈；`recordFavoriteFeedback` 改用 `galleryKey(gid, token)` 精确查 detail（避免多 token 串数据）；新推荐批次清空 `lastNotInterested`。
7. **推荐可见性行映射**：`RecommendationFeed` 的 `headerRowCount` 改为每次组合计算（原先 remember 捕获旧 state，notice 行出现时映射错位）。
8. 发布资产随上述改动重建并重新上传：release 14,126,263 字节 SHA-256 `6BF932A76CD5C781001A36E0A3EBDDF9A102FDBB9C9ADAA445C78066151B06A1`；debug 21,283,505 字节 SHA-256 `87E929701E654A652FEE12C934E6507411E9030EFF646378DA8CDF0F9D282E25`（debug 不发布到 Release）；测试仍为 249 项（244 通过 + 5 跳过），lint 0 Error / 31 Warning / 3 Information；release 包签名证书 `cf346f26…f847be`、包名 com.ehgallery.app、versionCode 13。
9. 未修/已知限制：EhApi.diagnose() 与旧 ConnectionDiagnostic 仍保留但设置页不再调用；旧 SearchDedupe.kt/TagFilterChips.kt 为死代码未删除（不影响行为）；启动诊断未共享 SearchThrottle；My Tags 真实 DOM、系统安装器与更新闭环、真机 UI 仍未验证。
---

## 33. **1.2.0 用户反馈修复（2026-12-29，build5）**

1. **去重漏合并（截图：推荐页 LOVE RECETTE、标签搜索 Houkago Kyouhansha）**：根因是标题解析把括号附加信息（如 `(Blue Archive)`）拼进了主标题 key；同一附加信息在首段（`LOVE RECETTE (Blue Archive) [English]`）或在 `|` 副标题（`LOVE RECETTE | ... (Blue Archive) [English]`）时主标题不同，导致 TITLE_MISMATCH。修复：`DedupeTitleParser` 主标题只取第一段正文（去除括号组），附加信息仍统一进 `extras` 比较（不同即不合）。新增 `RealSampleDedupeTest`（4 项）：LOVE RECETTE 5 个版本合并（22 页韩文版按严格页数护栏单列）、Houkago Kyouhansha 5 个版本全部合并、附加信息位置不影响主标题、附加信息不同仍不合。
2. **开屏图标**：改用用户提供的 1254×1254 PNG（透明圆角），缩放为 512×512 存 `app/src/main/res/drawable-nodpi/splash_brand.png`（348,761 字节）；`SplashOverlay` 使用该图（112dp），启动器图标未改。
3. **README**：重写为“优点在前（精简快速阅读）、实现方式在后”；删除“文档”“已知限制”两节；阅读体验补充“图片预加载 0–30 张（默认 10，可关）”；更新说明只放在 GitHub Release 页面。
4. 构建/测试：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（`.analysis/eh-1.2-build5.log`）；测试 **248 项 = 243 通过 + 5 项实时站点测试跳过**，0 失败；lint 0 Error / 31 Warning / 3 Information。
5. 产物：release **14,475,367 字节**，SHA-256 `EC476D010DCEA8423E19E25FAF45A0E3E8C4F98355A2434E745CD6C09F3C60C7`（正式签名 `cf346f26…f847be`，versionCode 13）；debug 21,703,580 字节，SHA-256 `312614005D4FDD175F1A91064267B69FAE7B78F177EBF6F241B722EC1423FDF9`（仅本地测试，不发布）。Release 资产：仅 release APK + `update.json` + `SHA256SUMS.txt`。
6. **搜索本地排序移除**：删除 `SearchSort.kt`（默认/评分/页数本地排序）、`SearchSortTest`（5 项）与结果头部排序入口；结果始终按站点顺序显示，加载新页直接追加，不再出现“新页内容被重新排到上方”。`SearchUiState.sort` 与 `setSearchSort` 已移除；README 同步。
7. **旧分组失效重算**：`DEDUPE_GROUPING_VERSION` 1 → 2；`DedupeRepository` 初始化时若发现本地 store 的分组版本较旧，先清空自动分组（保留人工组/屏蔽/设置/暂停）再在后台用缓存的元数据与封面哈希重算，确保升级后旧规则算出的分组不会残留。
8. 最终构建（build7）：release 14,475,367 字节 SHA-256 `EC476D010DCEA8423E19E25FAF45A0E3E8C4F98355A2434E745CD6C09F3C60C7`；debug 21,703,580 字节 SHA-256 `312614005D4FDD175F1A91064267B69FAE7B78F177EBF6F241B722EC1423FDF9`（仅本地）；测试 248 项 = 243 通过 + 5 项实时跳过；lint 0 Error / 31 Warning / 3 Information。

---

## 34. **1.2.1 构建与发布记录（2026-12-29）**

- 版本：1.2.1 / versionCode 14（app/build.gradle.kts）。
- 构建命令（JDK 17 + Gradle 8.11.1 + SDK 35）：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（`.analysis/eh-1.2.1-build2.log`）。
- 测试：**252 项 = 247 通过 + 5 项实时站点测试按环境跳过**，0 失败；新增 `DefaultChineseSearchTest`（4 项：默认中文仅作用于未指定语言、显式其它语言保留、关闭时不变、其它条件不变且默认 criteria 不被修改）。
- lint：0 Error / 31 Warning / 3 Information。
- 产物：release **14,475,367 字节**，SHA-256 `DB2A3B2233615036B029F4780AC15C44F9699D3AF79E421A9DA7E29616D9B56F`（正式签名 `cf346f26dbd9a929e6ec908abe4f4ba69c193d63d83ea7b4a36e8c109ff847be`）；debug 21,624,176 字节，SHA-256 `5DEA04FC5E4E651BE1EEB8A213DED39BC2B3605A87301EADA3DC94AD4AD75937`（仅本地，不发布）。
- 1.2.1 改动：① 版本号 1.2.0→1.2.1、versionCode 13→14；② 应用内更新历史与“新版本”弹窗加入 1.2.1 条目；③ 新增“搜索时默认加上中文筛选”：`AppPreferences.KEY_SEARCH_CHINESE_ONLY_DEFAULT`（默认 false）、`applyDefaultChineseSearch()` 纯函数、`SearchViewModel.executeSearch` 查询时生效（可见 criteria 仍为 ANY，推荐种子搜索不受影响）、设置 → 搜索 开关、筛选面板“不限”提示；④ README 版本与设置说明同步；⑤ Release 正文 `docs/release-notes-1.2.1.md`。
- Release 资产：仅 `EH-Acg-1.2.1-release.apk`、`update.json`、`SHA256SUMS.txt`（无 debug）。
- 更新链路验证：使用与 App 相同的 `GitHubUpdateClient`/`VersionCompare`/`Sha256` 对真实 `releases/latest` 做“检查→解析 update.json→版本比较→下载 APK→SHA-256 校验”验证（见 §35）。
- 未真机验证：系统安装器与未知来源授权、安装后数据保留、开屏动画与弹窗队列、My Tags 真实 DOM、推荐效果。

---

## 35. **1.2.1 更新链路真实网络验证（2026-12-29）**

- 临时 JVM 测试 `LiveUpdateVerifyTest`（验证后已删除，不计入 252 项测试）通过代理 `127.0.0.1:7897` 调用 App 内同一套 `GitHubUpdateClient(OkHttpClient, userAgentVersion="1.2.0").fetchLatest(UpdateConfig())` 访问真实 `https://api.github.com/repos/AngelinaSLiliya/eh-acg/releases/latest`（v1.2.1，release id `502066892`）：
  - 返回 `GitHubReleaseResult.Update`；`versionName=1.2.1`、`versionCode=14`、`tag=v1.2.1`、`apkAsset=EH-Acg-1.2.1-release.apk`、`size=14475367`、`sha256=db2a3b2233615036b029f4780ac15c44f9699d3af79e421a9da7e29616d9b56f`（即客户端成功读取并解析了 release 资产中的 `update.json`/`SHA256SUMS.txt`）。
  - `VersionCompare.isNewerRelease(release, "1.2.0", 13) = true`；`isNewerRelease(release, "1.2.1", 14) = false`。
  - 按 `downloadUrl` 下载真实 APK：HTTP 200，字节数 14,475,367；`Sha256.hex(file)` = `db2a3b2233615036b029f4780ac15c44f9699d3af79e421a9da7e29616d9b56f`，与 `update.json` 声明一致。
- 日志：`.analysis/eh-1.2.1-live-verify.log`（测试 XML 在 `app/build/test-results/testDebugUnitTest/TEST-com.ehgallery.app.data.update.LiveUpdateVerifyTest.xml`）。
- 未验证（需真机/系统）：APK 下载后的 PackageManager 签名校验、FileProvider 安装 Intent、未知来源授权与系统安装器确认、安装后数据保留。


---

## 36. **1.2.1 更新弹窗精简（2026-12-29，build3）**

- 用户反馈（截图）：设置 → 关于与更新 的“发现新版本 v1.2.1”区块展示了 GitHub Release 正文（含安装包/哈希/详细更新条目），要求删除说明文字，只保留底部“更新来源：GitHub Releases…”固定文案。
- 代码：`SettingsScreen` 的 `UpdateState.Available` 区块不再渲染 `release.notes`；`StartupDialogs.UpdateAvailableDialog` 不再显示更新说明（副标题改为“当前版本 vX”，仅保留版本标题、安装包大小、校验/安装提示）；`release.notes` 字段与解析保留（兼容与缓存），`truncateNotes` 仍保留在 `StartupQueue.kt`。
- 远端：GitHub Release v1.2.1 正文清空；`update.json` 的 `notes` 改为空字符串（旧版 App 读取 notes 时回退到正文，两者均为空，因此已安装旧版也会只显示标题、按钮和底部“更新来源”）。
- 重新构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（`.analysis/eh-1.2.1-build3.log`）；测试 252 项 = 247 通过 + 5 项实时跳过，0 失败；lint 0 Error。
- 新产物：release **14,475,367 字节**，SHA-256 `56C0BFAA947AD121C380C2E0DD27B45D254DA6BD5E47085024A964F7E96E3789`；debug 21,624,176 字节，SHA-256 `E058BDBC9BD61AFB37C91899DD913B6CBECF190DCA340B6D7FA826C80F02CCAA`（仅本地）。
- Release 资产重新上传（仅 release APK + `update.json` + `SHA256SUMS.txt`）；`v1.2.1` 标签随最终提交移动。

---

## 37. **1.2.1 更新弹窗精简后的真实网络复验（2026-12-29，build3）**

- 临时 JVM 测试（验证后已删除）通过代理调用 `GitHubUpdateClient.fetchLatest(UpdateConfig())` 访问真实 `releases/latest`（v1.2.1，release id `502066892`）：返回 `Update`，`versionName=1.2.1`、`versionCode=14`、`apkAsset=EH-Acg-1.2.1-release.apk`、`size=14475367`、`sha256=56c0bfaa947ad121c380c2e0dd27b45d254da6bd5e47085024a964f7e96e3789`、`notes=""`（空）；`isNewerRelease(1.2.0/13)=true`、`isNewerRelease(1.2.1/14)=false`；按 `downloadUrl` 下载 HTTP 200，字节数 14,475,367，SHA-256 与 `update.json` 一致。
- 说明：本次验证时共享代理 IP 的未认证 `api.github.com` 配额耗尽（返回 `RateLimited`，约 15 分钟后恢复），临时测试客户端因此附加了本机令牌头；产品代码仍为匿名访问，不携带令牌。日志：`.analysis/eh-1.2.1-live-verify2.log`。


---

## 38. **1.2.1 更新概要恢复与底部说明精简（2026-12-29，build4）**

- 用户反馈：需要保留“更新概要”，但底部“更新检查只向 api.github.com…1.1.2 没有更新器…手动安装一次”整段删除，只保留“更新来源：GitHub Releases”。
- 代码：`SettingsScreen` 的 `UpdateState.Available` 恢复显示 `release.notes`（加“更新概要”小标题）；底部固定文案改为 `更新来源：GitHub Releases`（删除其余说明）。`StartupDialogs.UpdateAvailableDialog` 恢复显示更新概要，副标题恢复“当前版本 vX · 更新内容”。
- 远端：Release 正文与 `update.json` 的 `notes` 统一为短概要：“修复合并重复漏合并并自动重算旧分组；移除搜索本地排序；更新开屏图标；新增“搜索时默认加上中文筛选”设置。”。
- 重新构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（`.analysis/eh-1.2.1-build4.log`）；测试 252 项 = 247 通过 + 5 项实时跳过，0 失败；lint 0 Error。
- 新产物：release **14,475,367 字节**，SHA-256 `BEECB54AF547636FA19A3E28670698E152854FFC6A6E94975909782D73E2F038`；debug 21,624,176 字节，SHA-256 `22D0120C76D52CF79B6FD908924631FBFD4E9D5708C9156C4B555B3F1C52AE74`（仅本地）。
- Release 资产重新上传（仅 release APK + `update.json` + `SHA256SUMS.txt`）；`v1.2.1` 标签随最终提交移动。

---

## 39. **1.2.1 更新概要恢复后的真实网络复验（2026-12-29，build4）**

- 临时 JVM 测试（验证后已删除）通过代理 + 本机令牌调用 `GitHubUpdateClient.fetchLatest(UpdateConfig())` 访问真实 `releases/latest`（v1.2.1，release id `502066892`）：返回 `Update`，`versionName=1.2.1`、`versionCode=14`、`apkAsset=EH-Acg-1.2.1-release.apk`、`size=14475367`、`sha256=beecb54af547636fa19a3e28670698e152854ffc6a6e94975909782d73e2f038`、`notes="修复合并重复漏合并并自动重算旧分组；移除搜索本地排序；更新开屏图标；新增“搜索时默认加上中文筛选”设置。"`；`isNewerRelease(1.2.0/13)=true`、`isNewerRelease(1.2.1/14)=false`；按 `downloadUrl` 下载 HTTP 200，字节数 14,475,367，SHA-256 与 `update.json` 一致。
- 日志：`.analysis/eh-1.2.1-live-verify3.log`。


---

## 40. **1.2.1 上传者主页（2026-12-29，build6）**

- 需求（用户截图）：详情页“上传者 · Xvpn”胶囊可点击，进入上传者主页，按上传者筛选内容。
- 数据/查询：`SearchCriteria` 新增 `uploader: String = ""`（`hasAnyText`、`searchSummary` 支持“上传者：名字”；`activeFilterCount` 不计入固定范围）；`SearchQueryBuilder.composeSearchText` 追加 `uploader:"名字"`（引号剥离、空白归一；E-Hentai 已实测 `?f_search=uploader%3A%22Xvpn%22` 返回该上传者 25 个画廊，`/uploader/Xvpn` 结果一致）；旧搜索历史 JSON 无该字段时按默认空串解码。
- 页面：`AppRoot` 新增路由 `uploader_search?uploader={uploader}`（`Routes.uploaderSearch`），复用 `SearchRoute`，`initialCriteria = SearchCriteria(uploader = name)`、`onBack`、`uploaderPage = name`；`SearchHeader` 返回行显示“上传者主页 / 上传者 · 名字”，折叠标题为“上传者主页”。
- 作用域：`SearchViewModel` 识别 `initialCriteria.uploader` 为 `fixedUploader`，`executeSearch` 强制回填该 uploader（清关键词/重置筛选/标签建议/历史/清空全部都不会逃出上传者范围）；上传者页不套用“搜索时默认加上中文筛选”（否则 Xvpn 等日文上传者会 0 结果），不写入搜索历史；`SearchFilterSheet` 保留 `initial.uploader` 并显示当前范围提示。
- 详情页：`GalleryDetailRoute`/`DetailContent` 新增 `onSearchUploader`；`MetaPill` 支持 `trailingIcon` 与 `onClick`（`Surface(onClick=...)`），上传者胶囊显示人物图标 + `ChevronRight`，点击导航到上传者主页。
- 文档：`UpdateHistory` 1.2.1、`WhatsNewDialog` 增加“上传者主页”条目；README 画廊详情说明同步。
- 新增测试：`UploaderSearchTest`（5 项：仅上传者查询、与关键词/语言组合、名字含空格/引号、查询长度校验、旧历史 JSON 兼容）。
- 构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL（`.analysis/eh-1.2.1-build6.log`）；测试 **257 项 = 252 通过 + 5 项实时跳过**，0 失败；lint 0 Error / 31 Warning / 3 Information。
- 产物：release **14,475,367 字节**，SHA-256 `218FFD46F6F40A6CA9AA13D22A2C01F824D4BFEF7A8A22D6FBA1A88473696D11`；debug 21,624,743 字节，SHA-256 `701578F31A259E7AC2DBAF582E25806AB05F917FD7DC8ED462DFE80595546683`（仅本地）。
- Release 正文与 `update.json` notes 更新为：“修复合并重复漏合并并自动重算旧分组；移除搜索本地排序；更新开屏图标；新增“搜索时默认加上中文筛选”设置；详情页上传者可点击进入上传者主页。”；资产重新上传（仅 release APK + `update.json` + `SHA256SUMS.txt`）；`v1.2.1` 标签随最终提交移动。
- 未真机验证：上传者主页真机 UI 与返回栈、系统安装器/数据保留。

---

## 41. **1.2.1 上传者主页真实网络复验（2026-12-29，build6）**

- 临时 JVM 测试（验证后已删除）两项均通过：
  1. **上传者查询**：`SearchCriteria(uploader = "Xvpn")` → `SearchQueryBuilder.build` = `uploader:"Xvpn"` → `EhUrls.search` = `https://e-hentai.org/?inline_set=dm_l&f_search=uploader%3A%22Xvpn%22`；经代理真实抓取 HTTP 200，页面含 **25** 个画廊链接与 **25** 个 `/uploader/Xvpn` 归属链接（与该上传者主页 `/uploader/Xvpn` 的 25 个结果一致）。
  2. **更新链路**：`GitHubUpdateClient.fetchLatest` 返回 `Update`，`versionName=1.2.1`、`versionCode=14`、`size=14475367`、`sha256=218ffd46f6f40a6ca9aa13d22a2c01f824d4bfef7a8a22d6fba1a88473696d11`、`notes` 含“详情页上传者可点击进入上传者主页”；`isNewerRelease(1.2.0/13)=true`、`(1.2.1/14)=false`；下载 APK HTTP 200，字节数 14,475,367，SHA-256 匹配。
- 日志：`.analysis/eh-1.2.1-live-verify4.log`。
- 未真机验证：上传者主页真机 UI/返回栈、筛选面板、系统安装器与数据保留。
