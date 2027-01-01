package com.erfanbagheri.controlix.feature

import com.erfanbagheri.controlix.data.ButtonNames
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Issue #28 — ordered-broadcast result codes for external automation.
 *
 * Codes follow the Android IR Blaster convention (SENT = Activity.RESULT_OK,
 * then 1.. for refusals) so Tasker / MacroDroid tasks can branch on the
 * result. Extra Controlix-only codes sit after the shared range.
 */
enum class ExternalOutcome(val code: Int) {
    SENT(-1),
    DISABLED(1),
    BAD_REQUEST(2),
    BUSY(3),
    NO_IR(4),
    FAILED(5),
    UNAUTHORIZED(6),
    BLOCKED(7),
}

/**
 * Rejects overlap instead of queueing it: the first in-flight broadcast owns
 * the blaster, any concurrent request gets [ExternalOutcome.BUSY] at once.
 */
class TransmitGate {
    private val busy = AtomicBoolean(false)

    fun tryAcquire(): Boolean = busy.compareAndSet(false, true)

    fun release() {
        busy.set(false)
    }
}

/**
 * Heater, fan and fireplace power buttons are refused for external callers
 * unless the user explicitly allows them. Raw patterns cannot be classified
 * by category, which is why the enable dialog warns about them separately.
 */
object HazardousPower {
    val CATEGORIES = setOf("fans", "heaters", "fireplaces")

    fun isBlocked(categorySlug: String?, buttonLabel: String, allowed: Boolean): Boolean {
        if (allowed) return false
        if (categorySlug?.lowercase() !in CATEGORIES) return false
        return ButtonNames.power(buttonLabel)
    }
}
