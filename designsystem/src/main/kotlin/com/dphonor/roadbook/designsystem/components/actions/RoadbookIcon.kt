package com.dphonor.roadbook.designsystem.components.actions

import com.dphonor.roadbook.designsystem.R

/**
 * 图标资源 ID 常量表。
 *
 * 工程开启 nonTransitiveRClass，其他模块无法直接引用 designsystem 的 R 类。
 * 这里把 drawable 资源 ID 以普通 Int 常量暴露，调用方（如 features/app）导入本对象后
 * 即可把值传给 painterResource / QuickAction.iconRes；资源合并后运行时 ID 一致，可正常解析。
 */
object RoadbookIcon {
    val Lock = R.drawable.ic_lock
    val Unlock = R.drawable.ic_unlock
    val Snow = R.drawable.ic_snow
    val Horn = R.drawable.ic_horn
    val Bolt = R.drawable.ic_bolt
    val Car = R.drawable.ic_car
    val Gauge = R.drawable.ic_gauge
    val Pin = R.drawable.ic_pin
    val Menu = R.drawable.ic_menu
    val Sliders = R.drawable.ic_sliders
    val Refresh = R.drawable.ic_refresh
    val Bell = R.drawable.ic_bell
    val Chev = R.drawable.ic_chev
    val X = R.drawable.ic_x
    val Trunk = R.drawable.ic_trunk
    val Windows = R.drawable.ic_windows
    val Vent = R.drawable.ic_vent
    val Power = R.drawable.ic_power
    val Bluetooth = R.drawable.ic_bluetooth
    val Cloud = R.drawable.ic_cloud
    val Thermo = R.drawable.ic_thermo
    val Engine = R.drawable.ic_engine
    val Trips = R.drawable.ic_trips
    val Person = R.drawable.ic_person
}
