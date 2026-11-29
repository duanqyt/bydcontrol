package com.dphonor.bydguard.ble;

/**
 * 车端 BLE 控制动作（原版 BtJniUtils 码表）。
 *
 * 这里只做“动作 → 命令码”的静态映射，不包含任何安全判断；
 * 安全门必须在调用方（车辆页/编排器）先过。
 */
public enum BleAction {
    UNLOCK(0x05, "解锁"),
    LOCK(0x07, "锁车"),
    FLAMEOUT(0x09, "熄火"),
    CLOSE_WINDOWS(0x0C, "关车窗"),
    TRUNK_OPEN(0x1A, "开后备箱"),
    TRUNK_CLOSE(0x18, "关后备箱"),
    FLASH(0x16, "闪灯"),
    FIND(0x0A, "寻车"),
    START(0x02, "启动"),
    AC_ON(0x03, "开空调"),
    AC_OFF(0x08, "关空调");

    public final int code;
    public final String label;

    BleAction(int code, String label) {
        this.code = code;
        this.label = label;
    }

    public boolean isUnlockSemantics() {
        return this == UNLOCK;
    }
}
