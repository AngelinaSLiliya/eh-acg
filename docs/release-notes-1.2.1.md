# EH Acg v1.2.1

- 版本：1.2.1（versionCode 14）
- 安装包：`EH-Acg-1.2.1-release.apk`（14,475,367 字节，SHA-256 `BEECB54AF547636FA19A3E28670698E152854FFC6A6E94975909782D73E2F038`）
- 更新概要（Release 正文与 `update.json` 的 `notes` 使用同一段短文案，应用内“发现新版本”会显示为“更新概要”）：
  修复合并重复漏合并并自动重算旧分组；移除搜索本地排序；更新开屏图标；新增“搜索时默认加上中文筛选”设置。
- 底部说明只保留：`更新来源：GitHub Releases`（已删除“更新检查只向 api.github.com…”及校验/安装/1.1.2 手动升级整段说明）。
- 构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug` → BUILD SUCCESSFUL；测试 252 项 = 247 通过 + 5 项实时跳过；lint 0 Error。
