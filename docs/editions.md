# 云迹双版本构建与发布

| 项目 | 标准版 | Lab |
|---|---|---|
| Gradle 变体 | standardRelease | labRelease |
| 安装包名 | `com.zcshou.gogogo` | `com.zcshou.gogogo.lab` |
| 版本配置 | `defaultConfig` | `productFlavors.lab` |
| 更新渠道 | stable | lab |
| Git 标签 | `vX.Y.Z` | `lab-vX.Y.Z` |
| 签名清单 | `docs/update/stable.json` | `docs/update/lab.json` |
| 产物目录 | `app/build/outputs/apk/standard/release/` | `app/build/outputs/apk/lab/release/` |
| 地图参数 | MAPS_API_KEY、MAPS_SAFE_CODE | LAB_MAPS_API_KEY、LAB_MAPS_SAFE_CODE |
| 更新地址前缀 | GOGOGO_UPDATE_ | GOGOGO_LAB_UPDATE_ |

## 对已有用户的影响

标准版使用现有签名配置、应用 ID、数据库和偏好设置。Lab 单独安装，不复制标准版数据。桌面快捷方式、文件共享和应用内安装器只指向各自包。可用路线分享口令或 GPX 手动交换路线。

两个版本都保留现有定位实现。系统模拟位置应用的选择由 Android 管理。切换前先正式结束正在运行的会话，避免把同时安装理解为两套独立的系统 GPS。安装 Lab 不需要更改系统选择。

## 开发

- 公共逻辑放在 `app/src/main`，实验功能只放在 `app/src/lab`，实验依赖使用 `labImplementation`。有标准版专属需求时使用 `app/src/standard`。不要在 main 中直接引用 Lab 专属类。
- 两个版本共用现有 APK 签名配置和更新验签公钥。包名、更新渠道和版本号分别核验。不要用 debug 签名覆盖正式版。
- 在百度地图控制台为 Lab 包名与签名配置相应授权，并在本地 local.properties 或 CI Secrets 中填入 Lab 地图参数。缺失时可构建，地图鉴权未就绪。
- 如需更换清单地址，分别配置对应前缀加 `URL`、`BACKUP_URL`、`ALLOWED_HOSTS`。默认主源在 Gitee，备源在 Pages。不要把 Lab 地址指向 stable.json。

## 验证

```sh
./gradlew :app:testStandardDebugUnitTest :app:testLabDebugUnitTest
./gradlew :app:assembleStandardRelease :app:assembleLabRelease
python scripts/check_editions.py --previous /path/to/previous-standard.apk
```

最后一项需要 Android SDK Build Tools 36.0.0、Java 与已签名 APK。检查包名、证书、版本、权限、Provider 冲突、桌面快捷方式和跨渠道地址。内存有限时可分开执行 Gradle 任务。设备回归使用空白测试设备，先装旧标准版，保留一条测试路线，安装 Lab 后再覆盖标准版，分别确认两个版本的数据与入口。

## 独立发布

1. 仅递增待发布版本的 versionCode 和 versionName。标签版本须与 APK 完全一致。标准版使用现有 v 标签，Lab 使用 lab-v 标签并标记为预发布。CI 只构建所选变体，从 output-metadata.json 定位对应 APK。
2. 确认发布资产后运行 `scripts/publish_update_manifest.ps1 -Tag <标签> -Notes <说明>`。脚本会下载、校验、签署、提交并推送该渠道的清单。只需本地验证时使用 `make_update_manifest.py --channel lab --tag lab-vX.Y.Z`，提供 APK、镜像地址、说明和签名密钥，用 `--out build/lab-preview.json` 输出到构建目录。
3. Pages 会部署已有清单。运行 Sync Gitee 时传入标签自动选择对应清单，留空时用 channel 选择。用 `python scripts/verify_update_mirrors.py --manifest docs/update/lab.json` 检查 Lab 镜像，标准版使用 stable.json。
4. 新渠道首次发布前，服务器可能尚无 lab.json。客户端不会回退到标准版。切勿为占位复制另一个渠道的清单。

## Lab 专属：LSPosed 定位信号模块（0.4.0+）

- app/src/lab/java/com/zcshou/gogogo/lab/hook/：Lab 内置的 LSPosed 模块，只对运动世界校园（com.zjwh.android_wh_physicalfitness）和步道乐跑（com.lptiyu.tanke）生效。
- app/src/lab/assets/xposed_init + app/src/lab/AndroidManifest.xml 的 xposedmodule meta-data：LSPosed 模块声明。
- app/labLibs/xposed-api-82.jar 只走 labCompileOnly，不打包、不影响标准版。
- 详见 [docs/lab-lsposed.md](lab-lsposed.md)。
