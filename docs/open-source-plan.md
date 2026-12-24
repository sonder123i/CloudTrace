# 云迹 Lab 开源规划（待确认，尚未执行）

## 1. 开源范围（本次产物）

**进仓库（代码 + 文档 + 构建）**

- 双版本架构：`app/build.gradle`（standard/lab flavor、`LAB_EDITION`、版本号）、`app/src/lab/**`、
  `app/src/testLab/**`、`app/src/androidTestLab/**`、`app/src/lab/AndroidManifest.xml`、`app/src/lab/assets/xposed_init`
- Lab LSPosed 模块：`app/src/lab/java/com/zcshou/gogogo/lab/hook/**`（`LabXposedEntry`、`LabHookPolicy`）
- Lab 一键乐跑：`LabOnboardingActivity`、`LabEnvironment`、`LabQuickRun`、`LabModuleInstaller`、
  `RootEnhance`、`RootGpsProbe`、`GpsWindow`、`RootGpsPanel`
- 构建相关：`app/labLibs/xposed-api-82.jar`、`app/proguard-rules.pro` 的 keep 规则
- 文档：`docs/editions.md`、`docs/lab-lsposed.md`、`docs/lab-guide/`（脱敏后）、`docs/open-source-plan.md`
- 脚本：`scripts/check_editions.py`、`scripts/deploy_lab_mumu.ps1`、`scripts/lab_lsposed_enable.py`

**不进仓库（只作 Release 附件 / 群文件）**

- `build/`、`*.apk`、`群文件_云迹Lab_0.5.1/`、`云迹Lab_使用攻略*.pdf/docx/md`（发布物料）
- `app/src/lab/assets/lab/*.zip`（12.8MB 的 LSPosed/Zygisk Next 二进制）
- 本地配置 / 密钥：`local.properties`、地图 AK、keystore、`local.properties`
- 未完成的玻璃界面 WIP 改动（与本主题无关，不能 `git add .` 一把梭）
- 含个人信息的原始截图：`docs/lab-guide` 中带 `ID:17943142` / 学校名 / 地图的图要打码或重拍

## 2. 许可与第三方（先做）

- 仓库基于 ZCShou/GoGoGo，`LICENSE` 是 GPLv3 → 本次派生同样按 GPLv3 发布。
- 逐项核对并写进 `THIRD_PARTY_NOTICES.md`：LSPosed 2.2.3、Zygisk Next 1.5.3、Xposed API 82、
  KernelSU 3.2.5（只在群文件）。写明名称/版本/来源 URL/许可证/是否改动。
- 打包二进制（LSPosed / Zygisk Next）要附上游 LICENSE 文本、对应 tag 源码链接（GPL source offer）。
- 二选一：①非源文件不提交，`.gitignore` 掉，用 `scripts/fetch_lab_assets.ps1` 按 sha256 下载；
  ②仓库带 zip（不推荐，12.8MB）。
- 源码/注释里全量 grep：本地用户名、绝对路径 (E:\GoGoGo)、QQ 号、密钥值。

## 3. 分支与提交（确认后执行）

1. 从 `master` 拉 `feat/lab-edition`（或直接 PR）。
2. 按主题拆 6 个提交：
   1. `feat(lab): 新增 Lab 变体与独立更新渠道`（build.gradle、workflows、update 脚本）
   2. `feat(lab): 内置 LSPosed 定位信号模块`（hook、xposed_init、proguard keep）
   3. `feat(lab): 一键乐跑向导与快捷开跑`（onboarding、environment、quickrun、installer）
   4. `test(lab): Lab 环境与策略单测`
   5. `docs: Lab 使用攻略与 LSPosed 说明`
   6. `chore: MuMu 一键部署脚本`
3. 明确列出路径 `git add <path>`；单独处理玻璃界面 WIP（stash/另起分支），不混入。
4. 推送 `mine`（github.com/sonder123i/CloudTrace）；Gitee 镜像随后用既有 sync workflow。
5. 打 tag `lab-v0.5.1` → 走 `.github/workflows/build-release.yml` 构建 labRelease；
   GitHub Release 附：`CloudTrace_Lab_0.5.1_arm64.apk`、`云迹Lab使用攻略.pdf`、SHA256。
6. 首次发布 `docs/update/lab.json`（lab 更新渠道清单，原来为空）。

## 4. 发布前验证

- `:app:testLabDebugUnitTest`（216+ 测试）与 `python scripts/check_editions.py --previous ...`
- `:app:compileStandardReleaseKotlin` 确认标准版仍能编译、不受 `LAB_EDITION` 影响
- 干净 clone → fetch assets → `assembleLabRelease` 重新出包，比对 hash
- `git grep` 检查无密钥/个人路径；`git status` 确认没有意外文件

## 5. 待拍板

- LSPosed / Zygisk Next 的 zip 走「Release 附件 + fetch 脚本」还是直接进仓库？（建议前一种）
- 截图是否公开（需要打码后再放）或重拍一组无个人信息截图
- 是否同时同步 Gitee
- 发布包的 tag 命名沿用 `lab-v0.5.1`
