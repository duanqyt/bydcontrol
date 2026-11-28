# Definition of Done · BYD 控车 v1

> 任何任务只有满足本页才允许合并到 `main`。AStudio 按此验收。

## 1. 代码

- [ ] `./gradlew :app:assembleDebug` 成功。
- [ ] `./gradlew test` 全绿；新增逻辑有单测。
- [ ] `./gradlew lintDebug` 无新增 error；warning 有说明。
- [ ] `scripts/verify.ps1` 全绿。
- [ ] 公共 API 无 `TODO` / `FIXME`；无 `printStackTrace`。
- [ ] 未修改未拥有文件；未做无关格式化。
- [ ] 契约变更：有 `docs/ADR.md` 记录 + AStudio 批准。

## 2. UI

- [ ] 使用 `designsystem` 组件；无写死颜色/字号/间距。
- [ ] 浅色 + 深色截图各一张，放入 `design/review/`。
- [ ] 覆盖 loading / empty / error / stale / offline / no-permission / no-key / unsupported（按页面适用）。
- [ ] 无文字截断、重叠、横向溢出；触控目标 ≥48dp。
- [ ] 字体缩放 1.0 / 1.3 下可用；横屏不崩。
- [ ] GLM 走查无 P0/P1 问题。

## 3. 数据与状态

- [ ] UI 不直接调用 BLE/Cloud；只经 UseCase/Router。
- [ ] 车况字段缺失显示 `--`，不编造。
- [ ] 能力不支持的按钮/卡片隐藏，不显示假入口。
- [ ] 失败有 `AppError` code + 用户文案 + 恢复动作。
- [ ] 自动动作默认关；行车中禁止；不确定 fail-closed。

## 4. 安全

- [ ] 钥匙/令牌/PIN 只进 `EncryptedSharedPreferences`。
- [ ] 日志/诊断包不含 key/token/账号/手机号/车牌/VIN 原文。
- [ ] 更新链路 HTTPS + 签名校验（若本任务涉及）。
- [ ] 新增权限有使用说明；无过度申请。
- [ ] 外部输入（二维码/JSON/意图）有校验。

## 5. 性能预算

| 指标 | 目标 |
|---|---|
| 冷启动 | < 1.5s（中端机） |
| 页面切换 | < 300ms |
| 列表滚动 | 无明显掉帧 |
| 日耗电 | < 3%（后台常驻，视车型） |
| APK | < 20 MB（不含调试符号） |
| 内存 | 前台 < 200 MB |

## 6. 交接

- [ ] `docs/HANDOFF-TEMPLATE.md` 填完整。
- [ ] 任务板状态更新为 `review` 或 `done`。
- [ ] 截图/测试输出/已知问题齐全。
- [ ] 下一个依赖任务知道怎么开始。

## 7. 安全关键任务的额外门禁

涉及自动解锁/锁车/上电/关窗的任务，还必须：

- [ ] 真车测试记录（时间、车型、结果、失败原因）。
- [ ] 失败矩阵：BLE 断、认证失败、车机拒绝、云端超时、无回执。
- [ ] 物理钥匙在场；测试场地安全。
- [ ] 默认关闭；用户明确开启才生效。
- [ ] 失败必须通知/告警，不允许静默。

## 8. v1.1 新增门禁

### 契约与状态

- [ ] 字段级 `Field<T>`（value/source/at），旧值不覆盖新值。
- [ ] `ACKED` 与 `CONFIRMED` 分离；锁/窗/尾门必须状态回读。
- [ ] `ActionSpec` 有 slot/group/order/danger/visibleWhen/enabledWhen/params/readback。
- [ ] `CommandRequest` 有幂等键；禁止盲重试。
- [ ] 能力三态；UNKNOWN 隐藏并解释，不默认 false。
- [ ] 单 BLE 所有者；所有写帧串行；UI/自动化不直接碰 GATT。

### 动作级验收

- [ ] 每个动作定义 p95 时延、成功率、确认方式（ACK/STATE/CLOUD）。
- [ ] 故障矩阵：BLE 断/认证失败/超时/无 ACK/云拒绝/unknown。
- [ ] 锁车失败必告警；不静默。
- [ ] 行车中（speed>5 或 D/R）零自动动作。

### 安全（v1.1）

- [ ] v1 无自动上电；P4 评估前不启用。
- [ ] 抑制只作用于解锁，绝不禁锁车。
- [ ] QR 短 TTL/一次性/VIN 绑定；QR/PIN 页 `FLAG_SECURE`。
- [ ] 移除钥匙 = 吊销 → 本地擦除 → 回读为空。
- [ ] PIN 5 次锁定；密码不落盘；高风险动作需设备解锁。
- [ ] 更新证书 pin + versionCode 单调 + 清单签名。
- [ ] 自用/内测/公开三级分发门禁；公开版材料齐全。

### UI（v1.1）

- [ ] 页面由 `SectionRegistry` 拼装；新增 section 不改页面骨架。
- [ ] Home 首屏 ≤2.5 屏；Details 二级；BLE 固定 3 tab + 高级 sheet。
- [ ] 使用 `designsystem` 组件；无写死颜色/字号。
- [ ] 200% 字体、TalkBack、波形文字摘要、结果条播报。
- [ ] accent=路线蓝，danger=红；两者不混用。
