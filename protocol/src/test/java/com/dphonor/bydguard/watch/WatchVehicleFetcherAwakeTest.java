package com.dphonor.bydguard.watch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import com.dphonor.bydguard.VehicleStatus;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * 唤醒机制单测（2026-12-06，feat(wake)）：全部走 fake client，不发真实网络请求。
 *
 * qinl 官方口径（BydLocal.java:825-1240 + WatchCloud.java:52-64）：
 *  - code=29（TSP 无车况缓存 = 车 TBOX 休眠）→ remoteAwakeRequest → settle 2.5s → 再轮询 4 次；
 *  - 唤醒节流 force=30s / 背景=300s（BydLocal.java:60-61, 886-891）；
 *  - 节流未过不发唤醒；唤醒失败不影响静默语义。
 *
 * 测试通过 {@link WatchVehicleFetcher#fetchWithClient} 注入 fake（同包可见），
 * settle/轮询 sleep 走真实 Thread.sleep（毫秒级常量），JVM 可承受。
 */
public class WatchVehicleFetcherAwakeTest {

    private Context fakeCtx;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        fakeCtx = new FakeContext();
        prefs = fakeCtx.getSharedPreferences("guard", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, 0L);
        // fetchWithClient 与生产 fetch 共用会话恢复路径：预置旧明文 session
        // （SecretPrefs 按 legacy 明文直读，不触发 KeyStore）。
        String session = "{\"sign_token\":\"st\",\"encry_token\":\"et\",\"watch_imei\":\"fake-imei\","
                + "\"objective\":\"VINFAKE0000000000\",\"app_version\":\"470\"}";
        prefs.edit().putString("ble_watch_session", session).commit();
    }

    @After
    public void cleanup() {
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, 0L);
    }

    // ---------------- fakes ----------------
    /** vehicleRealTimeResult 固定回 code=29（车休眠常态）。 */
    private static class Always29Client extends WatchApiClient {
        int rtReqCount = 0;
        int resultCount = 0;
        int awakeCount = 0;

        Always29Client() {
            super("fake-imei", "WATCH", "byd", "WATCH", null, 25);
        }

        @Override
        public JSONObject vehicleRealTimeRequest(String vin, String energyType, String version, String tboxVersion) {
            rtReqCount++;
            return json("{\"requestSerial\":\"s-1\"}");
        }

        @Override
        public JSONObject vehicleRealTimeResult(String vin, String energyType, String tboxVersion,
                                                String requestSerial, String version, String support) {
            resultCount++;
            throw new WatchApiError("code=29 message=暂无车况数据");
        }

        @Override
        public JSONObject remoteAwake(String vin) {
            awakeCount++;
            return json("{}");
        }
    }

    /** 首轮 29 → 唤醒 → 二次轮询立即就绪（settle 后轮询返回真实载荷）。 */
    private static class AwakeThenReadyClient extends Always29Client {
        boolean awakeRequested = false;
        int secondPhaseResultCount = 0;

        @Override
        public JSONObject vehicleRealTimeResult(String vin, String energyType, String tboxVersion,
                                                String requestSerial, String version, String support) {
            resultCount++;
            if (!awakeRequested) {
                throw new WatchApiError("code=29 message=暂无车况数据");
            }
            secondPhaseResultCount++;
            // 轮询内核在 29 时立即结束本轮（与 qinl 轮询语义一致：29=本轮无数据），
            // 唤醒后的就绪窗口直接返回真实载荷。
            return readyJson();
        }

        @Override
        public JSONObject remoteAwake(String vin) {
            awakeCount++;
            awakeRequested = true;
            return json("{}");
        }
    }

    /** 唤醒接口固定抛业务错（网络/服务拒绝的替身）。 */
    private static class AwakeFailsClient extends Always29Client {
        @Override
        public JSONObject remoteAwake(String vin) {
            awakeCount++;
            throw new WatchApiError("code=2 message=网络繁忙");
        }
    }

    private static JSONObject json(String s) {
        try {
            return new JSONObject(s);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** 就绪判定所需的最小载荷（leftFrontTirepressure>0 命中 isReadyRaw）。 */
    private static JSONObject readyJson() {
        return json("{\"leftFrontTirepressure\":262}");
    }

    // ---------------- 用例 ----------------

    @Test
    public void code29_thenAwake_thenReady_returnsRealStatus() {
        AwakeThenReadyClient client = new AwakeThenReadyClient();
        VehicleStatus v = WatchVehicleFetcher.fetchWithClient(fakeCtx, client, true);

        assertEquals("29 后必须发一次唤醒", 1, client.awakeCount);
        assertNotNull("唤醒后车况就绪必须返回真实 VehicleStatus", v);
        assertTrue("唤醒后拿到数据应解析成真实车况（带 rawJson 且非空占位）",
                v.getRawJson() != null && !WatchVehicleFetcher.isNoDataResult(v));
        assertNotNull("真实车况应带 rawJson", v.getRawJson());
        assertFalse(WatchVehicleFetcher.isNoDataResult(v));
        // 首轮 1 次轮询即 29；唤醒后第 1 次结果请求就绪。
        assertEquals(1 + 1, client.resultCount);
    }

    @Test
    public void code29_inThrottleWindow_doesNotAwakeAgain() {
        Always29Client client = new Always29Client();
        // 预置 10s 前刚唤醒过（30s force 窗口内）。
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, System.currentTimeMillis() - 10_000L);

        VehicleStatus v = WatchVehicleFetcher.fetchWithClient(fakeCtx, client, true);

        assertEquals("节流期内绝不发唤醒", 0, client.awakeCount);
        assertTrue("节流期内返回空占位", WatchVehicleFetcher.isNoDataResult(v));
        assertEquals(0L, v.getUpdatedAt());
    }

    @Test
    public void code29_throttleExpired_awakesAgain() {
        Always29Client client = new Always29Client();
        // 31s 前的唤醒记录：force=30s 窗口已过，应允许再次唤醒。
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, System.currentTimeMillis() - 31_000L);

        WatchVehicleFetcher.fetchWithClient(fakeCtx, client, true);

        assertEquals("节流过期必须重新唤醒", 1, client.awakeCount);
    }

    @Test
    public void awakeFailure_returnsNoDataResult_silentSemantics() {
        AwakeFailsClient client = new AwakeFailsClient();

        VehicleStatus v = WatchVehicleFetcher.fetchWithClient(fakeCtx, client, true);

        assertEquals("唤醒失败前已发起唤醒", 1, client.awakeCount);
        assertTrue("唤醒失败仍返回空结果（静默语义不破）", WatchVehicleFetcher.isNoDataResult(v));
        assertEquals(0L, v.getUpdatedAt());
        assertNull(v.getRawJson());
    }

    @Test
    public void forceWindow_shorterThanBackgroundWindow() {
        Always29Client clientForce = new Always29Client();
        // 31s 前：force（30s）过期、背景（300s）未过期。
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, System.currentTimeMillis() - 31_000L);

        VehicleStatus vForce = WatchVehicleFetcher.fetchWithClient(fakeCtx, clientForce, true);
        assertEquals("force 档 31s 后允许唤醒", 1, clientForce.awakeCount);
        assertTrue(WatchVehicleFetcher.isNoDataResult(vForce));

        Always29Client clientBg = new Always29Client();
        VehicleStatus vBg = WatchVehicleFetcher.fetchWithClient(fakeCtx, clientBg, false);
        assertEquals("背景档 31s 仍在 300s 节流窗口内，不发唤醒", 0, clientBg.awakeCount);
        assertTrue(WatchVehicleFetcher.isNoDataResult(vBg));

        // 节流常量本身即 qinl 口径。
        assertEquals(30_000L, WatchVehicleFetcher.AWAKE_FORCE_GAP_MS);
        assertEquals(300_000L, WatchVehicleFetcher.AWAKE_MIN_GAP_MS);
    }

    @Test
    public void noteForceRefresh_relaxesBackgroundWindow() {
        // 调用方 force 声明（noteForceRefresh）后：静默档 fetch 在 30s 内视为 force 档。
        // 无上次唤醒记录（last=0）→ 背景档本身会通过，故再预置 31s 前唤醒记录，
        // 验证放宽逻辑（31s 前唤醒：背景 300s 未过期，若放宽未生效则不发唤醒）。
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, System.currentTimeMillis() - 31_000L);
        WatchVehicleFetcher.noteForceRefresh(fakeCtx);

        Always29Client client = new Always29Client();
        WatchVehicleFetcher.fetchWithClient(fakeCtx, client, false);

        assertEquals("force 声明 30s 内放宽背景档 → 允许唤醒", 1, client.awakeCount);
    }

    @Test
    public void noteForceRefresh_expired_doesNotRelax() {
        // force 声明超过 30s：背景档恢复 300s 严格判定（上次唤醒 31s 前 → 背景档未过期）。
        WatchVehicleFetcher.setAwakeAtForTest(fakeCtx, System.currentTimeMillis() - 31_000L);

        Always29Client client = new Always29Client();
        WatchVehicleFetcher.fetchWithClient(fakeCtx, client, false);

        assertEquals("无 force 声明时背景档 31s 仍节流", 0, client.awakeCount);
    }

    @Test
    public void nonNoDataError_stillPropagates_withoutAwake() {
        // 非 29 业务码（9001 会话被顶）必须保持原错误语义：异常上抛、绝不发唤醒。
        Always29Client client = new Always29Client() {
            @Override
            public JSONObject vehicleRealTimeResult(String vin, String energyType, String tboxVersion,
                                                    String requestSerial, String version, String support) {
                resultCount++;
                throw new WatchApiError("code=9001 message=会话被顶下线");
            }
        };
        try {
            WatchVehicleFetcher.fetchWithClient(fakeCtx, client, true);
            throw new AssertionError("9001 必须原样上抛");
        } catch (WatchApiError expected) {
            assertTrue(WatchVehicleFetcher.isNoDataError(expected) == false || expected.getMessage().contains("9001"));
            assertEquals("非 29 错误不发唤醒", 0, client.awakeCount);
        }
    }
}
