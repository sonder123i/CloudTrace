# 云迹 Lab · LSPosed 定位信号修复

从 0.4.0 开始，云迹 Lab 的安装包同时是一个 LSPosed/Xposed 模块（只有 Lab 包含，标准版完全不受影响）。

## 它解决什么

运动世界校园、步道乐跑在模拟定位下会提示「GPS 信号弱」。常见原因：

1. `Location` 带有模拟定位标记（`isFromMockProvider()` / `isMock()`）；
2. 应用读取的 `GnssStatus` 卫星状态来自系统真实值（模拟器常为 0 颗或没有 usedInFix）；
3. 应用监听 NMEA 原始报文。

Lab 的 LSPosed 模块只对下面两个包生效：

| 应用 | 包名 |
|---|---|
| 运动世界校园 | `com.zjwh.android_wh_physicalfitness` |
| 步道乐跑 | `com.lptiyu.tanke` |

## 启用步骤

1. 安装云迹 Lab 0.4.0（覆盖 0.3.0 即可）。
2. 设备/虚拟机需要有 Root，并安装 LSPosed。
3. 打开 LSPosed 管理器 → 模块 → 启用「云迹 Lab」。
4. 作用域只勾选：运动世界校园、步道乐跑。
5. 强制停止并重新打开这两个应用。
6. 之后照常使用云迹 Lab 的跑圈/漫游引擎。

也可以先在「设置 → 定位诊断 V3 → Lab · Root 增强（实验）」里：

- 「Root 一键授权模拟定位」：用 `appops set com.zcshou.gogogo.lab android:mock_location allow` 授权，相当于开发者选项里的「选择模拟位置信息应用」。
- 「检查 LSPosed」：检查 LSPosed 管理器是否安装。

## 模块做了什么

- `Location.isFromMockProvider()` / `Location.isMock()` 返回 false；
- `Location.getExtras()` 去掉 mock 相关键，并在缺少 `satellites` 时补齐；
- `GnssStatus.Callback.onSatelliteStatusChanged` 收到弱状态时，换成 12 GPS + 5 北斗的合成状态（usedInFix 全部为真）；
- 每秒主动投递一次 `GnssStatus`；
- 为 NMEA 监听器补齐 `$GPGGA` / `$GPRMC`；
- `LocationManager.isProviderEnabled("gps" / "fused")` 返回 true。

## 边界

- 只在 LSPosed 里勾选过作用域的目标应用进程内运行；其他应用不受影响。
- 标准版的代码路径、APK、包名、签名、依赖都没有改动。
- Android 11+ 的模拟标记、卫星状态都是系统私有实现，不同 ROM 上效果可能不同，未做全机型验证。

## 文件

- `app/src/lab/java/com/zcshou/gogogo/lab/hook/LabXposedEntry.kt`：模块入口
- `app/src/lab/java/com/zcshou/gogogo/lab/hook/LabHookPolicy.kt`：目标包与合成卫星策略（有单测）
- `app/src/lab/assets/xposed_init`：类名清单
- `app/src/lab/AndroidManifest.xml`：xposedmodule 等 meta-data
- `app/labLibs/xposed-api-82.jar`：编译期 API，`labCompileOnly`，不打包
- `app/proguard-rules.pro`：`-keep class com.zcshou.gogogo.lab.hook.**`
