package com.dphonor.roadbook.core.log

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.error.AppError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class CommandLogStoreTest {

    @Test
    fun entriesAreNewestFirstAndKeepMonotonicSeq() {
        val store = CommandLogStore(clock = { 100L }, idFactory = { "req-fixed" })
        val first = store.record(
            channel = LogChannel.BLE,
            outcome = LogOutcome.CONFIRMED,
            title = "锁车",
            evidence = "420 ms · 0x24 ACK",
        )
        val second = store.record(
            channel = LogChannel.CLOUD,
            outcome = LogOutcome.BLOCKED,
            title = "远程空调",
            reasonCode = AppError.CloudAuth.code,
            evidence = AppError.CloudAuth.userMessage,
            phase = LogPhase.REQUEST,
        )

        assertEquals(1L, first.seq)
        assertEquals(2L, second.seq)
        assertEquals(listOf(second, first), store.entries.value)
        assertEquals("req-fixed", second.requestId)
        assertEquals(100L, second.at)
    }

    @Test
    fun blockedEntryAlwaysCarriesAReasonCode() {
        val store = CommandLogStore()
        val entry = store.record(
            channel = LogChannel.BLE,
            outcome = LogOutcome.BLOCKED,
            title = "熄火",
        )

        assertNotNull(entry.reasonCode)
        assertEquals("E_UNKNOWN", entry.reasonCode)
    }

    @Test
    fun preconditionErrorsAreBlockedButAckFailuresAreFailed() {
        assertEquals(LogOutcome.BLOCKED, AppError.NoKey.toLogOutcome())
        assertEquals(LogOutcome.BLOCKED, AppError.CloudAuth.toLogOutcome())
        assertEquals(LogOutcome.BLOCKED, AppError.SafetyBlocked.toLogOutcome())
        assertEquals(LogOutcome.FAILED, AppError.NoAck.toLogOutcome())
        assertEquals(LogOutcome.FAILED, AppError.CloudRejected.toLogOutcome())
    }

    @Test
    fun phaseMatchesWhereTheAttemptStopped() {
        val blockedBeforeSend = CommandResult.Failed(
            "r1", Channel.CLOUD, AppError.CloudAuth, retryable = false
        )
        val ackTimeout = CommandResult.Failed(
            "r2", Channel.BLE, AppError.NoAck, retryable = true
        )

        assertEquals(LogPhase.REQUEST, blockedBeforeSend.logPhase())
        assertEquals(LogOutcome.BLOCKED, blockedBeforeSend.logOutcome())
        assertEquals(LogPhase.RESULT, ackTimeout.logPhase())
        assertEquals(LogOutcome.FAILED, ackTimeout.logOutcome())
    }
}
