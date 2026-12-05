package com.dphonor.roadbook.feature.account

import com.dphonor.bydguard.di.BydCloudClient
import com.dphonor.roadbook.feature.account.strings.DiLoginStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Di 登录网关（ROADMAP F1）：账号+密码 → [BydCloudClient.login] → 归一化 [DiSession]。
 *
 * 无 Android 依赖（client 由工厂注入，单测用 fake 覆写 login），失败分类为
 * NETWORK（网络不可达/超时/限流超时）/ CREDENTIAL（凭证被拒/协议变化）/
 * CAPTCHA（要求验证码/图形验证，UI 层标「暂不支持」）。
 * 密码只参与签名计算，不进入任何落盘路径。
 */
class DiLoginGateway(
    private val clientFactory: () -> BydCloudClient = { BydCloudClient() },
) {

    /** 执行真实登录（Dispatchers.IO）。失败抛 [DiLoginError]，message 为可直接展示文案。 */
    suspend fun login(identifier: String, password: String): DiSession = withContext(Dispatchers.IO) {
        val id = identifier.trim()
        val pwd = password
        if (id.isBlank() || pwd.isBlank()) {
            throw DiLoginError(DiLoginError.Kind.CREDENTIAL, DiLoginStrings.EMPTY_CREDENTIAL)
        }
        val client = clientFactory()
        val result = runCatching { client.login(id, pwd) }
        val e = result.exceptionOrNull()
        if (e != null) throw classify(e)

        val raw = result.getOrThrow()
        if (raw.signKey.isNullOrBlank()) {
            // 协议规定登录成功必须下发 signKey；缺失即服务端行为变化。
            throw DiLoginError(
                DiLoginError.Kind.CREDENTIAL,
                DiLoginStrings.MISSING_SIGN_KEY,
            )
        }
        DiSession(
            identifier = id,
            signKey = raw.signKey,
            contentKey = raw.contentKey.orEmpty(),
            serviceTime = raw.serviceTime.orEmpty(),
            vehicleBrand = raw.vehicleBrand.orEmpty(),
            appChannel = raw.appChannel.orEmpty(),
        )
    }

    /**
     * 错误分类（ROADMAP F1 可解释错误口径）：
     *  - 验证码/图形验证要求 → CAPTCHA（UI 标「暂不支持」）；
     *  - 网络类错误（超时/断网/连接失败）→ NETWORK（UI 提示通道不可达）；
     *  - 其余（HTTP 4xx、凭证拒绝、限流拒绝）→ CREDENTIAL。
     */
    fun classify(e: Throwable): DiLoginError {
        val message = e.message.orEmpty()
        return when {
            message.contains("captcha", ignoreCase = true) ||
                message.contains(DiLoginStrings.CAPTCHA_KEYWORD) ||
                message.contains(DiLoginStrings.CAPTCHA_GRAPHIC_KEYWORD) ->
                DiLoginError(
                    DiLoginError.Kind.CAPTCHA,
                    DiLoginStrings.ERR_CAPTCHA,
                )
            isNetworkError(message) ->
                DiLoginError(
                    DiLoginError.Kind.NETWORK,
                    DiLoginStrings.ERR_NETWORK,
                )
            else -> DiLoginError(
                DiLoginError.Kind.CREDENTIAL,
                DiLoginStrings.ERR_CREDENTIAL,
            )
        }
    }

    /** 网络类错误特征（超时/断网/无法连接），与 HTTP 4xx 拒绝分开。 */
    private fun isNetworkError(message: String): Boolean {
        val markers = listOf(
            "timed out", "timeout", "connection", "connect ", "connect ",
            "unreachable", "network", "econnrefused", "getaddrinfo",
        )
        val lower = message.lowercase()
        return markers.any { lower.contains(it) }
    }
}

/**
 * 已登录 Di 会话的内存/落盘形态（JSON schema 见 [toJson]）。
 * signKey/contentKey 是敏感会话字段，仅在加密存储与内存中存在。
 */
data class DiSession(
    val identifier: String,
    val signKey: String,
    val contentKey: String,
    val serviceTime: String,
    val vehicleBrand: String,
    val appChannel: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("identifier", identifier)
        .put("signKey", signKey)
        .put("contentKey", contentKey)
        .put("serviceTime", serviceTime)
        .put("vehicleBrand", vehicleBrand)
        .put("appChannel", appChannel)

    companion object {
        fun fromJson(o: JSONObject): DiSession = DiSession(
            identifier = o.optString("identifier", ""),
            signKey = o.optString("signKey", ""),
            contentKey = o.optString("contentKey", ""),
            serviceTime = o.optString("serviceTime", ""),
            vehicleBrand = o.optString("vehicleBrand", ""),
            appChannel = o.optString("appChannel", ""),
        )
    }
}

/** 登录失败的可解释错误（kind 决定 UI 文案与是否可重试）。 */
class DiLoginError(
    val kind: Kind,
    message: String,
) : Exception(message) {
    enum class Kind { NETWORK, CREDENTIAL, CAPTCHA }
}
