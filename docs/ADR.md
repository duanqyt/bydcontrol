# ADR 记录

> 架构决策记录。任何契约/模块边界/共享文件变更，先在这里加一条，再改代码。

## 模板

```markdown
## ADR-### · 标题
- 日期：
- 状态：提议 / 接受 / 废弃
- 背景：
- 决策：
- 影响：
- 替代方案：
```

## ADR-001 · 采用「模块化单体 + 注册表」架构
- 日期：2026-11-28
- 状态：接受
- 背景：20 个 Agent 并行开发，需要稳定边界；但过早拆微模块会增加构建/合并成本。
- 决策：Gradle 模块保持 7 个；模块内用包边界；功能扩展通过 `ActionCatalog / SceneRegistry / SettingsRegistry / WidgetCatalog` 注册表完成。
- 影响：新增功能主要是加注册项 + 一个 section；页面骨架不重写。
- 替代方案：单模块全平铺（边界弱）、微模块（构建慢）。

## ADR-002 · UI 采用「同构不复刻」
- 日期：2026-11-28
- 状态：接受
- 背景：目标 App 的信息架构值得学，但复制 CSS/图片/文案有版权与品牌风险。
- 决策：页面顺序、区块层级、操作路径对齐；视觉 token、组件、图标、文案全部自研。
- 影响：用户迁移成本低；法律/品牌风险可控；后续可独立演进。
- 替代方案：像素级复刻（拒绝）。

## ADR-003 · 协议层复用 bydguard，产品层重写
- 日期：2026-11-28
- 状态：接受
- 背景：BLE 认证/判定是已验证资产；目标 App 的 native so/keys 不可复用。
- 决策：`protocol` 层以 bydguard 的实现为参考/迁移源；不复制目标 App 的 so/keys/代码。
- 影响：保留已验证的时序与边界；降低法律风险。
- 替代方案：从零重写协议（不推荐）。

## ADR-004 · 先冻结 contract pack，再并行
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：v1.0 只有类型骨架，缺字段级新鲜度、ACK/确认、幂等、单 GATT 串行；20 Agent 会各自补类型。
- 决策：B1 先合并 `Field<T>`/`VehicleSnapshot`/`ActionSpec`/`CommandRequest`/`CommandResult`/`ActionUiState`/`BleCoordinator`/`SingleWriter Repository` 契约 + fake，再开 B2。
- 影响：首晚前 2 小时不能并行写 feature，但避免核心重写。
- 替代方案：边写边改契约（拒绝）。

## ADR-005 · 并发峰值 5–6，feature 先合 integration
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：20 并发与 AStudio 的合并/构建吞吐不匹配；先合并再走查会形成循环。
- 决策：20 个 Agent 分 B0–B5 使用，峰值 5–6；feature 先合 `integration/night-N`，构建+截图+GLM 走查后再合 main；开发窗口 60–75 分钟，合并 15–20 分钟。
- 影响：总时长略增，但大幅降低冲突/返工。
- 替代方案：30 分钟窗口 + 20 并发（拒绝）。

## ADR-006 · v1 不做自动上电；动作分动作联锁
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：自动上电是最高风险动作；车速/挡位/充电 unknown 时可能误触发。
- 决策：v1 禁用自动上电；走近解锁/离开锁车/关窗分别联锁；unknown 一律 block；抑制只作用于解锁，绝不禁锁车；P4 安全评估后再考虑自动上电。
- 影响：少一个卖点，但安全边界清晰。
- 替代方案：默认开自动上电（拒绝）。

## ADR-007 · Roadbook 视觉：路线蓝强调，红色只留危险
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：目标 App 红黑国风；若我们也用红色 accent，会既像仿品又分不清主操作/告警。
- 决策：accent 改为路线蓝 `#1D4ED8 / #60A5FA`；danger 仍为红；增加字体族/等宽数字/disabled/skeleton/chart token；caption 对比度 ≥4.6。
- 影响：品牌独立；主操作与危险可区分。
- 替代方案：继续用红色 accent（拒绝）。

## ADR-008 · 14 模块 + 手写 DI，不引入 Hilt
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：`core` 混纯领域/数据/Android 会阻碍编译期边界；Hilt 会增加 20 Agent 的注解处理/构建冲突。
- 决策：`:core`（纯 JVM）、`:data`、`:protocol`、`:designsystem`、6 个 feature（home/ble/trips/account/settings/onboarding）、`:widget`、`:service`、`:app`、`:testing`；用手写 `AppContainer` + 构造函数注入，后续需要再迁 Hilt。
- 影响：边界清晰、构建快、Agent 冲突少；DI 代码略多。
- 替代方案：单模块 + Hilt（暂不采用）。

## ADR-009 · 三个稳定注册表，Scene/Widget 先类型化
- 日期：2026-11-28（评审后）
- 状态：接受
- 背景：Action/Settings/Section 是页面稳定的关键；Scene/Widget 差异大，过早泛化会过度设计。
- 决策：v1 稳定 `ActionCatalog`/`SettingsRegistry`/`SectionRegistry`；`SceneCatalog`/`WidgetCatalog` 用类型化列表，不做插件系统。
- 影响：新增动作/设置/区块是数据；新增场景/组件是类型 + 列表项。
- 替代方案：五个全通用注册表（过度设计）。
