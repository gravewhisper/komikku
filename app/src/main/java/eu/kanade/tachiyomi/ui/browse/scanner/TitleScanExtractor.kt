package eu.kanade.tachiyomi.ui.browse.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

@Immutable
data class ScannedTextLine(
    val id: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

object TitleScanExtractor {

    private val json = Json { ignoreUnknownKeys = true }

    private val aiHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    suspend fun recognizeTextLines(bitmap: Bitmap): List<ScannedTextLine> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val visionText = suspendCancellableCoroutine { continuation ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(result)
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
            }

            val width = bitmap.width.coerceAtLeast(1).toFloat()
            val height = bitmap.height.coerceAtLeast(1).toFloat()
            var nextId = 0

            visionText.textBlocks
                .flatMap { it.lines }
                .mapNotNull { line ->
                    val cleaned = line.text.trim()
                    val box = line.boundingBox ?: return@mapNotNull null
                    if (cleaned.isEmpty()) return@mapNotNull null
                    ScannedTextLine(
                        id = nextId++,
                        text = cleaned,
                        left = (box.left / width).coerceIn(0f, 1f),
                        top = (box.top / height).coerceIn(0f, 1f),
                        right = (box.right / width).coerceIn(0f, 1f),
                        bottom = (box.bottom / height).coerceIn(0f, 1f),
                    )
                }
                .sortedWith(compareBy<ScannedTextLine> { (it.top * 20).toInt() }.thenBy { it.left })
        } finally {
            recognizer.close()
        }
    }

    suspend fun extractTitlesWithGemini(
        bitmap: Bitmap,
        ocrText: String,
        apiKey: String,
        model: String,
    ): List<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
            .takeUnless { it.isBlank() || it == "gemini-2.5-flash" }
            ?: DEFAULT_GEMINI_MODEL
        require(trimmedKey.isNotEmpty()) { "Gemini API key is empty" }
        require(MODEL_ID_REGEX.matches(trimmedModel)) { "Invalid Gemini model ID: $trimmedModel" }

        val scaled = scaleBitmap(bitmap, maxDimension = 1280)
        val jpegBytes = ByteArrayOutputStream().use { stream ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, stream)
            stream.toByteArray()
        }
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

        val prompt = buildString {
            append(
                "Identify the manga, manhwa, or manhua title(s) shown or mentioned in this image " +
                    "(which may be a photo of a monitor, a website, a social media post/tweet, or cover art). " +
                    "Ignore browser UI, usernames, timestamps, hashtags, chapter numbers, and casual commentary. " +
                    "Return ONLY valid JSON of the form {\"titles\": [\"Primary Title\", \"Alternate Title\"]}. " +
                    "Put the most common English or romanized title first, followed by up to 2 well-known alternate titles if relevant. " +
                    "If no manga/manhwa/manhua title can be identified, return {\"titles\": []}.",
            )
            if (ocrText.isNotBlank()) {
                append("\n\nOCR text detected in the image:\n")
                append(ocrText.take(2000))
            }
        }

        val payload = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    putJsonArray("parts") {
                        addJsonObject {
                            put("text", prompt)
                        }
                        addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", "image/jpeg")
                                put("data", base64Image)
                            }
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
            }
        }

        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$trimmedModel:generateContent")
            .header("x-goog-api-key", trimmedKey)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        aiHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val errorMessage = runCatching {
                    json.parseToJsonElement(body)
                        .jsonObject["error"]
                        ?.jsonObject?.get("message")
                        ?.jsonPrimitive?.content
                }.getOrNull()
                throw IllegalStateException(errorMessage ?: "Gemini request failed (HTTP ${response.code})")
            }

            val root = json.parseToJsonElement(body).jsonObject
            val candidateText = root["candidates"]
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")
                ?.jsonObject?.get("parts")
                ?.jsonArray
                ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
                ?.joinToString("\n")
                ?.trim()
                .orEmpty()

            parseTitlesFromModelOutput(candidateText)
        }
    }

    internal fun parseTitlesFromModelOutput(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val unwrapped = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val parsed = runCatching { json.parseToJsonElement(unwrapped) }.getOrNull()
        val jsonTitles = when {
            parsed == null -> emptyList()
            else -> runCatching {
                parsed.jsonObject["titles"]
                    ?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.content.trim().takeIf(String::isNotEmpty) }
                    .orEmpty()
            }.getOrElse {
                runCatching {
                    parsed.jsonArray
                        .mapNotNull { it.jsonPrimitive.content.trim().takeIf(String::isNotEmpty) }
                }.getOrDefault(emptyList())
            }
        }

        return jsonTitles
            .distinctBy { it.lowercase() }
            .take(5)
    }

    suspend fun decodeBitmapFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1600,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        var sampleSize = 1
        while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimension * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return@withContext null

        val rotationDegrees = context.contentResolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0

        val rotated = rotateBitmapIfNeeded(decoded, rotationDegrees)
        val scaled = scaleBitmap(rotated, maxDimension)
        if (rotated !== decoded && rotated !== scaled) {
            rotated.recycle()
        }
        if (scaled !== decoded && rotated === decoded) {
            decoded.recycle()
        }
        scaled
    }

    fun imageProxyToBitmap(imageProxy: ImageProxy, maxDimension: Int = 1600): Bitmap {
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val bitmap = imageProxy.toBitmap()
        val rotated = rotateBitmapIfNeeded(bitmap, rotationDegrees)
        val scaled = scaleBitmap(rotated, maxDimension)
        if (rotated !== bitmap && rotated !== scaled) {
            rotated.recycle()
        }
        if (scaled !== bitmap && rotated === bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleBitmap(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest.toFloat()
        val targetW = max(1, (bitmap.width * ratio).toInt())
        val targetH = max(1, (bitmap.height * ratio).toInt())
        return Bitmap.createScaledBitmap(bitmap, min(targetW, maxDimension), min(targetH, maxDimension), true)
    }

    private val MODEL_ID_REGEX = Regex("^[a-zA-Z0-9._-]+$")

    const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
}
