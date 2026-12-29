# EH Acg v1.2.1

- 版本：1.2.1（versionCode 14）
- 安装包：`EH-Acg-1.2.1-release.apk`（14,475,367 字节，SHA-256 `218FFD46F6F40A6CA9AA13D22A2C01F824D4BFEF7A8A22D6FBA1A88473696D11`）
- 更新概要（Release 正文与 `update.json` 的 `notes` 使用同一段短文案，应用内“发现新版本”显示为“更新概要”）：
  修复合并重复漏合并并自动重算旧分组；移除搜索本地排序；更新开屏图标；新增“搜索时默认加上中文筛选”设置；详情页上传者可点击进入上传者主页。
- 底部说明只保留：`更新来源：GitHub Releases`。
- 1.2.1 新增：详情页“上传者 · 名字”可点击（带人物图标与箭头）→ 进入应用内“上传者主页”，只显示该上传者发布的作品（E-Hentai `uploader:"名字"` 查询）；可在其范围内继续关键词/标签/语言/分类/评分/页数筛选；筛选面板显示“当前范围：上传者 · 名字”；上传者主页不套用“搜索默认仅中文”，也不写入搜索历史。
- 构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL；测试 257 项 = 252 通过 + 5 项实时跳过；lint 0 Error。
