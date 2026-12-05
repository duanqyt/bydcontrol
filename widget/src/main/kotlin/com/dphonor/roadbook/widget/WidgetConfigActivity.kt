package com.dphonor.roadbook.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.core.catalog.ActionCatalog
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 组件配置页（ROADMAP F7）。
 *
 * 系统桌面长按组件 → 「设置/调整」进入（APPWIDGET_CONFIGURE）。
 * 可配：每个槽位选动作（ActionCatalog 全集）、背景透明度、点击二次确认、
 * 亮屏刷新（收到车况推送时保持组件可见刷新）。保存后刷新对应档位实例。
 */
class WidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID, android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            // 非配置入口（如槽位二次确认）也走本页，只读展示不做绑定。
            setResult(RESULT_CANCELED)
        }
        val prefs = WidgetConfigPrefs.from(this)
        val initial = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            prefs.load(this, appWidgetId)
        } else {
            WidgetConfig.defaultFor(WidgetSize.W4X2)
        }
        val slotIndex = intent?.extras?.getInt(WidgetPending.EXTRA_SLOT_INDEX, -1) ?: -1
        setContent {
            RoadbookTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    WidgetConfigBody(
                        initial = initial,
                        focusSlot = slotIndex,
                        onSave = { config ->
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                prefs.save(this, appWidgetId, config)
                                WidgetSizeReceivers.refresh(this, config.size)
                            }
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(
                                    AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId,
                                ),
                            )
                            finish()
                        },
                        onCancel = {
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                setResult(
                                    RESULT_CANCELED,
                                    Intent().putExtra(
                                        AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId,
                                    ),
                                )
                            }
                            finish()
                        },
                        onConfirmSlot = { config, index ->
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                prefs.save(this, appWidgetId, config)
                                WidgetSizeReceivers.refresh(this, config.size)
                            }
                            // 二次确认入口：保存并直接下发该槽位动作。
                            val action = config.paddedSlots.getOrNull(index)
                            if (action != null) {
                                WidgetConfirmSender.send(this, appWidgetId, index, action)
                            }
                            finish()
                        },
                    )
                }
            }
        }
    }

    companion object {
        /** 二次确认入口（WidgetActionReceiver confirm 分支）。 */
        fun launchConfirm(context: Context, appWidgetId: Int, slotIndex: Int) {
            val intent = Intent(context, WidgetConfigActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(WidgetPending.EXTRA_SLOT_INDEX, slotIndex)
                putExtra(EXTRA_CONFIRM_SLOT, true)
            }
            context.startActivity(intent)
        }

        const val EXTRA_CONFIRM_SLOT = "confirm_slot"
    }
}

@Composable
private fun WidgetConfigBody(
    initial: WidgetConfig,
    focusSlot: Int,
    onSave: (WidgetConfig) -> Unit,
    onCancel: () -> Unit,
    onConfirmSlot: (WidgetConfig, Int) -> Unit,
) {
    var size by remember { mutableStateOf(initial.size) }
    var slots by remember { mutableStateOf(initial.slots) }
    var alpha by remember { mutableStateOf(initial.backgroundAlpha) }
    var confirmBeforeSend by remember { mutableStateOf(initial.confirmBeforeSend) }
    var keepScreen by remember { mutableStateOf(initial.keepScreenOnRefresh) }
    val isConfirmFlow = focusSlot >= 0
    val selectable = ActionCatalog.all.map { it.id }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("桌面组件设置", style = MaterialTheme.typography.titleLarge)
        if (isConfirmFlow) {
            Text(
                "该槽位已开启「点击二次确认」。确认后立即下发动作。",
                style = MaterialTheme.typography.bodyMedium,
            )
            val idx = focusSlot
            Button(
                onClick = {
                    onConfirmSlot(
                        WidgetConfig(size, slots, alpha, confirmBeforeSend, keepScreen),
                        idx,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("确认下发")
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text("取消")
            }
            return@Column
        }
        Text("尺寸档位", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetSize.entries.forEach { s ->
                OutlinedButton(
                    onClick = {
                        size = s
                        slots = WidgetConfig.defaultSlots(s)
                    },
                ) {
                    Text("${s.cellWidth}×${s.cellHeight}")
                }
            }
        }
        Text("槽位动作（从左到右、从上到下）", style = MaterialTheme.typography.titleMedium)
        val fixed = size.expectedSlotCount()
        (0 until fixed).forEach { index ->
            SlotPicker(
                index = index,
                selected = slots.getOrNull(index),
                options = selectable,
                onSelect = { action ->
                    slots = slots.toMutableList().also {
                        while (it.size < fixed) it.add(null)
                        it[index] = action
                    }
                },
            )
        }
        Text("背景透明度", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = alpha.toFloat(),
            onValueChange = { alpha = it.toInt() },
            valueRange = WidgetConfig.ALPHA_MIN.toFloat()..WidgetConfig.ALPHA_MAX.toFloat(),
        )
        Text("当前值 ${alpha}/255", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmBeforeSend, onCheckedChange = { confirmBeforeSend = it })
            Text("点击二次确认", style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = keepScreen, onCheckedChange = { keepScreen = it })
            Text("亮屏时刷新组件", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    onSave(WidgetConfig(size, slots, alpha, confirmBeforeSend, keepScreen))
                },
            ) { Text("保存") }
            OutlinedButton(onClick = onCancel) { Text("取消") }
        }
    }
}

@Composable
private fun SlotPicker(
    index: Int,
    selected: ActionId?,
    options: List<ActionId>,
    onSelect: (ActionId?) -> Unit,
) {
    Column {
        Text("槽位 ${index + 1}", style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = { onSelect(null) }) { Text("空") }
            options.forEach { option ->
                OutlinedButton(
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        WidgetRenderer.labelFor(
                            androidx.compose.ui.platform.LocalContext.current,
                            option,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

/** 二次确认后真正下发（不走 receiver confirm 分支，直接调服务）。 */
object WidgetConfirmSender {
    fun send(context: Context, appWidgetId: Int, slotIndex: Int, action: ActionId) {
        val acOn = com.dphonor.roadbook.core.state.VehicleStateCache
            .state.value.ac.value?.on == true
        val command = resolveSlotCommand(action, acOn)
        if (command != null) {
            com.dphonor.roadbook.service.BydControlService.command(context, command)
        }
    }
}
