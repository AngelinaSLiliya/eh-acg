# 中文标签联想数据（EhTagTranslation）

搜索框的“中文搜英文标签”联想（如输入 `蔚蓝档案` 提示 `parody:blue archive`，点选或直接按搜索进入该标签结果页）使用随 APK 打包的**本地**标签译名表：不联网、不上传输入内容，也不需要额外配置。

- **数据来源**：[EhTagTranslation/Database](https://github.com/EhTagTranslation/Database)，release `v7.30812.1`（数据 commit `a66a78c879533f82f7e53a04aff65e72572cdbf1`）。
- **源文件**：`db.text.json.gz`（sha256 `2f9613246597afeb5d9a4a8a37a44bbc605ebf9877ccda698e09f8dfd00be18e`，1,316,744 字节）。
- **许可**：**CC BY-NC-SA 3.0 中国大陆**（署名-非商业性使用-相同方式共享），协议文本见 <https://creativecommons.org/licenses/by-nc-sa/3.0/cn/>；数据库的 LICENSE 在 <https://github.com/EhTagTranslation/Database/blob/master/LICENSE.md>。本应用只使用其中的命名空间名称、标签英文名与中文译名（**未使用**简介文本、外部链接、图片）；不改变译名内容，仅做字段裁剪与格式转换（TSV）。译名版权归 EhTagTranslation 贡献者所有。本应用为非商业的个人项目；如将本应用或其数据用于商业分发，需自行确认该数据许可的适用范围。
- **生成方式**：`tools/build_tag_db.py`（读取/下载上述 release 的 `db.text.json.gz`，排除 `rows`（内容索引）与 `reclass`（重新分类伪标签）命名空间，输出 `app/src/main/assets/tags_zh.tsv`）。
- **生成结果**：`app/src/main/assets/tags_zh.tsv` —— 45,275 条标签、11 个命名空间（artist / character / cosplayer / female / group / language / location / male / mixed / other / parody），1,569,995 字节，sha256 `930a97f992b6611e0b169b820514b7f7ce603e58dcd4b1716f52c535b7c3797e`。
- **App 内实现**：
  - `data/tag/TagTranslationIndex.kt`：纯 Kotlin 的 TSV 解析、匹配、排序与精确匹配（可单测）；
  - `data/tag/TagTranslationStore.kt`：首次输入时懒加载 `assets/tags_zh.tsv`；
  - `EhRepository.tagSuggestions / exactTagSuggestion` → `SearchViewModel` 的联想状态与 `selectTagSuggestion`；
  - `ui/search/SearchScreen.kt`：搜索框获得焦点且输入非空时在搜索框下方显示建议列表（最多 6 条），底部标注“标签译名：EhTagTranslation · CC BY-NC-SA 3.0 CN”。
- **匹配规则**：中文译名、英文标签名、`namespace:name`；大小写不敏感、连续空白归一。精确匹配优先，其次前缀、包含；同分按命名空间优先级（parody > character > artist > group > cosplayer > female > male > mixed > other > location > language）、译名/英文名长度、英文名排序；最多 6 条。
- **行为**：
  - 输入时（本地、无网络）实时显示联想；点选建议 → 以该标签为条件搜索（清空关键词、标题、作者与旧标签，保留分类 chips / 语言 / 最低评分 / 页数范围等筛选），并写入搜索历史（如“标签：parody:blue archive”）。
  - 输入与某标签的中文名、英文名或完整 `namespace:name` **完全一致**时按键盘搜索键，也会直接进入该标签搜索，而不是把中文当关键词提交（例如 `蔚蓝档案` → `parody:blue archive`、`blue archive` → `parody:blue archive`、`parody:blue archive` 同理）。
  - 输入不匹配标签时仍按原来的关键词方式搜索；`清除关键词`/`清除筛选` 等行为不变。
- **更新数据**：修改 `tools/build_tag_db.py` 的 `RELEASE`（或传入 `--input` 本地文件）后重新运行，再重新构建 APK；同时更新本文件中的版本、哈希与条数。注意数据许可与 APK 体积变化（当前资源约 1.5 MB）。
