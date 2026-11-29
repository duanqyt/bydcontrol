package com.dphonor.bydguard.watch;

/**
 * Watch 通道 API 错误。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchApiError}。
 * 继承 RuntimeException 以对齐 Kotlin 无受检异常语义，调用点无需声明 throws。
 */
public class WatchApiError extends RuntimeException {
    public WatchApiError(String message) {
        super(message);
    }
}
