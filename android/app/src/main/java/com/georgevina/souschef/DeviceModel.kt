package com.georgevina.souschef

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class ModelStatus { Available, Downloadable, Downloading, Unavailable, Retry }

internal interface DeviceModel {
    suspend fun status(): ModelStatus
    suspend fun download(progress: (Long) -> Unit): ModelStatus
    suspend fun generate(prompt: String, tokens: Int): String
}

internal class ModelIssue(val explanation: String) : Exception(explanation)

internal fun modelMessage(error: Exception): String = when (error) {
    is CancellationException -> throw error
    is ModelIssue -> error.explanation
    is GenAiException -> when (error.errorCode) {
        GenAiException.ErrorCode.BUSY -> "The device model is busy. Try again later."
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "Keep Sous Chef open while using the device model."
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "The device’s AI usage limit was reached. Try again later."
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "Free up space before downloading the model."
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "Check for an Android system update."
        else -> "Gemini Nano couldn’t finish. Check Intelligence and Lookups in Settings."
    }
    else -> "The on-device model couldn’t finish. Try again later."
}

// AICore owns the model. Never download it implicitly or forward prompts
// to a server on failure. Release the client even when a screen is closed.
internal object GeminiNano : DeviceModel {
    private val inference = Mutex()

    private suspend fun <T> useModel(work: suspend (GenerativeModel) -> T): T = withContext(Dispatchers.Default) {
        try {
            val client = Generation.getClient()
            try { work(client) } finally { client.close() }
        } catch (_: LinkageError) {
            throw ModelIssue("Gemini Nano is unavailable on this device.")
        }
    }

    private suspend fun GenerativeModel.availability() = when (checkStatus()) {
        FeatureStatus.AVAILABLE -> ModelStatus.Available
        FeatureStatus.DOWNLOADABLE -> ModelStatus.Downloadable
        FeatureStatus.DOWNLOADING -> ModelStatus.Downloading
        else -> ModelStatus.Unavailable
    }

    override suspend fun status(): ModelStatus = try {
        withTimeoutOrNull(10_000) { useModel { it.availability() } } ?: ModelStatus.Retry
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { ModelStatus.Retry }

    override suspend fun download(progress: (Long) -> Unit) = useModel { model ->
        val state = model.availability()
        if (state == ModelStatus.Downloadable || state == ModelStatus.Downloading) {
            model.download().collect { event ->
                when (event) {
                    is DownloadStatus.DownloadProgress -> progress(event.totalBytesDownloaded)
                    is DownloadStatus.DownloadFailed -> throw event.e
                    else -> Unit
                }
            }
            model.availability()
        } else state
    }

    override suspend fun generate(prompt: String, tokens: Int): String = inference.withLock {
        withTimeoutOrNull(45_000) {
            useModel { model ->
                if (model.availability() != ModelStatus.Available)
                    throw ModelIssue("Check Gemini Nano in Settings → Intelligence and Lookups.")
                val request = generateContentRequest(TextPart(prompt)) {
                    temperature = 0.1f
                    maxOutputTokens = tokens
                }
                val answer = model.generateContent(request).candidates.firstOrNull()
                if (answer == null || answer.finishReason == Candidate.FinishReason.MAX_TOKENS || answer.text.isBlank())
                    throw ModelIssue("The on-device answer was incomplete. Try again.")
                answer.text
            }
        } ?: throw ModelIssue("The on-device model took too long. Try again.")
    }
}
