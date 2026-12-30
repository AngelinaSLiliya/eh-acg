# EH Acg

> **EH Acg** 是一个为 Android 打造的 E-Hentai（e-hentai.org）第三方阅读客户端：**无广告、无跟踪、无账号上传**，把「找得到、看得舒服、不被重复内容淹没」做好。
>
> **当前版本**：1.2.2（versionCode 15）· **平台**：Android 8.0+（API 26+）· **许可证**：GPL-3.0
>
> 下载与更新说明：**GitHub Releases**（[AngelinaSLiliya/eh-acg/releases](https://github.com/AngelinaSLiliya/eh-acg/releases)）。

> 这是第三方、非官方客户端，与 E-Hentai 官方无关。应用不托管、不存储、不传播任何图库内容；内容全部来自 `e-hentai.org`。仅限所在地法律允许的 18 岁以上成年人使用，请遵守站点规则。

---

## 为什么选择 EH Acg（优点）

### 干净、专注

- **无广告、无统计 SDK、无第三方推送、无后台静默行为**；只有「搜索 / 收藏 / 历史与下载 / 设置」四件事。
- 开源可审计（GPL-3.0）；APK 固定签名，更新包校验签名与 SHA-256；体积约 14.5 MB。
- 尊重站点：不内置代理、不做全站爬取、不模拟点击刷量；请求走系统网络。

### 重复内容更少，而且不会「误合并」

- 搜索（默认流/标签页）与推荐流统一做**作品级去重**：多语种、重传、版本链（续章/修订/被替换版本）都能折叠。
- **宁严勿松**：版本链命中，或「主标题 + 附加信息 + 序号 + 作者/社团 + 分类 + 页数 + 封面哈希」全部满足才合并；封面哈希只用已加载/缓存的缩略图，**不额外下载图片**。
- **可解释、可控制**：页尾「已折叠 N 项」；卡片角标「同作品 N 个版本」→ 查看**其他版本**、手动**拆分/合并/屏蔽整组/恢复自动**；设置里可关去重总开关或只关「推荐中过滤已读作品组」。
- **不拖慢、不刷站**：只对实际进屏的条目按批请求 gdata（≤25/次、≥5 秒、缓存、失败不重试）；不增加 HTML/图片请求；推荐生成阶段 0 次 gdata。
- **不跳动**：从未进屏的重复直接移除；屏内/已浏览过的只加角标，下次刷新再合并。

### 更懂你的推荐，数据留在本机

- 以**标签**为核心：本地语料 TF-IDF + 标签共现「枢纽标签」+ 加权 Jaccard/余弦，结合站点评分（质量先验）、分类与**浏览/收藏/阅读进度**反馈。
- **更看重作品/系列**：`parody` 大标签（如蔚蓝档案、碧蓝航线）×1.5、`character` ×1.1，内容标签中性 ×1.0；作者 ×0.8、团体 ×0.7 适度降权，避免被单一作者/社团刷屏。
- **每条推荐都说明原因**：卡片下方显示「命中：…」标签；**「不感兴趣」即时生效**（整组隐藏、标签降权、当前池重排），可撤销。
- **冷启动**：本地**标签偏好（喜欢/不看）**；登录后可**手动只读导入 My Tags**（不写回、不定时拉取）。
- **隐私优先**：反馈/偏好/推荐缓存全在本机，按账号隔离、登出清空；不做全站语料/全局 IDF、不做本地用户评分、不上传任何偏好。
- 保留四个推荐开关（总开关 / 仅推荐中文 / 推荐 AI 生成内容 / 推送已收藏作品）；固定近期 30 部收藏 + 时间衰减。

### 阅读体验舒服

- 内置阅读器：**横向翻页 / 纵向滚动**、LTR/RTL、双击/双指缩放、拖动进度条预览页码、常亮、进度自动保存与**继续阅读**。
- **图片预加载**：0–30 张可调（默认 10 张，0 = 关闭），翻页更顺滑。
- **从头观看**始终可用；支持 GIF 与动态 WebP；**下载本地**（续传/取消/删除/失败重试），已下载页面优先本地读取；「历史与下载」统一管理。
- 收藏面板整行大卡片、收藏夹与备注、阅读器内红心收藏；详情标签优先显示中文译名（点击仍按英文完整标签搜索）。

### 隐私与安全

- 登录 Cookie 使用 Android Keystore 加密保存；退出登录清理本机登录态。
- **网络诊断严格零 Cookie**（独立游客客户端，不带登录身份探测站点）。
- **全局熔断**：站点限速/临时封禁（429/403/503 等）时暂停全部站点请求（含图片）并持久化截止时间；搜索页与设置页显示原因与剩余时间，可手动提前恢复。普通断网/超时不误触发。
- **更新检查不带 E-Hentai Cookie**；下载 APK 后校验 SHA-256、包名、versionCode 与签名，再由系统安装器确认，**不能静默安装**。

### 细节到位

- **开屏**约 2 秒（新图标 + 版本号）；启动时后台做四目标游客网络检查：正常静默，异常弹「网络连接异常」（10 秒自动关/手动关），点「查看诊断详情」直接跳到设置并展示本次结果（不重复探测）。
- **四目标诊断**：`e-hentai.org`、`forums.e-hentai.org`、`ehgt.org` 与真实 `*.hath.network` 节点（自动发现、24h 缓存；单节点 403/404 为 WARN、无子域为 SKIPPED；forums 的 Cloudflare 仅 WARN）。
- **位置记忆**：新搜索/切换筛选/排序/登录切换回顶；从画廊返回保持位置；收藏页静默刷新；手动刷新回顶。
- **防误触限流**：推荐手动刷新 3 分钟内再次触发先确认；有「刷新不要太快」提示。
- **省心更新**：启动自动检查（24h 节流 + ETag），设置 → 关于与更新 可手动检查、下载、安装；自动下载默认关闭。
- **小米长截图兼容**：针对 Android 12+ 的小米 MIUI / HyperOS 设备做了系统截长屏兼容（仅小米设备启用）；横向翻页阅读器本身不支持，请用纵向滚动或列表/设置/详情页测试。

---

## 安装

**推荐：从 GitHub Releases 下载最新 APK**（[releases](https://github.com/AngelinaSLiliya/eh-acg/releases)）：

| 资产 | 说明 |
|---|---|
| `EH-Acg-<版本>-release.apk` | 日常安装（release，正式签名，`com.ehgallery.app`） |
| `update.json` / `SHA256SUMS.txt` | 版本清单与校验值（应用内更新器使用） |

- **Release 只发布 release APK 与校验清单**；debug 构建仅用于本地开发/测试，不随 Release 发布。
- 要求 Android 8.0（API 26）及以上；包含 `arm64-v8a / armeabi-v7a / x86_64 / x86`。
- 安装时需允许「安装未知应用」；首次启动会显示约 2 秒开屏。
- 1.1.2 及更早版本没有内置更新器，升级到 1.2.0 需手动安装一次；从 1.2.0 起支持在应用内「关于与更新」检查并下载新版本（校验 SHA-256/签名后由系统安装器确认安装）。v1.2.2 已发布到 GitHub Releases（[下载](https://github.com/AngelinaSLiliya/eh-acg/releases/tag/v1.2.2)），应用内可检查到该版本。
- 本仓库不包含签名密钥与 `keystore.properties`；自行构建 release 可使用自己的签名（升级需同签名）。

---

## 反馈与建议

- 通过 GitHub Issues 提交，仅提供两个模板：**Bug 反馈**（[新建](https://github.com/AngelinaSLiliya/eh-acg/issues/new?template=bug_report.yml)）与**功能建议**（[新建](https://github.com/AngelinaSLiliya/eh-acg/issues/new?template=feature_request.yml)）；已有反馈见 [Issues](https://github.com/AngelinaSLiliya/eh-acg/issues)。
- 应用内入口：**设置 → 反馈与建议**；也可以直接点上面的链接。提交 Issue 需要 GitHub 账号。
- 应用不会自动上传任何数据。反馈页可**手动复制诊断信息**（版本、设备/系统、最近一次连接诊断的状态摘要，不含 Cookie、账号、浏览历史或图库内容），由你自行决定是否粘贴到 Issue。
- **请勿**在 Issue 中附带账号密码、Cookie、登录态或带 token 的图库链接；截图与日志请先自行打码。

---

## 功能地图

- **登录**：原生账号密码登录 + 网页登录（只读捕获用户名）；登录后立即同步收藏。
- **搜索**：关键词/标题/作者/标签/语言/分类/评分/页数筛选；标签搜索页；内联搜索历史；搜索栏跟手折叠为 48dp 标题栏；可在 **设置 → 搜索** 开启「搜索时默认加上中文筛选」；首页搜索/筛选后按返回键先清空条件回首页（再按一次才退出）。
- **首页推荐**（默认关闭、需登录）：按组计分、每批 30 组、「换一批」、评分筛选、刷新确认、命中标签、「不感兴趣」与撤销。
- **合并重复**：搜索/默认流/标签页/推荐流；「其他版本」、拆分/合并/屏蔽整组、总开关、已读组过滤开关、暂停状态与恢复。
- **画廊详情**：左侧小封面 + 标题（标题最多 3 行，可展开/收起；长按可选择文字；顶栏一键复制并带首次小引导）；**团队 / 作者 / 上传者均可分别点进主页**；类型、评分（不显示评分人数）、页数、收藏数（同尺寸）；标签全部平铺并收紧间距（不含语言/团队/作者）；**横向缩略图条**可展开为 4 列向下网格（点击直接进入阅读器对应页）；**相似推荐**（5 本评分最高、按作品标题含系列上下文去重）；**回顶部**按钮；收藏心形在**顶栏下载旁**；下载在顶栏（点击弹确认框显示预计大小，页面不显示大小）；浏览器打开。
- **内置阅读器**：横/纵、缩放、**图片预加载**、GIF/WebP、进度恢复、离线阅读、阅读器内收藏；**缩略图浏览**（右上角菜单 →「缩略图浏览」，自适应网格、当前页高亮、点击跳页）；首次进入弹窗选择左右翻页/上下滚动（设置 → 阅读可重选）；菜单为单选圆点 + 开关。
- **收藏**：收藏夹分类、备注、搜索、长按取消收藏；底部「收藏」Tab 始终回到收藏根页。
- **历史与下载**：阅读记录 + 下载列表（进度/大小/继续/取消/删除/重试）；无网络且已下载可直接离线阅读。
- **设置**：账号、外观（主题 + 莫奈取色，Android 12+ 手动开启、默认关闭）、阅读（含重新选择阅读方式）、搜索（默认中文筛选）、推荐（四开关 + 标签偏好 + My Tags 导入 + 合并重复设置）、网络与连接诊断（四目标游客诊断）、存储、历史更新说明、关于与更新、**反馈与建议（GitHub Issues：Bug / 功能建议）**。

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
  1. 标题：解码 HTML 实体 → NFKC/小写/标点归一；按首个 `|`/`｜` 分段，主标题取第一段**正文**（不含括号附加信息）；括号只删除**活动、社团/作者、语言/翻译/版本类修饰**（含语言标记后紧邻的译者组），其余保留为**附加信息**且双方必须一致；附加信息无论在首段还是副标题中都参与比较，**不因位置不同而漏合并**；序号/范围/合集/续篇/番外检查所有分段；冲突或不确定 → 不合。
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

---

## 许可证与致谢

- 本项目以 **GPL-3.0** 许可发布，见 [`LICENSE`](LICENSE)。
- 标签中文译名数据来自 EhTagTranslation（CC BY-NC-SA 3.0 CN），单独遵循其许可，不宣称 GPL。
- 设计思路参考了 EhViewer 等开源客户端的公开实现；仅借鉴思路与端点，不包含其受版权保护的资源。

---

*EH Acg 与 E-Hentai 官方无关。请遵守所在地法律法规与站点规则，仅限 18 岁以上成年人使用。*
