package com.dphonor.roadbook.feature.account.strings

/**
 * Di 登录网关的中文文案常量（F1）：gateway 在协程内无法调用 Compose stringResource，
 * 文案集中此处；UI 层错误展示走 strings.xml（同名资源），本文件仅为 gateway 出口。
 * 关键字（验证码/图形验证）用于服务端响应的错误归类。
 */
object DiLoginStrings {
    const val EMPTY_CREDENTIAL = "请输入账号和密码"
    const val MISSING_SIGN_KEY = "登录响应缺少会话签名，服务端协议可能已变更"
    const val CAPTCHA_KEYWORD = "验证码"
    const val CAPTCHA_GRAPHIC_KEYWORD = "图形验证"
    const val ERR_CAPTCHA = "该账号需要验证码/图形验证，当前版本暂不支持，请稍后再试"
    const val ERR_NETWORK = "网络不可达或登录服务超时，请检查网络后重试"
    const val ERR_CREDENTIAL = "登录被拒绝：账号或密码错误，或服务端限流，请稍后再试"
}
