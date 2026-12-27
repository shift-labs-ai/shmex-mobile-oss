package ai.shiftlabs.shmex.transcription

import ai.shiftlabs.shmex.core.LanguageMode
import ai.shiftlabs.shmex.core.Settings
import ai.shiftlabs.shmex.core.TAG
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What was heard and which service transcribed it. */
data class Transcript(val text: String, val engine: String)

/** A failure with wording fit to show in the bubble. */
class TranscriptionException(val userMessage: String) : Exception(userMessage)

private val http: OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .build()

private val WAV = "audio/wav".toMediaType()

/** OpenAI speech-to-text. Tries the current model first and the previous one if it isn't offered. */
object OpenAiEngine {
    private val MODELS = listOf("gpt-transcribe", "gpt-4o-transcribe")

    suspend fun transcribe(settings: Settings, wav: ByteArray, context: String?): Transcript =
        withContext(Dispatchers.IO) {
            if (!settings.openAiConfigured) throw TranscriptionException("No OpenAI key yet. Open Shmex Mobile")
            val language = settings.languageMode
            var last: TranscriptionException? = null
            for (model in MODELS) {
                try {
                    // The hint goes only to the current model; the fallback gets the bare audio.
                    val hint = context.takeIf { model == MODELS.first() }
                    var text = call(settings.openAiKey, model, wav, language, hint)
                    if (hint != null && isEchoOf(text, hint)) {
                        // Unclear audio can make the model hand the hint back as the answer.
                        Log.i(TAG, "openai echoed the hint; asking again without it")
                        text = call(settings.openAiKey, model, wav, language, null)
                    }
                    return@withContext Transcript(text, "OpenAI")
                } catch (e: ModelUnavailable) {
                    Log.i(TAG, "openai model $model unavailable, trying the next one")
                    last = TranscriptionException("OpenAI doesn't offer a speech model for this key")
                }
            }
            throw last ?: TranscriptionException("OpenAI failed")
        }

    private class ModelUnavailable : Exception()

    private fun plain(text: String) = text.filter { it.isLetterOrDigit() }.lowercase()

    /** True when the answer is just a piece of the text that was already in the field. */
    internal fun isEchoOf(answer: String, hint: String): Boolean {
        val said = plain(answer)
        return said.length >= 8 && plain(hint).contains(said)
    }

    /** The current model takes a list of languages; the previous one takes one at most. */
    internal fun languageFields(model: String, language: LanguageMode): List<Pair<String, String>> =
        if (model == MODELS.first()) language.codes.map { "languages[]" to it }
        else listOfNotNull(language.codes.singleOrNull()?.let { "language" to it })

    private fun call(key: String, model: String, wav: ByteArray, language: LanguageMode, context: String?): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("file", "dictation.wav", wav.toRequestBody(WAV))
        languageFields(model, language).forEach { (name, code) -> form.addFormDataPart(name, code) }
        // The words before the cursor steer spelling and names; they are not instructions.
        if (!context.isNullOrBlank()) form.addFormDataPart("prompt", context)

        val request = Request.Builder()
            .url("https://api.openai.com/v1/audio/transcriptions")
            .header("Authorization", "Bearer $key")
            .post(form.build())
            .build()
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) return JSONObject(body).optString("text").trim()
                Log.i(TAG, "openai $model answered ${response.code}")
                when (response.code) {
                    401 -> throw TranscriptionException("OpenAI rejected the key. Replace it in the app")
                    403, 404 -> throw ModelUnavailable()
                    429 -> throw TranscriptionException("OpenAI is out of quota or too busy")
                    400 -> if (body.contains("model", ignoreCase = true) || body.contains("language", ignoreCase = true)) throw ModelUnavailable()
                           else throw TranscriptionException("OpenAI couldn't read the recording")
                    else -> throw TranscriptionException("OpenAI answered with error ${response.code}")
                }
            }
        } catch (e: IOException) {
            throw TranscriptionException("No internet connection")
        }
    }
}
