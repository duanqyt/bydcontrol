# 自动化回归矩阵报告（2026-12-05 · ROADMAP F9）

> 依据 docs/BLUEPRINT.md 安全联锁章节 + tasks/BOARD.md T037。全部为纯 JVM 单测（fake 注入，无真实控车）。
> 工具：`testing/ClockGuardEngine`（可注入时钟的 GuardEngine 封装）、`testing/PatchableCloudChannel`（可注入车况 patch 的云通道 fake）。

## 故障矩阵覆盖

| # | 场景 | 期望 | 测试类 | 用例 |
|---|---|---|---|---|
| 1 | 行车零自动（speed>5 或 gear D/R） | UNLOCK/LOCK 全 NONE（三层拦截） | RegressionMatrixDrivingTest | 7 |
| 2 | unknown fail-closed（门/锁/车速/gear 未知） | 自动动作必 block | RegressionMatrixUnknownTest | 8 |
| 3 | 杀进程恢复 | 引擎重建后 quietUntil 生效、latch 复位、复核计数归零 | RegressionMatrixProcessKillTest | 4 |
| 4 | 服务重启静默 | quietUntil 窗口内 NONE，窗口后正常 | RegressionMatrixServiceRestartTest | 6 |
| 5 | 充电暂停 / 洗车暂停 / TEMP_AWAY | 决策 PAUSED / 锁车族拦截、解锁放行 | RegressionMatrixPauseScenesTest | 9 |
| 6 | 充电中锁车放行 | samplingEnabled 不禁锁车（只停采样） | RegressionMatrixChargingLockTest | 4 |
| 7 | 引擎层回归（滞回/冷却/复核交互） | 矩阵场景在 GuardEngine 决策层成立 | core/regression/GuardEngineRegressionMatrixTest | 6 |
| 8 | 执行链层回归（幂等/重试/串行） | 矩阵场景在 GuardActionExecutor 成立 | service/regression/GuardExecutorRegressionMatrixTest | 4 |
| — | fake 工具自测 | 时钟/patch 注入正确 | ClockGuardEngineTest / PatchableCloudChannelTest | 9 |

**合计：57 用例**。失败路径（bad path）与正常路径双向断言；所有 unknown 场景 fail-closed。

## 运行方式

```powershell
Set-Location C:\bydc
.\gradlew.bat :testing:test :core:test :service:test --console=plain
```

## 结论

矩阵全绿（以 CI/本地全量验证为准）。残余风险：真机端到端时序（V1-V5）无法单测覆盖，按 ROADMAP 第一节另行验证。
