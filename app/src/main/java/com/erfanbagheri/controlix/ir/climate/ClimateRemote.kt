package com.erfanbagheri.controlix.ir.climate

import kotlin.math.abs
import kotlin.math.floor

/** A malformed remote or a code that cannot be built: the counterpart of irlingo's EncodeError. */
class ClimateEncodeException(message: String) : Exception(message)

data class ClimateSymbol(val symbol: Char, val mark: Int, val space: Int)

/**
 * One generated AC frame. [timings] alternates marks (positive) and spaces
 * (negative), starting and ending with a mark, exactly like irlingo's core.
 * [pattern] is the unsigned on/off form ConsumerIrManager expects.
 */
class ClimateFrame(
    val code: String,
    val carrierHz: Int,
    val timings: IntArray,
) {
    val pattern: IntArray
        get() = IntArray(timings.size) { abs(timings[it]) }
}

/**
 * Pure-Kotlin port of irlingo's encoder (custom_components/irlingo/encoder.py,
 * a port of its C core). No Android or JSON-library dependency: the bundled
 * definitions are parsed with [ClimateJson].
 *
 * The wire format and semantics are upstream's, deliberately kept close to
 * the reference implementation so every upstream test vector can be replayed.
 */
class ClimateRemote private constructor(
    val id: String,
    private val data: JsonValue.Obj,
) {
    val description: String
        get() = (data.values["description"] as? JsonValue.Str)?.value ?: ""

    val featureNames: List<String>
        get() = featureOverlays(data).keys.toList()

    /** Feature values in file order, for building a climate picker. */
    val features: Map<String, List<String>> by lazy {
        featureOverlays(data).mapValues { (_, values) -> values.keys.toList() }
    }

    val frequency: Int
        get() = whole(data.values["frequency"])

    val hasToggle: Boolean
        get() = (data.values["toggle"] as? JsonValue.Obj)?.values?.isNotEmpty() == true

    val symbols: List<ClimateSymbol> by lazy {
        val definitions = data.values["symboldefinitions"] as? JsonValue.Obj ?: return@lazy emptyList()
        definitions.values.mapNotNull { (symbol, raw) ->
            val spec = raw as? JsonValue.Obj ?: return@mapNotNull null
            if (symbol.isEmpty()) return@mapNotNull null
            ClimateSymbol(symbol[0], whole(spec.values["mark"]), whole(spec.values["space"]))
        }
    }

    private val symbolMap: Map<Char, Pair<Long, Long>> by lazy {
        val out = LinkedHashMap<Char, Pair<Long, Long>>()
        val definitions = data.values["symboldefinitions"] as? JsonValue.Obj ?: return@lazy out
        for ((symbol, raw) in definitions.values) {
            val spec = raw as? JsonValue.Obj ?: continue
            if (symbol.isEmpty()) continue
            out[symbol[0]] = wholeLong(spec.values["mark"]) to wholeLong(spec.values["space"])
        }
        out
    }

    fun hasFeature(name: String, value: String): Boolean = features[name]?.contains(value) == true

    fun featureValues(name: String): List<String> = features[name] ?: emptyList()

    /** The code string before/after checksums, as irlingo's irRemoteEncode builds it. */
    fun encode(requested: Map<String, String>? = null, toggled: Boolean = false): String {
        val (code, definition) = featuredCode(requested, toggled)
        val checksums = definition.values["checksums"] as? JsonValue.Arr ?: return code
        return applyChecksums(checksums, code)
    }

    /** Signed mark/space timings for a code string, in microseconds. */
    fun timings(code: String): IntArray = buildTimings(symbolMap, code)

    /** Encode a state and return both the irlingo code and its transmit pattern. */
    fun frame(requested: Map<String, String>? = null, toggled: Boolean = false): ClimateFrame {
        val code = encode(requested, toggled)
        return ClimateFrame(code, frequency, timings(code))
    }

    private fun featuredCode(requested: Map<String, String>?, toggled: Boolean): Pair<String, JsonValue.Obj> {
        val definition = selectDefinition(requested)
        val template = (definition.values["template"] as? JsonValue.Str)?.value ?: ""
        val code = template.toCharArray()
        if (requested == null) return template to definition

        // A variant has its own features, if any: their codes refer to its template.
        val definitions = featureOverlays(definition)
        val toggles = data.values["toggle"] as? JsonValue.Obj
        for ((name, values) in definitions) {
            val value = requested[name] ?: continue
            var overlay = values[value]
            if (overlay != null && toggled && definition === data) {
                val toggleCode = ((toggles?.values?.get(name) as? JsonValue.Obj)
                    ?.values?.get(value) as? JsonValue.Str)?.value
                if (toggleCode != null) overlay = toggleCode
            }
            if (overlay == null) continue
            applyOverlay(overlay, code)
        }

        val overrides = definition.values["overrides"] as? JsonValue.Arr
        if (overrides != null) {
            for (raw in overrides.values) {
                val override = raw as? JsonValue.Obj ?: continue
                val whenObj = override.values["when"] as? JsonValue.Obj ?: continue
                val overlay = (override.values["code"] as? JsonValue.Str)?.value ?: continue
                if (whenMatches(whenObj, requested)) applyOverlay(overlay, code)
            }
        }
        return String(code) to definition
    }

    private fun selectDefinition(requested: Map<String, String>?): JsonValue.Obj {
        if (requested == null) return data
        val variants = data.values["variants"] as? JsonValue.Arr ?: return data
        for (raw in variants.values) {
            val variant = raw as? JsonValue.Obj ?: continue
            val whenObj = variant.values["when"] as? JsonValue.Obj ?: continue
            if (variant.values["template"] !is JsonValue.Str) continue
            if (whenMatches(whenObj, requested)) return variant
        }
        return data
    }

    private fun applyOverlay(overlay: String, code: CharArray) {
        val length = minOf(overlay.length, code.size)
        for (i in 0 until length) {
            val symbol = overlay[i]
            if (symbol != ' ') code[i] = symbol
        }
    }

    companion object {
        fun parse(id: String, json: String): ClimateRemote {
            val root = ClimateJson.parse(json)
            if (root !is JsonValue.Obj) throw ClimateEncodeException("Remote $id is not a JSON object")
            return ClimateRemote(id, root)
        }

        internal fun fromValue(id: String, value: JsonValue.Obj): ClimateRemote = ClimateRemote(id, value)
    }
}

private fun featureOverlays(definition: JsonValue.Obj): Map<String, Map<String, String>> {
    val features = definition.values["features"] as? JsonValue.Obj ?: return emptyMap()
    val out = LinkedHashMap<String, Map<String, String>>()
    for ((name, rawValues) in features.values) {
        val values = rawValues as? JsonValue.Obj ?: continue
        val overlays = LinkedHashMap<String, String>()
        for ((value, rawOverlay) in values.values) {
            if (rawOverlay is JsonValue.Str) overlays[value] = rawOverlay.value
        }
        out[name] = overlays
    }
    return out
}

private fun whenMatches(whenObj: JsonValue.Obj, requested: Map<String, String>): Boolean {
    for ((name, rawWanted) in whenObj.values) {
        val wanted = (rawWanted as? JsonValue.Str)?.value ?: return false
        val value = requested[name] ?: return false
        if (wanted != value) return false
    }
    return true
}

private fun whole(value: JsonValue?): Int = wholeLong(value).toInt()

private fun wholeLong(value: JsonValue?): Long = when (value) {
    is JsonValue.Num -> value.value.toLong()
    else -> 0L
}

// Checksums (checksum.c)

private const val MAX_COMMAND_SIZE = 2048
private const val MAX_PULSE_VALUES = 1024
private const val U32 = 0xFFFFFFFFL

private fun isWholeNumber(value: Double): Boolean = value == floor(value)

private fun readNumber(spec: JsonValue.Obj, name: String, required: Boolean, maximum: Long): Long? {
    if (!spec.values.containsKey(name)) {
        if (required) throw ClimateEncodeException("Checksum needs \"$name\"")
        return null
    }
    val value = (spec.values[name] as? JsonValue.Num)?.value
        ?: throw ClimateEncodeException("Checksum \"$name\" must be a whole number from 0 to $maximum")
    if (value < 0 || value > maximum.toDouble() || !isWholeNumber(value)) {
        throw ClimateEncodeException("Checksum \"$name\" must be a whole number from 0 to $maximum")
    }
    return value.toLong()
}

private fun readFlag(spec: JsonValue.Obj, name: String): Boolean {
    val raw = spec.values[name] ?: return false
    return (raw as? JsonValue.Bool)?.value
        ?: throw ClimateEncodeException("Checksum \"$name\" must be true or false")
}

private fun readUnitList(raw: JsonValue?, name: String): List<Int> {
    val array = (raw as? JsonValue.Arr)?.values ?: throw ClimateEncodeException(
        "Checksum \"$name\" must be a list of unit numbers",
    )
    if (array.isEmpty()) throw ClimateEncodeException("Checksum \"$name\" must be a list of unit numbers")
    return array.map { value ->
        val n = (value as? JsonValue.Num)?.value
        if (n == null || n < 0 || n > MAX_COMMAND_SIZE.toDouble() || !isWholeNumber(n)) {
            throw ClimateEncodeException("Checksum \"$name\" must hold whole numbers from 0 to $MAX_COMMAND_SIZE")
        }
        n.toInt()
    }
}

private fun coveredUnits(spec: JsonValue.Obj): List<Int> {
    val hasData = spec.values.containsKey("data")
    val hasRange = spec.values.containsKey("from") || spec.values.containsKey("to")
    if (hasData && hasRange) {
        throw ClimateEncodeException("Checksum needs either \"data\" or \"from\" and \"to\", not both")
    }
    if (hasData) return readUnitList(spec.values["data"], "data")
    val start = readNumber(spec, "from", true, MAX_COMMAND_SIZE.toLong())!!
    val end = readNumber(spec, "to", true, MAX_COMMAND_SIZE.toLong())!!
    if (start > end) throw ClimateEncodeException("Checksum \"from\" ($start) is after \"to\" ($end)")
    return (start.toInt()..end.toInt()).toList()
}

private fun resultUnits(spec: JsonValue.Obj): List<Int> {
    val at = spec.values["at"]
    if (at is JsonValue.Arr) return readUnitList(at, "at")
    return listOf(readNumber(spec, "at", true, MAX_COMMAND_SIZE.toLong())!!.toInt())
}

private fun optionalString(spec: JsonValue.Obj, name: String, message: String): String? {
    val raw = spec.values[name] ?: return null
    return (raw as? JsonValue.Str)?.value ?: throw ClimateEncodeException(message)
}

private fun reflect(value: Long, width: Int): Long {
    var result = 0L
    for (i in 0 until width) {
        if (value and (1L shl i) != 0L) result = result or (1L shl (width - 1 - i))
    }
    return result
}

private fun crcUnit(
    crcIn: Long,
    unit: Int,
    unitWidth: Int,
    poly: Long,
    crcWidth: Int,
    reflected: Boolean,
    mask: Long,
): Long {
    var crc = crcIn
    for (i in 0 until unitWidth) {
        if (reflected) {
            val bit = (crc xor (unit.toLong() shr i)) and 1L
            crc = crc ushr 1
            if (bit != 0L) crc = crc xor reflect(poly, crcWidth)
        } else {
            val bit = ((crc ushr (crcWidth - 1)) xor (unit.toLong() ushr (unitWidth - 1 - i))) and 1L
            crc = (crc shl 1) and mask
            if (bit != 0L) crc = crc xor poly
        }
    }
    return crc and U32
}

private fun applyChecksums(checksums: JsonValue.Arr, code: String): String {
    val symbols = code.toCharArray()
    checksums.values.forEachIndexed { index, raw ->
        val spec = raw as? JsonValue.Obj ?: throw ClimateEncodeException("Checksum $index is not an object")
        applyChecksum(spec, symbols)
    }
    return String(symbols)
}

private fun applyChecksum(spec: JsonValue.Obj, code: CharArray) {
    val kind = (spec.values["type"] as? JsonValue.Str)?.value
    if (kind !in setOf("sum", "xor", "popcount", "crc")) {
        throw ClimateEncodeException("Checksum \"type\" must be \"sum\", \"xor\", \"popcount\" or \"crc\"")
    }
    val unit = optionalString(spec, "unit", "Checksum \"unit\" must be \"byte\" or \"nibble\"")
    if (unit != null && unit != "byte" && unit != "nibble") {
        throw ClimateEncodeException("Checksum \"unit\" must be \"byte\" or \"nibble\"")
    }
    val width = if (unit == "nibble") 4 else 8
    val unitName = if (width == 4) "nibble" else "byte"

    val at = resultUnits(spec)
    val resultWidth = width * at.size
    if (resultWidth > 32) throw ClimateEncodeException("Checksum result of $resultWidth bits is wider than 32 bits")
    val mask = if (resultWidth >= 32) U32 else (1L shl resultWidth) - 1

    val init = readNumber(spec, "init", false, mask) ?: 0L
    val xorout = readNumber(spec, "xorout", false, mask) ?: 0L
    val poly = readNumber(spec, "poly", kind == "crc", mask) ?: 0L
    val invert = readFlag(spec, "invert")
    val negate = readFlag(spec, "negate")
    val reflected = readFlag(spec, "reflect")
    if (kind != "crc" && (spec.values.containsKey("poly") || spec.values.containsKey("reflect"))) {
        throw ClimateEncodeException("Checksum \"poly\" and \"reflect\" are only for \"crc\"")
    }

    val bitorder = optionalString(spec, "bitorder", "Checksum \"bitorder\" must be \"lsb\" or \"msb\"")
    if (bitorder != null && bitorder != "lsb" && bitorder != "msb") {
        throw ClimateEncodeException("Checksum \"bitorder\" must be \"lsb\" or \"msb\"")
    }
    val msbFirst = bitorder == "msb"

    val bitsMessage = "Checksum \"bits\" must be two different symbols, e.g. \"01\""
    val bits = optionalString(spec, "bits", bitsMessage)
    if (bits != null && (bits.length != 2 || bits[0] == bits[1])) throw ClimateEncodeException(bitsMessage)
    val zero = bits?.get(0) ?: '0'
    val one = bits?.get(1) ?: '1'

    val restartMessage = "Checksum \"restart\" must be a string of symbols that are not bits"
    val restart = optionalString(spec, "restart", restartMessage)
    if (restart != null && (restart.contains(zero) || restart.contains(one))) {
        throw ClimateEncodeException(restartMessage)
    }

    val units = coveredUnits(spec)

    // Positions of the bit symbols in the code, without partial units before a restart.
    val positions = ArrayList<Int>()
    var fill = 0
    for (index in code.indices) {
        val symbol = code[index]
        if (symbol == zero || symbol == one) {
            positions.add(index)
            fill = (fill + 1) % width
        } else if (restart != null && restart.contains(symbol)) {
            repeat(fill) { positions.removeAt(positions.lastIndex) }
            fill = 0
        }
    }
    val unitCount = positions.size / width

    var last = 0
    at.forEachIndexed { k, unitAt ->
        last = maxOf(last, unitAt)
        if (unitAt in at.subList(0, k)) {
            throw ClimateEncodeException("Checksum writes $unitName $unitAt twice")
        }
        if (unitAt in units) {
            throw ClimateEncodeException("Checksum $unitName $unitAt is one of the ${unitName}s it covers")
        }
    }
    last = maxOf(last, units.maxOrNull() ?: 0)
    if (last >= unitCount) {
        throw ClimateEncodeException("Checksum uses $unitName $last, but the code has $unitCount ${unitName}s")
    }

    fun readUnit(index: Int): Long {
        var value = 0L
        for (i in 0 until width) {
            if (code[positions[index * width + i]] == one) {
                value = value or (1L shl (if (msbFirst) width - 1 - i else i))
            }
        }
        return value
    }

    var value = if (kind == "crc" && reflected) reflect(init, resultWidth) else init
    for (index in units) {
        val u = readUnit(index)
        when (kind) {
            "sum" -> value = (value + u) and U32
            "xor" -> value = value xor u
            "popcount" -> value = (value + java.lang.Long.bitCount(u).toLong()) and U32
            else -> value = crcUnit(value, u.toInt(), width, poly, resultWidth, reflected, mask)
        }
    }
    if (invert) value = value.inv() and U32
    if (negate) value = (-value) and U32
    value = (value xor xorout) and mask

    // "at" holds the result in the bit order: lsb first unit has the lowest bits.
    at.forEachIndexed { k, unitAt ->
        val shift = width * (if (msbFirst) at.size - 1 - k else k)
        val part = (value ushr shift) and ((1L shl width) - 1)
        for (i in 0 until width) {
            val bit = part and (1L shl (if (msbFirst) width - 1 - i else i))
            code[positions[unitAt * width + i]] = if (bit != 0L) one else zero
        }
    }
}

// Pulses (pulses.c)

private fun buildTimings(definitions: Map<Char, Pair<Long, Long>>, code: String): IntArray {
    val values = ArrayList<Long>()

    fun add(pulse: Boolean, duration: Long) {
        if (duration == 0L) return
        if (values.isEmpty() && !pulse) return // a space cannot come first
        if (values.isNotEmpty() && (values.size % 2 == 1) == pulse) {
            values[values.lastIndex] = values[values.lastIndex] + duration
            return
        }
        if (values.size >= MAX_PULSE_VALUES) {
            throw ClimateEncodeException("Code needs more than $MAX_PULSE_VALUES pulses and spaces")
        }
        values.add(duration)
    }

    for (symbol in code) {
        val definition = definitions[symbol]
            ?: throw ClimateEncodeException("Undefined symbol '$symbol'")
        add(true, definition.first)
        add(false, definition.second)
    }
    // The signal must end with a pulse.
    if (values.isNotEmpty() && values.size % 2 == 0) values.removeAt(values.lastIndex)
    if (values.isEmpty()) throw ClimateEncodeException("Nothing to transmit")
    return IntArray(values.size) { index ->
        val value = values[index]
        (if (index % 2 == 0) value else -value).toInt()
    }
}
