package com.erfanbagheri.controlix.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import com.erfanbagheri.controlix.ui.SendResult

/**
 * Thin wrapper around ConsumerIrManager. The only Android API surface
 * Controlix needs: transmit a carrier + on/off pattern in microseconds.
 */
class IrTransmitter(context: Context) {

    private val manager: ConsumerIrManager? =
        context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

    private val internalSink = ConsumerIrSink(manager)

    init {
        TransmitterSelection.load(context)
    }

    fun hasIrEmitter(): Boolean = manager?.hasIrEmitter() ?: false

    /** Supported carrier frequency ranges, for diagnostics and DB filtering. */
    fun carrierFrequencies(): Array<out ConsumerIrManager.CarrierFrequencyRange> =
        manager?.carrierFrequencies ?: arrayOf()

    /**
     * Preference first, then whatever is actually attached. External sinks
     * report Unsupported until their hardware is enumerated — never a fake send.
     */
    private fun sink(): IrSink = when (
        chooseSink(
            hasInternal = hasIrEmitter(),
            usbAttached = false, // no USB sink enumerated yet — step 4
            bleConnected = false,
            pref = TransmitterSelection.choice,
        )
    ) {
        TransmitterChoice.Internal -> internalSink
        TransmitterChoice.UsbDongle -> UnsupportedIrSink()
        TransmitterChoice.BleBlaster -> UnsupportedIrSink()
    }

    fun transmit(carrierHz: Int, pattern: IntArray): Boolean =
        transmitResult(carrierHz, pattern) is SendResult.Sent

    /**
     * Typed outcome for callers that must distinguish "this device cannot
     * send" from "this one code was rejected". A chosen-but-unreachable sink
     * (no hardware for the selected transmitter) maps to [SendResult.NoHardware];
     * everything else is a per-code failure the user may retry.
     */
    fun transmitResult(carrierHz: Int, pattern: IntArray): SendResult =
        sink().send(carrierHz, pattern)

    /**
     * Transmit a button pattern from the database. Normalizes Flipper raw
     * quirks first: drops a leading silence gap (> 100 ms, which is how
     * Flipper recordings mark "time since last event") and pads an odd
     * pattern to on/off pairs.
     */
    fun transmitButton(carrierHz: Int, raw: IntArray): Boolean =
        transmitButtonResult(carrierHz, raw) is SendResult.Sent

    /** Typed variant of [transmitButton]; [transmitButton] delegates here. */
    fun transmitButtonResult(carrierHz: Int, raw: IntArray): SendResult {
        val p = normalizeButtonPattern(raw)
            ?: return SendResult.Failed("pattern too short (${raw.size} durations)")
        return transmitResult(carrierHz, p)
    }

    /** Transmits a Pronto Hex code once, after the same safety normalization as database buttons. */
    fun transmitPronto(hex: String): Boolean {
        val parsed = ProntoParser.parse(hex) ?: return false
        val p = normalizeButtonPattern(parsed.oncePattern) ?: return false
        return transmitResult(parsed.carrierHz, p) is SendResult.Sent
    }

    /**
     * Diagnostic burst: ~50% duty cycle at 38 kHz for ~6.7 ms.
     * Matches no known device protocol; safe for hardware bring-up.
     */
    fun selfTest(): Boolean {
        if (!hasIrEmitter()) return false
        val halfPeriodUs = 13 // 13 us on + 13 us off = 26 us -> 38.4 kHz
        val pattern = IntArray(256) { halfPeriodUs }
        return transmit(38000, pattern)
    }

    fun describe(): String {
        if (manager == null) return "Consumer IR service unavailable"
        return if (!hasIrEmitter()) {
            "No IR emitter on this device"
        } else {
            val freqs = carrierFrequencies().joinToString(", ") { "${it.minFrequency}-${it.maxFrequency} Hz" }
            "IR emitter present. Carriers: ${freqs.ifEmpty { "unreported" }}"
        }
    }
}

/** Microsecond ceiling for a single IR slice; ConsumerIrManager rejects longer ones. */
private const val MAX_SLICE_US = 2_000_000

/** Microsecond ceiling for one transmit() call: ConsumerIrService sums the pattern. */
internal const val MAX_XMIT_US = 2_000_000

/**
 * Splits a pattern into back-to-back transmissions. ConsumerIrService rejects
 * any transmit() whose durations sum above 2 s ("IR pulse duration too long"),
 * so long captures — AC remotes, projector frames — go out as chunks instead
 * of failing.
 *
 * Chunks are cut at mark boundaries only (even indices): the HAL contract says
 * every pattern starts with a carrier-on period, so a chunk beginning with a
 * stored space would turn that gap into a mark. Each chunk therefore starts
 * with a mark and keeps the original on/off phase. The only distortion is the
 * short gap between two HAL calls, which cannot be expressed in the API.
 *
 * A single on/off pair larger than the cap is trimmed (space first, then mark)
 * so it still fits: such durations only come from corrupt captures, and the
 * alternative is a rejected transmission.
 */
internal fun splitForTransmit(pattern: IntArray, maxUs: Int = MAX_XMIT_US): List<IntArray> {
    if (pattern.sumOf { it.toLong() } <= maxUs) return listOf(pattern)
    val chunks = ArrayList<IntArray>(2)
    var start = 0
    var sum = 0L
    var i = 0
    while (i < pattern.size) {
        val mark = pattern[i]
        val space = if (i + 1 < pattern.size) pattern[i + 1] else 0
        var pair = mark.toLong() + space
        var trimmedMark = mark
        var trimmedSpace = space
        if (pair > maxUs) {
            trimmedMark = minOf(mark, maxUs - 1)
            trimmedSpace = maxUs - trimmedMark
            pair = maxUs.toLong()
        }
        if (sum + pair > maxUs && i > start) {
            chunks += pattern.copyOfRange(start, i)
            start = i
            sum = 0
        }
        if (trimmedMark != mark || trimmedSpace != space) {
            chunks += pattern.copyOfRange(start, i) + intArrayOf(trimmedMark, trimmedSpace)
            start = i + 2
            sum = 0
            i += 2
            continue
        }
        sum += pair
        i += 2
    }
    if (start < pattern.size) chunks += pattern.copyOfRange(start, pattern.size)
    return chunks
}

/**
 * Flipper raw quirks: drops a leading silence gap (> 100 ms, which is how
 * Flipper recordings mark "time since last event") and pads an odd pattern
 * to on/off pairs. Null when the result cannot be transmitted at all.
 *
 * Padding is 1 µs, never 0: ConsumerIrManager rejects any non-positive
 * duration ("Non-positive IR slice"). Older database rows were padded with
 * 0 by the converter, so zeros are repaired while normalizing as well.
 * Slices longer than [MAX_SLICE_US] are capped; totals above 2 s are split
 * by [splitForTransmit] rather than rejected.
 */
internal fun normalizeButtonPattern(raw: IntArray): IntArray? {
    var p = raw.clone()
    if (p.size > 2 && p[0] > 100_000) p = p.copyOfRange(1, p.size)
    if (p.size % 2 == 1) p = p + intArrayOf(1)
    if (p.size < 4) return null
    for (i in p.indices) p[i] = if (p[i] <= 0) 1 else minOf(p[i], MAX_SLICE_US)
    return p
}

/** One transmission attempt: carrier frequency + on/off pattern in microseconds. */
interface IrSink {
    fun send(carrierHz: Int, pattern: IntArray): SendResult
}

internal class ConsumerIrSink(private val manager: ConsumerIrManager?) : IrSink {
    override fun send(carrierHz: Int, pattern: IntArray): SendResult {
        val m = manager ?: return SendResult.NoHardware
        if (!m.hasIrEmitter()) return SendResult.NoHardware
        return try {
            for (chunk in splitForTransmit(pattern)) m.transmit(carrierHz, chunk)
            SendResult.Sent
        } catch (e: Exception) {
            SendResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}

internal class UnsupportedIrSink : IrSink {
    override fun send(carrierHz: Int, pattern: IntArray): SendResult =
        SendResult.NoHardware
}
