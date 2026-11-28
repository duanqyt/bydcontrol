# B3 交付说明 · Demo APK

## 这一版是什么

`0.1.0-b3`（versionCode 3）是一个**可安装、可点击、五个页面完整走通**的演示 APK：

- Compose AppShell：4 个 tab（车辆/蓝牙/行程/账户）+ 设置 push。
- Roadbook 设计系统：路线蓝 accent、深浅色、统一组件。
- Home：车辆 Hero、锁/窗/尾门/充电胶囊、主操作（锁车/解锁）、6 个快捷动作、空调卡、胎压/里程/温度。
- BLE：连接状态、信号诊断 sheet、走近/离开/暂停三段、场景开关、阈值滑条。
- Trips：今日统计、行程列表、清空、近 50km 能耗柱状图。
- Account：钥匙卡、假二维码授权 sheet、账号/PIN 表单、四步演示进度、操作日志。
- Settings：健康检查、日常/自动化/排障/关于、搜索过滤。
- 共享演示车态 `core/demo/DemoGarage`：锁车/解锁、后备箱、空调、充电可切换。

## 明确没有做的

- **没有接真实 BLE/云端**：页面上的“演示模式”横幅是硬提示；不会控制实车。
- 没有真实账号登录、二维码授权、车况接口。
- 没有桌面组件、信标、备车、真实自动化；这些是 P2/P3。
- 没有 release 签名/上架配置；当前是 debug APK。

## 怎么装

```powershell
adb install -r dist\BYD控车-v0.1.0-b3-demo.apk
```

或直接安装 `app\build\outputs\apk\debug\app-debug.apk`。

调试直达：

```powershell
adb shell am start -n com.dphonor.roadbook/.MainActivity --es tab BLE
adb shell am start -n com.dphonor.roadbook/.MainActivity --ez settings true
```

## 验证结果

- `:app:assembleDebug` 成功；APK 约 10 MB（debug，含 Compose）。
- `test`：core 11、data 5、protocol 6、testing 6，全部通过。
- `lintDebug`：0 error；仅有 4 条依赖版本/未使用资源提示。
- 模拟器 `MVP_API_36`：五个页面语义树完整，`scripts/smoke-b3.ps1` 全部 PASS。
- 实机（vivo）：Home、BLE 页面截图通过；后续安装被 vivo PackageInstaller 拦截，未完成 B3 APK 实机覆盖安装。手机重启后无线 ADB 未自动重连，早上需要重新开无线调试。

## 已知问题

1. 模拟器 GPU（swiftshader）下 `screencap` 全黑，但 `uiautomator` 语义树证明页面已渲染；实机 Home/BLE 截图正常。
2. BLE 页在实机截图里底部导航曾被内容盖住，已加 `clipToBounds()`；需要实机复验。
3. 演示车态在 Home 页用了独立示例值（87%/611km），与 `DemoGarage` 初始 66%/470km 不完全一致；P1 接真实仓库时统一。
4. `applicationId` 是 `com.dphonor.roadbook`，与旧版 `com.dphonor.bydcontrol` 并存。

## 下一版 P1

真实 BLE 适配器/认证、钥匙扫码、云登录、车况映射、手动控车端到端、安全联锁、真车 smoke。见 `tasks/BOARD.md` P1。
