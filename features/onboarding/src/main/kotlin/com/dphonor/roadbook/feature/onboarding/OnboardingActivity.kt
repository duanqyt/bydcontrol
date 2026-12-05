package com.dphonor.roadbook.feature.onboarding

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.components.actions.PrimaryButton
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Onboarding 独立入口（ROADMAP F11）。
 *
 * 完整 5 步流程：欢迎 → 权限引导 → 扫码授权 → 自动化开关说明 → 完成。
 * 完成（或最后一步点「开始使用」）写 onboarded 标记（[OnboardingPrefs.markOnboarded]）。
 *
 * MainActivity 首启跳转接线归 app 模块（本轮不改动 app main 源码，除既有
 * build.gradle 增加依赖外）；入口方式：
 *   `adb shell am start -n com.dphonor.roadbook/.feature.onboarding.OnboardingActivity`
 * 或后续在 MainActivity `if (!OnboardingPrefs.isOnboarded(this)) startActivity(...)`
 * —— TODO 留给 app 接线者。
 */
class OnboardingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val machine = OnboardingMachine()
        setContent {
            RoadbookTheme(darkTheme = androidx.compose.foundation.isSystemInDarkTheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    OnboardingFlow(
                        machine = machine,
                        onFinish = {
                            OnboardingPrefs.markOnboarded(this)
                            finish()
                        },
                    )
                }
            }
        }
    }
}

/** 5 步流程 UI：步骤内容 + 进度条 + 上一步/下一步。 */
@Composable
fun OnboardingFlow(
    machine: OnboardingMachine,
    onFinish: () -> Unit,
) {
    val current = machine.step

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LinearProgressIndicator(
            progress = { machine.progress() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))

        when (current) {
            OnboardingStep.WELCOME -> StepWelcome()
            OnboardingStep.PERMISSIONS -> StepPermissions()
            OnboardingStep.QR_AUTH -> StepQrAuth()
            OnboardingStep.AUTOMATION -> StepAutomation()
            OnboardingStep.DONE -> StepDone()
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (machine.canSkip()) {
                OutlinedButton(
                    onClick = { machine.skip() },
                    modifier = Modifier.weight(1f),
                ) { Text("跳过") }
            }
            PrimaryButton(
                label = if (machine.step == OnboardingStep.AUTOMATION) "开始使用" else "下一步",
                onClick = {
                    machine.next()
                    if (machine.isDone()) onFinish()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StepWelcome() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("欢迎使用 BYD 控车", style = MaterialTheme.typography.headlineSmall)
        Text(
            "这是一把数字车钥匙：扫码授权后可锁车/解锁/开空调，全程本机保存密钥，不上传服务器。",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StepPermissions() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("权限引导", style = MaterialTheme.typography.headlineSmall)
        Text(
            "蓝牙扫描/连接（含定位权限，Android 12 以下必需）：用于走近解锁与车况采样。\n" +
                "通知权限：锁车失败/充电阈值提醒。\n权限可稍后在系统设置里开启，应用会优雅降级。",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StepQrAuth() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("扫码授权", style = MaterialTheme.typography.headlineSmall)
        Text(
            "在账户页扫码完成车钥匙授权；没有钥匙时应用展示空态，不阻塞使用。\n" +
                "本步可先跳过，授权完成后扫码链路自动补齐。",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StepAutomation() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("自动化说明", style = MaterialTheme.typography.headlineSmall)
        Text(
            "走近解锁/离开锁车默认全关，需要你在蓝牙页显式打开。\n" +
                "行车中（挡位 D/R 或车速 > 5）所有自动动作一律拦截；unknown 车况 fail-closed。",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StepDone() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("完成", style = MaterialTheme.typography.headlineSmall)
        Text("已标记首次使用完成。你可以随时在设置页重新查看这些说明。", style = MaterialTheme.typography.bodyMedium)
    }
}
