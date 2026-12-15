package com.soswitch.app.incident

import org.junit.Assert.assertEquals
import org.junit.Test

class EvidenceCodecTest {
    @Test
    fun evidenceReadsBackExactly() {
        val items = listOf(EvidenceSummary("accelerometer", "IMPACT", 2.0, 0.0),
            EvidenceSummary("stillness", "IMMOBILITY", -0.125, 45.5))
        assertEquals(items, EvidenceCodec.decode(EvidenceCodec.encode(items)))
        assertEquals(emptyList<EvidenceSummary>(), EvidenceCodec.decode(""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNameThatCouldBreakTheFormatIsRefusedOnWrite() {
        EvidenceCodec.encode(listOf(EvidenceSummary("bad\tname", "IMPACT", 1.0, 0.0)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aDamagedLineIsReportedNotGuessed() {
        EvidenceCodec.decode("accelerometer\tIMPACT\t2.0")
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNonFiniteNumberIsRefusedOnRead() {
        EvidenceCodec.decode("accelerometer\tIMPACT\tNaN\t0.0")
    }

    @Test
    fun theIncidentKeyMatchesTheBackendDerivation() {
        // the same value backend/functions/src/ids.ts gives for incidentId("dev_demo", 1)
        assertEquals("i_833919bed28f6054e416b18fec64431a0971f02b", ReportBuilder.incidentKey("dev_demo", 1))
    }
}
