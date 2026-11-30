package com.dphonor.bydguard.ble;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * BondCoordinator：createBond 配对的纯逻辑判定（无 Android 依赖，JVM 可测）。
 *
 * 语义（交接文档块2）：
 * - CCCD 确认后发起配对；若设备已 BONDED 则跳过；
 * - createBond 返回 false / BOND_NONE 记日志并继续，不阻断认证（不 failReady、不断链）；
 * - 状态可整体回滚（reset），下一次连接从干净状态开始。
 *
 * BluetoothDevice 通过窄接口 {@link BondDevice} 注入，BleDirectChannel 只做 Android 胶水。
 */
public final class BondCoordinator {

    /** 窄设备接口：只暴露配对判定所需的最小能力。 */
    public interface BondDevice {
        /** 设备地址（仅用于内部一致性标识，日志侧不打印明文）。 */
        String getAddress();

        /** @return android.bluetooth.BluetoothDevice.getBondState()（BOND_NONE/BONDING/BONDED/BOND_BONDING 等 int）。 */
        int getBondState();
    }

    /** 发起配对动作；由 BleDirectChannel 适配到 BluetoothDevice.createBond()。 */
    public interface BondStarter {
        /** @return createBond() 的返回值；false/异常视为发起失败（不阻断）。 */
        boolean createBond();
    }

    /** 阶段性事件（Android 侧只记日志，不翻转连接状态机）。 */
    public interface BondEventSink {
        void onBondDecision(boolean initiate, String reason);

        void onBondStateObserved(int state, String reason);
    }

    // ---- 系统常量（与 android.bluetooth.BluetoothDevice 对齐；不引入 Android 依赖）----
    public static final int BOND_NONE = 10;
    public static final int BOND_BONDING = 11;
    public static final int BOND_BONDED = 12;

    private final AtomicBoolean bondPending = new AtomicBoolean(false);
    /** 最近一次不发起/未完成配对的原因（诊断用；成功路径清空）。 */
    private volatile String lastSkipReason = "";
    /** 最近一次观察到的 bond state（诊断用；reset 后回 BOND_NONE 语义占位）。 */
    private volatile int lastBondState = BOND_NONE;

    /**
     * CCCD 确认后是否发起配对：
     * - 设备已 BONDED → 不发起（跳过）；
     * - 无设备或无动作注入 → 不发起（胶水层未配齐，走无配对路径）；
     * - 其余状态（NONE/BONDING）→ 发起。
     */
    public boolean shouldInitiateBond(BondDevice device, BondStarter starter) {
        if (device == null || starter == null) {
            lastSkipReason = "bond 注入缺失（device/starter 为空），跳过配对";
            return false;
        }
        int st = device.getBondState();
        lastBondState = st;
        if (st == BOND_BONDED) {
            lastSkipReason = "";
            return false;
        }
        return true;
    }

    /**
     * createBond() 返回值映射：false 只记原因，绝不翻转连接状态机、不触发断链。
     */
    public void onCreateBondResult(boolean ok) {
        if (ok) {
            bondPending.set(true);
            return;
        }
        bondPending.set(false);
        lastSkipReason = "createBond() 返回 false，按不阻断策略继续认证";
    }

    /**
     * ACTION_BOND_STATE_CHANGED 广播的 state 字段映射：
     * - BOND_NONE：配对失败/取消，只记原因，不阻断、不断链；
     * - BOND_BONDED：成功，清 pending 与原因；
     * - BOND_BONDING：进行中，保持 pending。
     */
    public void onBondStateChanged(int state) {
        lastBondState = state;
        if (state == BOND_BONDED) {
            bondPending.set(false);
            lastSkipReason = "";
        } else if (state == BOND_NONE) {
            bondPending.set(false);
            lastSkipReason = "BOND_NONE（配对失败或取消），不阻断认证继续";
        } else if (state == BOND_BONDING) {
            bondPending.set(true);
        }
    }

    /** 最近一次未发起/未完成的原因（Android 侧写日志用）。 */
    public String lastSkipReason() {
        return lastSkipReason;
    }

    /** 最近一次观察到的 bond state（诊断用）。 */
    public int lastBondState() {
        return lastBondState;
    }

    /** 当前是否有未完成的配对流程（诊断/回滚校验用）。 */
    public boolean isBondPending() {
        return bondPending.get();
    }

    /**
     * 失败状态回滚：bondReceiver 由 Android 胶水层在 unregister 后调用（或直接在
     * failReady/disconnect 清理里调用），保证下一次连接从干净状态开始。
     */
    public void reset() {
        bondPending.set(false);
        lastBondState = BOND_NONE;
        lastSkipReason = "";
    }
}
