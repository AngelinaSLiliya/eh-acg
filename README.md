# EH Acg

> **EH Acg** 是一个为 Android 打造的 E-Hentai（e-hentai.org）第三方阅读客户端：**无广告、无跟踪、无账号上传**，把「找得到、看得舒服、不被重复内容淹没」做好。
>
> **当前版本**：1.2.0（versionCode 13）· **平台**：Android 8.0+（API 26+）· **许可证**：GPL-3.0
>
> 更新说明与下载：**请见 GitHub Releases 页面**（[AngelinaSLiliya/eh-acg/releases](https://github.com/AngelinaSLiliya/eh-acg/releases)）。仓库内对应文档为 [`docs/1.2.0-update-notes.md`](docs/1.2.0-update-notes.md)。

> 这是第三方、非官方客户端，与 E-Hentai 官方无关。应用不托管、不存储、不传播任何图库内容；内容全部来自 `e-hentai.org`。仅限所在地法律允许的 18 岁以上成年人使用，请遵守站点规则。

---

## 为什么选择 EH Acg（优点）

### 1. 干净、专注，没有广告和套路

- **无广告、无统计 SDK、无第三方推送、无后台静默行为**；界面只围绕「搜索 / 收藏 / 历史与下载 / 设置」四件事。
- **开源、可审计**：GPL-3.0 许可，全部代码与构建说明在仓库中；APK 使用固定签名，更新包会校验签名与 SHA-256。
- **体积小**：release 包约 13.5 MB，没有臃肿的框架。
- **尊重站点**：不内置代理、不做全站爬取、不模拟点击刷量；所有请求走系统网络（VPN/代理由用户掌控）。

### 2. 重复内容更少，而且不会「误合并」

- 搜索（默认流、标签页）与推荐流统一做**作品级去重**：多语种翻译、重传、版本链（续章/修订/被替换版本）都会按规则折叠。
- **宁严勿松**：只有版本链命中，或「主标题 + 附加信息 + 序号 + 作者/社团 + 分类 + 页数 + 封面哈希」全部满足才合并；封面哈希（dHash/aHash）只在已加载或已缓存的缩略图上计算，**不额外下载任何图片**。
- **可解释、可控制**：折叠后显示「已折叠 N 项」；卡片带「同作品 N 个版本」角标，可查看**其他版本**、手动**拆分/合并/屏蔽整组/恢复自动分组**；设置里可关闭去重总开关或只关「推荐中过滤已读作品组」。
- **不会为了去重拖慢或刷爆站点**：只对**实际进入屏幕**的条目按批次请求 gdata（≤25 条/次、串行、≥5 秒、按 gid 缓存、失败不重试）；不增加 HTML/图片请求，不主动打开画廊页；推荐生成阶段 **0 次 gdata**。
- **不跳动**：从未进入屏幕的重复直接移除；屏内或已浏览过的重复只保留卡片加角标，**下次刷新才合并**。

### 3. 更懂你的推荐，但把数据留在本机

- 推荐以**标签**为核心：本地语料 TF-IDF + 静态先验、标签共现「枢纽标签」扩展、加权 Jaccard 与余弦相似度，并结合**站点评分/人数（质量先验）**、分类偏好，以及**浏览、收藏、阅读进度**等隐式反馈。
- **每条推荐都告诉你为什么**：卡片下方显示「命中：…」的主要贡献标签。
- **「不感兴趣」即时生效**：整组隐藏、相关标签降权、当前候选池立即重排，可一键撤销；下次生成继续排除。
- **冷启动不靠猜**：可在设置里设置本地**标签偏好（喜欢/不看）**；登录用户可**手动只读导入 E-Hentai My Tags**（复用登录 Cookie 读取一次 `/mytags`，不写回站点、不自动定时拉取）。
- **隐私优先**：反馈、标签偏好与推荐缓存全部存在本机；按账号隔离，登出或切换账号清空；**不做全站语料/全局 IDF、不做本地用户评分、不上传任何偏好**。
- 保留四个推荐开关（总开关 / 仅推荐中文 / 推荐 AI 生成内容 / 推送已收藏作品），固定近期 30 部收藏 + 时间衰减；首页不再堆砌标签筛选，长算法说明已精简。

### 4. 阅读体验舒服

- 内置阅读器：**横向翻页 / 纵向滚动**、LTR/RTL、双击与双指缩放、拖动进度条预览页码、保持屏幕常亮、阅读进度自动保存并「继续阅读」。
- **从头观看**在详情页始终可用；可调预加载（0–30 张）；支持 GIF 与动态 WebP。
- **下载本地**：详情页/阅读器菜单可下载原始页面，支持续传、取消、删除、失败重试；已下载页面优先本地读取，回看不再重新加载；「历史与下载」统一管理阅读记录与下载。
- 收藏面板整行大卡片、收藏夹分类与备注、阅读器内红心收藏；详情标签优先显示中文译名（点击仍按英文完整标签搜索）。

### 5. 隐私与安全做在细节里

- 登录 Cookie 使用 Android Keystore 加密保存；退出登录会清理本机登录态。
- **网络诊断严格零 Cookie**：使用独立的游客客户端（`CookieJar.NO_COOKIES`、独立连接池、剥离 Authorization/Cookie），不会携带登录身份去探测站点。
- **全局熔断**：站点返回限速/临时封禁（429/403/503 等）时，暂停全部站点请求（含图片）并持久化暂停截止时间，本次启动关闭联网去重；搜索页与设置页都会显示原因与剩余时间，可手动提前恢复。普通断网/超时按普通错误处理，不误触发。
- **更新检查不携带 E-Hentai Cookie**，只访问 GitHub API/资产地址；下载 APK 后校验 SHA-256、包名、versionCode 与签名证书，再交给系统安装器确认，**不能静默安装**。

### 6. 细节到位、可预期

- **开屏**约 2 秒（图标 + 版本号）；启动时后台做四目标游客网络检查，正常不打扰，异常弹「网络连接异常」，10 秒自动关闭或手动关闭，点「查看诊断详情」直接跳到设置并展示本次结果（不重复探测）。
- **四目标诊断**：`e-hentai.org`、`forums.e-hentai.org`、`ehgt.org` 与真实 `*.hath.network` 节点（自动发现、24h 缓存；单节点 403/404 为 WARN、找不到子域为 SKIPPED；forums 的 Cloudflare 挑战仅 WARN）。
- **位置记忆**：新搜索/切换筛选/排序/登录切换回顶；从画廊返回搜索/推荐/收藏保持位置；收藏页静默刷新；手动刷新回顶。
- **防误触限流**：推荐手动刷新 3 分钟内再次触发会先确认；设置与推荐页有「刷新不要太快」提示。
- **省心的更新**：启动自动检查（24h 节流 + ETag），设置 → 关于与更新 可手动检查、下载、安装；自动下载默认关闭，可在设置开启。

---

## 安装

**推荐方式：从 GitHub Releases 下载最新 APK**（[releases](https://github.com/AngelinaSLiliya/eh-acg/releases)）：

| 资产 | 说明 |
|---|---|
| `EH-Acg-<版本>-release.apk` | 日常安装（release，正式签名，`com.ehgallery.app`） |
| `update.json` / `SHA256SUMS.txt` | 版本清单与校验值（应用内更新器使用） |

- **Release 只发布 release APK 与校验清单**；debug 构建（包名 `com.ehgallery.app.debug`，可与正式版共存，更新器禁用）仅用于本地开发/测试，不随 Release 发布。
- 要求 Android 8.0（API 26）及以上；包含 `arm64-v8a / armeabi-v7a / x86_64 / x86`。
- 安装时需允许「安装未知应用」；首次启动会显示约 2 秒开屏。
- 1.1.2 及更早版本没有内置更新器，升级到 1.2.0 需手动安装一次；之后版本可在应用内「关于与更新」完成检查/下载/系统安装器安装。
- 本仓库不包含签名密钥与 `keystore.properties`；自行构建 release 时可使用自己的签名（升级需同签名）。

---

## 功能地图

- **登录**：原生账号密码登录 + 网页登录（WebView，只读 DOM 捕获用户名）；登录成功后立即同步收藏。
- **搜索**：关键词/标题/作者/标签/语言/分类/评分/页数筛选；本地排序（默认/评分/页数）；标签搜索页；搜索历史内联提示；搜索栏跟手折叠为 48dp 标题栏。
- **首页推荐**（默认关闭、需登录）：按组计分、每批 30 组、「换一批」、评分筛选、刷新确认、命中标签、「不感兴趣」与撤销。
- **合并重复**：搜索/默认流/标签页/推荐流；「其他版本」、拆分/合并/屏蔽整组、去重总开关、已读组过滤开关、暂停状态与恢复。
- **画廊详情**：标题/日文标题复制、标签（中文译名）、简介、收藏夹与备注、继续阅读/从头观看、下载本地、浏览器打开。
- **内置阅读器**：横/纵、缩放、预加载、GIF/WebP、进度恢复、离线阅读、阅读器内收藏。
- **收藏**：收藏夹分类、备注、搜索、长按取消收藏；底部「收藏」Tab 始终回到收藏根页。
- **历史与下载**：阅读记录 + 下载列表（进度/大小/继续/取消/删除/重试）；无网络且已下载可直接离线阅读。
- **设置**：账号、外观主题、阅读、推荐（四开关 + 标签偏好 + My Tags 导入 + 合并重复设置）、网络与连接诊断（四目标游客诊断）、存储、历史更新说明、关于与更新（检查更新/自动下载/安装）。

---

## 实现方式

> 这一节面向想了解内部原理或参与贡献的读者；只关心使用的用户读上面的优点与功能即可。

### 技术栈

- Kotlin 2.0.21 · Jetpack Compose · Material 3 · Navigation Compose · Coroutines/Flow
- OkHttp 4.12（应用与 Coil 共享同一个客户端）· Coil 2.7（图片/磁盘缓存）· Jsoup（HTML 解析）· kotlinx.serialization
- 纯 JVM 可测的数据/算法层；Android 专属部分仅限 UI、文件与安装器封装
- 最低 Android 8.0（API 26），compileSdk/targetSdk 35

### 模块结构

```
app/src/main/java/com/ehgallery/app/
├─ data/
│  ├─ net/            EhApi、EhHttp、CookieStore、节流、错误分类
│  │  └─ diagnostic/  四目标游客诊断（GuestHttp、DiagnosticProbe、模型/缓存）
│  ├─ parser/         HTML 解析（搜索/画廊/收藏/登录/资料）
│  ├─ dedupe/         合并重复：标题解析、判定、分组、封面哈希、存储、队列、熔断、仓库
│  ├─ recommendation/ 推荐：标签向量/共现、反馈存储、MyTags、引擎、缓存
│  ├─ update/         GitHub 更新器：客户端、版本比较、下载、安装器、管理器
│  ├─ download/       本地下载管理/存储
│  ├─ local/          AppPreferences、Cookie 加密
│  ├─ model/          数据模型
│  └─ EhRepository.kt 对外统一仓库（认证、收藏、推荐、反馈、去重/诊断/更新接入）
├─ ui/
│  ├─ search/         搜索/推荐/去重 UI 与 ViewModel
│  ├─ gallery/        画廊详情/收藏面板
│  ├─ reader/         阅读器
│  ├─ favorites/      收藏页
│  ├─ history/        历史与下载
│  ├─ settings/       设置（含网络诊断、关于与更新、标签偏好）
│  ├─ startup/        开屏、启动弹窗队列、更新弹窗
│  └─ AppRoot.kt      NavHost/底部 Tab/启动编排
└─ core/              错误文案、诊断解释、网络状态
```

### 合并重复（保守方案）

- **请求口径**：HTML/图片请求不增加；只对实际进屏的 gid 调用 `gdata`（`api.e-hentai.org/api.php`，回退 `e-hentai.org/api.php`）；每批 ≤25、全局串行、两次间隔 ≥5 秒、按 gid 缓存、失败不重试；推荐生成阶段不调用。
- **版本链**：`parent_gid/parent_key`、`first_gid/first_key`、`current_gid/current_key` 按可空解析；链键 = `first_gid`（缺失用自身 gid）；同链键直接合并。代表版本链内取 `current_gid`，否则 `posted` 最新（不按评分）；多条链之间再按语言偏好、无修正、评分、页数、上传时间选择。
- **非版本链判定（全部满足）**：
  1. 标题：解码 HTML 实体 → NFKC/小写/标点归一；按首个 `|`/`｜` 分段，主标题取第一段；括号只删除**活动、社团/作者、语言/翻译/版本类修饰**（含语言标记后紧邻的译者组），其余保留为**附加信息**且双方必须一致；序号/范围/合集/续篇/番外检查所有分段；冲突或不确定 → 不合。
  2. 作者：双方 `artist` 交集或 `group` 交集（任一方两者皆无 → 不合；不比全部 tags）。
  3. 分类相同；页数两两差 ≤3 且 ≤较少页数 15%，并做**组级 max-min 护栏**。
  4. 封面：dHash(9×8) 与 aHash(8×8) 均 ≤10；只用已加载/Coil 缓存缩略图（`networkCachePolicy(DISABLED)`），无哈希不合。
- **分组与异步折叠**：`DedupeGrouper` first-fit（候选须与组内每个成员两两通过）；`DedupeVisibilityPlanner` + 每列表 `everVisible`：未进屏重复直接移除，屏内/已浏览保留加角标，刷新时合并；`DedupeStore` 原子 JSON 持久化（元数据/哈希/分组/人工覆盖/屏蔽/设置/暂停）。
- **人工控制**：拆分/合并/屏蔽整组/恢复自动；屏蔽组在搜索与推荐中整组隐藏。
- **全局熔断**：`NetworkPauseGate` 作为 EhHttp 共享客户端（EhApi + Coil）的首个拦截器，站点 host 在暂停期间直接抛 `PauseException`（不发请求），`api.github.com` 不受影响；gdata 429/403/503 触发 10 分钟暂停并持久化，本次进程关闭联网去重。

### 个性化推荐

- **画像**：固定近期 30 部收藏（时间衰减）+ 本地反馈（浏览/收藏/阅读进度）+ 标签偏好（喜欢/不看）；不抓全站语料、不做全局 IDF、不做本地用户评分；站点评分仅作质量先验。
- **特征**：标签 TF-IDF（本地语料 + 静态命名空间/泛标签先验）、标签共现模型与「枢纽标签」（≤2 个，可作为额外搜索种子）、加权 Jaccard 与余弦。
- **生成**：读取收藏 ≤2 页 + 种子搜索 ≤5 + 枢纽搜索 ≤2（总请求 ≤9）；`buildBatch` 在本地完成过滤（仅中文/AI 标签/隐藏标签/已读/收藏/不感兴趣/组级）、打分（相似度 + 质量先验 + 分类/语言偏好 + 探索 − 负权）、按组只保留代表、`matchedTags` 只含实际贡献标签；每批 30 组轮换。
- **反馈**：`FeedbackStore`（`filesDir/feedback.json`，原子写）按 `ipb_member_id` 隔离，登出/换账号清空；`profileVersion` 驱动缓存失效；「不感兴趣」写入组级条目并触发 `rerank` 即时重排，可撤销。
- **My Tags**：`MyTagsClient` 使用正常登录客户端单次 `GET /mytags`，解析 `#usertags_outer` 下 `tagwatch/taghide/tagweight` 等（多形态容错），只读导入、不写回、不缓存 HTML、不自动定时；失败回退本地偏好。
- **冷启动**：无收藏但有「喜欢」标签偏好也能生成；两者都没有时回退默认流并提示设置标签偏好，用户添加偏好后自动重新生成。

### 网络诊断与启动

- `GuestHttp`：`CookieJar.NO_COOKIES`、独立 Dispatcher/连接池、短超时、拦截器剥离 Cookie/Authorization；诊断永不读取 CookieStore。
- `DiagnosticProbe`：四目标并行/依赖探测；ehgt 从首页 `data-src` 取封面（HEAD→Range GET 回退，200/206 + `image/*`）；hath 从画廊详情页提取真实 `*.hath.network` 雪碧图 URL（最多 2 个候选画廊，缓存 24h），HEAD→Range GET，读少量字节即关流；forums Cloudflare→WARN；启动模式 10 秒硬上限、不重试，手动模式瞬态失败重试一次。
- `hasStartupProblem()`：SITE 为 WARN/FAIL，或 FORUMS/EHGT/HATH 任一 FAIL 才弹窗；超时/正常静默。
- 启动队列：开屏（约 2 秒，`rememberSaveable` 防旋转重播）→ 网络异常（10 秒自动关/手动关/查看详情注入设置页）→ 更新 → 版本公告；同一时间只显示一个弹窗。

### 更新器

- `GitHubUpdateClient`：独立 OkHttp（无 CookieJar/无 E-Hentai Referer）、UA `EH-Acg/<版本>`、`releases/latest`、ETag/304、403/429 退避、404/断网降级（启动静默、手动提示）；读取 `update.json` 与 `SHA256SUMS.txt`。
- `UpdateDownloader`：流式下载到 `cacheDir/updates`，进度/取消，SHA-256 校验（无校验文件拒绝）。
- `UpdateInstaller`：`PackageManager` 校验包名/versionCode/签名（API 26–27 回退 `GET_SIGNATURES`）、未知来源引导、FileProvider + 系统安装器 Intent；不静默安装。
- `UpdateManager`：启动 24h 节流、手动 10s 节流、`skippedVersion`、`autoDownload` 默认关、debug 构建禁用。

### 数据与隐私

- 本机文件：`dedupe_store.json`（公共元数据/哈希/分组/人工覆盖/暂停）、`feedback.json`（账号隔离的反馈与标签偏好）、`recommendation_cache.json`（推荐缓存，算法/画像版本不兼容自动失效）、下载目录、Coil 图片缓存。
- 不保存：密码、Cookie 明文、收藏备注到推荐/反馈文件、任何上传或统计。
- 隐私边界：诊断与更新请求均不带 E-Hentai Cookie；仅「手动导入 My Tags」使用登录客户端。

### 构建

```bash
# JDK 17、Android SDK 35
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
```

- release 签名：在仓库根目录提供 `keystore.properties`（`storeFile/storePassword/keyAlias/keyPassword`）与对应 keystore；未提供时 release 会回退 debug 签名（仅适合本地测试，**不要用于发布**）。
- 现有测试：JVM 单元测试（数据/算法/解析/诊断/更新器/UI 逻辑），实时站点测试需设置 `EH_LIVE_TEST=1`（按环境跳过）。
- 本机环境与历史构建记录见 [`docs/build-env.md`](docs/build-env.md)。

---

## 文档

- 更新说明（发布页同步）：[`docs/1.2.0-update-notes.md`](docs/1.2.0-update-notes.md) · GitHub Releases 页面
- UI/实现契约：[`docs/ui-contract.md`](docs/ui-contract.md)
- 真机 + 真实账号验收清单：[`docs/real-account-checklist.md`](docs/real-account-checklist.md)
- 去重规格（保守方案修订版）：[`docs/1.2-dedupe-plan-conservative.md`](docs/1.2-dedupe-plan-conservative.md)
- 推荐重做计划：[`docs/1.2-recommendation-plan.md`](docs/1.2-recommendation-plan.md)
- 1.2 总体计划与决策记录：[`docs/1.2-plan.md`](docs/1.2-plan.md)
- 去重评审与实测证据：[`docs/1.2-conservative-dedupe-review.md`](docs/1.2-conservative-dedupe-review.md)
- E-Hentai 接口笔记：[`docs/eh-api-notes.md`](docs/eh-api-notes.md)
- 标签翻译说明：[`docs/tag-translation.md`](docs/tag-translation.md)

## 已知限制

- 无真机/真实账号环境下的验收项（开屏与弹窗队列、系统安装器与更新闭环、My Tags 真实 DOM、推荐效果、去重折叠率）需按验收清单在真机上确认。
- 合并重复采用保守策略：完全改写主标题、缺少封面哈希或页数差异超过 15% 的版本可能不被合并（宁可漏合并，不误合并）；首屏可能残留重复，下次刷新合并。
- 标签偏好界面暂未提供自定义权重（使用默认 ±2）；`DedupeSettings` 的语言/无修正偏好使用默认值。
- 更新检查依赖 `github.com` 资产地址可达；若仅 `api.github.com` 可达而资产不可达，会按「无校验文件拒绝安装」处理。
- 站点的 HTML/API 结构可能变化；诊断与解析均保留降级与错误提示。

## 许可证与致谢

- 本项目以 **GPL-3.0** 许可发布，见 [`LICENSE`](LICENSE)。
- 标签中文译名数据来自 EhTagTranslation（CC BY-NC-SA 3.0 CN），单独遵循其许可，不宣称 GPL。
- 设计思路参考了 EhViewer 等开源客户端的公开实现；仅借鉴思路与端点，不包含其受版权保护的资源。

---

*EH Acg 与 E-Hentai 官方无关。请遵守所在地法律法规与站点规则，仅限 18 岁以上成年人使用。*
