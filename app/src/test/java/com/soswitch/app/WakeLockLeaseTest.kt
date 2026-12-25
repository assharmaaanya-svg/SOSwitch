package com.soswitch.app

import com.soswitch.app.instrumentation.LeaseLock
import com.soswitch.app.instrumentation.MonitoringFacts
import com.soswitch.app.instrumentation.MonitoringStatus
import com.soswitch.app.instrumentation.MonitoringStatusRule
import com.soswitch.app.instrumentation.RenewalOutcome
import com.soswitch.app.instrumentation.WakeLockLease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeLockLeaseTest {

    private class Clock(var nowMs: Long = 0)

    // follows only documented behaviour: a timed acquire holds the lock until the timeout,
    // and release frees it. the undocumented cases are made to fail loudly, so a test passes
    // only if the lease never depends on them
    private class FakeLock(private val clock: Clock) : LeaseLock {
        var expiresAtMs: Long? = null
        var acquires = 0
        var releases = 0
        var failNextAcquire = false
        var acquireLeavesUnheld = false
        var failRelease = false

        override val isHeld: Boolean get() = expiresAtMs?.let { clock.nowMs < it } == true

        override fun acquire(timeoutMs: Long) {
            check(!isHeld) { "acquire on a held lock is undocumented" }
            if (failNextAcquire) {
                failNextAcquire = false
                throw RuntimeException("acquire failed")
            }
            acquires++
            if (!acquireLeavesUnheld) expiresAtMs = clock.nowMs + timeoutMs
        }

        override fun release() {
            check(isHeld) { "release on a lock that is not held is undocumented" }
            if (failRelease) throw RuntimeException("release failed")
            releases++
            expiresAtMs = null
        }
    }

    private val clock = Clock()
    private val a = FakeLock(clock)
    private val b = FakeLock(clock)
    private val errors = mutableListOf<Throwable>()
    private val lease = WakeLockLease(a, b, 180_000) { errors += it }

    @Test
    fun startAcquiresOneLockForTheLease() {
        assertTrue(lease.start())
        assertEquals(1, lease.heldCount)
        assertEquals(180_000L, a.expiresAtMs)
    }

    @Test
    fun renewalHandsOverWithoutAccumulating() {
        lease.start()
        for (i in 1..50) {
            clock.nowMs += 60_000
            assertEquals(RenewalOutcome.RENEWED, lease.renew())
            assertEquals("after renewal $i", 1, lease.heldCount)
            assertTrue(lease.isHeld)
        }
        assertEquals(50, lease.renewals)
        assertEquals(51, a.acquires + b.acquires)
        assertEquals(50, a.releases + b.releases)
    }

    @Test
    fun theLeaseNeverLapsesWhileHeartbeatsArriveInTime() {
        lease.start()
        // even a renewal that comes 179.9 s late keeps the lock continuously held
        clock.nowMs += 179_999
        assertTrue(lease.isHeld)
        assertEquals(RenewalOutcome.RENEWED, lease.renew())
        assertEquals(clock.nowMs + 180_000, (if (a.isHeld) a else b).expiresAtMs)
    }

    @Test
    fun theLeaseExpiresOnItsOwnWhenRenewalsStop() {
        lease.start()
        clock.nowMs += 60_000
        lease.renew()
        clock.nowMs += 180_000
        assertFalse(lease.isHeld)
        assertEquals(0, lease.heldCount)
    }

    @Test
    fun aRenewalAfterExpiryIsReportedAsALapse() {
        lease.start()
        clock.nowMs += 200_000
        assertEquals(RenewalOutcome.RENEWED_AFTER_LAPSE, lease.renew())
        assertEquals(1, lease.lapses)
        assertTrue(lease.isHeld)
    }

    @Test
    fun stopReleasesEverythingAndIsSafeToRepeat() {
        lease.start()
        clock.nowMs += 60_000
        lease.renew()
        lease.stop()
        lease.stop()
        assertEquals(0, lease.heldCount)
        assertFalse(lease.started)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun stopAfterExpiryDoesNotReleaseAnUnheldLock() {
        lease.start()
        clock.nowMs += 500_000
        lease.stop()
        assertEquals(0, a.releases + b.releases)
    }

    @Test
    fun repeatedStartAndStopCyclesLeaveNothingHeld() {
        repeat(20) {
            assertTrue(lease.start())
            assertTrue(lease.start())
            clock.nowMs += 60_000
            lease.renew()
            lease.stop()
            assertEquals(0, lease.heldCount)
        }
    }

    @Test
    fun renewBeforeStartDoesNothing() {
        assertEquals(RenewalOutcome.NOT_STARTED, lease.renew())
        assertEquals(0, a.acquires + b.acquires)
    }

    @Test
    fun aThrowingRenewalKeepsTheCurrentLockAndCountsTheFailure() {
        lease.start()
        clock.nowMs += 60_000
        b.failNextAcquire = true
        assertEquals(RenewalOutcome.FAILED, lease.renew())
        assertEquals(1, lease.failures)
        assertTrue("the old lock still covers the gap", a.isHeld)
        assertEquals(1, lease.heldCount)
        // the next heartbeat tries again and succeeds
        clock.nowMs += 60_000
        assertEquals(RenewalOutcome.RENEWED, lease.renew())
        assertEquals(1, lease.heldCount)
    }

    @Test
    fun aRenewalThatDoesNotTakeIsAFailure() {
        lease.start()
        clock.nowMs += 60_000
        b.acquireLeavesUnheld = true
        assertEquals(RenewalOutcome.FAILED, lease.renew())
        assertTrue(a.isHeld)
    }

    @Test
    fun aFailedReleaseIsReportedAndCleanedUpOnTheNextHandover() {
        lease.start()
        clock.nowMs += 60_000
        a.failRelease = true
        lease.renew()
        assertEquals(1, errors.size)
        assertEquals(2, lease.heldCount)
        // the stuck lock is freed before it is used again, so it is never acquired while held
        a.failRelease = false
        clock.nowMs += 60_000
        assertEquals(RenewalOutcome.RENEWED, lease.renew())
        assertEquals(1, lease.heldCount)
    }

    @Test
    fun aStartThatThrowsLeavesNothingHeld() {
        a.failNextAcquire = true
        assertFalse(lease.start())
        assertEquals(0, lease.heldCount)
        assertEquals(1, lease.failures)
    }

    @Test
    fun theLeaseNeedsTwoDistinctLocks() {
        assertThrows(IllegalArgumentException::class.java) { WakeLockLease(a, a, 180_000) }
        assertThrows(IllegalArgumentException::class.java) { WakeLockLease(a, b, 0) }
    }

    private fun facts(
        running: Boolean = true,
        lockRequested: Boolean = true,
        lockHeld: Boolean? = true,
        sensorRegistered: Boolean = true,
        msSinceLastSample: Long? = 20,
        detectionConnected: Boolean = false
    ) = MonitoringFacts(running, lockRequested, lockHeld, sensorRegistered, msSinceLastSample, detectionConnected)

    @Test
    fun statusSaysDetectionIsNotConnectedEvenWhenEverythingRuns() {
        assertEquals(MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED, MonitoringStatusRule.evaluate(facts()))
        assertEquals(MonitoringStatus.SENSING_AND_DETECTION, MonitoringStatusRule.evaluate(facts(detectionConnected = true)))
    }

    @Test
    fun sensorSilenceIsAFaultWhileHeartbeatsContinue() {
        assertEquals(MonitoringStatus.SENSOR_SILENT, MonitoringStatusRule.evaluate(facts(msSinceLastSample = 2_001)))
        assertEquals(MonitoringStatus.SENSOR_SILENT, MonitoringStatusRule.evaluate(facts(msSinceLastSample = null)))
        assertEquals(
            MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED,
            MonitoringStatusRule.evaluate(facts(msSinceLastSample = 2_000))
        )
    }

    @Test
    fun lockFaultsAreShownAndTheControlArmIsNotAFault() {
        assertEquals(MonitoringStatus.LOCK_LOST, MonitoringStatusRule.evaluate(facts(lockHeld = false)))
        assertEquals(MonitoringStatus.LOCK_LOST, MonitoringStatusRule.evaluate(facts(lockHeld = null)))
        assertEquals(
            MonitoringStatus.SENSING_DETECTION_NOT_CONNECTED,
            MonitoringStatusRule.evaluate(facts(lockRequested = false, lockHeld = false))
        )
    }

    @Test
    fun stoppedAndUnregisteredAreDistinct() {
        assertEquals(MonitoringStatus.STOPPED, MonitoringStatusRule.evaluate(facts(running = false)))
        assertEquals(MonitoringStatus.SENSOR_NOT_REGISTERED, MonitoringStatusRule.evaluate(facts(sensorRegistered = false)))
    }

    @Test
    fun noStatusClaimsProtection() {
        for (s in MonitoringStatus.values()) {
            assertTrue(s.notificationText.startsWith("Experimental"))
            assertFalse(s.notificationText.contains("protect", ignoreCase = true))
        }
    }
}
