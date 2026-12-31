# 用 Android Studio 直接运行/测试 EH Acg 1.3.1（无需互传 APK）

本机已安装 Android Studio；项目位于 `C:\Users\AOC\Documents\deepseek-harness\default-workspace\eh-gallery`。1.3.1 已提交并发布到 GitHub Releases（tag `v1.3.1`），构建产物在 `dist/EH Acg-1.3.1-release.apk` / `dist/EH Acg-1.3.1-debug.apk`。你也可以不传 APK，直接在 Android Studio 里点 Run 在模拟器/真机上运行。

## 0. 当前已配置状态（本机已操作完成）

已经帮你配置并验证：
- **项目 SDK**：`local.properties` 指向项目自带 SDK `C:\Users\AOC\Documents\deepseek-harness\default-workspace\.tools\android-sdk`（含 **Android API 35 / Build-Tools 35.0.0 / Platform-Tools**；Android Studio 里选择的也是这个项目 SDK）。Android Studio 原来的默认 SDK `C:\Users\AOC\AppData\Local\Android\Sdk` 只有 API 37/Build-Tools 36，不满足本项目 `compileSdk=35`。
- **Gradle**：项目使用本地 **Gradle 8.11.1**（`.tools\android-sdk\gradle-8.11.1`，`.idea/gradle.xml` 的 `distributionType=LOCAL`），不再从 services.gradle.org 下载；Gradle JDK 用 Android Studio 自带 JBR 21（Gradle 运行 JDK；项目编译目标仍是 Java 17）。
- **Gradle Sync**：已成功（首次下载依赖约 16 分钟，代理 7897；依赖已缓存到 `C:\Users\AOC\.gradle`，后续同步/构建不再需要重新下载）。
- **编译验证**：已在 Android Studio 执行 Build → Make Project（Ctrl+F9）成功，`Gradle build finished in 1 m 47 s`，debug APK 生成于 `app/build/outputs/apk/debug/app-debug.apk`。
- 临时用于首次下载依赖的代理配置已从项目 `gradle.properties` 移除；`gradle.properties` 保持原样。以后如还要下载新依赖而网络直连失败，可在 **Settings → Appearance & Behavior → System Settings → HTTP Proxy** 手动配 `127.0.0.1:7897`。
- **USB 真机（2026-12-31）**：已识别 `Xiaomi 25019PNF3C`（Android 17 / API 37，序列号 `83caacf`，USB 调试已授权）。已用 `adb install -r -t` 安装并启动旧 `dist/EH Acg-1.3.0-debug.apk`（包名 `com.ehgallery.app.debug`，versionCode 16 / `1.3.0-debug`），看到 1.3.0 五栏底栏首页、无启动崩溃日志；USB 在 05:14 前后反复掉线后于 05:20 左右恢复。本轮修复在临时包 `com.ehgallery.app.debugnext` 上真机验证，测试后已卸载；新 debug APK 的调试证书（`ec38eafe…`）与手机上旧 debug（`3be4ffca…`）不同，不能覆盖安装，首次安装需先卸载旧 debug（会清 debug 数据，详见 `docs/build-env.md` §50）。Android Studio 点 Run 的完整闭环仍未验证。

> 你不需要再手动改 SDK/Gradle 路径；直接打开 Android Studio（已经打开着）按下面步骤运行即可。

## 1. 打开项目

1. 启动 Android Studio → **Open** → 选择 `eh-gallery` 文件夹（不是 `default-workspace`）。
2. 如提示 Trust Project，选择 **Trust Project**。
3. 等待 Gradle Sync 完成；第一次可能较久（会下载依赖/重建 `app/build`）。

## 2. 网络/代理（首次下载依赖需要）

- 如果电脑上代理在 `127.0.0.1:7897`，可在 **Settings → Appearance & Behavior → System Settings → HTTP Proxy** 选 Manual，Host `127.0.0.1`、Port `7897`。
- 或者先开启系统 VPN/代理后再 Sync。
- 依赖下载完成后，Gradle 工具窗口的 `app` 应能正常展开。

## 3. 运行方式（当前环境注意）

当前电脑有两个与模拟器相关的限制：
1. **Windows Hypervisor Platform 未启用**（Device Manager 顶部红色提示，需要管理员权限启用并重启，且 BIOS 里需开启虚拟化）；
2. 当前项目使用的 SDK（`.tools\android-sdk`）**没有 Emulator / 系统镜像**，Device Manager 里的 `Medium Phone API 37.0` 显示 “Missing system image”。原 Android Studio 默认 SDK 里有 Emulator 和 API 37 镜像，但缺少本项目需要的 API 35/Build-Tools 35。

因此现在**最省事的是用 USB 真机直接 Run（不需要传 APK）**：
1. 手机开启开发者选项 → USB 调试，用数据线连电脑，手机上允许调试授权。
2. Android Studio 顶部设备下拉会出现你的手机；运行配置保持 `app`，点绿色 ▶ **Run**（Shift+F10）。
3. Android Studio 会自动安装 debug 版（包名 `com.ehgallery.app.debug`，应用名 **EH Acg Debug**）。这不会影响手机上的正式版，也不需要你手动发 APK 到手机。

如果你想用**模拟器**（无需手机），需完成：
1. 点 Device Manager 顶部的 **Enable**（或 Windows 设置 → 可选功能 → 启用 **Windows 虚拟机监控程序平台 / Windows Hypervisor Platform**），按提示重启电脑；确保 BIOS 虚拟化已开。
2. 给模拟器提供系统镜像与 Emulator：
   - 方案 A：在 **Tools → SDK Manager** 里把 Android SDK 位置改回 `C:\Users\AOC\AppData\Local\Android\Sdk`，安装 **Android 15 (API 35)** 与 **Build-Tools 35.0.0**，然后 `local.properties` 改回默认 SDK；或用 SDK Manager 直接给当前项目 SDK 安装 Emulator + 系统镜像（下载量较大，需网络/代理）。
   - 方案 B：在 AppData 默认 SDK 中安装 API 35/Build-Tools 35 后，把项目 SDK 切回默认 SDK，即可复用现有 `Medium Phone API 37.0` 镜像。
3. 再启动 AVD。模拟器联网：如 e-hentai 需要代理，可在模拟器 **Extended Controls（…）→ Settings → Proxy** 配 `127.0.0.1:7897`，或使用系统 VPN。

> 模拟器能测绝大多数 UI/搜索/主页/EH 热门/排行/卡片心形/更新历史/本地搜索；**小米长截图、系统安装器更新、真实 MIUI 行为**只能小米真机验证。

## 4. 运行 Debug 版（点 Run 即可）

1. 顶部运行配置选 **app**，设备选刚启动的模拟器。
2. 点绿色 ▶ **Run**（`Shift+F10`）。
3. 安装的是 **debug 版**：包名 `com.ehgallery.app.debug`，应用名 **EH Acg Debug**，与正式版可共存；不启用更新检查（“关于与其他 → 检查更新”会显示 debug 不启用）。
4. 如果要在手机上直接 Run（不用传 APK）：手机开 USB 调试连电脑，设备下拉选手机，点 Run 即可；Android Studio 自动安装 debug 版。

## 5. 逐项验收

按 `docs/1.3.1-local-test-checklist.md` 测试（1.3.0 既有功能回归见 `docs/1.3.0-local-test-checklist.md`）。重点：
- 本地下载导入：下载页「导入」→ 先确认复制提醒 → 文件夹（EHV / EhViewer 根目录一次导入，或单本 / 普通文件夹）/ 散图多选 / ZIP-CBZ；导入后带「本地导入」标记，点开直接离线阅读；删除只删应用内副本；
- 主页不再显示左上角搜索按钮，仍由底栏「搜索」进入；更新公告与历史版本不含该条；
- 1.3.1 更新历史、⭐ 社区建议说明、版本分流（`minFromVersionCode`，1.3.0 旧客户端提示 1.3.1）；
- 底栏左右滑 + 动画；设置根页可滑、子页不可滑；
- 主页三频道 / EH 热门 / EH 排行（日/月/年/总榜）/ 中文筛选；
- 搜索底部输入 → 上移 → 返回清空回主页；结果态再点搜索 Tab 保留结果；
- 收藏/历史/下载右上角本地搜索；一键盘回顶；卡片心形；
- 相似推荐 10 条；刷新提醒第 2 次弹窗 + 以后不再提示 + 设置开关；
- 设置 → 关于与其他：页内包含检查更新（只显示版本/状态）、关于/免责声明与反馈；历史版本在下一层的「历史版本」页展开手风琴明细。更新公告只显示概括。

**EH 热门/排行真实联网验证**：当前构建环境无法访问 e-hentai，首次真机/模拟器联网请重点确认 Popular 与 Toplists 是否加载成功；如果失败，记录报错/网络环境，便于修解析。

## 6. 跑单元测试

- Android Studio 里打开 `app/src/test/...` 测试文件，点类/方法旁的绿色 ▶；或 Gradle 工具窗口 → `app → Tasks → verification → testDebugUnitTest`。
- 预期：**383 项 = 378 通过 + 5 项实时跳过**（`LiveSiteTest` 需联网才执行），0 失败；lint 0 Error / 33 Warning / 5 Info。
- 注意 `app/build/test-results/testDebugUnitTest/` 结果；如果 Sync 后提示 SDK 缺失先按第 0 步安装。

## 7. 看日志 / 抓问题

- **View → Tool Windows → Logcat**；设备选模拟器/手机，过滤 `package:com.ehgallery.app.debug`（debug 版）或 `com.ehgallery.app`（release 版）。
- 小米长截图真机日志：`adb logcat | Select-String "EH-Acg/LongScreenshot|LongScreenshotUtils|findMainScrollView"`。
- 崩溃/异常直接把 Logcat 对应片段发我。

## 8. 构建 Release / 安装正式包

- 项目已配置本地 `keystore.properties` + `signing/eh-gallery-release.jks`（均已 gitignore，**不要提交/删除/外传**）。
- 构建 release：Gradle 工具窗口 → `app → Tasks → build → assembleRelease`（或 Terminal 运行 `.\gradlew.bat assembleRelease`），输出 `app/build/outputs/apk/release/app-release.apk`。
- 不要在 Android Studio 里用“Generate Signed APK”新建密钥；那会导致与现有正式包签名不同、无法覆盖安装。
- 若要完整测试“应用内更新/系统安装器”，需要安装正式签名的 `dist/EH Acg-1.3.1-release.apk`（可 `adb install -r` 到模拟器/手机），debug 版不启用更新检查。

## 9. 常见问题

| 现象 | 处理 |
|---|---|
| Sync 提示缺 SDK 35 / Build-Tools 35 | SDK Manager 勾选 Android 15 (API 35) + Build-Tools 35.0.0 安装；再 Sync |
| 下载依赖超时/失败 | 配置 HTTP Proxy `127.0.0.1:7897` 或开系统代理/VPN 后重试 |
| Java 版本不符 | Gradle JDK 选 Embedded JDK（≥17）或 JDK 17 |
| 模拟器网络连不上 e-hentai | 配模拟器代理/VPN；先确认模拟器浏览器能打开 e-hentai.org |
| 找不到设备 / 点 Run 报 `Unavailable on device Medium Phone API 37.0` | 报错里的 `Medium Phone API 37.0` 是不可用的旧模拟器，不是手机。先确认数据线/USB 调试授权并让 `adb devices` 显示 `device`；再在 Android Studio 顶部设备下拉选 `Xiaomi 25019PNF3C`（连上后 IDE 会自动切换），然后点 Run |
| 运行成旧版本 | 顶部运行配置选 `app`；debug 图标是 EH Acg Debug（与正式版可共存） |
| 新 debug APK 报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / 签名不一致 | 手机上旧 1.3.0-debug 由已丢失的旧调试密钥签名，当前构建的调试证书不同；卸载旧 debug 后装新包（会清 debug 数据；release 签名未变可直接升级） |
| 想看 MIUI 长截图 | 必须 Android 12+ 小米/Redmi/Poco 真机；模拟器不支持 |
| 我不想跑工程，只想看 APK | 直接用 `adb install -r "dist\EH Acg-1.3.1-release.apk"` 或 `dist\EH Acg-1.3.1-debug.apk` |

## 10. 备注

- `local.properties` 与 `.idea/gradle.xml` 是本地环境文件（已 gitignore），当前指向项目自带 SDK 与本地 Gradle 8.11.1；它们是本机 Android Studio 能直接 Sync/编译的原因，换机器时需按新机器环境重配。`local.properties` 不提交。
- 1.3.1 已发布（tag `v1.3.1`，发布记录见 `docs/build-env.md`）；1.3.0 的发布记录保留在 §51–§54。在 Android Studio 里看到工作区修改属后续开发，新的改动请另行确认后再提交。
