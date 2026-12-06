package com.dphonor.bydguard.watch;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dphonor.bydguard.VehicleStatus;

import org.json.JSONObject;
import org.junit.Test;

/**
 * E5 语义刷新（2026-12-06）：onlineStatus 三值映射单测。
 *
 * 证据链：
 *  - onlineStatus=-1 → 离线（真机 vivo V2419A 2026-12-06 13:00:44 离线实测）；
 *  - onlineStatus=0 → 在线（任务口径；qinl 旧 online==1 语义等价映射）；
 *  - onlineStatus=1 → 在线（2026-11-29 真机标定 fixture cloud_status_raw.json
 *    回放测试 ONLINE=true 断言背书）；
 *  - 其他值（2/-2）/缺字段 → unknown（known=false），绝不猜。
 */
public class VehicleStatusOnlineMappingTest {

    private VehicleStatus parse(String json) throws Exception {
        return WatchVehicleFetcher.parse(new JSONObject(json));
    }

    @Test
    public void onlineStatusMinusOne_mapsToOfflineKnown() throws Exception {
        VehicleStatus v = parse("{\"onlineStatus\":-1}");
        assertFalse(v.isOnline());
        assertTrue(v.isOnlineKnown());
    }

    @Test
    public void onlineStatusZero_mapsToOnlineKnown() throws Exception {
        VehicleStatus v = parse("{\"onlineStatus\":0}");
        assertTrue(v.isOnline());
        assertTrue(v.isOnlineKnown());
    }

    @Test
    public void onlineStatusOne_mapsToOnlineKnown() throws Exception {
        VehicleStatus v = parse("{\"onlineStatus\":1}");
        assertTrue(v.isOnline());
        assertTrue(v.isOnlineKnown());
    }

    @Test
    public void onlineStateMinusOne_mapsToOfflineKnown() throws Exception {
        VehicleStatus v = parse("{\"onlineState\":-1}");
        assertFalse(v.isOnline());
        assertTrue(v.isOnlineKnown());
    }

    @Test
    public void undocumentedValuesAndMissingFieldsStayUnknown() throws Exception {
        // 未文档化值：绝不猜。
        VehicleStatus v2 = parse("{\"onlineStatus\":2}");
        assertFalse(v2.isOnlineKnown());
        assertFalse(v2.isOnline());
        VehicleStatus vNeg = parse("{\"onlineStatus\":-2}");
        assertFalse(vNeg.isOnlineKnown());
        // 缺字段：unknown（不能读成 0=在线）。
        VehicleStatus missing = parse("{\"elecPercent\":26}");
        assertFalse(missing.isOnlineKnown());
        assertFalse(missing.isOnline());
    }

    @Test
    public void onlineStateOne_alsoMapsOnline() throws Exception {
        VehicleStatus v = parse("{\"onlineState\":1}");
        assertTrue(v.isOnline());
        assertTrue(v.isOnlineKnown());
    }
}
