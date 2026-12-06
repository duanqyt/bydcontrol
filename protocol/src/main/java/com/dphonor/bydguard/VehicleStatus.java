package com.dphonor.bydguard;

/**
 * 原车车况数据模型（占位字段，后续接 BLE 真实车况）。
 * 字段均为比亚迪常见车况命名，可直接替换为真实数据源。
 */
public class VehicleStatus {
    private int soc;               // 电量百分比，如 87
    private int rangeKm;           // 剩余续航（km）
    private long totalKm;          // 总里程（km）
    private int hevKm;             // HEV 里程（km）
    private float[] tirePressure4; // 四轮胎压（bar），顺序：左前/右前/左后/右后
    private int[] tireTemp4;       // 四轮胎温（°C），顺序：左前/右前/左后/右后
    private boolean doorLocked;    // 车门是否已锁
    private boolean windowClosed;  // 车窗是否已关
    private boolean skylightOpen;  // 天窗是否开启
    private boolean acOn;          // 空调是否开启
    private int inCarTemp;         // 座舱温度（°C）
    private boolean inCarTempKnown;  // 座舱温度字段是否存在（0℃ 也是合法值）
    private int outCarTemp;        // 车外温度（°C）
    private boolean outCarTempKnown; // 车外温度字段是否存在（0℃ 也是合法值）
    private int acSetTemp;         // 空调设定温度（°C）
    private boolean charging;      // 是否充电中
    private boolean chargeKnown;   // 充电状态是否已知（chargeState=15 等未文档化值不能猜）
    private boolean chargeGun;     // 充电枪是否连接
    private float chargeRate;      // 充电功率（kW）
    private int chargeLeftMin;     // 剩余充电分钟
    private String powerGear;      // 档位 P/R/N/D
    private String warnings;       // 车辆告警文字
    private boolean online;        // 云在线
    // E5 语义刷新（2026-12-06）：onlineStatus 三态已知标志。
    // 真机证据：vivo V2419A 2026-12-06 离线时 onlineStatus=-1；
    // 2026-11-29 真机标定 fixture（cloud_status_raw.json，回放测试 ONLINE=true 断言）
    // 证明 onlineStatus=1 也是在线车辆的真实值。
    // 因此 -1 → online=false（已知离线），0/1 → online=true（已知在线），
    // 其他值/缺字段 → unknown（onlineKnown=false），绝不猜。
    private boolean onlineKnown;
    private String position;       // 位置文字
    private boolean trunkOpen;     // 后备箱是否开启（云端 trunkLid==1 为开）
    private int fuelPercent;       // 油量百分比（云端 oilPercent）
    private int fuelRangeKm;       // 燃油续航（云端 oilEndurance）
    private String consumption;    // 平均能耗文案（云端 totalConsumption，如 "5.7度/百公里"）
    private String rawJson;        // 原始 vehicleRealTimeResult JSON（校验用，脱敏前）

    // v3.4：字段是否真实存在。缺失时不能再默认成 0（否则油耗/电耗会出现巨大假差值）。
    private boolean socKnown;
    private boolean fuelKnown;
    private boolean hevKnown;

    // ---- 行车安全字段（M1，2026-11-22）----
    // 三态原则：只有解析到真实字段才置 known=true；缺字段保持 unknown，由 SceneGuard fail-closed。
    private float speedKmh;        // 车速（km/h，云端 speed）
    private boolean speedKnown;    // 车速是否已知（0 也是合法值）
    private String gear = "";      // 档位 P/R/N/D；空串=未知（注意：powerGear 3=上电/1=熄火，不是档位）
    private boolean gearKnown;     // 档位是否已知
    private boolean engineOn;      // 是否上电/启动（云端 engine_on；缺省由 powerGear 3/1 推导）
    private boolean engineKnown;   // 上电状态是否已知
    // v2.5：整车电源态（云端 powerGear：3=上电 / 1=下电）。DM-i 纯电行驶时 engineStatus=0，
    // 不能用 engineOn 判断行程/挡位推导，否则会把 EV 行驶误判成熄火 P 挡。
    private boolean poweredOn;
    private boolean poweredKnown;
    private boolean doorOpen;      // 任一车门是否打开（云端 leftFrontDoor==1 等）
    private boolean doorOpenKnown; // 四门开合是否全部已知
    private boolean doorLockKnown; // 四门锁状态是否全部已知
    // v4.4.3：主驾门单独建模。人在车内/车外的判定只认主驾门边沿，
    // 乘客门开合不再把整个 presence 打飞（这是误锁/不解锁的主要来源之一）。
    private boolean driverDoorOpen;
    private boolean driverDoorKnown;
    private boolean driverDoorLocked;
    private boolean driverDoorLockKnown;
    private boolean trunkKnown;    // 后备箱状态是否已知
    private boolean hoodOpen;      // 前机盖是否打开（doorFrontEngine==1）
    private boolean hoodKnown;     // 前机盖状态是否已知
    private boolean windowKnown;   // 四窗状态是否全部已知
    private boolean skylightKnown; // 天窗状态是否已知（云端 skylight 缺省/非法时为 false）
    private long updatedAt;        // 车况解析完成时间（ms，0=未知）
    private long serverSampleAt;   // 云端/车端样本时间（ms，0=未知；不是本机解析时间）

    public VehicleStatus() {}

    public int getFuelPercent() {
        return fuelPercent;
    }

    public void setFuelPercent(int fuelPercent) {
        this.fuelPercent = fuelPercent;
    }

    public int getFuelRangeKm() {
        return fuelRangeKm;
    }

    public void setFuelRangeKm(int fuelRangeKm) {
        this.fuelRangeKm = fuelRangeKm;
    }

    public String getConsumption() {
        return consumption;
    }

    public void setConsumption(String consumption) {
        this.consumption = consumption;
    }

    public boolean isTrunkOpen() {
        return trunkOpen;
    }

    public void setTrunkOpen(boolean trunkOpen) {
        this.trunkOpen = trunkOpen;
        this.trunkKnown = true;
    }

    public String getRawJson() {
        return rawJson;
    }

    public void setRawJson(String rawJson) {
        this.rawJson = rawJson;
    }

    // ---- 行车安全字段（M1）----

    /** 车速 km/h；未知时返回 0，请先看 {@link #isSpeedKnown()}。 */
    public float getSpeedKmh() {
        return speedKmh;
    }

    /** 设置车速；负数/NaN 视为未知（0 是合法的停车值）。 */
    public void setSpeedKmh(float speedKmh) {
        if (Float.isNaN(speedKmh) || speedKmh < 0f) {
            this.speedKmh = 0f;
            this.speedKnown = false;
        } else {
            this.speedKmh = speedKmh;
            this.speedKnown = true;
        }
    }

    public boolean isSpeedKnown() {
        return speedKnown;
    }

    public void setSpeedKnown(boolean speedKnown) {
        this.speedKnown = speedKnown;
    }

    /** 档位 P/R/N/D；未知时返回空串。 */
    public String getGear() {
        return gear;
    }

    /** 设置档位；null/空/"--"/"?" 视为未知，不编造 P。 */
    public void setGear(String gear) {
        String g = gear == null ? "" : gear.trim().toUpperCase();
        if (g.length() == 0 || "--".equals(g) || "?".equals(g)
                || "0".equals(g) || "UNKNOWN".equals(g) || "NONE".equals(g)) {
            this.gear = "";
            this.gearKnown = false;
        } else {
            this.gear = g;
            this.gearKnown = true;
        }
    }

    public boolean isGearKnown() {
        return gearKnown;
    }

    public void setGearKnown(boolean gearKnown) {
        this.gearKnown = gearKnown;
        if (!gearKnown) {
            this.gear = "";
        }
    }

    /** 是否已上电/启动；未知时请先看 {@link #isEngineKnown()}。 */
    public boolean isEngineOn() {
        return engineOn;
    }

    public void setEngineOn(boolean engineOn) {
        this.engineOn = engineOn;
        this.engineKnown = true;
    }

    public boolean isEngineKnown() {
        return engineKnown;
    }

    public void setEngineKnown(boolean engineKnown) {
        this.engineKnown = engineKnown;
    }

    /** 整车是否上电（powerGear==3）。与发动机是否启动无关。 */
    public boolean isPoweredOn() {
        return poweredOn;
    }

    public void setPoweredOn(boolean poweredOn) {
        this.poweredOn = poweredOn;
        this.poweredKnown = true;
    }

    public boolean isPoweredKnown() {
        return poweredKnown;
    }

    public void setPoweredKnown(boolean poweredKnown) {
        this.poweredKnown = poweredKnown;
    }

    /** 任一车门是否打开（已知时才有意义）。 */
    public boolean isDoorOpen() {
        return doorOpen;
    }

    public void setDoorOpen(boolean doorOpen) {
        this.doorOpen = doorOpen;
    }

    public boolean isDoorOpenKnown() {
        return doorOpenKnown;
    }

    public void setDoorOpenKnown(boolean doorOpenKnown) {
        this.doorOpenKnown = doorOpenKnown;
    }

    /** 四门锁状态是否全部已知（用于解锁前的“车已锁”判断）。 */
    public boolean isDoorLockKnown() {
        return doorLockKnown;
    }

    public void setDoorLockKnown(boolean doorLockKnown) {
        this.doorLockKnown = doorLockKnown;
    }

    /** 主驾门是否打开；unknown 时不能当关/开。 */
    public boolean isDriverDoorOpen() {
        return driverDoorOpen;
    }

    public void setDriverDoorOpen(boolean driverDoorOpen) {
        this.driverDoorOpen = driverDoorOpen;
        this.driverDoorKnown = true;
    }

    public boolean isDriverDoorKnown() {
        return driverDoorKnown;
    }

    public void setDriverDoorKnown(boolean driverDoorKnown) {
        this.driverDoorKnown = driverDoorKnown;
    }

    public boolean isDriverDoorLocked() {
        return driverDoorLocked;
    }

    public void setDriverDoorLocked(boolean driverDoorLocked) {
        this.driverDoorLocked = driverDoorLocked;
        this.driverDoorLockKnown = true;
    }

    public boolean isDriverDoorLockKnown() {
        return driverDoorLockKnown;
    }

    public void setDriverDoorLockKnown(boolean driverDoorLockKnown) {
        this.driverDoorLockKnown = driverDoorLockKnown;
    }

    public boolean isTrunkKnown() {
        return trunkKnown;
    }

    public void setTrunkKnown(boolean trunkKnown) {
        this.trunkKnown = trunkKnown;
    }

    /** 前机盖是否打开（已知时才有意义）。 */
    public boolean isHoodOpen() {
        return hoodOpen;
    }

    public void setHoodOpen(boolean hoodOpen) {
        this.hoodOpen = hoodOpen;
        this.hoodKnown = true;
    }

    public boolean isHoodKnown() {
        return hoodKnown;
    }

    public void setHoodKnown(boolean hoodKnown) {
        this.hoodKnown = hoodKnown;
    }

    /** 四窗是否全部已知。 */
    public boolean isWindowKnown() {
        return windowKnown;
    }

    public void setWindowKnown(boolean windowKnown) {
        this.windowKnown = windowKnown;
    }

    /** 车况解析完成时间（ms，0=未知）。场景守卫据此判断车况是否新鲜。 */
    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    /** 云端/车端样本时间（ms）；0 表示未知。用于 0x09 停放证明，不能用本机解析时间代替。 */
    public long getServerSampleAt() {
        return serverSampleAt;
    }

    public void setServerSampleAt(long serverSampleAt) {
        this.serverSampleAt = serverSampleAt > 0 ? serverSampleAt : 0L;
    }

    public boolean isServerSampleKnown() {
        return serverSampleAt > 0;
    }

    public int getSoc() {
        return soc;
    }

    public void setSoc(int soc) {
        this.soc = soc;
    }

    /** 电量字段是否真实存在（缺失时不能用 0 参与能耗/续航计算）。 */
    public boolean isSocKnown() {
        return socKnown;
    }

    public void setSocKnown(boolean socKnown) {
        this.socKnown = socKnown;
    }

    /** 油量字段是否真实存在（0 是合法值：油箱见底）。 */
    public boolean isFuelKnown() {
        return fuelKnown;
    }

    public void setFuelKnown(boolean fuelKnown) {
        this.fuelKnown = fuelKnown;
    }

    /** 云端 HEV 累计里程是否真实存在；缺失时无法拆分电/油里程。 */
    public boolean isHevKnown() {
        return hevKnown;
    }

    public void setHevKnown(boolean hevKnown) {
        this.hevKnown = hevKnown;
    }

    public int getRangeKm() {
        return rangeKm;
    }

    public void setRangeKm(int rangeKm) {
        this.rangeKm = rangeKm;
    }

    public long getTotalKm() {
        return totalKm;
    }

    public void setTotalKm(long totalKm) {
        this.totalKm = totalKm;
    }

    public int getHevKm() {
        return hevKm;
    }

    public void setHevKm(int hevKm) {
        this.hevKm = hevKm;
    }

    public float[] getTirePressure4() {
        return tirePressure4;
    }

    public void setTirePressure4(float[] tirePressure4) {
        this.tirePressure4 = tirePressure4;
    }

    public int[] getTireTemp4() {
        return tireTemp4;
    }

    public void setTireTemp4(int[] tireTemp4) {
        this.tireTemp4 = tireTemp4;
    }

    public boolean isDoorLocked() {
        return doorLocked;
    }

    public void setDoorLocked(boolean doorLocked) {
        this.doorLocked = doorLocked;
        this.doorLockKnown = true;
    }

    public boolean isWindowClosed() {
        return windowClosed;
    }

    public void setWindowClosed(boolean windowClosed) {
        this.windowClosed = windowClosed;
        this.windowKnown = true;
    }

    public boolean isSkylightOpen() {
        return skylightOpen;
    }

    public void setSkylightOpen(boolean skylightOpen) {
        this.skylightOpen = skylightOpen;
    }

    public boolean isSkylightKnown() {
        return skylightKnown;
    }

    public void setSkylightKnown(boolean skylightKnown) {
        this.skylightKnown = skylightKnown;
    }

    public boolean isAcOn() {
        return acOn;
    }

    public void setAcOn(boolean acOn) {
        this.acOn = acOn;
    }

    public int getInCarTemp() {
        return inCarTemp;
    }

    public void setInCarTemp(int inCarTemp) {
        this.inCarTemp = inCarTemp;
    }

    /** 座舱温度字段是否真实存在（缺失时不能用 0 冒充“0℃”）。 */
    public boolean isInCarTempKnown() {
        return inCarTempKnown;
    }

    public void setInCarTempKnown(boolean inCarTempKnown) {
        this.inCarTempKnown = inCarTempKnown;
    }

    public int getOutCarTemp() {
        return outCarTemp;
    }

    public void setOutCarTemp(int outCarTemp) {
        this.outCarTemp = outCarTemp;
    }

    /** 车外温度字段是否真实存在（缺失时不能用 0 冒充“0℃”）。 */
    public boolean isOutCarTempKnown() {
        return outCarTempKnown;
    }

    public void setOutCarTempKnown(boolean outCarTempKnown) {
        this.outCarTempKnown = outCarTempKnown;
    }

    public int getAcSetTemp() {
        return acSetTemp;
    }

    public void setAcSetTemp(int acSetTemp) {
        this.acSetTemp = acSetTemp;
    }

    public boolean isCharging() {
        return charging;
    }

    public void setCharging(boolean charging) {
        this.charging = charging;
    }

    /** 充电状态是否已知；未知时 UI 显示 --，不能按“未充电”处理。 */
    public boolean isChargeKnown() {
        return chargeKnown;
    }

    public void setChargeKnown(boolean chargeKnown) {
        this.chargeKnown = chargeKnown;
    }

    public boolean isChargeGun() {
        return chargeGun;
    }

    public void setChargeGun(boolean chargeGun) {
        this.chargeGun = chargeGun;
    }

    public float getChargeRate() {
        return chargeRate;
    }

    public void setChargeRate(float chargeRate) {
        this.chargeRate = chargeRate;
    }

    public int getChargeLeftMin() {
        return chargeLeftMin;
    }

    public void setChargeLeftMin(int chargeLeftMin) {
        this.chargeLeftMin = chargeLeftMin;
    }

    public String getPowerGear() {
        return powerGear;
    }

    public void setPowerGear(String powerGear) {
        this.powerGear = powerGear;
    }

    public String getWarnings() {
        return warnings;
    }

    public void setWarnings(String warnings) {
        this.warnings = warnings;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    /** onlineStatus/onlineState 是否解析到了已知值（-1 离线；0、1 在线）；缺字段/其他值 = false。 */
    public boolean isOnlineKnown() {
        return onlineKnown;
    }

    public void setOnlineKnown(boolean onlineKnown) {
        this.onlineKnown = onlineKnown;
    }

    public String getPosition() {
        return position;
    }

    public void setPosition(String position) {
        this.position = position;
    }

    @Override
    public String toString() {
        return "VehicleStatus{" +
                "soc=" + soc +
                ", rangeKm=" + rangeKm +
                ", totalKm=" + totalKm +
                ", hevKm=" + hevKm +
                ", tirePressure4=" + java.util.Arrays.toString(tirePressure4) +
                ", tireTemp4=" + java.util.Arrays.toString(tireTemp4) +
                ", doorLocked=" + doorLocked +
                ", windowClosed=" + windowClosed + (windowKnown ? "" : "(unknown)") +
                ", skylightOpen=" + skylightOpen + (skylightKnown ? "" : "(unknown)") +
                ", acOn=" + acOn +
                ", inCarTemp=" + inCarTemp + (inCarTempKnown ? "" : "(unknown)") +
                ", outCarTemp=" + outCarTemp + (outCarTempKnown ? "" : "(unknown)") +
                ", acSetTemp=" + acSetTemp +
                ", charging=" + charging + (chargeKnown ? "" : "(unknown)") +
                ", chargeGun=" + chargeGun +
                ", chargeRate=" + chargeRate +
                ", chargeLeftMin=" + chargeLeftMin +
                ", powerGear='" + powerGear + '\'' +
                ", warnings='" + warnings + '\'' +
                ", online=" + online + (onlineKnown ? "" : "(unknown)") +
                ", position='" + position + '\'' +
                ", speedKmh=" + speedKmh + (speedKnown ? "" : "(unknown)") +
                ", gear='" + gear + '\'' + (gearKnown ? "" : "(unknown)") +
                ", engineOn=" + engineOn + (engineKnown ? "" : "(unknown)") +
                ", poweredOn=" + poweredOn + (poweredKnown ? "" : "(unknown)") +
                ", doorOpen=" + doorOpen + (doorOpenKnown ? "" : "(unknown)") +
                ", driverDoor=" + driverDoorOpen + (driverDoorKnown ? "" : "(unknown)") +
                ", trunkOpen=" + trunkOpen + (trunkKnown ? "" : "(unknown)") +
                ", hoodOpen=" + hoodOpen + (hoodKnown ? "" : "(unknown)") +
                ", updatedAt=" + updatedAt +
                ", serverSampleAt=" + serverSampleAt + (serverSampleAt > 0 ? "" : "(unknown)") +
                '}';
    }
}
