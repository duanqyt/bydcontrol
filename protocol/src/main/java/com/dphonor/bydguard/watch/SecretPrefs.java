package com.dphonor.bydguard.watch;

import android.content.Context;
import android.content.SharedPreferences;

import com.dphonor.roadbook.data.security.DkPrefCompat;
import com.dphonor.roadbook.data.security.SecretStore;

/**
 * 加密落盘的统一读取口（审计 #18 / ROADMAP S1 配套）。
 *
 * 写入侧（WatchQrService.saveKey）已把 DK/tokens/session 用 SecretStore 加密；
 * 读取侧统一走这里：旧明文（无 0x02 版本头）按明文返回并立即重加密覆写（一次性迁移），
 * 新密文走 SecretStore.decrypt。KeyStore 异常时降级按旧明文读取，不静默丢钥匙。
 */
public final class SecretPrefs {

    private SecretPrefs() {}

    /** 读取加密键；旧明文自动迁移重加密，返回明文。 */
    public static String getStringDecrypted(SharedPreferences prefs, Context context, String key) {
        String stored = prefs.getString(key, "");
        if (stored == null || stored.isEmpty()) return "";
        String legacy = DkPrefCompat.legacyPlainToMigrate(stored);
        if (legacy != null) {
            // 旧明文：先按明文用，读出立即重加密覆写（一次性迁移）。
            try {
                prefs.edit().putString(key, SecretStore.encrypt(context, legacy)).apply();
            } catch (Exception ignored) {
                // KeyStore 不可用：保留明文，下次再迁移，不影响本次读取。
            }
            return legacy;
        }
        try {
            return SecretStore.decrypt(context, stored);
        } catch (Exception e) {
            // 密文解不开（换机恢复/KeyStore 清空等）：返回空，调用方按无钥匙处理。
            return "";
        }
    }

    /** 写入加密键（供 Java 侧回写 session 等使用）。 */
    public static String encryptForStore(Context context, String plain) {
        return SecretStore.encrypt(context, plain);
    }
}
