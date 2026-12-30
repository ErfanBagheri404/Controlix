package com.erfanbagheri.controlix.data

/**
 * The complete state of an air-conditioner command. Passive transmission
 * compares this tuple instead of the individual UI tap, so the same state is
 * never re-sent just because the user navigated or tapped the selected value.
 */
data class AcClimateState(
    val mode: String,
    val temperatureC: Int?,
    val power: Boolean,
    val fan: String? = null,
    val swing: String? = null,
    val preset: String? = null,
)

/**
 * Passive-mode gate: allow a transmission only when the effective state
 * changed from the last state that was actually sent ([SendResult.Sent]).
 *
 * Off states compare equal regardless of the leftover mode/temperature that
 * happens to be on screen, so tapping Off twice sends once. A failed send
 * (no IR blaster, rejected pattern, ...) never calls [markSent], leaving the
 * previous state in place so a retry is still allowed.
 */
class AcPassiveGate {
    var lastSent: AcClimateState? = null
        private set

    fun shouldSend(next: AcClimateState): Boolean = key(next) != key(lastSent)

    fun markSent(state: AcClimateState) {
        lastSent = state
    }

    fun reset() {
        lastSent = null
    }

    private fun key(state: AcClimateState?): Any? = when {
        state == null -> null
        !state.power -> "off"
        else -> state
    }
}
