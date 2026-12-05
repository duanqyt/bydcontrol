package com.dphonor.roadbook.feature.account

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.bydguard.di.BydCloudClient
import com.dphonor.bydguard.watch.SecretPrefs
import com.dphonor.roadbook.protocol.real.DiCloudChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Di 官方账号登录会话管理（ROADMAP F1）。
 *
 * 职责：
 *  - [login]：账号+密码 → [DiLoginGateway]（网络+错误分类）→ 成功后 session JSON 用
 *    [SecretPrefs.encryptForStore]（底层 SecretStore AES/GCM）加密落盘；
 *    密码本身只参与签名计算，**不落盘**（不写任何 prefs 键）。
 *  - [logout]：清空加密 session（下一次冷启动回读为空 → 未登录态）。
 *  - [restore]：冷启动回读加密 session JSON，还原已登录态；解密失败按未登录处理，
 *    不硬造成功假象。
 *
 * 与通道的关系：登录成功后同时把「账号可路由」信号写入 prefs
 * （di_identifier=账号、di_password=占位哨兵），CloudRoute.hasAccount() 即可选 Di 通道；
 * 真实会话体（signKey/contentKey）只保存在本文件的加密存储里。
 *
 * 线程模型：网络调用在 Dispatchers.IO（由 gateway 负责）；prefs 读写同线程串行。
 */
class DiSessionManager(
    context: Context,
    private val gateway: DiLoginGateway = DiLoginGateway(),
) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前登录态快照（冷启动回读 / 登录成功后更新）。null = 未登录。 */
    var session: DiSession? = null
        private set

    val isLoggedIn: Boolean get() = session != null

    /** 登录并持久化。失败抛 [DiLoginError]（分类见 [DiLoginGateway.classify]）。 */
    suspend fun login(identifier: String, password: String): DiSession = withContext(Dispatchers.IO) {
        val di = gateway.login(identifier, password)
        persist(di)
        markAccountRouted(di.identifier)
        session = di
        di
    }

    /** 登出：清加密 session + 清通道哨兵，回到未登录态。 */
    fun logout() {
        prefs.edit().remove(KEY_SESSION_CIPHER).apply()
        prefs.edit().remove(DiCloudChannel.KEY_IDENTIFIER).apply()
        prefs.edit().remove(DiCloudChannel.KEY_PASSWORD).apply()
        session = null
    }

    /** 冷启动回读：解密失败（KeyStore 变更/换机恢复）一律按未登录处理，不硬造成功假象。 */
    fun restore(): DiSession? {
        val cipher = prefs.getString(KEY_SESSION_CIPHER, "").orEmpty()
        if (cipher.isBlank()) return null
        val plain = SecretPrefs.getStringDecrypted(prefs, appContext, KEY_SESSION_CIPHER)
        if (plain.isBlank()) {
            // 解密失败：清掉坏密文，回到未登录态。
            prefs.edit().remove(KEY_SESSION_CIPHER).apply()
            return null
        }
        return runCatching { DiSession.fromJson(JSONObject(plain)) }
            .getOrNull()
            ?.also {
                session = it
                // 会话仍在（冷启动沿用），通道哨兵同步补齐，保证路由连续。
                markAccountRouted(it.identifier)
            }
    }

    // ---- 内部 ----

    /** session JSON 加密落盘。 */
    private fun persist(di: DiSession) {
        val json = di.toJson().toString()
        prefs.edit()
            .putString(KEY_SESSION_CIPHER, SecretPrefs.encryptForStore(appContext, json))
            .apply()
    }

    /** 写通道哨兵：CloudRoute.hasAccount() 据此选中 Di 通道（哨兵值无登录语义）。 */
    private fun markAccountRouted(identifier: String) {
        prefs.edit()
            .putString(DiCloudChannel.KEY_IDENTIFIER, identifier)
            .putString(DiCloudChannel.KEY_PASSWORD, SENTINEL_NOT_A_PASSWORD)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "guard"
        private const val KEY_SESSION_CIPHER = "di_session_cipher"
        /** 通道哨兵值：真实密码不落盘，哨兵仅让 hasAccount() 为 true。 */
        private const val SENTINEL_NOT_A_PASSWORD = "di-session-managed"
    }
}
