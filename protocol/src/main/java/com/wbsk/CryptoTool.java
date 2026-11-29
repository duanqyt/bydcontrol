package com.wbsk;

/**
 * wbsk_crypto_tool native so 封装。
 * 移植自 qinl {@code com.wbsk.CryptoTool}。
 *
 * 注意：保持 package 为 com.wbsk，native 库 JNI 注册（或名称绑定）
 * 以该类全限定名为准，改包名会导致 selftest/加解密全部失败。
 */
public final class CryptoTool {
    private static String loadError = "";
    private static volatile boolean loaded = false;

    private CryptoTool() {
    }

    public static native byte[] aesDecryptByteArr(byte[] data, String key, byte[] iv);

    public static native byte[] aesEncryptByteArr(byte[] data, String key, byte[] iv);

    public static synchronized void ensureLoaded() {
        synchronized (CryptoTool.class) {
            if (loaded) {
                return;
            }
            try {
                System.loadLibrary("wbsk_crypto_tool");
                loaded = true;
                loadError = "";
            } catch (Throwable th) {
                loaded = false;
                loadError = th.getClass().getSimpleName() + ": " + th.getMessage();
            }
        }
    }

    public static boolean isLoaded() {
        ensureLoaded();
        return loaded;
    }

    public static String lastError() {
        ensureLoaded();
        return loadError;
    }
}
