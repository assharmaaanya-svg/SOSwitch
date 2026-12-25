package com.soswitch.app.instrumentation.x1

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class X1EncoderTest {

    private fun encoder(
        out: ByteArrayOutputStream,
        blockRecords: Int = 32,
        maxBytes: Long = 10_000_000,
        header: String = "{}"
    ) = X1Encoder(header, blockRecords, maxBytes) { out.write(it) }

    private fun steady(e: X1Encoder, n: Int) {
        repeat(n) { i ->
            e.add(1_000_000_000L + i * 20_000_000L, 1_004_000_000L + i * 20_000_000L, 0f, 9.80665f, 0f)
        }
    }

    // these are the events tools/analyse_x1.py writes into the golden file, rebuilt here from
    // the same description so the two writers are checked against each other byte for byte
    private fun goldenRecords(): List<X1Record> {
        val out = ArrayList<X1Record>()
        var t = 1_000_000_000L
        for (i in 0 until 100) {
            when {
                i == 50 -> t += 300_000_000L
                i == 70 -> {}
                i == 80 -> t -= 10_000_000L
                i > 0 -> t += 20_000_000L
            }
            var arrival = t + 5_000_000L + (i % 4) * 1_000_000L
            if (i in 90..92) arrival = 2_900_000_000L + 600_000_000L + i
            out.add(
                X1Record(
                    t, arrival,
                    (i % 7) * 0.25f - 0.75f,
                    if (i != 60) 9.80665f else 78.4532f,
                    -(i % 3) * 0.5f
                )
            )
        }
        return out
    }

    private val goldenHeader =
        "{\"format\":\"soswitch-x1\",\"format_version\":1,\"session_id\":\"golden\"," +
            "\"session_label\":\"x1-golden\",\"sensor_max_range_ms2\":78.4532}"

    @Test
    fun matchesThePythonWriterByteForByte() {
        val out = ByteArrayOutputStream()
        val e = encoder(out, header = goldenHeader)
        e.begin()
        for (r in goldenRecords()) e.add(r.sensorTimestampNs, r.arrivalElapsedNs, r.x, r.y, r.z)
        e.finish()
        val golden = javaClass.getResourceAsStream("/x1/golden.bin")!!.readBytes()
        assertArrayEquals(golden, out.toByteArray())
    }

    @Test
    fun readsTheGoldenFileBackCompletely() {
        val golden = javaClass.getResourceAsStream("/x1/golden.bin")!!.readBytes()
        val file = X1Reader.read(golden)
        assertEquals(X1Integrity.COMPLETE, file.integrity)
        assertEquals(goldenRecords(), file.records)
        assertEquals(4, file.blocks)
        assertEquals(X1EndReason.STOPPED, file.endReason)
        assertEquals(goldenHeader, file.headerJson)
    }

    @Test
    fun partialFinalBlockIsWrittenOnFinish() {
        val out = ByteArrayOutputStream()
        val e = encoder(out)
        e.begin()
        steady(e, 70)
        e.finish()
        val file = X1Reader.read(out.toByteArray())
        assertEquals(X1Integrity.COMPLETE, file.integrity)
        assertEquals(3, file.blocks)
        assertEquals(70, file.records.size)
        assertEquals(out.size().toLong(), e.bytesEmitted)
    }

    @Test
    fun aFileWithoutFooterIsTruncatedAndKeepsWholeBlocks() {
        val out = ByteArrayOutputStream()
        val e = encoder(out)
        e.begin()
        steady(e, 70)
        val file = X1Reader.read(out.toByteArray())
        assertEquals(X1Integrity.TRUNCATED, file.integrity)
        assertEquals(64, file.records.size)
    }

    @Test
    fun aFileCutInsideABlockKeepsOnlyVerifiedBlocks() {
        val out = ByteArrayOutputStream()
        val e = encoder(out)
        e.begin()
        steady(e, 64)
        val bytes = out.toByteArray()
        val file = X1Reader.read(bytes.copyOf(bytes.size - 100))
        assertEquals(X1Integrity.TRUNCATED, file.integrity)
        assertEquals(32, file.records.size)
    }

    @Test
    fun oneChangedByteMakesTheFileCorrupt() {
        val out = ByteArrayOutputStream()
        val e = encoder(out)
        e.begin()
        steady(e, 64)
        e.finish()
        val bytes = out.toByteArray()
        bytes[40] = (bytes[40].toInt() xor 1).toByte()
        val file = X1Reader.read(bytes)
        assertEquals(X1Integrity.CORRUPT, file.integrity)
        assertTrue(file.records.isEmpty())
    }

    @Test
    fun anotherFilesHeaderBreaksTheChain() {
        fun make(h: String): ByteArray {
            val out = ByteArrayOutputStream()
            val e = encoder(out, header = h)
            e.begin(); steady(e, 10); e.finish()
            return out.toByteArray()
        }
        val one = make("{\"s\":1}")
        val two = make("{\"s\":2}")
        val spliced = two.copyOfRange(0, 21) + one.copyOfRange(21, one.size)
        assertEquals(X1Integrity.CORRUPT, X1Reader.read(spliced).integrity)
    }

    @Test
    fun theCapStopsBeforeTheLimitAndStillEndsWithAFooter() {
        val out = ByteArrayOutputStream()
        val headerBytes = X1Format.encodeFileHeader("{}").size
        val limit = headerBytes + 2L * X1Format.blockBytes(32) + X1Format.FOOTER_BYTES
        val e = encoder(out, maxBytes = limit)
        e.begin()
        steady(e, 100)
        assertTrue(e.capped)
        assertEquals(64, e.recordsWritten)
        assertEquals(36, e.recordsRefused)
        e.finish()
        assertTrue(out.size() <= limit)
        val file = X1Reader.read(out.toByteArray())
        assertEquals(X1Integrity.COMPLETE, file.integrity)
        assertEquals(X1EndReason.SIZE_CAP_REACHED, file.endReason)
        assertEquals(36L, file.recordsRefused)
    }

    @Test
    fun eventsAfterFinishAreRefusedAndFinishIsIdempotent() {
        val out = ByteArrayOutputStream()
        val e = encoder(out)
        e.begin()
        steady(e, 3)
        e.finish()
        val size = out.size()
        assertFalse(e.add(1, 2, 0f, 0f, 0f))
        e.finish()
        assertEquals(size, out.size())
        assertEquals(1, e.recordsRefused)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aCapTooSmallForOneBlockIsRejected() {
        X1Encoder("{}", 32, maxBytes = 100) {}
    }

    @Test(expected = IllegalStateException::class)
    fun addingBeforeBeginIsAnError() {
        X1Encoder("{}", 32, maxBytes = 10_000_000) {}.add(1, 1, 0f, 0f, 0f)
    }

    @Test
    fun notAnX1FileIsCorrupt() {
        assertEquals(X1Integrity.CORRUPT, X1Reader.read(ByteArray(3)).integrity)
        assertEquals(X1Integrity.CORRUPT, X1Reader.read("hello world, not x1".toByteArray()).integrity)
    }

    @Test
    fun headerJsonUsesNullForUnknownAndEscapesText() {
        val h = X1Header(
            sessionId = "s", sessionLabel = "x1-pilot", appVersion = null,
            deviceManufacturer = "realme", deviceModel = "RMX3686", androidSdk = 35,
            sensorName = "acc \"main\"", sensorVendor = null, sensorMaxRangeMs2 = Float.NaN,
            sensorResolutionMs2 = 0.0023956299f, sensorMinDelayUs = 2500, sensorMaxDelayUs = null,
            sensorFifoMaxEventCount = 0, requestedDelayMode = 1, requestedDelayUs = 20000,
            conditions = "table\nstill", startedElapsedNs = 5L, startedWallUtc = null,
            blockRecords = 1024, maxBytes = 1L
        )
        val json = h.toJson()
        assertTrue(json.startsWith("{\"format\":\"soswitch-x1\",\"format_version\":1,"))
        assertTrue(json.contains("\"app_version\":null"))
        assertTrue(json.contains("\"sensor_name\":\"acc \\\"main\\\"\""))
        assertTrue(json.contains("\"sensor_max_range_ms2\":null"))
        assertTrue(json.contains("\"conditions\":\"table\\nstill\""))
        assertTrue(json.contains("\"sensor_fifo_max_event_count\":0"))
        assertNull(X1EndReason.of(9))
    }
}
