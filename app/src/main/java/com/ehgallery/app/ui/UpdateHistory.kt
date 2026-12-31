package com.ehgallery.app.ui

import com.ehgallery.app.BuildConfig

/**
 * One release in the in-app update history.
 *
 * [notes] are the detailed, user-facing bullet points shown when the entry is
 * expanded in 设置 → 关于与其他 → 历史版本 (no dates and no icons are shown). [summary] is a
 * short set of lines for the first-launch "更新公告" dialog; it is only required
 * for the current release and defaults to empty for older entries.
 */
data class UpdateHistoryEntry(
    val version: String,
    val notes: List<String>,
    val summary: List<String> = emptyList(),
)

/**
 * User-facing release notes shown in 设置 → 关于与其他 → 历史版本, newest first.
 *
 * The current version is not stored here: the UI derives it from
 * `BuildConfig.VERSION_NAME.substringBefore("-debug")` and marks the matching
 * entry with a “当前版本” label. The same derivation is exposed through
 * [currentVersion] / [currentEntry] so the dialog and the settings page agree.
 */
object UpdateHistory {
    val entries: List<UpdateHistoryEntry> = listOf(
        UpdateHistoryEntry(
            version = "1.3.1",
            summary = listOf(
                "⭐ 本地下载导入（来自社区建议）：支持从 EHV / EhViewer 等应用导入已下载的图片文件夹、散图多选和 ZIP/CBZ；重复导入自动跳过。",
                "导入前会提示：图片会复制到应用内存储、占用额外空间，不会修改原文件；导入后显示「本地导入」，点开直接离线阅读，删除只删应用内副本。",
                "⭐ 带 ⭐ 的条目来自社区建议（GitHub Issues）；本版导入功能来自 Issue #1。",
                "更新器支持版本分流：从 1.3.1 起，检查更新会按当前版本选择适合的下一版本；后续版本可设置最低来源版本，避免跨过必要的中间版本。",
            ),
            notes = listOf(
                "⭐ 本地下载导入（社区建议，GitHub Issues #1）：在「历史与下载 → 下载」新增导入入口，点一次即可选择来源。",
                "支持三种来源：① 图片文件夹：可选整个 EHV / EhViewer 下载根目录批量导入，或选单本 / 普通图片文件夹；自动识别 `<gid>-<标题>` 目录、`ComicInfo.xml` 与 `.ehviewer` 元数据，按文件名自然排序，忽略非图片文件。② 散图多选：一次选择多张图片合并为一本，标题自动取文件名公共前缀。③ ZIP / CBZ：支持多选压缩包，优先读取包内 `ComicInfo.xml` / `.ehviewer` 命名，否则用压缩包名；暂不支持 RAR、7z 或加密压缩包。",
                "导入通过系统文件夹 / 文件选择器完成，不需要“所有文件访问”权限，不访问 `/Android/data`；图片会复制到应用内存储，导入前会明确提示占用额外空间，不修改或删除原文件。",
                "导入过程显示进度并可取消；重复导入自动跳过；无可用图片或失败项不会阻塞其他画廊。导入后带「本地导入」标记，点开直接离线阅读（即使有网络也不访问站点）；删除只删应用内副本。导入不联网、不需要登录；分类暂留空，仍可按标题搜索。",
                "更新器版本分流：从 1.3.1 起，`update.json` 支持 `minFromVersionCode`；更新检查若发现 latest 仅允许更高来源版本升级，会从已发布版本中选择当前版本可到达的最高中间版本。这样后续可以让旧版本先升级到合适的下一版，再继续升级；1.2.x / 1.3.0 旧客户端仍按既有 latest 逻辑提示本版。",
                "⭐ 标记说明：带 ⭐ 的更新条目来自社区建议（GitHub Issues）；本版的本地下载导入来自 Issue #1，欢迎大家继续反馈。",
                "其他：保持 1.3.0 的主页 / 搜索 / 收藏 / 下载 / 更新历史能力与 1.2.2 的既有能力。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.3.0",
            notes = listOf(
                "底栏新增「主页」：底部导航顺序改为 主页 / 搜索 / 收藏 / 历史 / 设置；原“历史与下载”在底栏简写为“历史”，页内标题仍为“历史与下载”。底栏支持左右滑动切换，带跟手与吸附动画；切换后保留各页浏览状态，设置根页同样支持左右滑动。",
                "主页改版：左上角新增搜索按钮；原搜索框位置改为「推荐 / EH热门 / EH排行」三个按钮，仅点击切换。推荐保留原有本地个性化算法；EH热门对应官方 Popular；EH排行对应官方 Toplists，支持日 / 月 / 年 / 总榜切换与中文筛选开关。",
                "搜索页改版：搜索框初始位于底部并自动弹出输入法，搜索联想与历史向上弹出；开始搜索后搜索框平移到顶部，保留下滑折叠行为。主页搜索后进入搜索页，返回时清空搜索条件并回到主页；标签搜索页与上传者页保持原有顶部搜索。",
                "收藏、历史、下载页右上角新增搜索按钮，点击后才显示搜索框，仅按标题与分类进行本地搜索；新增一键回顶部按钮，主页、搜索、收藏、历史、下载五个页面均可快速回到顶部。",
                "详情页相似推荐调整为 10 条。",
                "推荐刷新提醒：默认不再常驻显示刷新警告卡片；第一次点击刷新直接执行，3 分钟内第二次点击刷新会弹窗提醒，可在弹窗中勾选“以后不再提示”。设置 → 推荐 新增“刷新提醒”开关（默认开启），关闭后不再弹出，可随时重新开启；推荐说明保留精简的限流提示。",
                "画廊卡片收藏：画廊卡片右下角新增收藏心形按钮，点击可直接打开收藏面板，不再需要先进入详情页。",
                "更新体验：更新历史改为可折叠的手风琴列表，折叠时只显示版本号（及“当前版本”标记）与展开/收起箭头；当前版本默认展开、其余默认收起，同一时间只展开一个版本。更新公告仅显示当前版本概括，并在标题区域提示“详细更新见：设置 → 关于与其他 → 历史版本”；「关于与其他」页合并了检查更新、历史版本、关于/免责声明与反馈，进入该页后可查看更新状态或打开历史版本页并直接展开对应条目。",
                "设置入口精简：设置根页移除独立的「历史版本」「关于与更新」「关于与免责声明」「反馈与建议」入口，合并为「关于与其他」；该页包含检查更新、历史版本、关于/免责声明和反馈。外观、阅读、推荐、搜索、网络与连接诊断、存储等其他设置项保持不变。",
                "其他：修正并保持 1.2.2 的详情页、阅读器、推荐权重、去重与反馈等既有能力；如遇问题可通过 设置 → 关于与其他 → 反馈与建议 反馈。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.2.2",
            notes = listOf(
                "详情页重做：小封面 + 标题（标题最多 3 行，超出可展开/收起；长按可选择文字；顶栏一键复制并带首次小引导）；团队、作者、上传者分别可点进主页；收藏移到顶栏下载旁；元信息只保留类型、评分、页数、收藏数（同尺寸）；标签平铺并收紧间距（不含语言/团队/作者）；缩略图横向条可展开为向下网格并点击跳页；相似推荐 5 本评分最高并按作品标题（含系列/标签上下文）去重；回顶部按钮。",
                "下载移到顶栏：点击后才弹出确认框显示预计大小，页面不再显示文件大小；下载中/已下载/继续下载状态统一在顶栏与弹窗中处理。",
                "阅读器：缩略图浏览改为菜单入口（自适应网格、当前页高亮、点击跳页）；首次进入弹窗选择左右翻页/上下滚动（设置 → 阅读可重选）；阅读菜单改为单选圆点与开关。",
                "推荐机制：适度降低作者/团体标签权重（artist ×0.8、group/circle ×0.7），提高作品/系列大标签权重（parody ×1.5，如蔚蓝档案、碧蓝航线）与角色标签（character ×1.1），内容标签保持中性基准（×1.0）；推荐缓存自动失效重算。",
                "去重修复：双语副标题别名（如 `(Sora iro Encore | 天蓝色的 Encore)`）不再阻断合并；标题缺失左括号（如 `Blue Archive)`）的拼写问题可保守修复（如 Junjou Communication）；旧分组自动重算，重算完成前保留旧自动分组，避免中途退出导致分组丢失。",
                "缩略图修复：详情页与阅读器缩略图按站点雪碧图（sprite）切片的实际位置/尺寸裁切显示；相似推荐加载中显示骨架与提示。",
                "外观：新增莫奈取色（Material You，Android 12+，默认关闭，设置 → 外观手动开启）。",
                "搜索：首页搜索/筛选后按返回键清空条件回首页，而不是直接退出。",
                "反馈渠道：设置 → 反馈与建议，通过 GitHub Issues 提交 Bug 或功能建议（仅这两个模板）；可在应用内复制诊断信息（仅版本、设备/系统与最近一次连接诊断的状态摘要，不含 Cookie、账号或浏览历史），应用不会自动上传。",
                "小米 / HyperOS 系统长截图兼容（仅 Android 12+ 的小米 / Redmi / Poco 设备启用，其他系统不受影响；已加固滚动上限、空闲重置与底部导航偏移）。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.2.1",
            notes = listOf(
                "合并重复修复：标题解析不再把括号附加信息（如 (Blue Archive)）拼进主标题；附加信息在首段或“|”副标题中都统一比较，修复 LOVE RECETTE、Houkago Kyouhansha 等作品的中/英/韩/日版本漏合并。",
                "旧分组自动重算：升级后自动清除旧规则算出的自动分组并在后台用缓存元数据/封面哈希重新计算（保留人工拆分/合并/屏蔽与设置）。",
                "移除搜索本地排序：结果按站点顺序追加，加载新页不再被重新排到上方。",
                "开屏新图标：开屏使用新的插画图标（约 2 秒，含版本号）。",
                "上传者主页：详情页点击“上传者 · 名字”进入上传者主页，只显示该上传者发布的作品；可在其范围内继续关键词/标签/语言/分类等筛选。",
                "其他：去重设置（合并重复/推荐过滤已读组/屏蔽组/暂停恢复）、标签偏好与 My Tags 导入、更新器（检查更新/下载校验/系统安装器）可在 设置 → 推荐 / 关于与更新 中使用。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.2.0",
            notes = listOf(
                "合并重复重做：搜索与推荐流统一按版本链、主标题与附加信息、作者/社团、分类、页数与封面哈希严格合并；新增“其他版本”、手动拆分/合并/整组屏蔽、去重总开关与“已折叠 N 项/加载下一页”；屏内重复只加版本角标，下次刷新再合并。",
                "个性化推荐重做：以标签为核心，结合站点评分、分类与浏览/收藏/阅读反馈；标签共现扩展；每条推荐显示主要命中标签；“不感兴趣”整组隐藏并即时重排、可撤销；支持本地标签偏好与登录后手动只读导入 My Tags；首页删除标签筛选，设置保留四个开关并移除样本数量与抽选方式。",
                "收藏 Tab 修复：从“收藏 → 画廊 → 标签”再点底部“收藏”Tab 会回到收藏列表根页。",
                "登录后收藏同步：登录成功立即刷新收藏，不再需要重启；退出与切换账号同样正确处理。",
                "开屏与启动网络检查：约 2 秒开屏（图标与版本号）；启动时自动做游客网络检查，正常静默，异常弹出“网络连接异常”，10 秒自动关闭或手动关闭；“查看诊断详情”直接显示本次结果，不重复检查。",
                "返回位置与手动刷新：新搜索、切换筛选/排序、登录状态切换回到顶部；从画廊返回保持位置并静默刷新收藏；手动刷新回到顶部。",
                "网络诊断重做：固定检查 e-hentai.org、forums.e-hentai.org、ehgt.org 与真实 *.hath.network 节点，全部使用严格零 Cookie 的游客身份。",
                "GitHub 发布与更新：仓库 AngelinaSLiliya/eh-acg；启动自动检查更新，设置 → 关于与更新 可手动检查、下载并安装；自动下载默认关闭；下载后校验 SHA-256、包名与签名，由系统安装器确认安装，不能静默安装。",
                "画廊详情与观看：下载相关标题/按钮统一为“下载本地/本地下载”，删除下载介绍与解释性尾句，保留进度、大小与错误；“从头观看”始终显示，保留“阅读/继续阅读”与“离线阅读”。",
                "底部栏“历史”改名为“历史与下载”。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.1.2",
            notes = listOf(
                "搜索页跟手收起：在搜索首页/搜索结果向下滚动时，搜索栏随手指滚动连续收起为 48dp 标题栏（“为你推荐 / 搜索 / 搜索结果”），仅主动下滑手势触发、惯性不会收起；上拉连续展开。点标题栏或搜索图标会动画展开搜索框并自动弹出键盘；推荐首页点筛选图标会在标题栏下方展开内联“高频标签筛选”面板（点标签不自动关闭）；其它页面筛选图标打开原搜索筛选。搜索页顶部品牌行与头像已移除，标签搜索页保持固定显示。",
                "搜索结果排序与自动去重：搜索结果页右上角由“已加载 N”改为排序入口（默认顺序 / 评分从高到低 / 页数从多到少 / 页数从少到多）；站点没有全局排序参数，排序仅对已加载结果在本机生效，下滑加载更多后自动重排（菜单内显示已加载数量），切换排序回到结果顶部，不发起新请求、不改搜索条件、不持久化。自动去重：同一作品的多语种/多版本结果（标题中的 [Chinese]/[English]/【中文】、译者/数字版等标记、全半角与大小写差异，且页数相同）自动合并隐藏，保留当前排序下第一条，并在结果上方显示“已自动合并隐藏 N 条重复结果”；相同 gid 直接隐藏；页数不同、标题不同或作者前缀不同不合并；仅显示层处理，不删数据、不改分页与搜索历史，新搜索自然重置。",
                "设置页点击进入：设置根页只保留账号卡片与设置入口列表，每项显示当前状态摘要；外观与主题、阅读、推荐、网络与连接诊断、存储、历史版本、关于与免责声明改为子页，顶部返回箭头或系统返回键回到根页。",
                "推荐手动设置与刷新提示：新增“推送已收藏作品”开关（默认关闭）、样本数量（10–50 部，默认 30 部）与抽选方式（近期收藏 / 收藏内随机）；修改后原推荐缓存失效并重新生成。刷新不要太快——推荐生成会读取收藏页并搜索多个标签，频繁手动刷新或重新生成可能触发站点临时封禁（temporarily banned / opening pages too fast），建议间隔数分钟以上；短时间重复刷新会先弹出确认提醒，遇到限流提示请等待后再试。",
                "未登录推荐提示：开启推荐但未登录时，搜索首页显示“推荐功能需要账号登录才可使用”与“去登录”按钮，同时保留默认画廊流；登录后自动生成推荐。未开启推荐时的简介卡也注明需要登录。",
                "推荐提示可关闭：未开启推荐时，搜索首页的推荐简介卡片右上角可关闭；关闭后不再显示，首页只显示默认画廊流，仍可随时到 设置 → 推荐 开启推荐。",
                "高频标签筛选（点击即取消）：推荐头部与内联面板中的“收藏中的高频标签”可点击筛选（仅本机、不跳转搜索）；选中标签蓝色高亮，已有筛选时点任意高频标签即取消筛选并回到背景色；可与评分过滤叠加，不重新生成推荐、不改缓存、不持久化，新批次重置；标签上下间距已缩小。",
                "收藏面板更易点按：收藏到…/管理收藏面板的收藏夹选项改为整行大卡片（≥54dp 高、行间留白、圆角与边框），点整行任意位置即可选中；选中行高亮加粗并显示勾选，头部实时显示“已选：收藏夹名”，减少点不中或点错收藏夹。",
                "历史版本：设置中新增历史版本页，按新到旧列出 5 个条目（1.1.2、1.1、1.0.7、1.0.1 – 1.0.6 合并、1.0.0），仅版本号+要点、无图标；1.0.1–1.0.6 的重复内容已合并概括（多次图标更新合为一句等），并标出当前版本。",
                "EH 账号提示、注册与用户名显示：设置 → 账号卡片、登录页与网页登录页醒目注明登录或注册的是 E-Hentai（EH）账号（不是其他网站账号）；未登录时账号卡片新增“注册 EH 账号”（系统浏览器打开站点注册页），登录页保留注册入口；已登录时在设置账号卡片与登录页显示用户名——原生登录回退显示输入的用户名，WebView 登录从页面捕获用户名，资料页读取作为增强；未获取到时可点“重新获取用户名”。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.1",
            notes = listOf(
                "搜索首页推荐（默认关闭）：在 设置 → 推荐 手动开启后，按收藏标签重合度生成推荐；支持仅推荐中文、AI 生成内容开关、评分过滤（不限 / 3 星以上 / 4 星以上）、手动刷新与换一批；首次生成约 20–30 秒，缓存 24 小时后自动刷新，未开启/未登录/无收藏时回退默认画廊流。",
                "搜索历史内联：搜索框聚焦且为空时在搜索框下方直接显示历史，可点击搜索、删除单条或清空；移除旧的搜索历史弹层与历史页的搜索记录分段。",
                "历史与下载合并：历史页改为“阅读记录 / 下载”两段；下载列表显示封面、状态、进度与大小，可继续、取消、删除；下载失败项保留并可重试。",
                "入口与离线优先：有网络时从历史/下载先进入画廊详情；无网络且已下载时直接离线阅读并提示；无网络且未下载时留在原页并提示；详情页加载失败且本地有下载时提供“离线阅读（已下载）”。",
                "继续阅读修复与从头阅读：修复纵向阅读继续阅读仍从第 1 页开始；详情页有阅读记录时新增“从头阅读”。",
                "详情标签中文显示：优先显示本地 EhTagTranslation 中文译名（未收录保留英文），点击标签搜索仍使用英文完整标签。",
                "更新公告：每个版本更新后的首次启动显示一次更新公告；1.1 列出 6 条更新要点。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.0.7",
            notes = listOf(
                "阅读器内收藏：阅读时可直接点红心收藏、选择收藏夹/备注或取消收藏；未登录时会提示并进入登录页。",
                "可调预加载：设置 → 阅读新增“预加载图片”滑块（0–30 张，默认 10 张，0 = 关闭），修改即时生效。",
                "阅读缩放升级：纵向模式改为整体缩放（1x–4x）；横向翻页保持单页缩放与放大后平移。",
                "下载与离线缓存：详情页/阅读器菜单可“下载全部”离线保存原始页面，支持续传、取消、删除；已下载页面优先本地读取，回看不重载；可查看下载进度与大小。",
                "复制标题与拖动页码：详情页可复制原文标题/日文标题；阅读器拖动进度条时显示目标页码，松手才跳转。",
                "GIF 动图：阅读页支持 GIF 与动态 WebP 播放。",
                "更新公告：每个版本更新后的首次启动显示一次“更新公告”，本次 6 条。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.0.1 – 1.0.6",
            notes = listOf(
                "应用图标多次更新：更换粉色圆角徽章插画，修复部分桌面透明底变黑与图标偏小的问题，最终改为铺满式自适应图标（并保留方形/圆形回退 PNG）。",
                "应用更名为 EH Acg（调试版显示 EH Acg Debug）；移除启动时的 18+ 使用前确认页，免责声明保留在 设置 → 关于。",
                "详情页标签可点击搜索并新增“标签搜索”页；修复“搜索”Tab 与历史返回时的导航。",
                "连接诊断增强：失败原因分类与解决办法、限流/临时封禁页识别、可展开诊断说明、瞬态网络失败自动重试。",
                "修复阅读器标题与系统状态栏重叠；新增中文标签联想（输入中文/英文匹配本地译名并直接按英文标签搜索）。",
            ),
        ),
        UpdateHistoryEntry(
            version = "1.0.0",
            notes = listOf(
                "首个版本：登录（原生表单 + 网页登录兜底）、搜索与筛选、搜索历史。",
                "画廊详情、站点收藏（收藏夹分类与备注）、收藏页。",
                "内置阅读器（横向翻页 / 纵向滚动、缩放、预加载）与阅读历史。",
                "深浅色主题、连接诊断、关于与免责声明；首次启动显示 18+ 使用前确认。",
            ),
        ),
    )

    /**
     * Human-readable version without the debug suffix ("1.3.0-debug" -> "1.3.0").
     * Kept in one place so the update dialog, the settings page and tests derive
     * the current version from `BuildConfig.VERSION_NAME` the same way.
     */
    fun currentVersion(versionName: String = BuildConfig.VERSION_NAME): String =
        versionName.substringBefore("-debug")

    /**
     * Release entry for [versionName]'s version. Falls back to the newest entry
     * when the installed version is ahead of the bundled history (for example a
     * debug build with a newer versionName).
     */
    fun currentEntry(versionName: String = BuildConfig.VERSION_NAME): UpdateHistoryEntry {
        val version = currentVersion(versionName)
        return entries.firstOrNull { it.version == version } ?: entries.first()
    }

    /**
     * Accordion default: expand the explicitly requested version (used when
     * 关于与其他 opens the history page for the current or a target version) when
     * it exists in [entries]; otherwise expand the current version when it has an
     * entry. Returns null when nothing matches (all rows collapsed).
     */
    fun initialExpandedVersionFor(
        currentVersion: String,
        requestedVersion: String? = null,
    ): String? {
        requestedVersion
            ?.takeIf { requested -> entries.any { it.version == requested } }
            ?.let { return it }
        return currentVersion.takeIf { current -> entries.any { it.version == current } }
    }

    /**
     * Accordion toggle: at most one entry is expanded. Opening another version
     * collapses the previous one; tapping the already expanded version collapses
     * it (returns null).
     */
    fun toggleExpandedVersion(currentlyExpanded: String?, clickedVersion: String): String? =
        if (currentlyExpanded == clickedVersion) null else clickedVersion

    /**
     * 1.3.0: turns a remote release's `notes` (plain text from update.json or
     * Markdown from the GitHub Release body) into detailed bullet lines for
     * the 历史版本 page. Used when 关于与其他 opens a version that is newer than
     * the statically bundled history entries (e.g. an available v1.3.1).
     */
    fun releaseNotesLines(notes: String): List<String> {
        val lines = notes.lines()
            .map { raw ->
                raw.trim()
                    .replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^[-*•]\\s+"), "")
                    .replace(Regex("^>\\s*"), "")
                    .replace("**", "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
        return lines.ifEmpty { listOf("该版本暂无详细更新说明，可在 GitHub Releases 查看。") }
    }
}
