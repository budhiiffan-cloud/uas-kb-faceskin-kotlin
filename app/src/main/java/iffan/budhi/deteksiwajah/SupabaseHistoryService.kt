package iffan.budhi.deteksiwajah

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class SupabaseHistoryItem(
    val id: String,
    val predictedClass: String,
    val displayName: String,
    val confidence: Double,
    val severity: String,
    val gender: String,
    val faceDetected: Boolean,
    val lowConfidence: Boolean,
    val careRecommendation: String,
    val imageBase64: String,
    val probabilitiesSummary: String,
    val createdAt: String
)

class SupabaseHistoryService {

    private val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val apiKey = BuildConfig.SUPABASE_KEY

    // Perkecil foto (maksimal 480px) lalu ubah jadi teks Base64 biar bisa disimpan ke Supabase
    private fun encodeBitmapToBase64(bitmap: Bitmap): String {
        val maxDim = 480
        val w = bitmap.width
        val h = bitmap.height
        val scaled = if (w > maxDim || h > maxDim) {
            val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
            Bitmap.createScaledBitmap(
                bitmap,
                (w * ratio).toInt().coerceAtLeast(1),
                (h * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }

        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    // Kirim data hasil pemeriksaan ke tabel skin_scan_history di Supabase
    suspend fun insertHistory(result: SkinPredictionResult): Boolean = withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/rest/v1/skin_scan_history")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }

        val probsArray = JSONArray()
        result.probabilities.forEach { prob ->
            probsArray.put(
                JSONObject().apply {
                    put("class", prob.className)
                    put("display_name", prob.displayName)
                    put("confidence", prob.confidence)
                }
            )
        }

        val imageB64 = encodeBitmapToBase64(result.annotatedBitmap)

        val payload = JSONObject().apply {
            put("predicted_class", result.predictedClass)
            put("display_name", result.displayName)
            put("confidence", result.confidence)
            put("severity", result.severity)
            put("gender", result.gender)
            put("face_detected", result.faceDetected)
            put("low_confidence", result.lowConfidence)
            put("care_recommendation", result.careRecommendation)
            put("probabilities", probsArray)
            put("image_base64", imageB64)
            put("device_id", "android-kotlin")
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
            writer.write(payload.toString())
        }

        val code = conn.responseCode
        conn.disconnect()
        code in 200..299
    }

    // Ambil riwayat pemeriksaan terbaru dari Supabase urut dari yang paling baru
    suspend fun fetchHistory(limit: Int = 15): List<SupabaseHistoryItem> =
        withContext(Dispatchers.IO) {
            val url = URL(
                "$baseUrl/rest/v1/skin_scan_history" +
                    "?select=id,predicted_class,display_name,confidence,severity,gender,face_detected,low_confidence,care_recommendation,probabilities,image_base64,created_at" +
                    "&order=created_at.desc&limit=$limit"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("apikey", apiKey)
                setRequestProperty("Authorization", "Bearer $apiKey")
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use(BufferedReader::readText).orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                throw IllegalStateException("Supabase error ($code): $body")
            }

            val arr = JSONArray(body)
            val items = mutableListOf<SupabaseHistoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val probsArr = obj.optJSONArray("probabilities")
                val probsText = buildString {
                    if (probsArr != null) {
                        for (j in 0 until probsArr.length()) {
                            val p = probsArr.optJSONObject(j) ?: continue
                            val name = p.optString("display_name")
                            val conf = p.optDouble("confidence", 0.0)
                            append("• $name: ${String.format("%.1f", conf)}%\n")
                        }
                    }
                }.trimEnd()

                items.add(
                    SupabaseHistoryItem(
                        id = obj.optString("id"),
                        predictedClass = obj.optString("predicted_class"),
                        displayName = obj.optString("display_name"),
                        confidence = obj.optDouble("confidence", 0.0),
                        severity = obj.optString("severity"),
                        gender = obj.optString("gender", "umum"),
                        faceDetected = obj.optBoolean("face_detected", false),
                        lowConfidence = obj.optBoolean("low_confidence", false),
                        careRecommendation = obj.optString("care_recommendation"),
                        imageBase64 = obj.optString("image_base64", ""),
                        probabilitiesSummary = probsText,
                        createdAt = obj.optString("created_at")
                    )
                )
            }
            items
        }

    // Hapus satu data riwayat dari Supabase sesuai ID-nya
    suspend fun deleteHistory(id: String): Boolean = withContext(Dispatchers.IO) {
        val url = URL("$baseUrl/rest/v1/skin_scan_history?id=eq.$id")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        val code = conn.responseCode
        conn.disconnect()
        code in 200..299
    }
}
