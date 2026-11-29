package com.harkenizer.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceAudioUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesAndExtractsWavClipAccurately() {
        val srcFile = File(tempFolder.root, "source.wav")
        // 10 seconds @ 16kHz mono
        val pcm = ShortArray(16_000 * 10) { i -> ((i % 200) * 50).toShort() }
        val writtenSec = VoiceAudioUtils.writePcm16ToWav(pcm, srcFile, 16_000)
        assertEquals(10, writtenSec)
        assertEquals(10.0, VoiceAudioUtils.getAudioDurationSeconds(srcFile), 0.05)

        val clipFile = File(tempFolder.root, "clip.wav")
        val clipRes = VoiceAudioUtils.extractClipToWav(srcFile, startSec = 2.0, endSec = 7.0, outFile = clipFile)
        assertTrue(clipRes.isSuccess)
        assertEquals(5, clipRes.getOrThrow())
        assertEquals(5.0, VoiceAudioUtils.getAudioDurationSeconds(clipFile), 0.1)
    }

    @Test
    fun renamesSpeakerTurnsWithoutTouchingOtherSpeakers() {
        val script = """
            Speaker 1: Hey, did you check the calendar?
            Speaker 2: Yes, our meeting is at 2 PM.
            Speaker 1: Great, thanks!
        """.trimIndent()

        val updated = VoiceAudioUtils.renameSpeakerInTranscript(script, "Speaker 2", "Sarah")
        assertTrue(updated.contains("Sarah: Yes, our meeting is at 2 PM."))
        assertTrue(updated.contains("Speaker 1: Hey, did you check the calendar?"))
        assertFalse(updated.contains("Speaker 2:"))
    }

    @Test
    fun identifiesGenericAndUnrecognizedSpeakerLabels() {
        val known = setOf("John", "Sarah")
        assertTrue(VoiceAudioUtils.isGenericSpeakerLabel("Speaker 1"))
        assertTrue(VoiceAudioUtils.isGenericSpeakerLabel("Speaker 2"))
        assertTrue(VoiceAudioUtils.isUnrecognizedSpeakerLabel("Speaker 1", known))
        assertFalse(VoiceAudioUtils.isUnrecognizedSpeakerLabel("John", known))
        assertFalse(VoiceAudioUtils.isUnrecognizedSpeakerLabel("Gemini", known))
        assertFalse(VoiceAudioUtils.isUnrecognizedSpeakerLabel("You", known))
    }
}
