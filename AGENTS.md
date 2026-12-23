# 协作约定（给自动化助手）

- 四个端（Web / 小程序 / Android / iOS）功能保持一致；各端风格可按平台定制，不必统一。
- 改完先在本地验证（单元 / 接口 / 网页 / 小程序测试、Android 界面编译、iOS 语法检查），推送 `main` 并等 CI 全绿。
- **每次功能或修复合并后直接发布，不用再询问用户**：
  1. 升版本号：Android `versionCode` 每次 +1 / `versionName`、Android `currentVersion`、iOS `CURRENT_PROJECT_VERSION` 每次 +1 / `MARKETING_VERSION`、`UpdateChecker` 兜底版本、网页页脚版本。
  2. 更新 `.github/workflows/ci-build.yml` 里 `notes` 与 Release 正文「本次主要更新」（条数一致，`node -e` 脚本里不要出现英文单引号）。
  3. 提交 `chore: release vX.Y.Z`，推送 `main`，CI 全绿后打 annotated tag `vX.Y.Z` 并推送，等 Release CI（APK + IPA + version.json + altstore-source.json）成功。
  4. 校验 Release 资产与更新清单（version.json / altstore-source.json 的版本、大小、说明一致，latest 指向新 tag）。
