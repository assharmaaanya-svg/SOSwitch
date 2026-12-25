package com.soswitch.app

import com.soswitch.app.instrumentation.HeartbeatRecord
import com.soswitch.app.instrumentation.HeartbeatSchema
import com.soswitch.app.instrumentation.SampleIntervalStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// the key property is that a missing measurement can be told apart from false or zero,
// which experiment 006 could not express
class HeartbeatSchemaTest {

    // missing is neither zero nor false

    @Test
    fun anUnavailableBooleanIsAnEmptyFieldNotZero() {
        assertEquals("", HeartbeatSchema.flag(null))
        assertEquals("0", HeartbeatSchema.flag(false))
        assertEquals("1", HeartbeatSchema.flag(true))
    }

    @Test
    fun anUnavailableNumberIsAnEmptyFieldNotZero() {
        assertEquals("", HeartbeatSchema.number(null as Long?))
        assertEquals("", HeartbeatSchema.number(null as Int?))
        assertEquals("0", HeartbeatSchema.number(0L))
        assertEquals("0", HeartbeatSchema.number(0))
    }

    @Test
    fun unknownIsDistinctFromBothFalseAndZero() {
        val unknown = HeartbeatSchema.flag(null)
        assertTrue("unknown must not read as false", unknown != HeartbeatSchema.flag(false))
        assertTrue("unknown must not read as zero", unknown != HeartbeatSchema.number(0L))

        // false and zero share the encoding 0, which is fine because they never appear in the
        // same column. what matters is that neither looks like not measured
        assertEquals("0", HeartbeatSchema.flag(false))
        assertEquals("0", HeartbeatSchema.number(0L))
    }

    // csv safety

    @Test
    fun commasAndNewlinesAreStrippedSoColumnsCannotShift() {
        assertEquals("abcdef", HeartbeatSchema.field("abc,def"))
        assertEquals("abdef", HeartbeatSchema.field("ab\ndef"))
        assertEquals("abdef", HeartbeatSchema.field("ab\r\ndef"))
        assertEquals("abdef", HeartbeatSchema.field("ab\"def"))
    }

    @Test
    fun aNullStringFieldIsEmptyNotTheWordNull() {
        assertEquals("", HeartbeatSchema.field(null))
    }

    // experiment label

    @Test
    fun aLabelIsReducedToCharactersThatCannotDisturbTheCsv() {
        assertEquals("exp007test", HeartbeatSchema.sanitiseLabel("exp 007, test\n"))
        assertEquals("exp008-lock_on", HeartbeatSchema.sanitiseLabel("exp008-lock_on"))
    }

    @Test
    fun anAbsentOrEmptyLabelBecomesUnlabelledRatherThanBlank() {
        assertEquals("unlabelled", HeartbeatSchema.sanitiseLabel(null))
        assertEquals("unlabelled", HeartbeatSchema.sanitiseLabel(""))
        assertEquals("unlabelled", HeartbeatSchema.sanitiseLabel(",,,"))
    }

    @Test
    fun aLabelIsBounded() {
        val long = "x".repeat(200)
        assertEquals(HeartbeatSchema.MAX_LABEL_LENGTH,
            HeartbeatSchema.sanitiseLabel(long).length)
    }

    // boot identifier

    @Test
    fun theBootIdentifierIsBootWallTimeQuantisedToTheSecond() {
        // 5 000 000 ms after boot at 1 700 000 000 000 means it booted at 1 699 995 000 000
        assertEquals(
            1_699_995_000L,
            HeartbeatSchema.bootIdentifier(1_700_000_000_000L, 5_000_000L)
        )
    }

    @Test
    fun theBootIdentifierIsStableAsBothClocksAdvanceTogether() {
        val first = HeartbeatSchema.bootIdentifier(1_700_000_000_000L, 5_000_000L)
        val later = HeartbeatSchema.bootIdentifier(1_700_000_060_000L, 5_060_000L)
        assertEquals(first, later)
    }

    @Test
    fun theBootIdentifierChangesAfterAReboot() {
        val before = HeartbeatSchema.bootIdentifier(1_700_000_000_000L, 5_000_000L)
        // after a reboot the wall clock moves on while monotonic time starts again near zero
        val after = HeartbeatSchema.bootIdentifier(1_700_000_100_000L, 1_000L)
        assertTrue("a reboot must change the identifier", before != after)
    }

    @Test
    fun theBootIdentifierDoesNotCrashOnClocksBeforeTheEpoch() {
        // floorDiv keeps a negative difference rounding down
        assertEquals(-2L, HeartbeatSchema.bootIdentifier(-1_500L, 0L, 1000L))
    }

    // heartbeat scheduling delay

    @Test
    fun theFirstHeartbeatHasNoExpectedTimeSoItsDelayIsUnmeasured() {
        assertNull(HeartbeatSchema.schedulingDelayMs(null, 12_345L))
    }

    @Test
    fun aLateHeartbeatReportsHowLateItWas() {
        assertEquals(500L, HeartbeatSchema.schedulingDelayMs(1_000L, 1_500L))
    }

    @Test
    fun anApparentlyEarlyHeartbeatIsClampedToZeroRatherThanReportedNegative() {
        assertEquals(0L, HeartbeatSchema.schedulingDelayMs(1_000L, 900L))
    }

    @Test
    fun aDozeSizedDelayIsReportedInFullAndNotTruncated() {
        // the 673.743 s gap from experiment 003 as a scheduling delay
        assertEquals(
            613_743L,
            HeartbeatSchema.schedulingDelayMs(60_000L, 673_743L)
        )
    }

    // header and row must agree

    @Test
    fun aDelayModeConstantIsNotAMicrosecondPeriod() {
        // the v3 defect stays fixed because SENSOR_DELAY_GAME is the mode constant 1
        assertEquals(20_000, HeartbeatSchema.requestedDelayMicroseconds(1))
        assertEquals(0, HeartbeatSchema.requestedDelayMicroseconds(0))
        assertEquals(66_667, HeartbeatSchema.requestedDelayMicroseconds(2))
        assertEquals(200_000, HeartbeatSchema.requestedDelayMicroseconds(3))
    }

    @Test
    fun anUnrecognisedDelayModeHasNoInventedPeriod() {
        assertNull(HeartbeatSchema.requestedDelayMicroseconds(99))
        assertNull(HeartbeatSchema.requestedDelayMicroseconds(-1))
    }

    @Test
    fun theRowCarriesBothTheModeAndItsPeriodSeparately() {
        val fields = sampleRecord().toCsvRow().split(",")
        fun at(name: String) = fields[HeartbeatSchema.HEARTBEAT_COLUMNS.indexOf(name)]
        assertEquals("1", at("requested_delay_mode"))
        assertEquals("20000", at("requested_delay_us"))
        assertEquals("4", at("schema_version"))
    }

    @Test
    fun theHeaderNamesAreUnique() {
        val columns = HeartbeatSchema.HEARTBEAT_COLUMNS
        assertEquals(columns.size, columns.toSet().size)
    }

    @Test
    fun schemaVersionIsTheFirstColumnSoAReaderCanBranchImmediately() {
        assertEquals("schema_version", HeartbeatSchema.HEARTBEAT_COLUMNS.first())
    }

    @Test
    fun aRowHasExactlyAsManyFieldsAsTheHeaderHasColumns() {
        assertEquals(
            HeartbeatSchema.HEARTBEAT_COLUMNS.size,
            sampleRecord().toFields().size
        )
    }

    @Test
    fun aRowWithEveryOptionalValueMissingStillHasFullArity() {
        val sparse = sampleRecord().copy(
            appVersion = null, bootId = null, expectedAtMs = null, delayMs = null,
            lockRequested = null, lockHeld = null, lockAcquiredAtMs = null,
            lockReleasedAtMs = null, screenOn = null, charging = null, batteryPct = null,
            powerSave = null, deviceIdle = null, ignoringBatteryOptimisations = null,
            requestedDelayMode = null, intervals = SampleIntervalStats.NOT_MEASURED
        )
        val fields = sparse.toFields()
        assertEquals(HeartbeatSchema.HEARTBEAT_COLUMNS.size, fields.size)
        // the dual clock and the counters are always measured
        assertEquals("1", fields[HeartbeatSchema.HEARTBEAT_COLUMNS.indexOf("heartbeat")])
        assertEquals("0", fields[HeartbeatSchema.HEARTBEAT_COLUMNS.indexOf("sleep_ms")])
    }

    @Test
    fun theTransitionHeaderNamesAreUniqueAndVersioned() {
        val columns = HeartbeatSchema.TRANSITION_COLUMNS
        assertEquals(columns.size, columns.toSet().size)
        assertEquals("schema_version", columns.first())
    }

    @Test
    fun aRowIsParseableByColumnPositionAndCarriesItsValues() {
        val fields = sampleRecord().toCsvRow().split(",")
        fun at(name: String) = fields[HeartbeatSchema.HEARTBEAT_COLUMNS.indexOf(name)]

        assertEquals("4", at("schema_version"))
        assertEquals("exp008-lock_on", at("session_label"))
        assertEquals("1", at("lock_requested"))
        assertEquals("1", at("lock_held"))
        assertEquals("0", at("screen_on"))
        assertEquals("0", at("charging"))
        assertEquals("97", at("battery_pct"))
        assertEquals("", at("device_idle"))
        assertEquals("11111111", at("sensor_dt_median_ns"))
    }

    @Test
    fun aLabelContainingACommaCannotShiftLaterColumns() {
        val fields = sampleRecord()
            .copy(sessionLabel = HeartbeatSchema.sanitiseLabel("exp,007"))
            .toCsvRow()
            .split(",")
        assertEquals(HeartbeatSchema.HEARTBEAT_COLUMNS.size, fields.size)
        assertEquals("exp007", fields[HeartbeatSchema.HEARTBEAT_COLUMNS.indexOf("session_label")])
    }

    private fun sampleRecord() = HeartbeatRecord(
        sessionId = "11111111-2222-3333-4444-555555555555",
        sessionLabel = "exp008-lock_on",
        appVersion = "1.0-1",
        bootId = 1_699_995_000L,
        wallTimestamp = "2026-12-13T06:01:00.001Z",
        heartbeat = 1,
        uptimeSeconds = 60L,
        elapsedMs = 60_012L,
        awakeMs = 60_012L,
        sleepMs = 0L,
        expectedAtMs = 60_000L,
        actualAtMs = 60_012L,
        delayMs = 12L,
        lockRequested = true,
        lockHeld = true,
        lockAcquiredAtMs = 8L,
        lockReleasedAtMs = null,
        screenOn = false,
        charging = false,
        batteryPct = 97,
        powerSave = false,
        deviceIdle = null,
        ignoringBatteryOptimisations = false,
        requestedDelayMode = 1,
        motionSamples = 3_050L,
        sensorEvents = 3_050,
        intervals = SampleIntervalStats(
            count = 3_049, minNs = 9_000_000L, medianNs = 11_111_111L,
            p95Ns = 12_000_000L, maxNs = 40_000_000L, retained = 3_049, truncated = false
        ),
        outOfOrder = 0
    )
}

// an unconfigured run must reproduce the earlier experiments and not silently become a
// control run
class ExperimentConfigTest {

    @Test
    fun anUnconfiguredRunRequestsTheWakeLockJustLikeExperiments004Onward() {
        val config = com.soswitch.app.instrumentation.ExperimentConfig.of(null, null)
        assertTrue("absent config must NOT silently become the control arm",
            config.wakeLockEnabled)
        assertEquals("unlabelled", config.label)
    }

    @Test
    fun theControlArmIsSelectedOnlyWhenExplicitlyRequested() {
        val control = com.soswitch.app.instrumentation.ExperimentConfig
            .of("exp007-lock_off", false)
        assertEquals("exp007-lock_off", control.label)
        assertEquals(false, control.wakeLockEnabled)
    }

    @Test
    fun theInterventionArmIsTheSameApkWithTheOppositeFlag() {
        val intervention = com.soswitch.app.instrumentation.ExperimentConfig
            .of("exp008-lock_on", true)
        assertEquals("exp008-lock_on", intervention.label)
        assertTrue(intervention.wakeLockEnabled)
    }

    @Test
    fun aLabelSuppliedForAnArmIsStillSanitised() {
        val config = com.soswitch.app.instrumentation.ExperimentConfig
            .of("exp 007, lock off\n", false)
        assertEquals("exp007lockoff", config.label)
    }

    @Test
    fun rawRecordingIsOffUnlessExplicitlyRequested() {
        val plain = com.soswitch.app.instrumentation.ExperimentConfig.of("x", true)
        assertEquals(false, plain.x1Record)
        val absent = com.soswitch.app.instrumentation.ExperimentConfig.of("x", true, null, null)
        assertEquals(false, absent.x1Record)
        val on = com.soswitch.app.instrumentation.ExperimentConfig
            .of("x1-pilot", true, true, "c".repeat(900))
        assertTrue(on.x1Record)
        assertEquals(500, on.x1Conditions!!.length)
    }
}
