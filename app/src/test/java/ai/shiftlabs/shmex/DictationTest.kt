package ai.shiftlabs.shmex

import ai.shiftlabs.shmex.audio.Recording
import ai.shiftlabs.shmex.core.LanguageMode
import ai.shiftlabs.shmex.service.InputTarget
import ai.shiftlabs.shmex.service.allowHint
import ai.shiftlabs.shmex.transcription.OpenAiEngine
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DictationTest {
    private val original = InputTarget("example.notes", 0, 1, 42L)

    @Test fun unchangedFieldAcceptsTheResult() = assertTrue(original.accepts(original.copy()))
    @Test fun closedFieldRejectsTheResult() = assertFalse(original.accepts(null))
    @Test fun newSessionWithReusedIdRejectsTheResult() = assertFalse(original.accepts(original.copy(session = 43)))
    @Test fun differentFieldRejectsTheResult() = assertFalse(original.accepts(original.copy(field = 7)))
    @Test fun differentAppRejectsTheResult() = assertFalse(original.accepts(original.copy(app = "example.mail")))
    @Test fun changedInputTypeRejectsTheResult() = assertFalse(original.accepts(original.copy(type = 129)))

    @Test fun hintsRequireConsentAndANonPrivateField() {
        assertFalse(allowHint(false, false))
        assertFalse(allowHint(false, true))
        assertFalse(allowHint(true, true))
        assertTrue(allowHint(true, false))
    }

    @Test fun repeatedPromptIgnoresSpacingCaseAndPunctuation() {
        assertTrue(OpenAiEngine.isEchoOf("Blue bicycle!", "A blue bicycle is here."))
    }

    @Test fun hebrewPromptEchoIsRecognised() {
        assertTrue(OpenAiEngine.isEchoOf("בוקר טוב לכולם", "בוקר טוב, לכולם!"))
    }

    @Test fun newSpeechAndShortRepliesAreNotEchoes() {
        assertFalse(OpenAiEngine.isEchoOf("Yes", "Yes please"))
        assertFalse(OpenAiEngine.isEchoOf("The red bicycle", "The blue bicycle"))
    }

    @Test fun bothLanguagesGoOnlyToTheModelThatTakesAList() {
        val both = LanguageMode.HEBREW_ENGLISH
        assertEquals(listOf("languages[]" to "he", "languages[]" to "en"), OpenAiEngine.languageFields("gpt-transcribe", both))
        assertTrue(OpenAiEngine.languageFields("gpt-4o-transcribe", both).isEmpty())
        assertEquals(listOf("language" to "he"), OpenAiEngine.languageFields("gpt-4o-transcribe", LanguageMode.HEBREW))
        assertTrue(OpenAiEngine.languageFields("gpt-transcribe", LanguageMode.AUTO).isEmpty())
    }

    @Test fun waveHeaderMatchesOneSecondOfMonoAudio() {
        val samples = ByteArray(32000) { it.toByte() }
        val recording = Recording(samples, 0)
        val wav = recording.toWav()
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1000L, recording.millis)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(wav.size - 8, header.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(1, header.getShort(22).toInt())
        assertEquals(16000, header.getInt(24))
        assertEquals(16, header.getShort(34).toInt())
        assertEquals(samples.size, header.getInt(40))
        assertArrayEquals(samples, wav.copyOfRange(44, wav.size))
    }
}
