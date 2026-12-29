# E-Hentai 接口调研笔记（EH Acg · 2026-12-29）

> 调研范围：`e-hentai.org`（表站）、`forums.e-hentai.org`（登录/资料）、`api.e-hentai.org`（showpage）、`ehgt.org` / `*.hath.network`（图片）。
> 环境：本机代理 `http://<local-proxy>`，Python 3.13 `urllib`（脚本见 `.analysis/reference/`），**未登录、未发任何写入请求**，测试页面均为 Non-H 分类。
> 参考源码快照：`reference/neko/EhViewer-master/`（EhViewer-NekoInverter，master，2026-12-27）、`reference/sxj/Ehviewer_CN_SXJ-BiLi_PC_Gamer/`（xiaojieonly，BiLi_PC_Gamer，2026-12-25）、`.analysis/reference/ehpanda_*`（EhPanda，main，2026-12-28，仅交叉验证）。
> 只借鉴端点、解析思路、UX；未复制大段代码。GPL-3.0 / MIT 许可注意见 §8.7。

## 状态图例

| 标记 | 含义 |
|---|---|
| ✅ | 本次匿名实测（HTTP 状态/HTML 已抓取；原始响应在 `.analysis/reference/raw/`，精简样例在 fixtures） |
| 📄 | 参考源码/官方 Wiki 确认，本次未登录实测 |
| ⚠️ | 未验证 / 有风险 / 只能推断，上线前需真机+真账号复测 |
| ❌ | 已实测否定或当前无效 |

**一句话结论（先看这个）**

1. 站点默认搜索结果已改为 **Compact 表格布局** `table.itg.gltc`（25 条/页），不再是旧的 `itg gld` 缩略图网格；是 `sl` Cookie 决定的。`inline_set=dm_t` 会 302 写 `sl=dm_1` 得到旧式 `div.itg.gld`；`sl=dm_0` / 无 Cookie 为 compact；`sl=dm_2/3/4` 分别为 Extended/Minimal/Minimal+。
2. 搜索分页**没有 `page=N`**（实测被忽略），用 `#unext/#uprev` 里的 `next=<gid>` / `prev=<gid>` 游标；`f_cats` 是**排除位掩码**（当前映射 NON_H=256，旧资料里的 64 已过时）；搜索**没有排序参数**，只有默认的发布时间倒序。`f_srdd`（最低评分 2/3/4/5）、`f_spf/f_spt`（页数范围）本次实测确实生效；`advsearch=1` 按站内 JS 一并带上。
3. 阅读页图片可直接 HTTP 取（匿名、无需 Referer，`image/webp` 200）；原图 `/fullimg/...` 需登录（实测 302 到 `bounce_login.php`）。`POST api.e-hentai.org/api.php {method:"showpage",gid,page,imgkey,showkey}` 匿名可用，返回 JSON，是阅读器最稳的数据源。
4. `forums.e-hentai.org` 登录 GET/POST 在当前网络下均返回 **403 + `cf-mitigated: challenge`**（Cloudflare）；原生登录必须做“403 challenge 检测 → WebView 通过验证/兜底登录 → 导入 Cookie”。EhPanda 2026-12 的修复记录与我们的实测一致。
5. 收藏页/收藏弹窗匿名都会被 302 到 `bounce_login.php`，**HTML 结构与写操作无法匿名实测**；本笔记给出参考实现的字段/选择器，全部标 📄/⚠️，上线前必须用真账号复测。
6. 封面不显示的高概率原因：懒加载 `data-src`（`src` 是 1×1 gif 占位）、旧图床 host 失效、图片请求缺浏览器 Headers、代理/VPN 只覆盖主站不覆盖 `*.hath.network`、缩略图状态共用 bug、详情页雪碧图未裁切、WebP 解码。逐条有 SXJ changelog/源码证据，见 §6.4。

---

## 0. 通用请求约定（所有接口）

- Base：`https://e-hentai.org/`；不涉及 exhentai。
- 请求头（实测可用）：
  ```
  User-Agent: Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/<WebViewVersion>.0.0.0 Mobile Safari/537.36
  Accept: text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8
  Accept-Language: en-US,en;q=0.9
  Referer: https://e-hentai.org/            （HTML/API 建议带；图片实测可省）
  ```
  EhViewer 就是用 **WebView 版本拼 UA**（`ChromeRequestBuilder.kt`），这样和 WebView 的 `cf_clearance` 绑定更一致。不要用 `curl/..`、`okhttp/..` 默认 UA。
- 登录态 Cookie：`ipb_member_id`、`ipb_pass_hash`、`igneous`（+ CF 的 `cf_clearance`）。没有 `igneous` 可能短期能用、之后掉登录（📄 EhPanda `12-RESEARCH.md` 明确列出这三项）。
- 匿名轻量 Cookie：`nw=1`（不再弹内容警告，可选）、`sl=dm_1`（搜索/收藏列表布局，见 §1.1）。
- 响应编码 UTF-8（页面 `<meta>` 未写 charset，但实测是 UTF-8）；标题里常见 `&amp;` 等 HTML 实体，需解码。
- 3 秒搜索节流：Wiki 写明“searches may only be performed once every 3 seconds”；本次 0.4s 连发两次都正常返回（详见 §1.5），但仍建议客户端强制 ≥3s 间隔，不要依赖服务端。
- 时间字段（Posted）：站点渲染的 `yyyy-MM-dd HH:mm` 文本；未验证时区，先按“站点时间文本”展示或标 UTC，不要擅自换算。

---

## 1. 搜索

### 1.1 URL 与参数（✅ 除注明外均已实测）

```
GET https://e-hentai.org/?f_search=<urlencoded>&f_cats=<excluded-mask>[&advsearch=1&f_srdd=..&f_spf=..&f_spt=..][&next=<gid>|prev=<gid>]
```
（参数顺序无关；站内链接会重排，并保留 `f_search/f_cats/...`。）

| 参数 | 含义 | 取值/语义 | 状态 |
|---|---|---|---|
| `f_search` | 关键词 | 单个 UTF-8 字符串；UI 输入框 `maxlength=200`、Wiki 明确“最大搜索串 200 字符”。空则省略。语法见 §1.2 | ✅ |
| `f_cats` | **排除**哪些分类 | 0..1023 位掩码；bit 置 1 = 排除该分类。`ALL=1023`，`f_cats = 1023 & ~selectedMask`。全部选中可省略或 0；一个都不选则 1023 | ✅ |
| `advsearch` | 高级搜索开关 | `1`。站内表单只有打开高级面板才带此参数；建议只要用了高级条件就带上 | ✅（JS 源码） |
| `f_srdd` | 最低评分 | `0`（Any）、`2`、`3`、`4`、`5`；**没有 1 星** | ✅ 生效 |
| `f_spf` / `f_spt` | 页数下限 / 上限 | 整数（maxlength=4）；只填一端时另一端留空或 0；`0`/空视为未设 | ✅ 生效 |
| `f_sh` | Browse Expunged Galleries | `on`（只搜已删除/expunged 的画廊） | 📄 JS/Wiki |
| `f_sto` | Require Gallery Torrent | `on` | 📄 JS/Wiki |
| `f_sfl` / `f_sfu` / `f_sft` | 对 Language / Uploader / Tags **禁用我的过滤器** | `on` | 📄 JS/Wiki |
| `f_sr` / `f_sp` | 旧客户端用的“启用最低评分/页数”开关 | 站内 JS 已不渲染；Neko 仍发 `f_sr=on`/`f_sp=on`。本次 `f_sr=on` 与不带结果相同；`f_srdd`、`f_spf/f_spt` 单独就生效 | ✅ 不必要 |
| `next` / `prev` | 结果游标 | 整数 gid（正则允许 `\d+(-\d+)?`）。`next=` 当前页最后一个 gid（更旧方向）；`prev=` 当前页第一个 gid（更新方向）。**直接跟随 `#unext`/`#uprev` 的 href，不要自己拼** | ✅ |
| `page` | — | ❌ 搜索页无效（`page=1` 与首页结果完全相同） | ✅ 否定 |
| `f_shash` | 按图片 SHA-1 搜 | 文件搜索/图片搜索用；不在 MVP | 📄 |
| `seek` / `jump` / `range` | 日期/偏移跳转与范围条 | 顶栏跳转功能；`seek=YYYY-MM-DD`、`jump=3d` 等。MVP 可忽略 | 📄 JS |
| 旧高级参数 `f_sname/f_stags/f_sdesc/f_storr/f_sdt1/f_sdt2` | 旧版名称/标签/描述/种子/日期搜索 | 当前站内 JS 已无；SXJ 旧代码仍在发；**不要使用** | ⚠️ 视为废弃 |

**分类位映射（✅ 两处独立确认：站内搜索框 `cat_*` 的 onclick 值 + 当前 Neko `EhUtils` 常量）**

| 分类 | 位值 | CSS `ct*` |
|---|---|---|
| Misc | 1 | ct1 |
| Doujinshi | 2 | ct2 |
| Manga | 4 | ct3 |
| Artist CG | 8 | ct4 |
| Game CG | 16 | ct5 |
| Image Set | 32 | ct6 |
| Cosplay | 64 | ct7 |
| Asian Porn | 128 | ct8 |
| Non-H | 256 | ct9 |
| Western | 512 | cta |

`ALL = 0x3ff = 1023`。例：只看 Non-H → `f_cats = 1023 - 256 = 767`（实测只返回 Non-H）。

> 历史坑：旧 E-Hentai / 旧 EhViewer 注释里 Non-H=64、ImageSet=128、Cosplay=256、AsianPorn=512、Western=32 的映射**已过时**；当前值以本表为准。

**实测覆盖说明（避免误读 ✅）**：本次实际发过的搜索条件只有 `f_search`、`f_cats`、`advsearch=1`、`f_srdd=4`、`f_spf=20/f_spt=60`、`f_sr=on`（无影响）、`next/prev`。`f_srdd` 的 2/3/5 取值来自站内 `<select>` 选项（未逐个发请求）；`f_sh`、`f_sto`、`f_sfl`、`f_sfu`、`f_sft` 仅由站内 JS/Wiki 确认（未实测触发，且部分只对登录用户的自定义过滤器有意义）；`f_search` 的 200 字符、5/10/10 项数限制来自输入框 `maxlength=200` 与 Wiki（**未做越界实测**）；空结果页、`f_cats=1023`（全不选）未抓样本。上线前如需强依赖这些边界，请补真账号/受控测试。

**布局参数 / Cookie（✅）**

| 站内选项 | `inline_set=` 值 | 结果 Cookie | DOM 容器 | 说明 |
|---|---|---|---|---|
| Thumbnail | `dm_t` | `sl=dm_1` | `div.itg.gld` | 旧式网格，`div.gl1t`，无上传者、无标签 |
| Extended | `dm_e` | `sl=dm_2` | `table.itg.glte` | `tr` + `td.gl1e/gl2e`，有上传者、标签 |
| Minimal | `dm_m` | `sl=dm_3` | `table.itg.gltm` | 懒加载，有上传者 |
| Minimal+ | `dm_p` | `sl=dm_4` | `table.itg.gltm` | 同 Minimal |
| Compact | `dm_l` | （干净会话下无 Set-Cookie） | `table.itg.gltc` | **匿名默认** |
| （直接设 Cookie） | — | `sl=dm_0` → compact；`sl=dm_5/6` → 回退 compact | compact | 可用来强制 compact |

- `inline_set` 不是直接生效的查询参数：请求会 **302** 到去掉 `inline_set` 的 URL，并（除 `dm_l` 外）`Set-Cookie: sl=dm_N; Max-Age=31536000; path=/; domain=.e-hentai.org`。App 若要固定布局，直接维护 `sl` Cookie 更省一次跳转。
- 实测 `Cookie: sl=dm_1` 时页面 select 的 selected 是 `t`，`dm_2→e`、`dm_3→m`、`dm_4→p`、`dm_0/5/6→l`。
- 建议：**同时支持 compact（默认）和 gld（可选固定）**；不要假设旧 `itg gld` 一定存在。参考项目 Neko/SXJ 都已改成同时解析新布局（`GalleryListParser` 里先找 `glname` / `glthumb`，再回退 `gl1e/gl3e/gl5t`）。

**排序（重要）**

- 搜索**没有排序参数**（没有 `f_sort` / `f_sr` 排序）。实测 `f_search=Test` 结果按 Posted 时间从新到旧；`language:english$` 同样。站内表单只有布局下拉，无排序。
- 若产品要求“排序”，只能：① 默认“最新”；② 对已加载结果做客户端排序（非全局）；③ 用 Toplists（`/toplist.php?tl=...`，另行调研）或收藏页排序；④ 高级搜索里 `f_srdd` 是**最低评分过滤**，不是排序。
- 收藏页有排序（`inline_set=fs_p`/`fs_f` 或设置项 `fs`），见 §4。

**推荐 URL 构造代码（Kotlin/OkHttp 风格）**

```kotlin
val ALL = 1023
val selected = categories.fold(0) { acc, c -> acc or c.bit }   // 用户勾选的分类
val builder = "https://e-hentai.org/".toHttpUrl().newBuilder()
    .addQueryParameter("f_search", query.trim())          // 不要拆词/不要二次编码
if (selected != ALL) builder.addQueryParameter("f_cats", (ALL and selected.inv()).toString())
val adv = minRating in 2..5 || pageFrom != null || pageTo != null || expunged || requireTorrent ||
          disableLangFilter || disableUploaderFilter || disableTagFilter
if (adv) {
    builder.addQueryParameter("advsearch", "1")
    if (expunged) builder.addQueryParameter("f_sh", "on")
    if (requireTorrent) builder.addQueryParameter("f_sto", "on")
    if (disableLangFilter) builder.addQueryParameter("f_sfl", "on")
    if (disableUploaderFilter) builder.addQueryParameter("f_sfu", "on")
    if (disableTagFilter) builder.addQueryParameter("f_sft", "on")
    if (minRating in 2..5) builder.addQueryParameter("f_srdd", minRating.toString())
    if (pageFrom != null || pageTo != null) {
        builder.addQueryParameter("f_spf", pageFrom?.toString() ?: "")
        builder.addQueryParameter("f_spt", pageTo?.toString() ?: "")
    }
}
// 分页不要传 page；下一次请求直接使用返回的 #unext href
```
> 说明：`f_search` 用 `HttpUrl.addQueryParameter` 会正确编码空格、`&`、`#`、`+`、`%`、中文；实测 `%3A`（:）、`%24`（$）、`%22`（"）均被服务端正常解码，无需手写转义。`Cookie: sl=dm_1` 通过 OkHttp CookieJar 设置一次即可。

**实测查询样例与期望解析**

| 查询 URL | 结果摘要（2026-12-29） |
|---|---|
| `https://e-hentai.org/?f_search=Test&f_cats=767` | 200；compact；`Found about 50 results.`；25 行；首条 gid `4038697` token `248e8cb40d`，title `(C74) [N de Motte (KOIZUMI)] The Fool and Hideyoshi Overnight (Baka to Test to Shoukanjuu)`，Non-H，19 pages，uploader `Benjiboyo`，posted `2026-07-08 12:06`，rating sprite `background-position:0px -21px`（≈4.5，详情精确 4.63），thumb `https://ehgt.org/w/01/348/34716-bwlvxwqd.webp`；`#unext` = `/?f_search=Test&f_cats=767&next=2336861` |
| `https://e-hentai.org/?f_search=artist%3Akoizumi&f_cats=767` | 200；`Found 3 results.`；gid `4038697`、`2705783`、`605105`；无 `#unext`（span） |
| `https://e-hentai.org/?f_search=title%3A%22animator+skill%22&f_cats=767` | 200；`Found 1 result.`；gid `3897404`（`The Animator Skill Test Trace and Tap-Wari Test: Levels 6 & 5 (English Edition)`），59 pages，rating 5.0（`0px -1px`，详情 4.81） |
| `https://e-hentai.org/?f_search=language%3Aenglish%24&f_cats=767` | 200；`Found about 6,500 results.`；第一条 gid `4437728`；`#unext` 含 `next=4409512` |
| `https://e-hentai.org/?f_search=artist%3A%22af+kuro%22&f_cats=767` | 200；`Found 14 results.` |
| `https://e-hentai.org/?f_search=test+-language%3Ajapanese&f_cats=767` | 200；`Found about 50 results. Excluded 16 galleries from this page.`；`next=1423765` |
| `https://e-hentai.org/?f_search=~artist%3Akoizumi+~artist%3Ablade&f_cats=767` | 200；`Found about 30 results.`（OR 生效） |
| `https://e-hentai.org/?f_search=uploader%3ABenjiboyo&f_cats=767` | 200；`Found 2 results.`（`4038697`、`3468939`） |
| `https://e-hentai.org/?f_search=test&f_cats=767&advsearch=1&f_srdd=4` | 200；`Found about 40 results.`（无评分过滤时约 50） |
| `https://e-hentai.org/?f_search=test&f_cats=767&advsearch=1&f_spf=20&f_spt=60` | 200；`Found about 30 results.`（首条 `3897404` 59 pages 等） |
| `https://e-hentai.org/?f_search=Test&f_cats=767&next=2336861` | 200；第 2 页；首条 gid `2260382`；`#uprev` 含 `prev=2260382`，`#unext` 含 `next=767371` |

### 1.2 查询语法（📄 官方 Wiki，2026-12-23 版；✅ 部分实测）

官方页面：https://ehwiki.org/wiki/Searching （`Gallery Searching`，本地副本 `raw/ehwiki_searching.txt`）。要点：

- 词之间用空格分隔，逗号被忽略。
- `"..."`：精确短语（可含空格）。
- `_`：把多个词当作一个词（等价于空格连接后的短语）。
- `*` / `%`：后缀通配（只能用在词尾，匹配 >1 个字符）。
- `-term`：排除；**对 slave tag 无效**，要用 master tag。
- `~term`：OR 前缀（参与 OR 的词都需带 `~`）。
- `:`：命名空间或限定符。
- `$`：加在标签末尾做精确标签匹配，只匹配标签、不匹配标题；也可用于排除临时标签。例：`f:wolf$` 不会匹配 `wolf girl`。
- 命名空间（含别名）：`artist(a)`、`character(c/char)`、`cosplayer(cos)`、`female(f)`、`group(g/circle)`、`language(l/lang)`、`location(loc)`、`male(m)`、`mixed(x)`、`other(o)`、`parody(p/series)`、`reclass(r)`。
- 限定符：`tag:`（全命名空间标签，如 `tag:rimjob$`）、`weak:`（1–9 级弱标签，不能用于排除）、`title:`（英/罗马上标题和日文标题都搜）、`uploader:`、`uploaduid:`、`gid:`、`comment:`、`favnote:`（仅收藏内搜索）。
- 标题搜索可能匹配词中间（`berry` 可命中 `Strawberry`）；标签搜索只从标签开头或词开头匹配（`berry` 不命中 `strawberry`）。
- 不限定命名空间/限定符的词，同时匹配标题（英+日）与标签。
- 短词/常见词（a, an, the, and, to, in, of, big, small 等）不加引号时会被自动合并——这就是为什么**用户输入原样传、不要自己拆词**。
- 限制：
  - 搜索间隔 ≥3 秒（见 §1.5）。
  - 包含项（名称+标签）最多 **5** 个；排除项最多 **10** 个；comment+favnote 包含+排除最多 **10** 个。
  - `uploader:`、`uploaduid:`、`gid:` 不计入上述项数限制；排除的 `title:` 不计入，但都受 **200 字符**搜索串上限约束。
  - 某些关键词被屏蔽，返回空结果。
  - 高级页数范围过窄（min>1000、max<10、min/max>0.8、min-max<20）可能返回空。
- 本次实测注意到的怪事：`title:test` 的结果里出现 gid `3332795`，其详情页 `#gn/#gj` 与标签都不包含 `test`（详情页全文都没有 "test"）。说明标题匹配可能有模糊/索引怪癖，**不要假设 `title:` 是严格子串**；如果业务要求精确，可客户端二次校验标题。（⚠️ 现象已实测，原因未知。）

**用户输入 → f_search 的推荐规则（可直接照做）**

1. **原始输入永远原样作为一个 `f_search` 值**：不拆词、不改写、不重新加引号；保留 `:`、`$`、`"`、`-`、`~`、`*` 等操作符。UI 的“高级筛选”是**额外追加**限定词，不要塞进已有引号里。
2. **结构化筛选拼附件**（都以空格连接在原始 query 之后）：
   - 作者：`artist:"<name>"`（名字里可能有空格，务必加双引号；若名字含 `"`，先去掉/替换为空格；必要时用 `artist:<name>$` 精确，未实测 `$` 与引号组合，建议先用普通引号）。
   - 标签：`<namespace>:"<tag>"`，例如 `female:"big breasts"`；需要精确时 `female:"big breasts"$`（Wiki 的 `$` 示例是 `f:wolf$` / `tag:rimjob$`，与引号组合未单独实测）。
   - 语言：`language:english$`、`language:chinese$`、`language:japanese$`、`language:korean$` 等（用 `$` 防 `english` 命中 `english translated` 等；`language:translated`、`language:rewrite` 也常用）。
   - 名称：`title:"<phrase>"`。
   - 排除：`-<term>`，如 `-language:japanese`、`-female:"..."`。
   - 上传者：`uploader:<name>`（名字含特殊字符时改用 `uploaduid:<uid>`；或走 `/uploader/<urlencoded name>` 页面）。
   - 收藏内备注：`favnote:"..."`（仅 `/favorites.php`）。
3. **空格与特殊字符**：仅在拼接限定词时用单个空格连接；用户输入的连续空格不需要压缩（服务端容忍）；引号内的 `"` 必须处理（E-Hentai 没有转义引号语法，建议直接剔除）。**不要**手动把空格替换成 `+`（交给 URL 编码）；**不要**把 `:` `$` `"` 预先转义后再编码（双重编码会把 `%3A` 当字面量）。实测标准 urlencode（`%3A`、`%24`、`%22`、`+` 表空格）完全可用。
4. **长度**：拼接后的最终 `f_search` 按 200 字符上限截断/阻止提交（输入框 `maxlength=200`、Wiki 200 chars；按 Unicode 码点计数，CJK 也按字符算；若担心服务端按字节，可对超长 CJK 保守提示）。达到上限时提示用户减少筛选条件，而不是静默截断操作符。
5. **项数**：粗略统计空格分隔的**未加引号**词（引号内空格不算）中的包含项/排除项；超过 5 个包含或 10 个排除时给 UI 警告（可能返回空或只取前几个）。上传者/gid 不计数。
6. **空查询**：`f_search` 为空就**不发送**该参数（或发送空值）；只靠分类/高级条件也能出结果。
7. **特殊输入边界**：
   - 只有引号/操作符（如 `artist:`、`"`、`-`、`$`）→ 原样发，但 UI 可提示语法不完整；不要自作主张补全。
   - 输入以 `-` 开头、`~`、`$`、中文、emoji：原样 UTF-8 编码；不可用 ASCII-only 编码。
   - 用户粘贴了整段带 `?f_search=...` 的 URL：提取 `f_search` 参数后原样放入。
   - 输入含 `&`、`#`、`+`、`%`：必须 URL 编码；推荐用 `HttpUrl` 构建（不要手拼）。
   - `"` 不闭合：原样发；如结果异常，提示检查引号。
   - 检索词首尾空白：只 trim 整体；不要 trim 引号内空格（E-Hentai 以 `"` 判定）。
   - 用户输入 `title:foo` 与姓名筛选同时用：用空格连接即可。
   - 用 `artist:` 还是 `uploader:`：作者/画师用 `artist:`；上传者用 `uploader:`；不要混。
8. **3 秒节流**：搜索提交按钮 debounce ≥1s，且两次真正网络搜索之间至少 3s（队列化/取消旧请求）；翻页/高级筛选变化也按新搜索节流。见 §1.5。

### 1.3 结果列表 DOM 与字段

**通用解析建议（最稳）**

- 找第一个 `.itg` 元素；若 tag 是 `table`：数据行在 `tbody > tr`，第 1 行是表头（`<th>`），逐行跳过；否则数据行是 `.itg` 的直接子元素。
- 对每一行：
  1. 找 `[class~=(^|\s)glname(\s|$)]` 元素（`.gl3c.glname` 或 `.gl4t.glname.glink` 或 `.gl4e.glname`）。
  2. 标题：`.glink` 的 text（若没有，取 glname 最内层文本）；同时从该行任意 `a[href*="/g/"]` 提 gid/token：`/g/(\d+)/([0-9a-f]+)/`（优先 glname 内/父级 a）。
  3. 分类：`.cn`（无则 `.cs`）文本；颜色类 `ct1..ct9/cta`。
  4. 缩略图：`.glthumb > div:first-child > img`（compact），否则 `.gl3t img`（gld），否则 `.gl1e img`（扩展）。真实 URL：**先取 `data-src`，为空/以 `data:` 开头再取 `src`；`src` 为 `data:image/gif;base64,...` 时丢弃**。宽高从 `style` 的 `height:(\d+)px;width:(\d+)px` 取。
  5. pages：在 `.glthumb` 的 `div:nth-child(2) > div:nth-child(2) > div:nth-child(2)`；或 `.glhide` 的第二个 div；或 `.gl5t` 的 `div:nth-child(2) > div:nth-child(2)`；或 `.gl3e` 的第 5 个孩子（0-based 4）；统一 `Regex("(\\d+) pages?")`。
  6. uploader：`.glhide` 第 1 个 div 的 `a` 文本（或 `.gl3e` 第 4 个孩子/0-based 3）；`gld` 无上传者。
  7. posted：`#posted_{gid}`（或 `#postedpop_{gid}`）文本，格式 `yyyy-MM-dd HH:mm`。
  8. rating：`.ir` 的 `style`（公式见下）；`opacity` 不用。
  9. 收藏状态：`#posted_{gid}` 的 `title` + `style: border-color:#xxx`（EhPanda 2026-12）或 `background-color:rgba(...)`（Neko 旧逻辑）+ `.glfnote`（备注）。匿名时均无。
  10. 标签：`.gt, .gtl` 的 `title` 属性（`namespace:tag`）；compact/extended 有，gld 无。
- Neko 参考实现：`GalleryListParser.kt:91-262`（逐字段）、`264-329`（整体/游标）。核心评分解析 `36-74`，收藏槽 `38-55, 76-89`。

**Compact（默认，`table.itg.gltc`）实测片段（fixtures/search_compact_nonh.html）**

```html
<tr>
  <td class="gl1c glcat"><div class="cn ct9" onclick="document.location='https://e-hentai.org/non-h'">Non-H</div></td>
  <td class="gl2c">
    <div class="glcut" id="ic4038697"></div>
    <div class="glthumb" id="it4038697" style="top:-22px;height:401px">
      <div><img style="height:355px;width:250px;top:-7px" alt="..." title="..."
                src="https://ehgt.org/w/01/348/34716-bwlvxwqd.webp" /></div>
      <div><div><div class="cn ct9">Non-H</div>
               <div id="postedpop_4038697" onclick="popUp('...gallerypopups.php?gid=4038697&amp;t=248e8cb40d&amp;act=addfav')">2026-07-08 12:06</div></div>
           <div><div class="ir" style="background-position:0px -21px;opacity:1"></div><div>19 pages</div></div></div>
    </div>
    <div><div id="posted_4038697" onclick="...">2026-07-08 12:06</div>
         <div class="ir" ...></div><div class="gldown"><img ...></div></div>
  </td>
  <td class="gl3c glname" onmouseover="show_image_pane(4038697);preload_pane_image(...)">
    <a href="https://e-hentai.org/g/4038697/248e8cb40d/">
      <div class="glink">(C74) [N de Motte (KOIZUMI)] The Fool and Hideyoshi Overnight (Baka to Test to Shoukanjuu)</div>
      <div><div class="gt" title="language:english">english</div> ...</div>
    </a>
  </td>
  <td class="gl4c glhide"><div><a href="https://e-hentai.org/uploader/Benjiboyo">Benjiboyo</a></div><div>19 pages</div></td>
</tr>
```

- 第一条缩略图常是真实 `src`，后续为 `src="data:image/gif;base64,..."` + `data-src="https://ehgt.org/..."`（实测）。解析必须优先 `data-src`。
- compact 的日期同时出现在 `#postedpop_{gid}`（缩略图区）和 `#posted_{gid}`（信息区）；收藏标记/备注应优先看 `#posted_{gid}`（`postedpop` 也带 `onclick=addfav`）。
- compact 行里还有 `glcut` / `gldown`（种子图标，`img[alt=T]`，无种子时 title "No torrents available"）；MVP 可忽略。

**Thumbnail（`sl=dm_1`，`div.itg.gld`）实测片段（fixtures/search_thumbnail_nonh.html）**

```html
<div class="itg gld">
  <div class="gl1t">
    <a href="https://e-hentai.org/g/4038697/248e8cb40d/"><div class="gl4t glname glink">Title</div></a>
    <div class="gl3t" style="height:340px;width:250px"><a href="..."><img style="height:355px;width:250px;top:-7px" alt="..." title="..." src="https://ehgt.org/w/...webp" /></a></div>
    <div class="gl5t">
      <div><div class="cs ct9" onclick="...">Non-H</div><div id="posted_4038697" onclick="...addfav">2026-07-08 12:06</div></div>
      <div><div class="ir" style="background-position:0px -21px;opacity:1"></div><div>19 pages</div><div class="gldown">...</div></div>
    </div>
  </div>
</div>
```
- 无 uploader、无 tags、无 favcount；所有 `img` 均为直接 `src`（未观察到 data-src）。
- 其它布局（Extended `glte` / Minimal `gltm`）结构与 Neko 解析路径一致：`gl1e img` / `gl2e` / `gl3e` / `gl4e.glname` / `glhide` / `glthumb`；如需支持可照 Neko 的字段顺序实现，本次不展开。

**评分 `.ir` 解析（✅ 与 3 个详情页精确评分交叉验证）**

```text
style 例：background-position:0px -21px;opacity:1
取前两个 \d+px 数字为 x、y（忽略负号）
base = 5 - x/16
if (y == 21) rating = base - 0.5 else rating = base   // y==1 为整星，y==21 为半星
```
验证：gid 4038697 详情 `average_rating=4.63`，列表 `0px -21px` → 4.5；gid 3956756 详情 4.08，列表 `-16px -1px` → 4.0；gid 3897404 详情 4.81，列表 `0px -1px` → 5.0。列表评分是**0.5 舍入后的值**；需要精确评分（如 4.63）必须进详情页（`average_rating` / `#rating_label`）。`x=64,y=21` 按公式得 0.5；未见低于 1 星的真实样本，按公式处理即可。

**收藏标记（⚠️ 登录后才出现；参考实现，未匿名实测）**

- EhPanda 2026-12（`ehpanda_Parser+List.swift:252-286`）：`posted` 盒子（`#posted_<gid>` / `#postedpop_<gid>`）带 `title="<收藏分类名>"` 与 `style="border-color:#xxx"`；非收藏时无 title/无 border-color。边框色↔槽位：`000→0, f00→1, fa0→2, dd0→3, 080→4, 9f4→5, 4bf→6, 00f→7, 508→8, e8e→9`。
- Neko 旧逻辑（`GalleryListParser.kt:198-205, 240-258`）：`#posted_<gid>` 的 style 里 `background-color:rgba(R,G,B,...)`；RGB 表：`(0,0,0),(240,0,0),(240,160,0),(208,208,0),(0,128,0),(144,240,64),(64,176,240),(0,0,240),(80,0,128),(224,128,224)` → slot 0..9；`.glfnote` 文本为备注。
- 两者可能对应站点不同时期的样式；实现时两种都尝试，以 `title`/`border-color` 为主。**只有登录后 HTML 才能确认**，务必用账号复测。
- 搜索列表**不含收藏数**（匿名和参考解析都没有）；收藏数在详情页 `#favcount`。

**`title` 与解析陷阱**：标题内可含 `&amp;`、`<`/`>` 实体；用 HTML parser 的 text 即可；不要用正则截 `>`。`/uploader/` href 是 URL 编码的，显示时 decode（如 `%E3%81%BD...`）。`posted` 日期是展示文本，无时区信息。

### 1.4 下一页与结果总数

- **下一页**：`#unext` / `#dnext`（两个导航，内容相同）的 `href`；上一页 `#uprev` / `#dprev`。没有下一页时它们退化为 `<span>`（无 href）；第一页时 `#uprev` 是 `<span>`。`#ufirst`/`#ulast` 同理，边界时为 span。**ID 是小写**（`ufirst`, `ulast`, `uprev`, `unext`；`d...` 同理）。注意 SXJ 旧代码用 `getElementById("uFirst")`（大写 F）在实测页面取不到 → 参考项目存在的 bug，不要照抄。
- 游标语义：第 2 页（`next=2336861`）返回的 `#uprev` 是 `...&prev=2260382`，`#unext` 是 `...&next=767371`。直接保存/跟随 href 最稳；如自行拼，注意保留原有 `f_search/f_cats/advsearch/...` 且只保留一个 `next` 或 `prev`。
- 页大小：实测 25 条/页（匿名默认）。登录用户可在 My Settings 改搜索结果数（SXJ `EhConfig` 有 ResultCount 25/50；`uconfig` 里是 `sr` 类选项）。**不要硬编码 25**，按实际解析行数。
- **结果总数**：`.searchtext` 的文本：
  - 小结果：`Found 3 results.` / `Found 1 result.`（精确）
  - 大结果：`Found about 50 results.` / `Found about 6,500 results.`（约数）
  - 过滤：`Found about 50 results. Excluded 16 galleries from this page.`
  - 推荐：显示原文或正则 `Found (?:about )?([\d,]+) results?`；不要把整段文本当数字。SXJ 还处理了 `thousands` / `1,000+` 变体（`GalleryListParser.java:145-170`，未实测）；若出现请保留原文展示。
- 搜索页**没有数字页码/总页数**，不要算“第 N / 共 M 页”；可显示“约 N 条 · 已加载 X 条”。
- 空结果（📄 Neko `GalleryListParser.kt:272-286`）：`No hits found</p>`，可能带 `.searchwarn` 文案；无 `.itg` 时不要抛异常。无过滤页（超出范围/过滤过狠）可能出现 `No unfiltered results in this page range...`。Wiki 提示被屏蔽词会返回空结果。⚠️ 本次未抓无结果页面。
- 结果里可能因登录用户的标签/上传者过滤出现 `Excluded N galleries from this page.`；非登录时通常只有 `-` 排除词触发（实测 `-language:japanese` 出现）。

### 1.5 3 秒节流实测

- Wiki：3 秒一次。本次：同一查询 0.4s 内连发两次，**均为 200、结果正常**（3 条），页面无 "too fast"/"throttle"/"wait" 字样。说明该限制在当前路径没有硬拦截或被宽松处理。
- 仍需客户端节流（≥3s 或队列化差量），因为：① 服务端策略可能随时收紧/按账号/IP 统计；② 快速翻页/输入过滤会放大请求；③ 参考客户端都有限速（下载/搜索延迟设置）。
- 未测试大量请求/持续压测；不要这样测试。

---

## 2. 画廊详情 `/g/{gid}/{token}/`

### 2.1 实测页面结构（✅ gid 4038697，19 页；gid 3956756，221 页；gid 3897404，59 页）

**URL**：`https://e-hentai.org/g/{gid}/{token}/`；预览分块：`?p=0..N-1`（0-based，20 张/块）；可选 `?hc=1`（全部评论，📄）、`?datatags=1`（📄 Neko）。

**内嵌 JS（详情核心元数据，最稳）**：
```html
<script type="text/javascript">
var login_url = "https://e-hentai.org/bounce_login.php?b=d&bt=3-4038697-248e8cb40d";
var base_url = "https://e-hentai.org/";
var api_url = "https://api.e-hentai.org/api.php";
var gid = 4038697;
var token = "248e8cb40d";
var apiuid = -1;
var apikey = "341ba9d027ae772a1d4c";
var average_rating = 4.63;
var display_rating = 4.63;
var popbase = base_url+"gallerypopups.php?gid=4038697&t=248e8cb40d&act=";
function pop_fav(){return popUp(popbase+"addfav",675,415);}
</script>
```
- 正则（Neko）：`var gid = (\d+);.+?var token = "([a-f0-9]+)";.+?var apiuid = ([-\d]+);.+?var apikey = "([a-f0-9]+)";`（DOT_MATCHES_ALL）。`apikey` 在匿名时为站点公共值；登录后可能变成用户 API key —— **不要打日志、不要写入 fixtures/持久化**。
- 精确评分优先 `average_rating`（float）或 `#rating_label`；`Not Yet Rated` 时无评分。
- `popbase` 直接给出收藏弹窗 URL 前缀。

**DOM 字段**：

| 字段 | 选择器 / 解析 | 实测值 |
|---|---|---|
| 封面 | `#gd1 > div` 的 `style` 里 `url(...)` | `https://ehgt.org/w/01/348/34716-bwlvxwqd.webp` |
| 标题 | `#gn` text | 英文/罗马字标题 |
| 日文标题 | `#gj` text（可能为空） | 例：`(C74) [N de Motte (KOIZUMI)] ...` 的日文；本次抓到时因控制台编码显示乱码，原始字节是 UTF-8 |
| 类别 | `#gdc .cs`（或 `.cn`）text；`ct9`=Non-H | Non-H |
| 上传者 | `#gdn a` 第一个（text / href `/uploader/...`）；`#gdn` style 含 `opacity:0.5` 表示 disowned | Benjiboyo |
| 信息表 | `#gdd table tr`：`td.gdt1` 键 + `td.gdt2` 值 | Posted / Parent / Visible / Language / File Size / Length / Favorited |
| 发布日期 | 键 `Posted` | `2026-07-08 12:06` |
| 页数 | 键 `Length` → `19 pages`，或 `221 pages`；正则 `(\d+) pages` | 19 / 221 / 59 |
| 收藏数 | `#favcount`（键 `Favorited` 的值，如 `38 times` / `Never` / `Once`） | 38 / 32 / 110 |
| 评分 | `#rating_label`（`Average: 4.63` 或 `Not Yet Rated`）；`#rating_count`（22）；`#rating_image.ir` style（0.5 舍入，同列表公式）；JS `average_rating` 精确 | 4.63 / 4.08 / 4.81 |
| 父画廊/新版本 | `Parent` 行（`<a href="/g/...">` 或 None）；`#gnd` 区块（📄 Neko `24x`） | — |
| 收藏状态 | `#gdf`：`#favoritelink` 文本；未收藏含 `Add to Favorites` / `favoritelink`；已收藏时 `#fav` 图标 + 分类名；`#gdf` text 也可判断 | 匿名：`Add to Favorites` |
| 评论 | `#cdiv`、`.c1`、`.c6`、`#chd`（click to show all）；`?hc=1` | 可忽略（MVP） |
| 错误 | `.d > p` 文本（Neko `PATTERN_ERROR`）、`This gallery is pining for the fjords.`、offensive warning 文案 | ⚠️ 未抓 |

**标签（✅）**：
```html
<div id="taglist"><table>
 <tr><td class="tc">language:</td><td>
   <div id="td_language:english" class="gt" style="opacity:1.0">
     <a id="ta_language:english" href="https://e-hentai.org/tag/language:english" onclick="return toggle_tagmenu(1058,'language:english',this)">english</a>
   </div> ...
 </td></tr>
 <tr><td class="tc">parody:</td><td><div class="gtl" ...>...</div></td></tr>
 <tr><td class="tc">artist:</td><td>...</td></tr>
 ...
</table></div>
```
- 按 `#taglist table tr` 遍历：`td.tc` 是命名空间（去掉末尾 `:`）；`td` 下 `div.gt` / `div.gtl`（weak 还有 `.gtw`）为一个标签。
- 标签文本取 `a`/div 的 text；部分标签形如 `macademi wasshoi | magicians academy`，UI 展示前可按 `|` 取前半（Neko 这样做；是否展示别名可自定）。
- 投票/状态（📄）：`gtl` 表示 active（Neko 加 `_L` 前缀）、`gtw` 弱标签（`_W`）；`a.tup`/`a.tdn` 是用户已投正/负（EhPanda `aClass == "tup"`/`"tdn"`；Neko 看子元素 class）。MVP 可只解析 namespace+text+class。
- 标签链接：`/tag/<namespace>:<tag>`，空格变成 `+`；可用于“点标签再搜”。
- 命名空间全集：`language`, `parody`, `character`, `group`, `artist`, `male`, `female`, `mixed`, `other`, `reclass`, `location`, `cosplayer`。

**描述**：本次 3 个详情页均未发现 `Description` 区块或对应 DOM；Neko/SXJ/EhPanda 的详情解析器也都不解析描述。Wiki 有“Gallery Descriptions”功能（上传者可用 BBCode，可搜索），但**当前详情页具体容器未确认**；实际近似内容是 `#cdiv` 里的 Uploader Comment（截图见 `raw/detail_3956756.html`）。若产品要展示“描述”，建议：先解析 Uploader Comment（`#cdiv .c1:has(.c4)` 或评论结构），描述选择器待真账号/更多样本确认（⚠️）。`comment:` 和 `title:` 搜索可用，但描述本身在详情页哪里显示未证实。

### 2.2 页面 token 全集 / 预览

- 详情页每次只给 20 张预览；`?p=k`（0-based）给第 `k*20+1 .. min((k+1)*20, pages)` 张。实测：
  - 19 页画廊：`?p=0` 一页 19 个 `#gdt a`；
  - 221 页画廊：`?p=0` 显示 `Showing 1 - 20 of 221 images`；`?p=5` 显示 `Showing 101 - 120 of 221 images`、20 个链接；`.ptt` 里最后一页是 12（`?p=11`），总块数 = `ceil(pages/20)`。
- 每个预览：
  ```html
  <div id="gdt" class="gt200">
   <a href="https://e-hentai.org/s/344db3ea87/4038697-1">
     <div title="Page 1: 00.jpg" style="width:200px;height:284px;background:transparent url(https://sunvxqrqcj.hath.network/c2/k0a3fdu5rkyq991ats/4038697-0.webp) -0px 0 no-repeat"></div>
   </a>
   ...
  </div>
  ```
  - `a[href]` → `/s/{pageToken}/{gid}-{index}`：pageToken = `/s/` 后第一段（10 位 hex），index = 1-based。
  - 背景图是 **H@H 雪碧图**：同一块内 20 张共用一张 `.../<gid>-<k>.webp`，第 i 张（0-based）用 `-i*200px` 的 x 偏移（`gt200`；`gt100` 对应 100px 块）。`gdt` 的 class 实测为 `gt200`；Neko/SXJ 也支持 `gt100`。
  - 雪碧图 URL 的 host 是 H@H 节点（如 `sunvxqrqcj.hath.network`），可匿名访问（实测 HEAD 200 `image/webp` 243,842 / 266,158 字节，无 Server 头，`Cache-Control: public, max-age=31536000`）。
- **取全量 token 的最稳做法**：循环 `?p=0..ceil(pages/20)-1`，每次解析 `#gdt a[href]`；20 个/次，221 页=12 请求。`?p` 超出范围可能返回最后一页或空，以 `Showing` 文本为准。别指望从一张详情页拿全（>20 页时只有当前块）。
- 替代（更快，📄）：`GET /mpv/{gid}/{token}/`（多页查看器），Neko `getGalleryMultiPageViewerUrl` 用其一次拿所有 pToken（`GalleryMultiPageViewerParser`）。实测未做；作为大画廊优化备选。可自行验证后再用。
- 也可按阅读链逐页拿 token（`#i3 a` 指向下一页 token），但慢，不推荐。
- 详情页预览雪碧图可选做真实预览 UI（裁剪/解码）；MVP 可以先显示封面并直接进阅读器。

### 2.3 其他接口/健壮性

- 详情页有 `apiuid`/`apikey`，可调 `api.php` 的 gallery 元数据方法（如 `gdata`/`gmetadata`）；Neko 用 `GalleryApiParser` 在列表缺少 tags/pages 时补数据（`fillGalleryListByApi`）。本次未实测这些方法；列表/详情 HTML 已够用。
- 收藏弹窗 URL：`https://e-hentai.org/gallerypopups.php?gid={gid}&t={token}&act=addfav`；匿名 GET 会 302 到 `bounce_login.php?b=ds&bt=4-{gid}-{token}-addfav`（实测）。
- 详情页错误/不可用：`.d > p`、pining、offensive、404；设计统一错误模型。⚠️ 未抓样本，参考 Neko `GalleryDetailParser.kt:55-78`。
- 评论/评分/标签投票属于写操作；本次未做，也不在调研范围。

---

## 3. 阅读页 `/s/{pageToken}/{gid}-{index}` 与图片加载

### 3.1 页面结构（✅ 匿名实测；fixtures/reader_nonh_page1.html）

URL 示例：`https://e-hentai.org/s/344db3ea87/4038697-1`（index 1-based）。**匿名 200**，4.8KB。

```html
<script>var gid=4038697;var startpage=1;var startkey="344db3ea87";var showkey="gke9qkgaph4";var base_url="https://e-hentai.org/";var api_url="https://api.e-hentai.org/api.php";var prl=0;var si="42293";var xres=1280;var yres=1816;</script>
<div id="i1" class="sni" style="max-width:100%;width:1280px"><h1>标题</h1>
 <div id="i2"><div class="sn">
   <a onclick="return load_image(1,'344db3ea87')" href="https://e-hentai.org/s/344db3ea87/4038697-1"><img src=".../f.png"></a>
   <a id="prev" onclick="return load_image(1,'344db3ea87')" href=".../s/344db3ea87/4038697-1"><img src=".../p.png"></a>
   <div><span>1</span> / <span>19</span></div>
   <a id="next" onclick="return load_image(2,'5f183e1f87')" href="https://e-hentai.org/s/5f183e1f87/4038697-2"><img src=".../n.png"></a>
   <a onclick="return load_image(19,'c4e8cc6edd')" href=".../s/c4e8cc6edd/4038697-19"><img src=".../l.png"></a>
 </div><div>00.jpg :: 1280 x 1816 :: 288.9 KiB</div></div>
</div>
<div id="i3"><a onclick="return load_image(2,'5f183e1f87')" href="https://e-hentai.org/s/5f183e1f87/4038697-2">
  <img id="img" src="https://jbentde.aboisuzzzgwx.hath.network:61462/h/4a7742b2212d357ea70d8fe95fb2150a38f77c4c-295830-1280-1816-wbp/keystamp=1798475400-d61f37e758;fileindex=134834716;xres=1280/00.webp"
       style="width:1280px;height:1816px" onerror="this.onerror=null; nl('42293-499576')" onload="update_window_extents()"/></a></div>
<div id="i4"><div>00.jpg :: 1280 x 1816 :: 288.9 KiB</div><div class="sn">... prev/next 同上 ...</div></div>
<div id="i5"><div class="sb"><a href="https://e-hentai.org/g/4038697/248e8cb40d/"><img src=".../b.png" referrerpolicy="no-referrer" /></a></div></div>
<div id="i6">
  <div>... <a href="https://e-hentai.org/?f_shash=344db3ea87b063f7803a394dd1edd46c724152e7&amp;fs_from=...">Show galleries with this image</a></div>
  <div>... Get forum image link ...</div>
  <div>... <a href="#" id="loadfail" onclick="return nl('42293-499576')">Reload broken image</a></div>
  <div>... <a href="https://e-hentai.org/fullimg/4038697/1/e5ku9ibaph4/00.jpg">Download original 2129 x 3021 2.21 MiB</a></div>
</div>
```

| 字段 | 解析 |
|---|---|
| 当前 index / 总页数 | `#i4 .sn > div`（或 `#i2 .sn > div`）文本 `1 / 19`；或 `startpage`。**page 从 1 开始** |
| 当前页 token | URL 第二段 / `var startkey="..."` |
| showkey | `var showkey="([0-9a-z]+)";`（API 需要） |
| 图片 URL | `#img` 的 `src`（或正则 `<img[^>]*src="([^"]+)" style`；注意 `i3` 里 `img` 的 `style` 紧跟在 src 后） |
| 图片尺寸 | `img#img style="width:Wpx;height:Hpx"`；`var xres/yres`；`#i3` 显示的是阅读分辨率（非原图） |
| 下一页/上一页 | `a#next` / `a#prev` 的 `href`；`#i3 > a` 也指向下一页；首/末页用 `.sn` 里的 f.png/l.png 链接。别自己拼 token |
| 原图 | `#i6 a[href*="/fullimg/"]` → `https://e-hentai.org/fullimg/{gid}/{index}/{key}/{filename}`；`Download original WxH size` 文本可解析原始分辨率/大小 |
| 跳过 H@H 的 key | `onerror="... nl('<key>')"` 或 `#loadfail` 的 `onclick="return nl('<key>')"`；key 形如 `42293-499576`（`si-xxxx`） |
| 提示 | `Show galleries with this image` 是 `f_shash=<sha1>`；`forum image link` 是 `/r/.../forumtoken/...`；可忽略 |
| 图片 host | `https://<随机子域>.hath.network[:port]/h/<sha1>-<bytes>-<w>-<h>-<mode>/keystamp=<ts>-<sig>;fileindex=<n>;xres=<w>/<filename>`；host/端口/keystamp 每次都可能不同 |

- 图片模式：本次全部为 `-wbp` + `.webp`（`image/webp`）；旧画廊可能有 jpg/png 或 `-wbp` 的其它变体；按响应 `Content-Type` 和文件魔数判断，不要按后缀。
- **`fullimg`（原图）需登录**：匿名 GET `https://e-hentai.org/fullimg/4038697/1/e5ku9ibaph4/00.jpg` → 200（实际是跟随后的登录页）最终 URL `https://e-hentai.org/bounce_login.php?b=ds&bt=7-4038697-1-e5ku9ibaph4`，`Content-Type: text/html`（1329 字节，登录表单）。参考实现 `EhEngine.getOriginalImageUrl` 用“不跟随重定向”，看 `Location`：含 `bounce_login` → 未登录；否则 Location 即原图签名 URL（📄）。可能消耗 GP/配额（SXJ 把取原图失败报为 “GP不足/Insufficient GP”；⚠️ 未验证具体计费）。匿名访问原图**不能**当封面或正常阅读路径。
- 图片 URL 中的 `keystamp=1798475400-...` 是时间戳签名，会过期；host 也可能从 H@H 网络轮换。**不要缓存/持久化整个图片 URL 长期复用**；进阅读器或失败时重新请求页面/API 取新 URL。
- `-h/...-<w>-<h>-wbp` 里的 `<w>-<h>`、`xres` 和响应长度（如 295830）可用于校验/展示；不要用于拼 URL。

### 3.2 `showpage` JSON API（✅ 匿名实测）

```
POST https://api.e-hentai.org/api.php
Content-Type: application/json
Origin: https://e-hentai.org
Referer: https://e-hentai.org/s/<当前页 token>/<gid>-<page>      （可选；Neko 传上一页 URL，实测带当前页也可）
Cookie: <登录 Cookie 可选；匿名可用>

{"method":"showpage","gid":4038697,"page":1,"imgkey":"344db3ea87","showkey":"gke9qkgaph4"}
```
- 实测：`200`，响应头 `Content-Type: text/html; charset=UTF-8`（**但 body 是 JSON**，照常解析）。`page` 是 **1-based**；`imgkey` 是当前页 token；`showkey` 来自阅读页 HTML（第一页 GET 得到）。`gid` 建议整数。
- 返回键（`raw/showpage_4038697_1.json` / fixtures）：
  - `p`：当前页码；`k`：当前页 token；`s`：相对路径 `s/344db3ea87/4038697-1`；`si`：H@H 节点 id；`x`,`y`：分辨率字符串；
  - `i`：`<div>00.jpg :: 1280 x 1816 :: 288.9 KiB</div>`；`n`：上下导航 HTML（含 `#prev/#next` 等，id 重复出现）；
  - `i3`：当前图片容器 HTML（`<img id="img" src="...">`，含 `onerror nl(...)`）；
  - `i5`：返回画廊的 `.sb`；`i6`：`fullimg` 原图链接、`nl` reload、shash 等（与 HTML 页一致）。
- 第 2/3 页实测成功（`imgkey=5f183e1f87` / `a1b767059a`，同 showkey），`i3` 给出新的 H@H URL（host 与端口和第一页不同）。
- `showkey` 看起来是会话级/节点级；失败时（错误 JSON / 图片 403/过期 / 509）应重新 GET 阅读页拿新 showkey 与 URL，再继续。Neko 的逻辑：showKey 为空或 API 解析失败 → 强制回退 HTML；`EhEngine.getGalleryPageApi` 参考 `EhEngine.kt:693-717`。
- 推荐阅读器流程：
  1. 详情页拿全部 pToken（§2.2）；
  2. 打开第 1 页：GET `/s/{pToken}/{gid}-1` → 解析 showkey + 当前 img URL + 相邻 token；
  3. 后续页优先 `showpage` API（同一 showkey）；API 失败就 GET 对应 `/s/...` 页面（会刷新 showkey）；
  4. 预取仅后 1–2 页；翻页失败显示重试/换源，不要把全画廊并发打满。
- 注意：showpage 是“读”接口且匿名可用；不要用 `api.php` 的写方法（如投票/评论）做测试。

### 3.3 图片 host / Header 实测（✅ 不保存图片，只 HEAD + 小 Range GET）

| 资源 | URL 示例 | 结果 |
|---|---|---|
| 阅读图 p1 | `https://jbentde.aboisuzzzgwx.hath.network:61462/h/4a7742b2...-295830-1280-1816-wbp/keystamp=1798475400-.../00.webp` | HEAD **200** `image/webp` CL 295830；GET 200，body 295830，RIFF/WEBP；Server `Genetic Lifeform and Distributed Open Server 1.6.6`；`Cache-Control: public, max-age=31536000`；**无 Referer 也 200**；带 `Referer: /s/...` 也 200 |
| 阅读图 p2 | `https://jlzdgvu.hjevffgqymuj.hath.network/h/dca28d...-347336-1280-1901-wbp/.../01_tr.webp` | HEAD 200 `image/webp` 347336；GET 200；无端口 |
| 阅读图 p3 | `https://eeqfyrc.ataeiigycego.hath.network:46701/h/168c83...-401546-1280-1895-wbp/.../02.webp` | HEAD 200 `image/webp` 401546；GET 200（带 Range 时 206，该节点支持 Range） |
| 缩略图/封面 | `https://ehgt.org/w/01/348/34716-bwlvxwqd.webp` | HEAD 200 `image/webp` 37064；GET 206（Range）；Server `nginx`；`Cache-Control: max-age=31536000` |
| 详情预览雪碧图 | `https://sunvxqrqcj.hath.network/c2/k0a3fdu5rkyq991ats/4038697-0.webp`；`https://zurswtyclg.hath.network/c2/.../3956756-5.webp` | HEAD 200 `image/webp` 243842 / 266158；Cache `public, max-age=31536000` |
| 原图 `/fullimg/...` | 见 §3.1 | 匿名 302 → 登录页（文本 HTML）；需登录 |

- 图片请求头建议：`User-Agent`（浏览器/WebView UA）、`Accept: image/avif,image/webp,image/apng,image/*,*/*;q=0.8`、`Referer: https://e-hentai.org/`（或阅读页 URL）。实测没有 Referer 也成功，但 SXJ changelog 指出“预览图请求补齐 Headers，避免图床拒绝访问”，所以**必须补浏览器风格 Headers**，且失败时重试另一节点。
- **防盗链风险**：当前匿名测试未触发任何 Referer/Cookie 校验；但 H@H 节点由不同志愿者/服务器提供，行为可能不同；有的返回 403/空/HTML 拦截页。判定“真是图片”：① 响应 `Content-Type` 以 `image/` 开头；② 记录最终有效 URL 是否等于请求 URL（SXJ 的反劫持校验：`if (!targetImageUrl.equals(responseUrl))` 判为疑似劫持并重取）；③ 检查前 12 字节魔数（webp `RIFF....WEBP`、JPEG `FFD8FF`、PNG `89504E47`）。失败则重取页面（可能换节点/换签名）或走 `nl`。
- `nl` / 跳过 H@H：把 `onerror` 里的 key（如 `42293-499576`）作为 `?nl=<key>` 追加到**当前阅读页 URL**（已有 `?` 用 `&`）重新 GET，会得到新的图片 URL（跳过失败节点）；对原图 URL 也可 `&nl=`。Neko 注释：*Skipping H@H costs 50 points, only use it as last resort*（⚠️ 会扣积分/点数，默认不要自动大规模使用，UI 上作为“换源/重试”的后备选项，或仅在多次失败后提示）。本次未实测 `nl`（避免副作用），仅参考源码（Neko `SpiderQueen.kt:714-795`、`GalleryPageParser.kt`）。
- 509：图片 URL 以特定 509 标识结尾/图源返回配额错误，表示带宽配额用尽（EhViewer `check509`、SXJ `Image509Exception`）；应显示明确“配额/稍后再试”，不要当普通网络错误重试死循环。
- 其它 host：`ehgt.org`（缩略图、封面、静态图）、`*.hath.network`（H@H 阅读图/预览雪碧图/原图重定向目标）。不要硬编码任何具体 H@H 子域或端口（本次 3 页就出现 3 个不同 host，其中两个带非标端口）。覆盖/缩略图 URL 当前均为直接 `https://ehgt.org/w/...`，未观察到重定向；旧式 `ehgt.org/t/...` 或其它 host 可能重定向，统一跟随 `Location`。SXJ 2026-10-21 changelog：“表站图床 host 过期，紧急修复” → 任何“硬编码图床 host/路径”的做法都可能失效（📄）。

---

## 4. 收藏 `/favorites.php` 与收藏操作

> **重要：以下 4.2/4.3 的页面结构与写操作全部为参考实现/Wiki，未登录无法实测。** 匿名实测：`GET https://e-hentai.org/favorites.php` → `302 Location: https://e-hentai.org/bounce_login.php?b=d&bt=1-6`，空 body；`GET gallerypopups.php?...&act=addfav` → `302` → `bounce_login.php?b=ds&bt=4-4038697-248e8cb40d-addfav`。因此**无法匿名读取收藏页 HTML / 原备注 / 原分类；也无法匿名看到 popup 表单**。上线前用真账号抓样本（不要提交写请求）核对。

### 4.1 URL / 参数

`GET https://e-hentai.org/favorites.php`

| 参数 | 含义 | 来源/状态 |
|---|---|---|
| `favcat` | `all` 或 `0`..`9` 分类过滤；省略也可表示全部 | 📄 Neko `FavListUrlBuilder` 用 `favcat=all`；SXJ 0..9；⚠️ |
| `f_search` | 收藏内搜索关键词 | 📄 两版参考均用 |
| `sn` / `st` / `sf` | 搜索范围开关：Name / Tags / Note，`on` | 📄 SXJ `FavListUrlBuilder.java:119-123` 同时发三者；当前站是否仍用未验证 |
| `next` / `prev` / `seek` | 游标分页 | 📄 Neko master（2026-12）`FavListUrlBuilder` 使用；与搜索页相同的 GalleryListParser 解析 `#unext/#uprev` |
| `page` | 旧版页码（0-based） | 📄 SXJ 旧代码；Neko 已不用；⚠️ 可能仍兼容，但不要去猜，跟 `#unext` href |
| `inline_set=fs_p` / `fs_f`（或 Cookie `fs`） | 收藏排序：`p` = 按画廊发布/最后更新，`f` = 按收藏时间 | 📄 EhPanda `Parser+Favorite.swift`：`//div[@class='searchnav']//select[contains(@onchange,'inline_set=fs_')]` 的 selected option 值；EhPanda `Parser+Profile.swift` 里用户设置项 `fs` 也是 p/f。**精确 URL 参数形式未验证**；最稳是解析页面 select 的 onchange/option，或跟站内点击后的 URL |
| `inline_set=dm_*` / Cookie `sl` | 列表布局（同搜索） | 📄 可能生效；收藏页可能沿用；⚠️ |

- 收藏内搜索的限定符：`favnote:"..."` 搜备注；`comment:` 搜评论（Wiki）。默认搜索可能同时覆盖 name/tags/note，取决于 `sn/st/sf` 勾选；在 UI 上让用户选范围并发送对应 `=on`。⚠️ 当前站是否仍使用这三个参数需复测。
- 排序：Wiki 说可按“收藏时间/画廊发布时间”排序；UI 下拉在 `.searchnav` 内。EhPanda 的 `parseFavoritesSortOrder` 判断 selected value。**MVP 可以不提供排序或只读取当前顺序**；要写时先抓真实收藏页确认 `onchange` 里的完整 URL。
- 分页：收藏数量大（上限 100k）；必须跟 `#unext`/`#uprev`（或旧 `page`）翻页。收藏页很可能仍有 Compact/Thumbnail 布局，复用 §1.3 的解析器；如果登录用户设置不同布局，解析器要兼容。

### 4.2 收藏页结构（📄/⚠️ 参考）

- 分类条：容器 `.ido` 下的 `.fp` 元素，共 11 个（最后一个 class 为 `fp fps`）。对 `i=0..9`：`counts[i] = fp[i].child(0).text().toInt()`；`names[i] = fp[i].child(2).text().trim()`（Neko `FavoritesParser.kt:32-47`；SXJ 同）。
  - 默认名字是 `Favorites 0` .. `Favorites 9`（Neko `Settings.kt:208-217`）；用户可在 My Settings 改名。真实名字以 `.fp` 或 `uconfig.php` 为准。
  - 10 个分类对应颜色槽 `0..9`（颜色见 §4.4）；分类名/颜色也可从 `uconfig.php` 读取：`#favsel` 内 `input[name=favorite_0..9]` 的 `value`（EhPanda `Parser+Profile.swift:98-101`）；Neko `UserConfigParser` 用 `<input type="text" name="favorite_\d" value="...">`。⚠️ 需要登录。
- 条目：与搜索结果相同的 `.itg` 列表（GalleryListParser）；标题/gid/token/缩略图等照 §1.3 解析。
  - 收藏备注：Neko 从条目里 `.glfnote` 取文本（`GalleryListParser.kt:252-258`）；收藏页/已收藏条目才可能有。⚠️ 未实测。
  - 收藏状态：posted 盒子的 `title`/`border-color`（EhPanda）或 `background-color:rgba`（Neko）；收藏页里所有条目都是已收藏，分类/备注才是重点。
  - 收藏页可能展示 `.glfav`（收藏数）或收藏时间等；我们抓不到，不要依赖未验证字段。
- 空状态/无结果：⚠️ 未验证；用“.itg 不存在 / 行数为 0”兜底，不要抛解析异常。
- 收藏内多选批量操作（Neko）：POST 到当前收藏 URL，`ddact=delete|fav0..fav9`，`modifygids[]=<gid>`（可多个），`apply=Apply`；响应是更新后的收藏页（Neko `modifyFavorites` 会再解析）。批量删除受 Hath Perk 限制（Wiki：一次 25–100 个，视 Perk）。

### 4.3 添加 / 修改 / 移除收藏（📄 参考；未实测写）

**单画廊添加/修改/移除**（详情页/列表的 addfav 弹窗）：

```
POST https://e-hentai.org/gallerypopups.php?gid={gid}&t={token}&act=addfav
Content-Type: application/x-www-form-urlencoded
Referer: https://e-hentai.org/gallerypopups.php?gid={gid}&t={token}&act=addfav
Origin: https://e-hentai.org
Cookie: ipb_member_id=...; ipb_pass_hash=...; igneous=...

favcat=0..9 | favdel      # 0..9 目标分类；favdel = 从收藏移除
favnote=<备注>            # 无备注传空串；UTF-8 最多 200 字节
submit=Apply+Changes
update=1
```
- Neko `EhEngine.addFavorites`（`EhEngine.kt:359-392`）与 SXJ 旧实现完全一致；`submit` 用 `Apply Changes`，必须有 `update=1`。Neko 注释说 `submit=Add+to+Favorites` 不是必需，统一用 `Apply Changes`。
- `favcat=favdel` 是删除；传 `-1` 的语义是删除（参考）。修改分类/备注也是同一接口（重新 POST 目标分类和备注）。
- 判定成功（⚠️ 未实测）：参考实现**不检查响应正文**，只把 HTTP 200 视为成功（并做通用异常映射）。匿名时该 URL 会 302 到 `bounce_login.php`。建议 App：当响应最终 URL 含 `bounce_login` 或 403/CF → 登录失效；2xx 且非登录页 → 乐观更新并用详情页 `#gdf`/收藏页复验（权威）；如果复验不一致，提示失败并回滚。备注可能超过 200 字节 → 客户端按 UTF-8 字节截断/阻止，并提示（服务端是否报错未验证）。
- 修改后读取原备注/分类：匿名不能读（实测 302）。登录后弹窗 GET（`act=addfav`）理论上会返回带当前 `favcat`/`favnote` 的表单（HTML 可解析），但 Neko 不解析弹窗，而是用列表里的 `.glfnote` 或者直接让用户重填；EhPanda 从 `#gdf` 读分类。**“弹窗 GET 是否预填当前备注/分类”未验证，需真账号抓一次 GET 页确认**。详情页 `#gdf` 能读分类名/槽位，但本次未看到备注（可能只显示在收藏列表）。
- 表单结构：因匿名无法读 popup，未能记录实际输入框 name/textarea/maxlength；参考实现只需上述 `favcat/favnote/submit/update`。若要做原生“分类+备注”弹窗，字段按上述 POST 构造即可，不必复刻站内 popup HTML。

**批量移动/删除**（收藏页多选）：见 §4.2；`update` 不需要；`ddact=delete` 删除，`ddact=fav0..fav9` 移动分类；`modifygids[]` 可重复。成功响应是新的收藏页 HTML；可解析或直接刷新列表。

### 4.4 已收藏 / 分类 / 备注的判定

| 位置 | 方法 | 状态 |
|---|---|---|
| 详情页 | `#gdf #favoritelink` 文本：包含 `Add to Favorites` → 未收藏；否则已收藏，文本即分类名（自定义名）；`#gdf` 的 `#fav` 背景精灵位置 → 槽位：`/fav.png` 背景 `background-position:0px -(N)px`，`slot = (N-2)/19`（Neko）；EhPanda 用 `#fav` 内 div style 的 sprite 偏移，19 点/槽，从 -2 起 | 📄 参考；匿名页只验证了 “Add to Favorites” |
| 列表/收藏页 posted 盒 | EhPanda：`title` = 分类名，`style` 的 `border-color` = 槽位色；Neko 旧：`style` 的 `background-color:rgba` + RGB 表 | 📄 未登录未见 |
| 备注 | 收藏列表条目 `.glfnote`（Neko）；详情页未发现备注字段；弹窗 GET 可能预填（未验证） | ⚠️ |
| 收藏数 | 详情页 `#favcount`（`38 times` / `Never` / `Once`）；列表无 | ✅ 详情 |
| 分类名/颜色 | `.fp` child(2)；或 `uconfig.php` `favorite_0..9`；默认 `Favorites 0..9` | 📄 |

**10 色槽位**（EhPanda 边框色 / Neko RGB，两套一致）：
| slot | 颜色名（约定） | 边框 hex | Neko RGBA |
|---|---|---|---|
| 0 | 黑/深色 | `#000` | (0,0,0) |
| 1 | 红 | `#f00` | (240,0,0) |
| 2 | 橙 | `#fa0` | (240,160,0) |
| 3 | 黄 | `#dd0` | (208,208,0) |
| 4 | 绿 | `#080` | (0,128,0) |
| 5 | 青柠 | `#9f4` | (144,240,64) |
| 6 | 浅蓝 | `#4bf` | (64,176,240) |
| 7 | 蓝 | `#00f` | (0,0,240) |
| 8 | 紫 | `#508` | (80,0,128) |
| 9 | 粉 | `#e8e` | (224,128,224) |

> 槽位 0 在 EhPanda 注释里是 “slot 0 first”，颜色名为习惯叫法；站点不显示“颜色名”，只显示颜色+用户自定义名字。UI 用 10 个色块即可。

### 4.5 无账号无法验证清单（必须真账号复测）

- `/favorites.php` 完整 HTML：`.fp` 是否 11 个、child 索引、分类条是否改版；`.glfnote` 是否仍存在；分页参数到底是 `next/prev` 还是 `page`；布局是否默认 compact、`sl` 是否生效。
- 收藏内搜索参数 `sn/st/sf` 是否仍有效、`favnote:` 能否用。
- 排序下拉：`inline_set=fs_p`/`fs_f` 的完整 URL/参数名、是否写 Cookie `fs`。
- addfav 弹窗 GET 是否预填分类/备注；POST 成功后的确切响应正文/状态码/是否刷新跳转；备注超过 200 字节的行为。
- 批量 `ddact` 响应与上限（25–100）。
- 收藏状态在已登录列表中的真实 DOM（重点确认 `title` + `border-color` 与 `background-color` 哪种仍有效）。
- 未读/已读、收藏数等其它字段。

---

## 5. 登录与账号

### 5.1 实测：forums 被 Cloudflare challenge（✅ 关键风险）

| 请求 | 结果 |
|---|---|
| `GET https://forums.e-hentai.org/index.php?act=Login&CODE=00`（桌面 Chrome/移动 Chrome UA、带 sec-ch-ua、Accept-Language 等） | **403**，`Server: cloudflare`，`cf-mitigated: challenge`，`cf-ray: ...`，无 Set-Cookie；body 5463B，`<title>Just a moment...</title>`（fixtures/forums_cloudflare_challenge.html） |
| `GET https://forums.e-hentai.org/`、`GET ...act=Login&CODE=01` | 同样 403 + challenge |
| `POST` | 未实际发送（避免无意义），EhPanda 2026-12 研究记录：**GET 和 POST 都 403 + `cf-mitigated: challenge`**（`.analysis/reference/ehpanda_12-RESEARCH.md:54`） |
| `GET https://e-hentai.org/`、搜索、详情、阅读、图片、`bounce_login.php` | 本环境均为 200（e-hentai 主站页面没有被 challenge） |
| `GET e-hentai.org/uconfig.php` / `home.php` / `favorites.php`（匿名） | 302 → `bounce_login.php?b=d&bt=1-13 / 1-1 / 1-6` |

**含义**：在当前网络/datacenter 代理出口下，原生 HTTP 客户端直接 POST forums 会先撞 CF 403，而不是账号密码校验。移动蜂窝/家宽 IP 可能直接放行，但不能假设。EhPanda 的正式修复（2026-12）：
- 分类器：`status == 403 && response.header("cf-mitigated") == "challenge"`（或 body 含 `Just a moment...`/CF challenge）。
- 检测到 challenge → 用 **WebView 加载被 challenge 的登录 URL**，让用户/自动通过；在同一个 WebView 里读取 `navigator.userAgent` 和 `cf_clearance`（cookie）；随后**把 `cf_clearance` + WebView 的完整 UA 显式附加到重试的原生登录 POST**（`httpShouldHandleCookies=false`，凭据由 Set-Cookie 返回）。最多 2 次 challenge 展示，再失败报专门错误。
- 关键风险：`cf_clearance` 绑定 **IP + UA + TLS 指纹**（EhPanda 研究明确写了 UA 与 TLS/JA3 绑定）；Android OkHttp 的 TLS 指纹与 WebView 不同，可能“带着正确 cf_clearance 仍被 challenge”。因此必须有**纯 WebView 登录兜底**：在 WebView 完成整个登录，成功后仅导入登录 Cookie，不再走原生 POST（我们项目“WebView 兜底”的定位正合适）。
- e-hentai.org 本身也可能在部分网络被 challenge；对所有 e-hentai 请求统一做 challenge 检测与重试/提示。不要尝试绕过验证码/挑战。

### 5.2 登录表单与原生 POST（📄 参考 + 匿名表单实测）

匿名 `bounce_login.php` 返回的登录表单（`fixtures/login_required_bounce.html`，实测）：

```html
<p>This page requires you to log on.</p>
<form action="https://forums.e-hentai.org/index.php?act=Login&amp;CODE=01" method="post" name="ipb_login_form">
  <input type="hidden" name="CookieDate" value="1" />
  <input type="hidden" name="b" value="d" />
  <input type="hidden" name="bt" value="1-13" />
  <input type="text" name="UserName" ... />
  <input type="password" name="PassWord" ... />
  <input type="submit" name="ipb_login_submit" value="Login!" />
</form>
```
- action 固定 `https://forums.e-hentai.org/index.php?act=Login&CODE=01`；`b`/`bt` 来自 `bounce_login.php?b=...&bt=...`（b 可能是 `d`/`ds`；bt 形如 `3-{gid}-{token}`、`4-{gid}-{token}-addfav`、`1-6` 等），是登录后回跳目标；原生 App 登录不需要回跳，可传空。
- 参考实现 Neko `EhEngine.signIn`（`EhEngine.kt:148-163`）实际发送：
  ```
  POST https://forums.e-hentai.org/index.php?act=Login&CODE=01
  Content-Type: application/x-www-form-urlencoded
  Referer: https://forums.e-hentai.org/index.php?act=Login&CODE=00
  Origin: https://forums.e-hentai.org
  User-Agent: <WebView/Chrome UA>
  Body: referer=https%3A%2F%2Fforums.e-hentai.org%2Findex.php%3Fact%3DLogin%26CODE%3D00
        &b=&bt=&UserName=<user>&PassWord=<pass>&CookieDate=1
  ```
  （`ipb_login_submit` 不需要；`referer` 是表单里的隐藏字段名，值为 forums 登录页；`b`、`bt` 空串。）
- 若从 `bounce_login.php` 表单发起，则带 `b`/`bt` + `UserName` + `PassWord` + `CookieDate=1` + `ipb_login_submit=Login!`。成功后会跳回原目标（登录后验证码/CF 仍可能）。
- **验证码 / 人机验证**：IPB 登录可能出现 security code / reCAPTCHA（尤其失败多次、异常 IP）；参考 `SignInParser` 未处理验证码字段，EhPanda 走 WebView。原生登录若返回要求验证码的页面/错误，直接切 WebView 兜底。⚠️ 未实测。
- 公开的登录页也可能有 Cloudflare Turnstile（cf challenge 页面）；按 §5.1 处理。

### 5.3 成功/失败判定与 Cookie

**成功**（组合判断，按可靠性）：
1. 登录 POST 的响应（跟随重定向后的最终页）正文含 `<p>You are now logged in as: <用户名><`（Neko `SignInParser` 正则 `<p>You are now logged in as: (.+?)<`）；或
2. CookieJar 收到 `ipb_member_id` + `ipb_pass_hash`（且 `igneous` 尽量有），并且随后 `GET https://e-hentai.org/home.php` 不再 302 到 `bounce_login.php`（最终 200）；或
3. WebView 登录：`CookieManager.getCookie("https://e-hentai.org/")` 同时包含 `ipb_member_id` 和 `ipb_pass_hash`（Neko `WebViewSignInScene.kt:90-108`）。

**失败**：
- `403` + `cf-mitigated: challenge`（或 body 是 CF challenge 页）→ 不是密码错误，转 WebView/挑战流程；
- 登录响应含 `<h4>The error returned was:</h4><p>...</p>` 或 `<span class="postcolor">...</span>` → 显示其文本（错误密码/用户名/验证码/封禁等）；Neko `SignInParser.kt:23-33`；
- 200 但既无成功文本又无登录 Cookie → 视为未知失败，展示截断后的页面文本，并提供 WebView；
- 网络错误/超时 → 常规重试；
- 账号被要求验证码 → 切 WebView；
- 登录成功后仍被重定向到 bounce_login → 登录 Cookie 未生效/域不对/igneous 缺失。

**Set-Cookie 与域名**（⚠️ 未在真账号上看到真实响应头；以下为参考实现 + EhPanda 记录）：
- 登录 Cookie：`ipb_member_id`、`ipb_pass_hash`、`igneous`（EhPanda `CookieState`；Neko `EhCookieStore` 常量）。EhPanda 研究中的测试 fixture 是 `Set-Cookie: ipb_member_id=123; ipb_pass_hash=abc`（同一响应多个 Set-Cookie）。
- 论坛是 IPS4（Invision），会话/CSRF 相关可能还有 `ips4_*`（如 `ips4_IPSSessionFront`、`ips4_login_key`、`ips4_hasJS`、`ips4_guestTime` 等）以及 `__utmp` 等统计 Cookie。**这些名字来自 IPS4 常见命名，未在本项目实测，不要当契约**；App 只需保证 `ipb_member_id`/`ipb_pass_hash`/`igneous` 被发送到 e-hentai.org。
- 域名：E-Hentai 与 forums 同属 `e-hentai.org`，登录响应应把 `ipb_member_id`/`ipb_pass_hash` 等设为 `.e-hentai.org`（或同时为两个 host 设置）。Android CookieJar 必须按 domain 存储并在 `e-hentai.org` 请求时携带。Neko 在 WebView 登录后把 `CookieManager.getCookie("https://e-hentai.org/")` 返回的 Cookie 复制到 `.e-hentai.org`（并同时复制一份给 exhentai，本项目不需要）。`igneous` 可能是 host-only/长期 Cookie；若只从 forums 域导出会漏，务必从 `https://e-hentai.org/` 读取。
- `cf_clearance`：Cloudflare 挑战通过后由 WebView 写入；绑定 UA/IP/TLS。不要把 cf_clearance 当普通长期登录 Cookie；EhPanda 设计为**仅在内存、flow-scoped、不持久化**，且重试 POST 时显式带 `Cookie: cf_clearance=...` + 同一 UA。e-hentai.org 的请求如果未被 challenge，不需要它；forums 请求若被 challenge，则需要它（或直接在 WebView 中操作）。
- `star`、`hath_perks`、`iq`、`sp` 等是 e-hentai 功能 Cookie（参考 `EhCookieStore`）；首次登录后访问 `news.php` 会获得 `star`（Neko `finishSignIn` 调 `getNews(false)`，来源注释称与 exhentai 的 `star` 有关）。我们只做 e-hentai，可不处理。

**轻量登录状态接口（推荐）**
- 本地：`CookieJar` 中同时有 `ipb_member_id`、`ipb_pass_hash` → 显示为已登录（快速 UI 状态）。
- 服务端校验：`GET https://e-hentai.org/home.php`（带 Cookie，**不要自动跟随重定向**或检查最终 URL）：
  - 匿名（实测）：`302 Location: https://e-hentai.org/bounce_login.php?b=d&bt=1-1`；
  - 已登录（预期）：200（`home.php` 是 My Home 页面）。
  - 也可用 `favorites.php`（匿名 302 bt=1-6）或 `uconfig.php`（匿名 302 bt=1-13）；三者都会 302 到 `bounce_login.php`，不会碰 forums 的 CF。
  - 判定：最终 URL 含 `bounce_login.php` 或 302 → 未登录；200 且页面不是 CF challenge → 已登录（可顺带确认 Cookie 有效）。
  - 注意：e-hentai 页面本身也可能 403 challenge；此时显示“被 Cloudflare 拦截，请在 WebView 中验证”，不要误判成未登录。⚠️ 200 已登录分支未实测。
- 不要用 `forums.e-hentai.org/` 作为登录状态/资料的唯一校验（它被 challenge 时会把已登录误判为失败；SXJ 2026-02 changelog 明确写了“裸连使用 cookie 登录时，现在会跳过获取用户详情步骤”）。

**用户名 / 头像解析（📄 参考；本次 forums 403 不可达）**
- Neko：`GET https://forums.e-hentai.org/`（带登录 Cookie + 浏览器 UA）→ `ForumsParser` 从 `#userlinks` 第 0 个孩子的第 0 个孩子的第 0 个孩子取 `href`（用户资料链接）→ `GET` 该资料页 → `ProfileParser`：`#profilename` 的第 0 个孩子 text = 显示名；头像 = `profilename.nextElementSibling().nextElementSibling().child(0).attr("src")`，若相对路径则前拼 `https://forums.e-hentai.org/`。SXJ 的 `parseNew` 还做了对 `\u003C`、`\n`、`\"` 反转义的兼容（说明论坛曾以 JSON 包裹/转义 HTML 返回）。**页面结构随时可能变；将资料获取设计为可失败、可跳过**。
- 头像 URL 可能是相对/协议相对；用 `https://forums.e-hentai.org/` 解析；显示名用于 UI；获取失败只显示“已登录”，不阻塞登录。
- 如果知道用户的 `ipb_member_id`（即 UID），资料页可能是 `https://forums.e-hentai.org/index.php?showuser=<uid>`（参考 `#gdn` 的 PM 链接就是 `index.php?showuser=...`，但那是上传者 UID；自己的 UID = `ipb_member_id` 值，⚠️ 未验证该 URL 是否可直接作为自己的资料页）。可以尝试；失败则跳过。
- 另一种方式：WebView 中登录后直接读取页面/`userlinks`；或让用户在设置里自定义昵称。MVP 不必强求头像。

### 5.4 WebView 登录入口与 Cookie 导入（推荐实现；参考 Neko `WebViewSignInScene.kt`）

1. 入口 URL：`https://forums.e-hentai.org/index.php?act=Login`（或 `...&CODE=00`）；WebView 开启 JavaScript、DOM Storage、Cookie（`CookieManager.setAcceptCookie(true)`，如需 `setAcceptThirdPartyCookies`，按目标站点情况）。
2. 设置 UA：可以用默认 WebView UA（会真实暴露 Android WebView 版本）；如果原生 HTTP 层需要复用 `cf_clearance`，原生层 UA 应与 WebView 的 `navigator.userAgent` 完全一致（读取 `WebSettings.getUserAgentString()` 或 JS `navigator.userAgent`）。EhPanda 强调必须从“通过挑战的同一个 WebView”读取 UA。
3. 监听页面加载：每次 `onPageFinished`（以及 URL 变化）时，读 `CookieManager.getInstance().getCookie("https://e-hentai.org/")`（**不是 forums 的**），解析 `name=value; ...`，检查 `ipb_member_id` 和 `ipb_pass_hash` 是否都存在。两者都有 → 视为登录成功。
   - 注意：WebView 的 `CookieManager.getCookie` 返回适用于该 URL 的 Cookie（含 Domain=.e-hentai.org 与 host-only），一般能拿到 HttpOnly（登录用）。
   - 也可以检测最终 URL 是否回到 e-hentai.org（不是 `act=Login`/challenge）；但**以 Cookie 为准**，因为登录后可能停在 bounce 页。
4. 成功后：`CookieManager.flush()`；读取所有 Cookie 字符串；逐个解析并写入 App 的 OkHttp `CookieJar`，域设为 `.e-hentai.org`、path `/`（`igneous` 保留其原始 domain/path/过期时间更好；至少保证发给 `e-hentai.org`）；同时保留一份给 `forums.e-hentai.org`（如果之后要读资料）。Neko 的实现是把所有 cookie 同时复制到 `e-hentai.org` 和 `exhentai.org`；我们只需前者。若 `igneous` 为空，提示可能很快掉登录。
5. 成功后关闭 WebView，刷新登录态；可选：`GET https://e-hentai.org/home.php` 验证 200；可选：尝试读资料（失败忽略）。
6. 退出登录：清空 OkHttp CookieJar 中 e-hentai/forums Cookie + `CookieManager.removeAllCookies`（或只删 `ipb_*`/`igneous`/`cf_clearance`），不要影响用户其它 WebView 站点（若 WebView 是专用实例则直接清）。
7. 失败/取消：保留已有登录态？Neko 在开始 WebView 登录前 `removeAllCookies`，会清掉旧会话；如果我们是“重新登录/切换账号”，先确认再清；如果只是兜底，也可以先备份关键 Cookie，取消时恢复（体验更好，⚠️ 需设计）。
8. 不要注入 JS 窃取密码、不要记录密码/Token；仅在内存处理密码（原生登录），且不要把密码或 Cookie 写入日志/文件。`igneous` 等只存加密的本地 Cookie 存储（可参考 EncryptedSharedPreferences/DataStore 加密）。

**原生登录 vs WebView 的推荐策略（满足“原生登录 + WebView 兜底”）**
- 默认原生：POST（§5.2）→ 判定：
  - 403 + `cf-mitigated: challenge` / CF 页 → 打开 WebView 登录（优先直接 WebView 完成登录，免去 cf_clearance 重放失败）；若想尝试挑战后重放：仅当能从同一 WebView 取到 `cf_clearance` + UA 时，带 `Cookie: cf_clearance=...` 与 UA 重试 POST，最多 2 次；仍 403 → WebView 完成登录。
  - 200 成功文本/Cookie → 完成。
  - 200 错误文本 → 显示错误（若错误内容是验证码/安全检查 → 切 WebView）。
  - 网络错误 → 重试 1 次后提示/切 WebView。
- WebView 成功 → 导入 Cookie，结束。
- 任何阶段检测到 challenge：不显示“密码错误”，显示“需要在 WebView 中完成人机验证”。

---

## 6. 图片与封面加载

### 6.1 host / 路径总览

| 用途 | URL 形态 | 备注 |
|---|---|---|
| 主站页面 | `https://e-hentai.org/...` | 搜索/详情/阅读/收藏/设置 |
| 登录/资料 | `https://forums.e-hentai.org/...` | CF challenge 风险 |
| 图片 API | `https://api.e-hentai.org/api.php` | `showpage` 匿名可用；返回 JSON 但 `Content-Type: text/html` |
| 封面/缩略图/静态 | `https://ehgt.org/w/<2>/<3>/<hash>-<token>.webp`、`https://ehgt.org/g/*.png` | 实测 200；nginx；长期缓存 |
| 阅读图（H@H） | `https://<rand>.hath.network[:port]/h/<sha1>-<bytes>-<w>-<h>-<mode>/keystamp=...;fileindex=...;xres=.../<file>` | host/端口随机；签名过期；需从页面/API 取 |
| 详情预览雪碧图（H@H） | `https://<rand>.hath.network/c2/<token>/<gid>-<pageBlock>.webp` | 一张含 20 个 tile；背景偏移 `-200*i px` |
| 原图 | `https://e-hentai.org/fullimg/...` → 302 到 H@H 签名 URL | **需登录**；可能耗 GP；不要直接当图片请求 |

- **不要**把 `ehgt.org`、某个 H@H 子域、端口写死；图床 host 会过期/轮换（SXJ 2026-10-21 changelog 就是“表站图床 host 过期”）。所有图片 URL 都从当次 HTML/API 解析，跟随重定向，并校验响应类型。
- 旧式 `ehgt.org/t/...` 缩略图可能仍可访问/重定向，但当前搜索/封面均为 `ehgt.org/w/...`；以页面为准。

### 6.2 懒加载 / 属性

- Compact 搜索行：`img` 的 `src` 首条可能是真实 URL，其余是 1×1 GIF data URI（`data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==`），真实地址在 `data-src`。**解析 `data-src` 优先，其次 `src`，丢弃 `data:` 开头。**
- 页面 JS `load_pane_image` 在鼠标移入时才把 `data-src` 赋给 `src`（`ehg_index.c.js:12-13`）；悬浮预览窗 `show_image_pane(gid)` 也用到 `glcut`/`glthumb`。
- 详情页预览不是 `<img>` 而是背景雪碧图；`#gdt` 的 `div[title="Page N: ..."]` 的 `background` URL + 负偏移。直接读取 `<img>` 会找不到。
- `gld`（thumbnail 布局，`sl=dm_1`）所有 `img` 是直接 `src`（本次样本无 data-src）；Extended 全量真实 `src`；Minimal/Minimal+ 有 lazy。
- 详情封面 `#gd1 > div`、列表标签图标 `ehgt.org/g/*.png` 都是普通 URL；`img` 可能带 `referrerpolicy="no-referrer"`（阅读页返回按钮图标）。

### 6.3 Header 与缓存建议

- Coil/OkHttp 拦截器统一加：浏览器 UA、`Accept: image/...`、`Referer: https://e-hentai.org/`（阅读图可加阅读页 URL；实测不强制）；对 `api.php` 加 `Origin`、`Content-Type: application/json`。
- 可缓存（长期）：`ehgt.org` 缩略图/封面（`Cache-Control: max-age=31536000`）、H@H 预览雪碧图（`public, max-age=31536000`）。OkHttp disk cache 可直接按 URL 缓存；但阅读图的 URL 带 `keystamp` 会变，磁盘缓存 key 建议自定义为 `pageIdentity`（gid+pToken 或图片路径中的 sha1），避免签名刷新导致重复下载/失效。
- **不要长期持久化**阅读图/原图的完整签名 URL；内存中保留当前与相邻页；翻页/恢复阅读时重新取元数据。
- 预加载：仅下一页 + 可选下下页（EhViewer 有 preload 设置）；滚动阅读按需加载，失败自动重试一次（重取页面/API，拿到新 URL），再失败提示“Reload/换源”。
- 解码：全部 WebP（`image/webp`）；Android 用 Coil（内置 ImageDecoder/BitmapFactory WebP）或 Glide；老设备/自研解码器注意 WebP 支持。SXJ 历史上引入过 libwebp 插件（README 2024/2025 changelog），现代 Android 原生可解。
- 错误响应判定：状态码 2xx + `Content-Type` image/* + 魔数校验；不要仅凭 200 判断；若返回 HTML（劫持/登录/CF/配额页）按失败处理；比较响应最终 URL 与请求 URL 是否被重定向到陌生域（SXJ 反劫持）。
- 线程/连接：H@H 节点可能慢；OkHttp 连接/读取超时分开（SXJ 将下载超时默认 10s、DNS 超时）；并发 2–4；失败换节点/重取。

### 6.4 参考项目“内置代理 / 封面不显示”的可验证线索

**关于“内置代理”**：在 SXJ 源码中未找到内置 VPN/代理核心；只有 `EhProxySelector`（`TYPE_DIRECT=0`、`TYPE_SYSTEM=1`、`TYPE_HTTP=2`、`TYPE_SOCKS=3`），用用户填的 IP/端口；默认 `TYPE_SYSTEM`（读取系统代理）。另有 `AppHelper.checkVPN` 用于提示。Neko 也有同样的 `EhProxySelector`（direct/system/HTTP/SOCKS）。所以“参考项目内置代理”更准确的说法是**应用内可配置的直连/系统/HTTP/SOCKS 代理**，不是自带节点。这与“封面不显示”的关联是：代理/VPN 规则只覆盖主站、不覆盖 `*.hath.network`/`ehgt.org`，或填的本地端口失效时，HTML 能开但图片空白（假设，需在用户网络验证）。SXJ README 自己写明：“网页登录只能使用 VPN 进行”（2026-02-01）、“更新通过 webview 通过 cloudflare 验证获取用户名称的功能（裸连目前无法使用此功能）”（2026-02-01）、“裸连使用 cookie 登录时，现在会跳过获取用户详情步骤”。

**逐条线索（附来源）**：
1. **懒加载占位**（✅ 本次实测）：compact 列表除首条外 `src` 都是 1×1 GIF，真实图在 `data-src`。若图片加载器只读 `src` → 封面空白/占位。SXJ/Neko 都显式 `data-src` 优先。
2. **硬编码图床 host 过期**（📄 SXJ README 2026-10-21）：“表站图床 host 过期，紧急修复”。若 App 写死图片 host/前缀，站点改版即全挂。必须用页面返回的完整 URL。
3. **图片请求缺 Headers 被图床拒绝**（📄 SXJ README 2026-12-09）：“预览图请求补齐 Headers，避免图床拒绝访问”。给图片请求加浏览器 UA + Referer 等。
4. **缩略图状态共用导致重复/错误显示**（📄 SXJ README 2026-02-01/12-09）：“修复略缩图因状态共用导致的重复显示同一张图片”。Compose/RecyclerView 里用错 key/复用 View/共享可变状态会导致整列同一张或空白；用稳定 key（gid+URL）和独立请求。
5. **详情雪碧图裁切错位**（📄 SXJ README 2026-12-09）：“修复详情页新版雪碧图预览裁切错位，同一页缩略图共用一次解码”。把整张雪碧图当单张预览、或偏移计算错误 → 显示错图/黑块；用 `-200*i px` 裁剪或直接不展示预览。
6. **代理/VPN 规则**（📄 源码 + README）：`hath.network`、`ehgt.org` 与 `e-hentai.org` 不同域，且 H@H 可能用非 443 端口；仅代理主站或忽略非标端口会导致图片超时。用户反馈“连上不显示封面”时先做连通性诊断（分别 HEAD 一个 `ehgt.org` 封面 URL 和当前 H@H 图片 URL，记录状态/耗时/是否被重定向到登录/HTML）。
7. **目录/图源入口过期**（📄 SXJ 标题/README）：H@H 节点失败/换源、图源链接被劫持、下载 509 配额等；SXJ 加了多源重试、pToken 补取（从 MPV 取 pToken）、超时、反劫持校验。App 至少要有“重取页面/换源/重试”按钮。
8. **WebP 解码能力**（📄 SXJ 历史）与低内存 OOM：图全为 WebP；`ImageDecoder` 失败/内存不足也会白图；SXJ 修过“图片解码遇到内存不足时不再直接崩溃”。按屏幕/宽度降采样解码，不要全尺寸解码当缩略图。
9. **Cloudflare / 登录失效**（✅ forums 403；e-hentai 也可能）：封面图片一般不在 CF 后，但页面/原图可能被重定向到登录/挑战页；返回 HTML 当图片解码会失败。检查 Content-Type。
10. **用户网络本身**：e-hentai 主站可直连而图床域名被阻断（中国大陆常见，但本次未测直连）；无内置代理的 App 无法绕过，只能明确提示网络诊断。不要把“必须挂代理”写死成 App 行为。

### 6.5 图片可靠性建议（可执行）

- 统一 `ImageLoader`：读 `data-src`→`src`；`Referer` 策略：`ehgt.org` 用 `https://e-hentai.org/`；H@H 图片用 `https://e-hentai.org/` 或当前阅读页；UA 统一。
- 校验：HTTP 200 + `Content-Type image/*` + 魔数；失败 → 重取当前阅读页/`showpage` 获取新 URL（最多 1 次）→ 仍失败显示“图片加载失败，重试/换源”；记录 host 便于诊断。
- 原图：默认关闭；用户主动“下载原图”时检查登录 → 调 `fullimg`（不跟随重定向拿 Location，或跟随并检测 bounce_login）→ 下载到应用缓存/导出；处理 GP/配额失败提示。
- 缩略图：`ehgt.org/w/...` 直接请求；磁盘缓存；长缓存；不要经过 `fullimg`。
- 阅读器：进入时详情 token 列表 + 首张预加载；每页失败重试；H@H 节点故障时可提示“换源（消耗积分）”；不要默认自动 `nl`。

---

## 7. 参考项目 UX 要点（供 UI 设计参考）

> 来源：Neko/SXJ 代码与 README/changelog、EhPanda 解析器/测试；仅取思路。

### 7.1 搜索
- 顶部搜索框 + 分类筛选（10 类可多选，显示色块/名称）；`Neko` 还有 saved search/quick search（保存关键词、分类、高级条件、最低评分、页数范围）。
- 高级搜索面板：最低评分（任意/2–5 星）、页数范围、Require Torrent、Browse Expunged、禁用语言/上传者/标签过滤器；当前站点这些都在 `advsearch` 面板。
- 搜索历史 + 输入联想/补全（SXJ 修复过“搜索框不为空时的搜索历史补全”）；“上次搜索/最近搜索”直接复用；标签/作者可点选加入查询。
- 结果页：显示结果数/过滤掉的数量；支持布局切换（Thumbnail/Extended/Minimal/Minimal+/Compact，SXJ/Neko 都有设置）；懒加载瀑布流/网格；缩略图加载失败占位与重试。
- 列表项：封面、标题、分类色条/标签、页数、评分、上传者、发布时间、是否已收藏/备注（登录后）、下载/种子标记；长按/菜单：收藏、下载、分享、在新标签阅读等。
- 列表滑动到底自动加载下一页（游标下一页）；顶部/底部翻页；搜索范围条/跳转（Neko 有 Jump/Seek，按日期/GID 跳）；Toplists/What's Hot 作为“排序/发现”入口。
- SXJ 额外：搜索历史、`MODE_FILTER`、目录/本地导入、下载居中转等；EhPanda 有 `parseDisplayMode`、收藏排序选择、搜索路径/快速搜索/已保存搜索等。
- 可借鉴结论：**搜索框只负责关键词，结构化筛选做 chips/面板；结果里显式展示当前筛选条件；不要做站内没有的“服务端排序”。**

### 7.2 阅读器
- 阅读模式：竖向连续（上下滚动）/横向翻页/双页；阅读方向 LTR/RTL；点击区域（左/中/右）自定义；音量键/方向键翻页（Neko/SXJ 都支持键盘/按键）。
- 预加载：当前页 ±1/±2；显示加载进度/页码；翻页保持位置；记住每画廊阅读进度（SXJ 修过阅读进度重置）；恢复时跳到上次页。
- 手势：双击缩放、双指缩放、平移；单击隐藏/显示工具栏；长按菜单；适配屏幕宽度、按宽/高/原尺寸；裁剪白边（若支持）；亮度调节/保持屏幕常亮（SXJ 有阅读刷新率设置）。
- 图片失败处理：显示“重试/换源（Reload broken image）”；原图失败提示 GP/登录；读取 `loadfail` 的 `nl` key；不要把失败页推进为已读。
- 原图开关 + 分辨率选择；下载原图/保存页面；下载队列与断点（SXJ 有下载服务/超时/重试/多源/pToken 补取）。
- 缩略图/页面跳转：页码输入、滑块、缩略图抽屉（MPV 多页查看器）；显示当前页/总页数。
- 性能：只解码目标宽度；共享同页雪碧图解码（SXJ 2026-12-09 修“同一页缩略图共用一次解码”）；OOM 保护；预取与取消策略（快速滑动取消旧请求）。
- 可借鉴结论：EhViewer 的阅读器强在**模式/手势/预加载/失败恢复**；SXJ 的近期修复集中在**新版雪碧图、图床 Headers、失败换源/超时、WebP/OOM**，都是“图片加载可靠性”而非界面花活。

### 7.3 收藏
- 10 个收藏分类（可自定义名字/颜色），以侧栏/tab/chips 展示名称+数量+颜色；"全部"入口。
- 收藏页内搜索（名称/标签/备注）；来源：SXJ 发 `sn=on&st=on&sf=on`；支持 `favnote:`；搜索结果可切换布局；排序（收藏时间/发布时间，`p`/`f`）。
- 长按/多选批量操作：移动到其它分类、删除（Neko `ddact`、`modifygids[]`）；显示上限/Perk 提示（一次 25–100）；空状态。
- 收藏项显示备注（`.glfnote`）、分类颜色/名字、收藏时间；从收藏列表可直接取消/改类；详情页星标/分类弹窗（Add to Favorites popup）。
- 添加时：选择分类（10 色块 + 名称）、备注（≤200 字节，显示剩余字节）；“以后不再提示备注”选项（Neko `neverAddFavNotes`）；记住最近使用的分类（`recentFavCat`）。
- 可借鉴：收藏是“分类颜色 + 备注 + 搜索/排序 + 批量管理”；**备注按字节限制**（中文 66 字左右，要提示）。

---

## 8. 风险、改版与解析陷阱

1. **默认布局已变**（✅）：不能只解析旧 `itg gld`。同时兼容 compact `gltc`、gld、扩展/最小（至少 compact+gld）。`document.querySelector('.itg')` 后按 `table` 判断取行。
2. **`page` 搜索无效**（✅）；用 `next/prev` 游标。`#unext` 可能是 span（无 href）→ 末页。
3. **分类位映射变更**（✅）；`f_cats` 是排除位。错误映射会全空/错类。
4. **`inline_set` 的 302/Cookie 行为**（✅）：直接加 query 但不跟随/不存 Cookie 会看不到效果；`sl` 是布局 Cookie。
5. **懒加载占位**（✅）：`src` data URI；`data-src` 才是真 URL。
6. **评分**（✅）：列表只到 0.5（舍入），详情才精确（`average_rating`/`#rating_label`）；`opacity` 不是评分。
7. **详情 20 张/块**（✅）：页数 >20 必须循环 `?p`（0-based）；雪碧图 tile 偏移 200px（gt200）；不要假设 `#gdt` 有全部页。
8. **图片 URL 临时性**（✅）：H@H host/端口/签名 keystamp 会变；缓存按页身份，不持久化 URL；过期重取。
9. **原图需登录**（✅）：匿名 `/fullimg` 302 到登录；别当封面/阅读图。
10. **forums CF challenge**（✅）：403 + `cf-mitigated: challenge`；必须 WebView 兜底；cf_clearance 绑定 UA/TLS/IP，原生重放可能失败；挑战不得当密码错误。
11. **登录/收藏未真账号实测**（⚠️）：收藏页 HTML/分页/排序/备注/写操作全部需真实账号复测；favorites 匿名 302 是事实。
12. **登录 Cookie 域与缺失**（⚠️）：`ipb_member_id`/`ipb_pass_hash`/`igneous` 从 `e-hentai.org` 域导出，而不是只导 forums；`igneous` 缺失可能导致短时可用后掉登录。
13. **`igneous` 可能轮换/过期**：登录态失效先重登；不要持久化 `apikey`/`igneous` 到日志/fixtures。本次 fixtures 均为匿名，无账号数据；详情页的 `apikey` 是站点匿名公共值（同一值在多个画廊出现）。
14. **showpage JSON 的 Content-Type 是 text/html**（✅）：不要用 Content-Type 判断响应是否 JSON；按 body 解析；失败回退 HTML。
15. **搜索语法/限制**（📄/✅）：最多 5 包含项、10 排除项、10 comment/favnote、200 字符；`$`/引号/`~`/`-` 规则；`title:` 可能非严格子串；短词自动合并；被屏蔽词空结果；不要用旧 `f_sname/f_stags/...`/`f_sort`。
16. **3 秒节流**：Wiki 有、实测 0.4s 两次未触发；仍要客户端节流，防止某天被限。
17. **结果总数**：`Found about N` / `Found N` / 追加 Excluded 文本 / 可能 `thousands`/`1,000+`；别把 `.searchtext` 整段转 Int；没有总页数。
18. **ID 大小写**（✅）：`ufirst/ulast/uprev/unext/d...` 全小写；SXJ 的 `uFirst` 是 bug；不要复制。
19. **URL/标题编码**：UTF-8、HTML 实体、`&amp;`、上传者名 URL encoded；用 HTML parser，不要正则切标签。
20. **错误页**：`.d > p`（不可用/删除）、pining、offensive、CF 403、bounce_login、509 配额、429/限流（未观察到）；统一错误模型，不要把错误页当空列表。
21. **登录后的 HTML 与匿名不同**：收藏标记、`.glfnote`、过滤移除提示、Home 页等；匿名 fixtures 只覆盖基础结构；真账号复测时用 Non-H 样例。
22. **反爬/频率**：不要并发搜索/翻页过猛；实测只是匿名小样本；搜索 3s；图片预取 1–2；no account sharing。
23. **不要做的事**：不要保存大图到工作区、不要保存敏感/露骨内容；本次所有 fixtures 为 Non-H 精简；不要提交写请求（收藏/评分/评论/标签）；不要上传图；不要登录真实账号（本次未做）。
24. **fixtures 不含收藏页/登录 POST 成功页**：因为无账号。`forums_cloudflare_challenge.html` 是真实 403 页；`login_required_bounce.html` 是匿名 bounce 页（含登录表单）；不要把 synthetic/参考结构当真实页面测试通过。

### 8.1 参考项目文件索引（便于对照源码）

- Neko `app/src/main/kotlin/com/hippo/ehviewer/client/parser/GalleryListParser.kt`：列表字段/评分/收藏标记/游标。
- Neko `.../client/EhUrl.kt`：URL 常量、`getGalleryDetailUrl`/`getPageUrl`/`getAddFavorites`。
- Neko `.../client/data/ListUrlBuilder.kt`：搜索参数/高级搜索/`f_cats` 计算。
- Neko `.../client/data/FavListUrlBuilder.kt`：收藏列表参数。
- Neko `.../client/parser/FavoritesParser.kt`：`.fp` 计数/名称、复用列表解析。
- Neko `.../client/parser/GalleryDetailParser.kt`：详情字段/标签/预览/收藏/评论。
- Neko `.../client/parser/GalleryPageParser.kt` / `GalleryPageApiParser.kt`：阅读/img/fullimg/nl/showkey。
- Neko `.../client/EhEngine.kt`：登录（148-163）、收藏（359-437）、showpage（693-717）、原图（137-146）、新闻/资料。
- Neko `.../client/EhCookieStore.kt`：Cookie keys/域；`.../ui/scene/WebViewSignInScene.kt`：WebView 登录 Cookie 导入。
- Neko `.../client/parser/ProfileParser.kt`/`ForumsParser.kt`：用户名/头像解析。
- Neko `.../spider/SpiderQueen.kt:700-830`：图片下载、showkey 回退、`nl`、原图、重试。
- SXJ `.../client/parser/GalleryListParser.java`、`FavoritesParser.java`、`GalleryDetailParser.java`：旧/新布局兼容、收藏/排序字段。
- SXJ `.../client/EhEngine.java:678-760`：收藏 POST 字段。
- SXJ `.../client/EhProxySelector.java`：代理类型；`.../preference/ProxyPreference.java`；`.../util/AppHelper.kt`（VPN 检查）。
- SXJ `README.md` changelog：图床/雪碧图/Headers/缩略图/WebP/登录 CF 等线索。
- EhPanda（交叉验证）：`ehpanda_Parser+List.swift`（收藏标记、布局/最小模式）、`ehpanda_Parser+Favorite.swift`（收藏排序）、`ehpanda_Parser+Detail.swift`（`#gdf` 收藏、`#gdt` gt100/gt200）、`ehpanda_Parser+Profile.swift`（uconfig `#favsel`/`favorite_N`/`fs`）、`ehpanda_12-RESEARCH.md`（CF 登录、cf-mitigated、cf_clearance 绑定）。

### 8.2 Fixtures 清单（`eh-gallery/app/src/test/resources/fixtures/`）

| 文件 | 来源 | 说明 |
|---|---|---|
| `search_compact_nonh.html` | 实测匿名（2026-12-29） | compact `table.itg.gltc`，含 `.searchtext`、首个 `.searchnav`（next/prev）+ 表头 + 3 行；含 `data-src` 懒加载例子 |
| `search_thumbnail_nonh.html` | 实测匿名（Cookie `sl=dm_1`） | `div.itg.gld` 前 3 个 `.gl1t` |
| `gallery_detail_nonh.html` | 实测匿名 gid 4038697 | JS 变量（gid/token/apiuid/apikey/ratings）、`.gm`（封面/标题/类别/上传者/信息表/评分/收藏/标签/操作）、`.gtb`+`.ptt`、`#gdt` 前 3 个预览（H@H 雪碧图） |
| `reader_nonh_page1.html` | 实测匿名 `/s/344db3ea87/4038697-1` | 去掉广告 script 的阅读页：`#i1..#i6`、img、`nl` key、fullimg 链接、showkey |
| `showpage_nonh_page1.json` | 实测匿名 `api.php showpage` | JSON 响应（i3/i6/n/i...） |
| `login_required_bounce.html` | 实测匿名（uconfig 302 后的 bounce_login） | 登录表单字段/action；说明匿名访问受保护页面会看到什么 |
| `forums_cloudflare_challenge.html` | 实测匿名 | forums 403 的 CF `Just a moment...` 页；用于 challenge 检测测试 |

> 说明：未包含收藏页/收藏弹窗 fixtures —— 它们需登录，匿名只能拿到 302；不要用合成的收藏 HTML 冒充真页面。真账号复测后再补。

### 8.3 复现脚本（`.analysis/reference/`）

- `ehfetch.py <url> [--out raw/name] [--referer ...] [--head]`：代理 GET/HEAD，打印状态/关键头，保存原始响应。
- `search_probe.py <url> [save]` / `search_batch.py` / `search_batch2.py`：搜索探测（含 3.6s 间隔）与语法/节流实验。
- `test_layouts.py` / `test_inline.py`：布局 Cookie 与 `inline_set` 302/Set-Cookie 实验。
- `test_showpage.py`：showpage API 探测。
- `test_image.py`：图片 HEAD + 小 Range GET（不落盘）。
- `test_forums.py`：forums CF 探测（多 UA）。
- `make_fixtures.py`：从 `raw/` 生成精简 fixtures。
- `raw/`：完整原始抓取（只读；含 Non-H 页面，请勿提交到应用仓库）。
- 参考源码：`reference/neko`、`reference/sxj`（zip 解压），EhPanda 文件 `ehpanda_*.swift` / `ehpanda_12-RESEARCH.md`。

### 8.4 需要真账号复测的优先清单

1. 登录：原生 POST 在移动网络是否仍 403？403 时 `cf-mitigated` 是什么？成功后 Set-Cookie 的完整名字/域/HttpOnly；`ipb_member_id`/`ipb_pass_hash`/`igneous` 是否出现在 `e-hentai.org` 域；`home.php` 200 的页面结构；用户名/头像在 forums 的当前选择器（是否仍是 `#userlinks`/`#profilename`）；`uconfig` 的 `#favsel`/`favorite_N`/`fs`。
2. 收藏页：`.fp` 数量/child 索引/名称；列表布局与分页参数；`.glfnote` 是否存在；排序下拉的完整 URL 参数；收藏内搜索 `sn/st/sf` 是否生效；空状态；分类颜色/标题。
3. 收藏弹窗/写操作：`act=addfav` GET 是否预填分类/备注；POST 成功响应；备注 >200 字节的响应；`favdel` 删除；`ddact` 批量；错误（未登录/CF）形态。
4. 已登录列表/详情的收藏标记 DOM（EhPanda border-color vs Neko rgba）；`#gdf` 的完整文案；`.glfnote` 备注读取。
5. 无结果/空收藏/无权限/被删画廊的错误页 HTML。
6. 原图 `/fullimg` 登录后的 302 Location 形态、GP 消耗/配额、509 图片 URL 的形态。

### 8.5 许可证

- NekoInverter/EhViewer：GPL-3.0；xiaojieonly/Ehviewer_CN_SXJ：仓库 LICENSE 存在，GitHub API 识别为 NOASSERTION（需自行确认，可能是修改版 GPL）；EhPanda：MIT。
- 本项目只借鉴端点、HTML 解析思路/参数语义/UX，不复制上述项目的大段代码；若后续复制任何代码片段，必须按对应许可证处理（GPL 传染性）。

---

## 9. 1.1 实现相关补充（2026-12-29）

- **搜索排序（确认不做）**：复核 EHWiki `Gallery Searching` 页面没有排序项；站点搜索页只有发布时间倒序，没有全局的评分/热度排序参数；Toplists（`/toplist.php?tl=...`）是按时间窗生成的榜单，不是评分排序，也不能作为搜索结果的全局排序。因此 1.1 不新增搜索排序入口，保持既有“最新”顺序（如需排序只能在已加载结果上做本地排序，非全局）。
- **收藏页按收藏时间排序（推荐采样依赖，仍未真机验证）**：站点收藏页支持 `inline_set=fs_f`（`fs` Cookie：`p` = 按画廊发布时间/更新，`f` = 按收藏时间）；1.1 起采样请求 `/favorites.php?favcat=all&inline_set=fs_f`，并由 `CookieStore.withTemporaryCookies(mapOf("sl" to "dm_0", "fs" to "f"))` 在整个采样过程（1.1 读最多 2 页；1.1.1 按抽选方式最多 4 页）临时覆盖布局/排序 Cookie，忽略站点 Set-Cookie、`finally` 恢复；`#unext` 下一页不注入 `inline_set`（避免覆盖排序）。参考实现（SXJ `FavoriteListSortDialog` 使用 `inline_set=fs_f`、EhPanda 读 `fs`）只作为线索，**302/Set-Cookie 行为、页内是否 compact、`#unext` 是否保持收藏时间排序、空收藏页是否仍有 `table.itg`/`.ido` 均未用真实账号验证**；若 `fs_f` 不生效，推荐样本将不是“近期收藏”顺序。
- **compact 行标签**：推荐画像/中文过滤/AI 过滤/高频标签筛选依赖搜索结果与收藏页 compact 行 `.gt/.gtl/.gtw/.gtu/.gtd` 的 `title="namespace:tag"` 解析（`GalleryListParser`）；网格回退行不解析 tags。真实页面是否始终给出完整 `other:ai generated`、`language:chinese` 等标签未验证；若 tags 为空，中文候选会为空、AI 过滤可能失效、标签筛选会筛不到。
- **推荐生成的请求形态**：1.1.1 采样页数按设置（`RecommendationSettings.sampleSize` 10–50，默认 30；`samplingMode`）：近期收藏按需读取（通常 1–2 页，每页约 25 条）；收藏内随机读取池目标 `max(50, 2×样本数)`（上限 100），最多 4 页；每页收藏请求 3.1 秒节流，外加最多 5 个种子标签搜索（每个 1 页）；预计近期 20–30 秒，随机/大样本更久。可能触发站点 `searching too fast`/`opening pages too fast` 限流，且 `fs_f` 采样期间临时 `sl/fs` 为全局 CookieJar 覆盖（`withTemporaryCookies` 的互斥跨整段采样，打开收藏页可能等待约十余秒）。这些均为未真机验证风险。
- **1.1.1 采样/排除**：随机抽选只从本次读取的收藏池（最多最近 4 页）中抽取 N 部，不遍历全部收藏；每次重新生成/刷新重新随机，缓存期内固定。已知收藏通过应用内收藏/取消记录并持久化（`known_favorited_gids`），生成时与读取池一起作为“允许保留的已收藏集合”；网站端更早的旧收藏不在其中。高频标签筛选仅本机按候选 compact 行 tags 过滤，不产生站点请求。
- **参考**：`docs/real-account-checklist.md` 9A（1.1 推荐）/9G（风险）/9H（1.1 审查修复）与第 10 节 A–J（1.1.1 验收），`docs/ui-contract.md`“推荐系统（1.1 / 1.1.1）”章节。

---

*文档结束。所有 ✅ 结论可用 `.analysis/reference/` 脚本复跑；⚠️/📄 结论在真账号环境复测后再改为 ✅。*
