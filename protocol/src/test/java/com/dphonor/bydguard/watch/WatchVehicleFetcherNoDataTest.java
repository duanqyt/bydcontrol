package com.dphonor.bydguard.watch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dphonor.bydguard.VehicleStatus;

import org.junit.Test;

/**
 * E5 语义刷新（2026-12-06）单测：code=29 业务码降级语义。
 *
 * 真机根因（vivo V2419A 2026-12-06 13:00:44-13:00:56）：
 * WatchApiClient 抛 "code=29 message=暂无车况数据"（TSP 无车况缓存，车辆休眠
 * 正常态）→ 旧 fetch 吞掉返回 null → 上层报「车况刷新失败」。
 * 新语义：code=29 → 占位空结果（不抛），其他业务码原样上抛。
 */
public class WatchVehicleFetcherNoDataTest {

    @Test
    public void isNoDataError_matchesCode29() {
        assertTrue(WatchVehicleFetcher.isNoDataError(
                new WatchApiError("code=29 message=暂无车况数据")));
        assertTrue(WatchVehicleFetcher.isNoDataError(
                new WatchApiError("前缀 code=29 message=暂无车况数据")));
    }

    @Test
    public void isNoDataError_otherCodesAndJunkDoNotMatch() {
        // 其他业务码：不是 29（9001 会话被顶、2 网络繁忙等）
        assertFalse(WatchVehicleFetcher.isNoDataError(
                new WatchApiError("code=9001 message=会话被顶")));
        assertFalse(WatchVehicleFetcher.isNoDataError(
                new WatchApiError("code=2 message=网络繁忙")));
        // 噪声输入
        assertFalse(WatchVehicleFetcher.isNoDataError(null));
        assertFalse(WatchVehicleFetcher.isNoDataError(new WatchApiError("")));
        // "code=29abc" 数字截断出 29：现网 message 不会出现此形态，实现宽容命中（见 isNoDataError 注释）。
        assertTrue(WatchVehicleFetcher.isNoDataError(new WatchApiError("code=29abc")));
        assertFalse(WatchVehicleFetcher.isNoDataError(new WatchApiError("code=abc")));
        assertFalse(WatchVehicleFetcher.isNoDataError(new WatchApiError("没有 code= 前缀")));
    }

    @Test
    public void noDataResult_isFullyUnknownPlaceholder() {
        VehicleStatus v = WatchVehicleFetcher.noDataResult();
        // 全字段未知：观察时间/样本时间不推进，无 rawJson。
        assertEquals(0L, v.getUpdatedAt());
        assertEquals(0L, v.getServerSampleAt());
        assertNull(v.getRawJson());
        assertFalse(v.isSocKnown());
        assertFalse(v.isDoorLockKnown());
        assertFalse(v.isChargeKnown());
        assertTrue(WatchVehicleFetcher.isNoDataResult(v));
    }

    @Test
    public void isNoDataResult_rejectsRealStatusAndNull() {
        assertFalse(WatchVehicleFetcher.isNoDataResult(null));
        // 真实解析结果：updatedAt>0 且有 rawJson → 不是占位。
        VehicleStatus real = new VehicleStatus();
        real.setUpdatedAt(42L);
        assertFalse(WatchVehicleFetcher.isNoDataResult(real));
    }
}
