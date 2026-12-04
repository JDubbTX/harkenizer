package com.harkenizer.app.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarkenizerAutoCatalogTest {

    @Test
    fun buildAndParseRecordingMediaId_roundTripsPositiveIds() {
        val id = 42L
        val mediaId = AutoMediaCatalog.buildRecordingMediaId(id)
        assertEquals("recording:42", mediaId)
        assertEquals(42L, AutoMediaCatalog.parseRecordingId(mediaId))
    }

    @Test
    fun parseRecordingId_rejectsNonRecordingAndInvalidIds() {
        assertNull(AutoMediaCatalog.parseRecordingId(null))
        assertNull(AutoMediaCatalog.parseRecordingId(""))
        assertNull(AutoMediaCatalog.parseRecordingId(AutoMediaCatalog.MEDIA_ID_ROOT))
        assertNull(AutoMediaCatalog.parseRecordingId(AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING))
        assertNull(AutoMediaCatalog.parseRecordingId(AutoMediaCatalog.MEDIA_ID_TALK_GEMINI))
        assertNull(AutoMediaCatalog.parseRecordingId("recording:abc"))
        assertNull(AutoMediaCatalog.parseRecordingId("recording:0"))
        assertNull(AutoMediaCatalog.parseRecordingId("recording:-3"))
    }

    @Test
    fun vehicleRecordingConstants_areConfigured() {
        assertTrue(AutoMediaCatalog.MEDIA_ID_TOGGLE_RECORDING.isNotBlank())
        assertTrue(AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING.endsWith("ACTION_TOGGLE_VEHICLE_RECORDING"))
        assertTrue(AutoMediaCatalog.ACTION_TOGGLE_GEMINI_LIVE.endsWith("ACTION_TOGGLE_GEMINI_LIVE"))
        assertNotEquals(
            AutoMediaCatalog.ACTION_TOGGLE_VEHICLE_RECORDING,
            AutoMediaCatalog.ACTION_TOGGLE_GEMINI_LIVE
        )
    }

    @Test
    fun isAndroidAutoClientPackage_identifiesCarHostsAndRejectsOthers() {
        assertTrue(HarkenizerAutoService.isAndroidAutoClientPackage("com.google.android.projection.gearhead"))
        assertTrue(HarkenizerAutoService.isAndroidAutoClientPackage("com.android.car"))
        assertTrue(HarkenizerAutoService.isAndroidAutoClientPackage("com.google.android.apps.automotive"))
        assertTrue(HarkenizerAutoService.isAndroidAutoClientPackage("com.example.gearhead.test"))
        assertFalse(HarkenizerAutoService.isAndroidAutoClientPackage(null))
        assertFalse(HarkenizerAutoService.isAndroidAutoClientPackage(""))
        assertFalse(HarkenizerAutoService.isAndroidAutoClientPackage("com.harkenizer.app"))
        assertFalse(HarkenizerAutoService.isAndroidAutoClientPackage("com.spotify.music"))
    }
}
