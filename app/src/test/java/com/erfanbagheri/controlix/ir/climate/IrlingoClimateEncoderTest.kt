package com.erfanbagheri.controlix.ir.climate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Replays every climate test vector bundled by
 * src/main/python/import_irlingo_climate.py. The expected timings digests
 * were produced by irlingo's own Python encoder, independently of this port.
 */
class IrlingoClimateEncoderTest {

    private val root: JsonValue.Obj by lazy {
        val text = javaClass.getResourceAsStream("/irlingo_climate_tests.json")
            ?.use { it.readBytes().decodeToString() }
            ?: error("missing irlingo_climate_tests.json test fixture")
        ClimateJson.parse(text) as JsonValue.Obj
    }

    private val remotes: JsonValue.Obj
        get() = root.values["remotes"] as JsonValue.Obj

    @Test
    fun fixtureCoversEveryClimateRemoteAndVector() {
        val source = root.values["source"] as JsonValue.Obj
        assertEquals("irlingo", (source.values["project"] as JsonValue.Str).value)
        assertEquals(85, remotes.values.size)
        var vectors = 0
        for ((id, raw) in remotes.values) {
            val remote = raw as JsonValue.Obj
            assertTrue("$id has a description", (remote.values["description"] as? JsonValue.Str)?.value?.isNotBlank() == true)
            val tests = remote.values["tests"] as? JsonValue.Arr
            assertNotNull("$id has test vectors", tests)
            vectors += tests!!.values.size
        }
        assertEquals(2564, vectors)
    }

    @Test
    fun everyVectorEncodesToTheSameCodeAndTimings() {
        var checkedRemotes = 0
        var checkedVectors = 0
        for ((id, raw) in remotes.values) {
            val definition = raw as JsonValue.Obj
            val remote = ClimateRemote.fromValue(id, definition)
            assertTrue("$id has a carrier", remote.frequency > 0)
            assertTrue("$id has mode", remote.hasFeature("mode", "COOL") || remote.hasFeature("mode", "HEAT") || remote.featureValues("mode").isNotEmpty())
            assertFalse("$id has symbols", remote.symbols.isEmpty())
            val tests = (definition.values["tests"] as JsonValue.Arr).values
            checkedRemotes++
            tests.forEachIndexed { index, testRaw ->
                val test = testRaw as JsonValue.Obj
                val requested = (test.values["features"] as? JsonValue.Obj)?.values
                    ?.mapValues { (it.value as JsonValue.Str).value }
                    ?: emptyMap()
                val outcome = (test.values["outcome"] as JsonValue.Str).value
                val expectedPulseCount = (test.values["pulseCount"] as JsonValue.Num).value.toInt()
                val expectedDigest = (test.values["timingsSha256"] as JsonValue.Str).value
                val label = "$id vector $index (${(test.values["description"] as? JsonValue.Str)?.value ?: ""})"

                assertEquals(label, outcome, remote.encode(requested))
                val frame = remote.frame(requested)
                assertEquals(label, outcome, frame.code)
                assertEquals(label, remote.frequency, frame.carrierHz)
                assertEquals(label, expectedPulseCount, frame.timings.size)
                assertEquals(label, expectedDigest, sha256(frame.timings))

                val pattern = frame.pattern
                assertEquals(label, frame.timings.size, pattern.size)
                assertTrue(label + " pattern must be non-empty", pattern.isNotEmpty())
                assertTrue(label + " pattern must start and end with a mark", pattern.size % 2 == 1)
                pattern.forEach { assertTrue(label + " zero duration", it > 0) }
                frame.timings.forEachIndexed { i, t ->
                    if (i % 2 == 0) assertTrue(label + " mark $i must be positive", t > 0)
                    else assertTrue(label + " space $i must be negative", t < 0)
                }
                checkedVectors++
            }
        }
        assertEquals(85, checkedRemotes)
        assertEquals(2564, checkedVectors)
    }

    @Test
    fun bundledRuntimeAssetsLoadAndEncode() {
        val dir = File("src/main/assets/irlingo_climate")
        assertTrue("runtime assets missing at ${dir.absolutePath}", dir.isDirectory)
        val catalog = ClimateCatalog { path -> File(dir, path).readText() }
        assertEquals(85, catalog.remotes.size)
        assertTrue(File(dir, "LICENSE").isFile)
        assertTrue(File(dir, "NOTICE.md").isFile)

        val id = "panasonic/hvac_panasonic"
        val info = catalog.info(id)
        assertNotNull(info)
        assertTrue(info!!.description.isNotBlank())
        val remote = catalog.load(id)
        assertNotNull(remote)
        assertTrue(remote!!.hasFeature("mode", "COOL"))
        assertTrue(remote.featureValues("temperature").isNotEmpty())
        val frame = remote.frame(mapOf("mode" to "COOL", "temperature" to "22"))
        assertTrue(frame.code.contains('1'))
        assertTrue(frame.timings.isNotEmpty())
        assertTrue(frame.pattern.isNotEmpty())
        assertEquals(36700, frame.carrierHz)
    }

    @Test
    fun toggleSelectsAlternateOverlay() {
        val json = """
            {
              "description": "synthetic toggle remote",
              "frequency": 38000,
              "symboldefinitions": {
                "H": {"mark": 9000, "space": 4500},
                "0": {"mark": 560, "space": 560},
                "1": {"mark": 560, "space": 1690},
                "-": {"mark": 0, "space": 0}
              },
              "template": "H-0-0",
              "features": {"power": {"ON": "  1", "OFF": "  0"}},
              "toggle": {"power": {"ON": "  0"}}
            }
        """.trimIndent()
        val remote = ClimateRemote.parse("test/toggle", json)
        assertTrue(remote.hasToggle)
        assertEquals("H-1-0", remote.encode(mapOf("power" to "ON")))
        assertEquals("H-0-0", remote.encode(mapOf("power" to "ON"), toggled = true))
        // A toggle entry only applies to the value it names.
        assertEquals("H-0-0", remote.encode(mapOf("power" to "OFF"), toggled = true))
    }

    @Test
    fun encodeRejectsUndefinedSymbols() {
        val json = """
            {
              "frequency": 38000,
              "symboldefinitions": {"H": {"mark": 9000, "space": 4500}},
              "template": "H?",
              "features": {"mode": {"COOL": " "}}
            }
        """.trimIndent()
        val remote = ClimateRemote.parse("test/bad", json)
        try {
            remote.frame(mapOf("mode" to "COOL"))
            fail("undefined symbol must not transmit")
        } catch (expected: ClimateEncodeException) {
            assertTrue(expected.message!!.contains("Undefined symbol"))
        }
    }

    private fun sha256(timings: IntArray): String {
        val bytes = timings.joinToString(",").toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }
}
