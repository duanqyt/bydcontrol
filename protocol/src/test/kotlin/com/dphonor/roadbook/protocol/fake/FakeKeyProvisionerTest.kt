package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.protocol.KeyFamily
import com.dphonor.roadbook.core.protocol.KeyState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeKeyProvisionerTest {

    @Test
    fun createQr_pollReady_revokeClearsKey() = runTest {
        var now = 1_700_000_000_000L
        val provisioner = FakeKeyProvisioner(
            keyNo = 7,
            mac = "AA:BB:CC:DD:EE:01",
            qrTtlMs = 120_000L,
            delayMs = 5L,
            now = { now },
        )

        assertEquals(KeyState.None, provisioner.state.value)

        val qr = provisioner.createQr()
        assertEquals(KeyState.Provisioning, provisioner.state.value)
        assertEquals(now + 120_000L, qr.expiresAt)
        assertTrue("QR TTL should be short", qr.expiresAt - now <= 300_000L)

        val ready = provisioner.poll(qr) as KeyState.Ready
        assertEquals(KeyFamily.DK, ready.family)
        assertEquals(7, ready.keyNo)
        assertEquals("AA:BB:CC:DD:EE:01", ready.mac)
        assertEquals(ready, provisioner.state.value)
        assertEquals(ready, provisioner.provisionedKey)

        assertTrue(provisioner.revoke().isSuccess)
        assertEquals(KeyState.Revoked, provisioner.state.value)
        assertNull(provisioner.provisionedKey)
        assertEquals(KeyState.Revoked, provisioner.poll(qr))
    }
}
