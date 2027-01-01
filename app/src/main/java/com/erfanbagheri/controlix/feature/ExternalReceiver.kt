package com.erfanbagheri.controlix.feature

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.erfanbagheri.controlix.data.ButtonNames
import com.erfanbagheri.controlix.data.IrCodeRepository
import com.erfanbagheri.controlix.ir.IrTransmitter
import com.erfanbagheri.controlix.ui.DeviceStore
import com.erfanbagheri.controlix.ui.SendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Issue #53/#28 — drive the blaster from Tasker / Automate / Home Assistant / adb.
 *
 *     adb shell am broadcast -p com.erfanbagheri.controlix \
 *         -a com.erfanbagheri.controlix.TRANSMIT \
 *         --es remote_name "Living Room TV" --es button power
 *     adb shell am broadcast -p com.erfanbagheri.controlix \
 *         -a com.erfanbagheri.controlix.TRANSMIT \
 *         --ei carrier_hz 38000 --es pattern "100,200,300,400"
 *
 * `-p com.erfanbagheri.controlix` is required on Android 8+ because manifest
 * receivers no longer receive unstamped implicit broadcasts. Tasker and
 * MacroDroid should set Package to the same value.
 *
 * The receiver is exported (an external app can only reach it that way), so
 * [AutomationState] is the trust boundary: off by default, every broadcast
 * refused until the user confirms the warning in the drawer.
 *
 * Ordered broadcasts get an [ExternalOutcome] result code so Tasker and
 * MacroDroid can branch on success, disabled, malformed, busy, missing IR,
 * failure, bad token or blocked hazardous-power key. Overlapping requests are
 * rejected with BUSY, never queued; a failed send is not retried.
 *
 * Opening the DB and transmitting both block, so the work moves to
 * [Dispatchers.IO] via `goAsync()`; `finish()` always runs.
 */
class ExternalReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ExternalCommand.ACTION) return
        val app = context.applicationContext
        if (!AutomationState.isEnabled(app)) {
            reply(ExternalOutcome.DISABLED, "external broadcasts are disabled in the Controlix drawer")
            return
        }
        if (!ExternalCommand.tokenMatches(
                AutomationState.token(app),
                intent.getStringExtra(ExternalCommand.EXTRA_TOKEN),
            )
        ) {
            reply(ExternalOutcome.UNAUTHORIZED, "missing or wrong broadcast token")
            return
        }
        val command = ExternalCommand.parse(intent)
        if (command == null) {
            reply(ExternalOutcome.BAD_REQUEST, "unparseable TRANSMIT extras")
            return
        }
        if (!gate.tryAcquire()) {
            reply(ExternalOutcome.BUSY, "another broadcast is already transmitting")
            return
        }

        val hazardAllowed = AutomationState.isHazardPowerAllowed(app)
        val pending = try {
            goAsync()
        } catch (e: Exception) {
            gate.release()
            reply(ExternalOutcome.FAILED, "could not start transmit: ${e.message}")
            return
        }
        scope.launch {
            var outcome = ExternalOutcome.FAILED
            var detail = "TRANSMIT failed"
            try {
                outcome = ExternalFire.fire(app, command, hazardAllowed)
                detail = messageFor(outcome)
            } catch (e: Exception) {
                detail = "TRANSMIT failed: ${e.message}"
            } finally {
                Log.i(TAG, "automation result ${outcome.code}: $detail")
                gate.release()
                try {
                    pending.setResult(outcome.code, detail, null)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun messageFor(outcome: ExternalOutcome): String = when (outcome) {
        ExternalOutcome.SENT -> "sent"
        ExternalOutcome.DISABLED -> "external broadcasts are disabled"
        ExternalOutcome.BAD_REQUEST -> "unparseable TRANSMIT extras"
        ExternalOutcome.BUSY -> "another broadcast is already transmitting"
        ExternalOutcome.NO_IR -> "no IR emitter available"
        ExternalOutcome.FAILED -> "TRANSMIT failed"
        ExternalOutcome.UNAUTHORIZED -> "missing or wrong broadcast token"
        ExternalOutcome.BLOCKED -> "hazardous power button blocked"
    }

    private fun reply(outcome: ExternalOutcome, reason: String) {
        Log.w(TAG, "refused (${outcome.name}): $reason")
        if (isOrderedBroadcast) setResult(outcome.code, reason, null)
    }

    private companion object {
        const val TAG = "ControlixExternal"
        val gate = TransmitGate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** Executes a parsed [ExternalCommand]. Only the button path opens the DB. */
object ExternalFire {

    fun fire(
        context: Context,
        command: ExternalCommand,
        hazardPowerAllowed: Boolean = false,
    ): ExternalOutcome =
        if (command.isButton) fireButton(context, command, hazardPowerAllowed)
        else transmitRaw(context, command.carrierHz!!, command.pattern!!, command.repeat)

    private fun fireButton(
        context: Context,
        command: ExternalCommand,
        hazardPowerAllowed: Boolean,
    ): ExternalOutcome {
        val repo = runCatching { IrCodeRepository(context) }.getOrNull()
            ?: return refuse(ExternalOutcome.FAILED, "code database unavailable")
        return try {
            val remoteId = command.remoteId
                ?: matchRemote(context, repo, command.remoteName.orEmpty())
                ?: return refuse(ExternalOutcome.FAILED, "no remote named '${command.remoteName}'")
            val button = pickButton(repo.buttons(remoteId), command.buttonName!!)
                ?: return refuse(ExternalOutcome.FAILED, "no button '${command.buttonName}' on that remote")
            val category = repo.reportIdentity(remoteId)?.second
            if (HazardousPower.isBlocked(category, button.name, hazardPowerAllowed)) {
                return refuse(
                    ExternalOutcome.BLOCKED,
                    "heater/fan/fireplace power button '${button.name}' is blocked until allowed in the drawer",
                )
            }
            transmitButton(context, button.carrierHz, button.pattern, command.repeat)
        } finally {
            repo.close()
        }
    }

    private fun transmitButton(
        context: Context,
        carrierHz: Int,
        pattern: IntArray,
        repeat: Int,
    ): ExternalOutcome = transmit(context, carrierHz, pattern, repeat) { tx, raw ->
        tx.transmitButtonResult(carrierHz, raw)
    }

    private fun transmitRaw(
        context: Context,
        carrierHz: Int,
        pattern: IntArray,
        repeat: Int,
    ): ExternalOutcome = transmit(context, carrierHz, pattern, repeat) { tx, raw ->
        // Raw bursts may end on a mark (odd count): pad one trailing 1 us gap
        // so every sink receives a valid mark/space alternating pattern.
        val padded = if (raw.size % 2 == 0) raw else raw + 1
        tx.transmitResult(carrierHz, padded)
    }

    private inline fun transmit(
        context: Context,
        carrierHz: Int,
        pattern: IntArray,
        repeat: Int,
        send: (IrTransmitter, IntArray) -> SendResult,
    ): ExternalOutcome {
        val tx = IrTransmitter(context)
        for (attempt in 0 until repeat) {
            when (val result = send(tx, pattern)) {
                is SendResult.Sent -> continue
                is SendResult.NoHardware -> return refuse(ExternalOutcome.NO_IR, "no IR emitter available")
                is SendResult.Failed -> return refuse(
                    ExternalOutcome.FAILED,
                    "TRANSMIT failed: ${result.reason}",
                )
            }
        }
        return ExternalOutcome.SENT
    }

    private fun refuse(outcome: ExternalOutcome, reason: String): ExternalOutcome {
        Log.w(TAG, "refused (${outcome.name}): $reason")
        return outcome
    }

    /**
     * A saved device name first — that is what the user sees in the app —
     * then the exact remote model/file name. An ambiguous name is refused,
     * never guessed: firing another remote's codes is worse than firing none.
     */
    private fun matchRemote(context: Context, repo: IrCodeRepository, name: String): Int? {
        if (name.isBlank()) return null
        // Saved device names are what the user reads in the app, so they win.
        runCatching { DeviceStore(context).load(repo.remoteIndex()) }
            .getOrDefault(emptyList())
            .filter { it.name.equals(name, true) && it.remoteId > 0 }
            .map { it.remoteId }
            .distinct()
            .singleOrNull()
            ?.let { return it }
        val exact = repo.remoteIndex().all().filter { it.fileName.equals(name, true) }
        if (exact.size == 1) return exact[0].remoteId
        if (exact.size > 1) Log.w(TAG, "ambiguous remote name '$name' (${exact.size} matches)")
        return null
    }

    private const val TAG = "ControlixExternal"
}

/**
 * The button a command names: exact label first, then the same semantic match
 * the pad uses, so `power` fires "POWER", "On/Off" or "Standby". Pure, so the
 * vocabulary is unit-tested off-device.
 */
fun pickButton(buttons: List<IrCodeRepository.Button>, name: String): IrCodeRepository.Button? {
    buttons.firstOrNull { it.name == name }?.let { return it }
    buttons.firstOrNull { it.name.equals(name, true) }?.let { return it }
    val pred = when (name.lowercase().replace('-', '_').replace(' ', '_')) {
        "power" -> ButtonNames::power
        "volume_up", "vol_up" -> ButtonNames::volUp
        "volume_down", "vol_down" -> ButtonNames::volDown
        "channel_up", "ch_up" -> ButtonNames::chUp
        "channel_down", "ch_down" -> ButtonNames::chDown
        "mute" -> ButtonNames::mute
        "up" -> ButtonNames::up
        "down" -> ButtonNames::down
        "left" -> ButtonNames::left
        "right" -> ButtonNames::right
        "ok", "enter" -> ButtonNames::ok
        "home" -> ButtonNames::home
        "back" -> ButtonNames::back
        "menu" -> ButtonNames::menu
        "info" -> ButtonNames::info
        "source", "input" -> ButtonNames::source
        "play_pause" -> ButtonNames::playPause
        else -> null
    } ?: return null
    return buttons.firstOrNull { pred(it.name) }
}
