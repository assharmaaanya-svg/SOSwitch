package com.soswitch.app.instrumentation

// the android documentation states that acquire(timeout) releases the lock when the timeout
// expires and that one release undoes all acquires of a lock that is not reference counted.
// it does not say what a second timed acquire does to a pending timeout on the same lock, or
// what release does on a lock that is not held, so this lease never relies on either. it
// keeps two locks and on each renewal acquires the idle one before releasing the active one
interface LeaseLock {
    val isHeld: Boolean
    fun acquire(timeoutMs: Long)
    fun release()
}

enum class RenewalOutcome { RENEWED, RENEWED_AFTER_LAPSE, FAILED, NOT_STARTED }

class WakeLockLease(
    private val first: LeaseLock,
    private val second: LeaseLock,
    val leaseMs: Long,
    private val onReleaseError: (Throwable) -> Unit = {}
) {
    init {
        require(first !== second) { "the lease needs two distinct locks" }
        require(leaseMs > 0) { "the lease must be positive" }
    }

    private var active: LeaseLock? = null

    var renewals: Int = 0
        private set
    var failures: Int = 0
        private set
    var lapses: Int = 0
        private set

    val started: Boolean get() = active != null
    val isHeld: Boolean get() = active?.isHeld == true
    val heldCount: Int get() = listOf(first, second).count { it.isHeld }

    fun start(): Boolean {
        if (active != null) return isHeld
        safeRelease(first)
        safeRelease(second)
        return try {
            first.acquire(leaseMs)
            active = first
            first.isHeld
        } catch (e: RuntimeException) {
            failures++
            safeRelease(first)
            false
        }
    }

    fun renew(): RenewalOutcome {
        val current = active ?: return RenewalOutcome.NOT_STARTED
        val next = if (current === first) second else first
        val lapsed = !current.isHeld
        if (lapsed) lapses++

        // the idle lock should already be free; if a release failed earlier it is freed now so
        // that it is never acquired while held
        safeRelease(next)
        try {
            next.acquire(leaseMs)
        } catch (e: RuntimeException) {
            failures++
            safeRelease(next)
            return RenewalOutcome.FAILED
        }
        if (!next.isHeld) {
            failures++
            return RenewalOutcome.FAILED
        }
        safeRelease(current)
        active = next
        renewals++
        return if (lapsed) RenewalOutcome.RENEWED_AFTER_LAPSE else RenewalOutcome.RENEWED
    }

    fun stop() {
        safeRelease(first)
        safeRelease(second)
        active = null
    }

    private fun safeRelease(lock: LeaseLock) {
        if (!lock.isHeld) return
        try {
            lock.release()
        } catch (e: RuntimeException) {
            onReleaseError(e)
        }
    }
}
