package com.dphonor.roadbook.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Roadbook 圆角 token，对齐 qinl 大圆角语言：卡片统一 20dp。
 *
 * qinl 的「超大圆角感」来自**大圆角 + 大留白**而非极端半径，因此所有 Material3
 * 形状槽位收敛到 20dp 一档：卡片/弹层/工具条共用，控件内层由
 * [RoadbookTheme.Radius.control] 取更小值，保持同心。
 */
val RoadbookShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)
