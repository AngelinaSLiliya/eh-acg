# E-Hentai 解析 fixtures 说明

采集日期：2026-12-29（Asia/Shanghai）。全部为**匿名、Non-H、精简**的真实抓取，不含账号/Cookie/露骨内容。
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

**未包含**：`favorites.php`、`gallerypopups.php?act=addfav`、登录成功页、已登录列表/详情——它们都需账号（匿名会 302 到 `bounce_login.php`）。文档 §4/§5 中相关结构标为参考实现/待真账号复测；**不要用合成 HTML 冒充真页面**。

**注意**

- 图片 URL 中的 `keystamp`/host 会过期/轮换；fixtures 仅用于解析单测，不要把这些 URL 当长期资源。
- 详情页 JS 里的 `apikey` 在匿名时为站点公共值（同值在多画廊出现）；登录后可能是用户 API key。**不要打日志、不要提交到仓库、不要持久化**。
- `search_compact_nonh.html` 的缩略图 mix：第一条 `src` 是真实 URL，后两条 `src` 是 `data:image/gif;base64,...` 占位、真实地址在 `data-src`；单测应覆盖该分支。
- 搜索结果 `#unext` 是绝对 URL（`https://e-hentai.org/?...&next=...`）；`#uprev` 首页为 `<span>`。
- 全部页面响应为 UTF-8；标题含 HTML 实体（`&amp;` 等），用 HTML 解析器解码。
