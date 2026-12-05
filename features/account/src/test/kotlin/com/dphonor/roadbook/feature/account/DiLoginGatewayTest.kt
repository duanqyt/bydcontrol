package com.dphonor.roadbook.feature.account

import com.dphonor.bydguard.di.BydCloudClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Di 登录网关单测（ROADMAP F1）：登录 API 一律走 fake client，
 * 不发真实网络请求（协议层 BydCloudClientTest 已覆盖真实信封构造）。
 */
class DiLoginGatewayTest {

    /** fake client：覆写 login() 返回固定会话或抛指定异常，不发网络请求。 */
    private class FakeClient(
        private val session: BydCloudClient.Session? = null,
        private val error: Exception? = null,
    ) : BydCloudClient() {
        var lastIdentifier: String? = null
        var lastPassword: String? = null

        override fun login(identifier: String?, password: String?): BydCloudClient.Session {
            lastIdentifier = identifier
            lastPassword = password
            error?.let { throw it }
            return session!!
        }
    }

    private fun fakeSession(signKey: String = "signKey") = BydCloudClient.Session().apply {
        identifier = "13800000000"
        this.signKey = signKey
        contentKey = "contentKey"
        serviceTime = "1700000000000"
        vehicleBrand = "1"
        appChannel = "99"
    }

    @Test
    fun `登录成功 返回归一化会话`() = runTest {
        val client = FakeClient(session = fakeSession())
        val gateway = DiLoginGateway(clientFactory = { client })

        val s = gateway.login("13800000000", "pwd")

        assertEquals("13800000000", s.identifier)
        assertEquals("signKey", s.signKey)
        assertEquals("contentKey", s.contentKey)
        assertEquals("1700000000000", s.serviceTime)
        assertEquals("13800000000", client.lastIdentifier)
        assertEquals("pwd", client.lastPassword)
    }

    @Test
    fun `登录成功但缺 signKey 判为凭证协议错误`() = runTest {
        val client = FakeClient(session = fakeSession(signKey = ""))
        val gateway = DiLoginGateway(clientFactory = { client })

        val e = assertThrows(DiLoginError::class.java) {
            kotlinx.coroutines.runBlocking { gateway.login("13800000000", "pwd") }
        }
        assertEquals(DiLoginError.Kind.CREDENTIAL, e.kind)
    }

    @Test
    fun `网络超时 判为网络不可达`() = runTest {
        val client = FakeClient(
            error = BydCloudClient.BydCloudError(
                "post /app/auth/login 失败: connect timed out",
                RuntimeException("connect timed out"),
            ),
        )
        val gateway = DiLoginGateway(clientFactory = { client })

        val e = assertThrows(DiLoginError::class.java) {
            kotlinx.coroutines.runBlocking { gateway.login("13800000000", "pwd") }
        }
        assertEquals(DiLoginError.Kind.NETWORK, e.kind)
        assertTrue(e.message!!.contains("网络不可达"))
    }

    @Test
    fun `HTTP 400 凭证被拒 判为凭证错误`() = runTest {
        val client = FakeClient(
            error = BydCloudClient.BydCloudError(
                "HTTP 400 /app/auth/login: invalid password",
            ),
        )
        val gateway = DiLoginGateway(clientFactory = { client })

        val e = assertThrows(DiLoginError::class.java) {
            kotlinx.coroutines.runBlocking { gateway.login("13800000000", "pwd") }
        }
        assertEquals(DiLoginError.Kind.CREDENTIAL, e.kind)
    }

    @Test
    fun `服务端要求验证码 判为暂不支持路径`() = runTest {
        val client = FakeClient(
            error = BydCloudClient.BydCloudError("login 需要图形验证码 captcha"),
        )
        val gateway = DiLoginGateway(clientFactory = { client })

        val e = assertThrows(DiLoginError::class.java) {
            kotlinx.coroutines.runBlocking { gateway.login("13800000000", "pwd") }
        }
        assertEquals(DiLoginError.Kind.CAPTCHA, e.kind)
    }

    @Test
    fun `空账号或空密码 拒绝调用真实 API`() = runTest {
        val client = FakeClient(session = fakeSession())
        val gateway = DiLoginGateway(clientFactory = { client })

        val e = assertThrows(DiLoginError::class.java) {
            kotlinx.coroutines.runBlocking { gateway.login("", "pwd") }
        }
        assertEquals(DiLoginError.Kind.CREDENTIAL, e.kind)
    }
}
