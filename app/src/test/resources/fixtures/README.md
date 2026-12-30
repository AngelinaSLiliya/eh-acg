# E-Hentai 解析 fixtures 说明

采集日期：2026-12-29（Asia/Shanghai；1.3.0 主页 Feed fixtures 的来源与日期另见下文）。以下原有 fixtures 为**匿名、Non-H、精简**的真实抓取，不含账号/Cookie/露骨内容。
原始完整响应保存在工作区 `.analysis/reference/raw/`，生成脚本 `.analysis/reference/make_fixtures.py`。
配套文档：`eh-gallery/docs/eh-api-notes.md`。

| 文件 | 采集来源 | 覆盖点 |
|---|---|---|
| `search_compact_nonh.html` | `https://e-hentai.org/?f_search=Test&f_cats=767` | 当前默认 Compact 表格布局 `table.itg.gltc`；`.searchtext`、`.searchnav`（`#unext/#uprev` 游标）、表头 + 前 3 条；含 `src` 直链与 `data-src` 懒加载两种缩略图 |
| `search_thumbnail_nonh.html` | 同上，`Cookie: sl=dm_1`（Thumbnail 布局） | `div.itg.gld` 前 3 个 `.gl1t`；直接 `src`、无上传者/标签 |
| `gallery_detail_nonh.html` | `https://e-hentai.org/g/4038697/248e8cb40d/` | 内嵌 JS（gid/token/apiuid/apikey/average_rating）、`.gm`（`#gd1` 封面、`#gn/#gj`、`#gdc`、`#gdn`、`#gdd` 信息表、`#gdr` 评分、`#gdf` 收藏状态、`#taglist`）、首个 `.gtb`+`.ptt`、`#gdt` 前 3 个 H@H 雪碧图预览（`-200*i px` 偏移） |
| `reader_nonh_page1.html` | `https://e-hentai.org/s/344db3ea87/4038697-1` | 阅读页 `#i1..#i6`：`#img` 的 H@H src、`xres/yres`、`showkey`、`#prev/#next`、`nl()` key、`fullimg` 原图链接、页码 `1 / 19`（广告 script 已剔除） |
| `showpage_nonh_page1.json` | `POST https://api.e-hentai.org/api.php` `{method:"showpage",gid:4038697,page:1,imgkey:"344db3ea87",showkey:"gke9qkgaph4"}` | 匿名 showpage JSON：`p/s/n/i/k/i3/i5/i6/si/x/y` |
| `login_required_bounce.html` | `GET https://e-hentai.org/uconfig.php` → 302 → `bounce_login.php?b=d&bt=1-13` | 匿名访问受保护页面的 bounce 登录页：`ipb_login_form` action、CookieDate/b/bt/UserName/PassWord/ipb_login_submit |
| `forums_cloudflare_challenge.html` | `GET https://forums.e-hentai.org/index.php?act=Login&CODE=00` | 403 `cf-mitigated: challenge` 的 Cloudflare `Just a moment...` 页，用于 challenge 检测测试 |

**未包含**：`favorites.php`、`gallerypopups.php?act=addfav`、登录成功页、已登录列表/详情——它们都需账号（匿名会 302 到 `bounce_login.php`）。文档 §4/§5 中相关结构标为参考实现/待真账号复测；**不要用合成 HTML 冒充真页面**（唯一例外是 1.3.0 的 `eh_toplist_alltime_last_page.html` 分页块，为构造的最后一页形态，已在下面标明）。

## 1.3.0 主页 Feed fixtures（Popular / Toplists）

来源：工作区 `.analysis/reference/ehpanda_lists/` 中 EhPanda 的真实匿名抓取
（2023-09-08，UTF-8；`PopularCompactList.html` 为 `/popular` 完整 100 行，
`ToplistsCompactList.html` 为 `tl=11` 完整 50 行）。由这两个大文件裁剪：
保留真实表头、2–3 个完整 compact 行与分页，不修改行的 class/style/tag title。
与上表不同，这组页面含站点成人分类/标签**文本**（无图片、无账号、无 Cookie），
仅用于 1.3.0 主页 feed 解析单测。

| 文件 | 来源 | 覆盖点 |
|---|---|---|
| `eh_popular_compact.html` | `PopularCompactList.html` 表头 + 第 17、19 行 | `/popular` 无分页；gid 2668615 含 `language:chinese`+`language:translated`（Manga、5.0、30 pages、上传者 HandsomeRiley）；gid 2668532 仅 `language:english`（Misc、3.0、130 pages、上传者 Teacher152） |
| `eh_toplist_alltime_page1.html` | `ToplistsCompactList.html` 真实 `ptt`/`ptb` 分页 + 表头 + 第 2、3、11 行（`tl=11` 第 1 页） | 行首排名/分数列存在时仍能解析；gid 596447（Western、5.0、345 pages、Project_Demise、`language:english`）、gid 508505（Image Set、4.5、800 pages、pocky00、无 language 标签）、gid 2202334（Doujinshi、5.0、40 pages、small79、`language:chinese`+`translated`）；真实 `>` 链接为 `toplist.php?tl=11&p=1`，末页链接 `p=199`，故 `nextPage=1` |
| `eh_toplist_alltime_last_page.html` | 复用上面 3 行；分页块按真实 `tl=11` 分页结构**构造** | 最后一页（第 200 页，0-based `p=199`）：当前页为 `td.ptds`，末尾 `>` 是无链接的 `td.ptdd`，不存在 `p>199` 的链接；`nextPage=null`。分页块非真实抓取，行/表头仍为原始内容 |

**注意（原有 fixtures）**

- EhPanda fixture 中部分标题本身就是转码遗留的乱码；单测只断言 ASCII 片段和结构字段，不断言这些标题的完整文本。
- `eh_toplist_alltime_last_page.html` 的分页是构造的最后一页形态，不能当作“线上当前最后一页快照”；它只用于验证 `nextPage` 来自分页链接而非行数。
- 这些是 2023-09-08 的页面快照，只用于解析器单测，不代表线上当前内容或版面。

**注意**

- 图片 URL 中的 `keystamp`/host 会过期/轮换；fixtures 仅用于解析单测，不要把这些 URL 当长期资源。
- 详情页 JS 里的 `apikey` 在匿名时为站点公共值（同值在多画廊出现）；登录后可能是用户 API key。**不要打日志、不要提交到仓库、不要持久化**。
- `search_compact_nonh.html` 的缩略图 mix：第一条 `src` 是真实 URL，后两条 `src` 是 `data:image/gif;base64,...` 占位、真实地址在 `data-src`；单测应覆盖该分支。
- 搜索结果 `#unext` 是绝对 URL（`https://e-hentai.org/?...&next=...`）；`#uprev` 首页为 `<span>`。
- 全部页面响应为 UTF-8；标题含 HTML 实体（`&amp;` 等），用 HTML 解析器解码。
