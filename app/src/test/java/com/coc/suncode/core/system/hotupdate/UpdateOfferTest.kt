package com.coc.suncode.core.system.hotupdate

import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateOfferTest {
    private fun offer(minimum: Long = 0, kind: String = "jar", name: String = "encrypted_8.jar", size: Long = 256): UpdateOffer {
        val json = """{"kind":"$kind","version":8,"minimum":$minimum,"fileName":"$name","size":$size,"sha256":"...","signature":"..."}"""
        return UpdateOffer.parse(kind, JsonParser.parseString(json).asJsonObject)
    }

    @Test fun optionalUpdatesRespectStartupModeAndRunningVersion() {
        val candidate = offer()
        assertFalse(candidate.needed(1, "0", true))
        assertFalse(candidate.needed(1, "1", false))
        assertTrue(candidate.needed(1, "1", true))
        assertTrue(candidate.needed(1, "2", false))
        assertFalse(candidate.needed(8, "2", true))
        assertFalse(candidate.needed(9, "2", true))
    }

    @Test fun mandatoryFloorAppliesBeforeConfigurationLoads() {
        val candidate = offer(6, "apk", "sun_8.apk")
        assertTrue(candidate.needed(5, null, false))
        assertTrue(candidate.needed(5, "0", false))
        assertFalse(candidate.needed(6, "0", false))
    }

    @Test fun rejectsMismatchedAndOversizedArtifacts() {
        assertTrue(runCatching { offer(9) }.isFailure)
        assertTrue(runCatching { offer(name = "encrypted_9.jar") }.isFailure)
        assertTrue(runCatching { offer(kind = "apk") }.isFailure)
        assertTrue(runCatching { offer(size = 64L * 1024 * 1024 + 1) }.isFailure)
        assertTrue(runCatching { offer(kind = "apk", name = "sun_8.apk", size = 256L * 1024 * 1024 + 1) }.isFailure)
    }
}
