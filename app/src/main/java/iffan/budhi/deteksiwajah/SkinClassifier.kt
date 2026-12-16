package iffan.budhi.deteksiwajah

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

data class ClassProbability(
    val className: String,
    val displayName: String,
    val confidence: Double
)

data class SkinPredictionResult(
    val predictedClass: String,
    val displayName: String,
    val confidence: Double,
    val severity: String,
    val description: String,
    val careRecommendation: String,
    val medicalNote: String,
    val disclaimer: String,
    val gender: String,
    val faceDetected: Boolean,
    val lowConfidence: Boolean,
    val confidenceWarning: String?,
    val annotatedBitmap: Bitmap,
    val probabilities: List<ClassProbability>
)

sealed class SkinAnalysisOutcome {
    data class Success(val result: SkinPredictionResult) : SkinAnalysisOutcome()
    data class Rejected(val reason: String, val canFallbackToCloseUp: Boolean = false) :
        SkinAnalysisOutcome()
}

private data class SkinClassMeta(
    val displayName: String,
    val severity: String,
    val description: String,
    val carePria: String,
    val careWanita: String,
    val careUmum: String,
    val medicalNote: String
)

class SkinClassifier(private val context: Context) {

    companion object {
        private const val MODEL_FILE = "skin_disease_mobilenetv2.tflite"
        private const val INPUT_SIZE = 224
        private const val LOW_CONFIDENCE_THRESHOLD = 55.0
        private const val MIN_LAPLACIAN_VARIANCE = 25.0
        private const val MIN_BRIGHTNESS = 38.0
        private const val MIN_SKIN_RATIO = 0.20

        // Pengganti labels.txt, urutannya harus sama dengan abjad kelas waktu latihan model (huruf besar dulu)
        private val CLASS_NAMES = listOf(
            "Eczema",
            "Herpes",
            "Rosacea",
            "acne",
            "dark_spots or Hyperpigmentation",
            "normal"
        )

        // Info lengkap tiap kelas untuk ditampilkan di hasil (nama indo, tingkat bahaya, dan saran)
        private val CLASS_INFO = mapOf(
            "Eczema" to SkinClassMeta(
                displayName = "Eksim (Eczema)",
                severity = "Perlu Perhatian",
                description = "Peradangan kulit yang ditandai kemerahan, kering, gatal, atau bersisik pada area wajah.",
                carePria = "Gunakan pembersih wajah lembut bebas pewangi, hindari mencukur langsung di area meradang, dan oleskan pelembap hypoallergenic.",
                careWanita = "Hentikan sementara pemakaian skincare eksfoliasi/makeup berat di area ruam, gunakan pelembap ceramide yang lembut.",
                careUmum = "Gunakan pembersih wajah lembut bebas pewangi dan pelembap hypoallergenic, serta hindari menggaruk area meradang.",
                medicalNote = "Jika terasa sangat gatal, melepuh, atau meluas, segera konsultasikan ke dokter spesialis kulit (Sp.DVE / Sp.KK)."
            ),
            "Herpes" to SkinClassMeta(
                displayName = "Herpes",
                severity = "Segera Konsultasi",
                description = "Infeksi virus yang umumnya muncul sebagai bintil berkelompok berisi cairan, terutama di sekitar bibir atau wajah.",
                carePria = "Jangan memencet atau menggaruk bintil, jaga kebersihan tangan, dan hindari berbagi handuk atau alat cukur.",
                careWanita = "Hindari menyentuh area bintil lalu menyentuh mata, hentikan penggunaan lipstik/kosmetik di area terinfeksi.",
                careUmum = "Jangan menyentuh atau memencet bintil, jaga kebersihan tangan, dan hindari berbagi handuk dengan orang lain.",
                medicalNote = "Sangat disarankan segera memeriksakan diri ke dokter untuk mendapatkan antivirus yang tepat."
            ),
            "Rosacea" to SkinClassMeta(
                displayName = "Rosacea (Kemerahan Kronis)",
                severity = "Perlu Perhatian",
                description = "Kondisi kulit kronis yang menyebabkan kemerahan persisten pada pipi, hidung, dagu, atau dahi.",
                carePria = "Gunakan sunscreen SPF 30+ setiap pagi, hindari air panas saat mencuci muka, serta kurangi makanan pedas.",
                careWanita = "Pilih skincare khusus kulit sensitif bebas alkohol/parfum, wajib gunakan sunscreen fisik (zinc/titanium) setiap hari.",
                careUmum = "Gunakan sunscreen SPF 30+ setiap pagi, pilih produk bebas alkohol/pewangi, dan hindari paparan panas berlebih.",
                medicalNote = "Konsultasikan ke dokter kulit jika kemerahan disertai rasa terbakar atau benjolan yang menetap."
            ),
            "acne" to SkinClassMeta(
                displayName = "Jerawat (Acne)",
                severity = "Ringan - Sedang",
                description = "Peradangan folikel rambut dan kelenjar minyak yang menimbulkan komedo, papula, atau pustula pada wajah.",
                carePria = "Cuci wajah 2x sehari dengan facial wash lembut, jangan memencet jerawat, dan jaga kebersihan sarung bantal serta helm.",
                careWanita = "Gunakan produk non-comedogenic, bersihkan makeup secara tuntas (double cleansing), dan hindari memencet jerawat.",
                careUmum = "Cuci wajah 2x sehari dengan pembersih non-comedogenic, hindari memencet jerawat, dan jaga kebersihan sarung bantal.",
                medicalNote = "Jika jerawat meradang parah (nodul/kistik) atau meninggalkan bekas, konsultasikan ke dokter kulit."
            ),
            "dark_spots or Hyperpigmentation" to SkinClassMeta(
                displayName = "Flek Hitam / Hiperpigmentasi",
                severity = "Ringan",
                description = "Penggelapan area kulit tertentu akibat produksi melanin berlebih, sering dipicu paparan sinar UV atau bekas jerawat.",
                carePria = "Wajib gunakan sunscreen minimal SPF 30 setiap beraktivitas di luar ruangan agar flek tidak semakin gelap.",
                careWanita = "Rutin gunakan sunscreen tiap pagi dan ulangi tiap 3â€“4 jam bila di luar ruangan; hindari produk pemutih tanpa izin BPOM.",
                careUmum = "Gunakan sunscreen minimal SPF 30 setiap hari agar flek tidak semakin gelap dan hindari produk pencerah tanpa izin BPOM.",
                medicalNote = "Jika bercak berubah bentuk, ukuran, atau warna dengan cepat, periksakan ke dokter kulit."
            ),
            "normal" to SkinClassMeta(
                displayName = "Kulit Wajah Normal / Sehat",
                severity = "Sehat",
                description = "Tidak terdeteksi tanda penyakit kulit wajah yang signifikan pada citra yang diperiksa.",
                carePria = "Pertahankan kebersihan wajah dengan mencuci muka 2x sehari, gunakan pelembap ringan dan sunscreen saat beraktivitas.",
                careWanita = "Pertahankan rutinitas dasar: pembersih lembut, pelembap sesuai jenis kulit, dan sunscreen setiap pagi.",
                careUmum = "Pertahankan kebersihan wajah, gunakan pelembap sesuai jenis kulit, dan aplikasikan sunscreen setiap pagi.",
                medicalNote = "Tetap perhatikan perubahan kondisi kulit jika muncul keluhan baru di kemudian hari."
            )
        )
    }

    private var interpreter: Interpreter? = null
    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(0.15f)
            .build()
        FaceDetection.getClient(options)
    }

    // Siapkan mesin TFLite biar baru dimuat saat dipakai pertama kali
    private fun getInterpreter(): Interpreter {
        interpreter?.let { return it }
        val modelBuffer = loadModelFile()
        val created = Interpreter(modelBuffer, Interpreter.Options().apply { setNumThreads(4) })
        interpreter = created
        return created
    }

    // Buka file model tflite dari folder assets
    private fun loadModelFile(): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(MODEL_FILE)
        FileInputStream(fileDescriptor.fileDescriptor).use { inputStream ->
            val fileChannel = inputStream.channel
            return fileChannel.map(
                FileChannel.MapMode.READ_ONLY,
                fileDescriptor.startOffset,
                fileDescriptor.declaredLength
            )
        }
    }

    // Cari wajah yang paling besar di foto pakai ML Kit
    private suspend fun detectLargestFace(bitmap: Bitmap): Rect? =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            faceDetector.process(image)
                .addOnSuccessListener { faces ->
                    val largest = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                    cont.resume(largest?.boundingBox)
                }
                .addOnFailureListener {
                    cont.resume(null)
                }
        }

    // Proses utama cek foto: cari wajah atau mode dekat, cek kualitas gambar, lalu tebak pakai model
    suspend fun classify(
        sourceBitmap: Bitmap,
        gender: String,
        allowCloseUp: Boolean = false
    ): SkinAnalysisOutcome {
        val faceRect = detectLargestFace(sourceBitmap)
        return withContext(Dispatchers.Default) {
            var faceDetected = false
            var cropRect: Rect? = null
            val targetCrop: Bitmap

            if (faceRect != null && faceRect.width() >= 20 && faceRect.height() >= 20) {
                val padW = (faceRect.width() * 0.12f).toInt()
                val padH = (faceRect.height() * 0.12f).toInt()
                val x1 = max(0, faceRect.left - padW)
                val y1 = max(0, faceRect.top - padH)
                val x2 = min(sourceBitmap.width, faceRect.right + padW)
                val y2 = min(sourceBitmap.height, faceRect.bottom + padH)
                if (x2 - x1 >= 20 && y2 - y1 >= 20) {
                    faceDetected = true
                    cropRect = Rect(x1, y1, x2, y2)
                    targetCrop = Bitmap.createBitmap(sourceBitmap, x1, y1, x2 - x1, y2 - y1)
                } else {
                    targetCrop = sourceBitmap
                }
            } else {
                targetCrop = sourceBitmap
            }

            val resized = Bitmap.createScaledBitmap(targetCrop, INPUT_SIZE, INPUT_SIZE, true)
            val (sharpness, brightness, skinRatio) = measureImageQuality(resized)

            if (brightness < MIN_BRIGHTNESS) {
                return@withContext SkinAnalysisOutcome.Rejected(
                    reason = "Foto terlalu gelap atau backlight. Pindah ke tempat yang lebih terang lalu foto ulang.",
                    canFallbackToCloseUp = false
                )
            }
            if (sharpness < MIN_LAPLACIAN_VARIANCE) {
                return@withContext SkinAnalysisOutcome.Rejected(
                    reason = "Foto terlalu buram (blur). Pastikan kamera fokus dengan baik dan tidak goyang saat memotret.",
                    canFallbackToCloseUp = false
                )
            }

            // Kalau wajah utuh tidak ketemu, tolak foto kecuali mode dekat aktif dan warna kulitnya cukup
            if (!faceDetected) {
                if (!allowCloseUp) {
                    return@withContext SkinAnalysisOutcome.Rejected(
                        reason = "Wajah tidak terdeteksi pada foto (objek seperti tangan/benda tidak diproses otomatis). Jika ini foto close-up kulit wajah, aktifkan 'Mode Close-up' atau tekan tombol di bawah.",
                        canFallbackToCloseUp = true
                    )
                }
                if (skinRatio < MIN_SKIN_RATIO) {
                    return@withContext SkinAnalysisOutcome.Rejected(
                        reason = "Objek pada Mode Close-up tidak tampak seperti area kulit manusia. Pastikan foto menampilkan kulit wajah secara jelas.",
                        canFallbackToCloseUp = false
                    )
                }
            }
            val inputBuffer = ByteBuffer.allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3).apply {
                order(ByteOrder.nativeOrder())
            }

            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            for (pixel in pixels) {
                // Layer Rescaling tertanam di dalam model TFLite, sehingga nilai piksel tetap 0..255
                inputBuffer.putFloat(((pixel shr 16) and 0xFF).toFloat())
                inputBuffer.putFloat(((pixel shr 8) and 0xFF).toFloat())
                inputBuffer.putFloat((pixel and 0xFF).toFloat())
            }
            inputBuffer.rewind()

            val output = Array(1) { FloatArray(CLASS_NAMES.size) }
            getInterpreter().run(inputBuffer, output)
            val scores = output[0]

            var bestIdx = 0
            for (i in 1 until scores.size) {
                if (scores[i] > scores[bestIdx]) bestIdx = i
            }

            val predictedClass = CLASS_NAMES[bestIdx]
            val confidence = (scores[bestIdx] * 100.0).coerceIn(0.0, 100.0)
            val meta = CLASS_INFO.getValue(predictedClass)

            val careTip = when (gender) {
                "pria" -> meta.carePria
                "wanita" -> meta.careWanita
                else -> meta.careUmum
            }

            val probabilities = CLASS_NAMES.mapIndexed { idx, cls ->
                ClassProbability(
                    className = cls,
                    displayName = CLASS_INFO.getValue(cls).displayName,
                    confidence = ((scores[idx] * 100.0).coerceIn(0.0, 100.0))
                )
            }.sortedByDescending { it.confidence }

            val annotated = drawBoundingBox(
                sourceBitmap,
                cropRect,
                "${meta.displayName} (${String.format("%.1f", confidence)}%)"
            )

            val lowConfidence = confidence < LOW_CONFIDENCE_THRESHOLD
            val warning = if (lowConfidence) {
                if (faceDetected) {
                    "Keyakinan model rendah (< 55%). Coba ambil ulang foto wajah dengan pencahayaan lebih terang dan fokus yang jelas."
                } else {
                    "Wajah tidak terdeteksi dan keyakinan model rendah (< 55%). Pastikan foto menampilkan area kulit wajah secara jelas dalam cahaya cukup."
                }
            } else {
                null
            }

            SkinAnalysisOutcome.Success(
                SkinPredictionResult(
                    predictedClass = predictedClass,
                    displayName = meta.displayName,
                    confidence = confidence,
                    severity = meta.severity,
                    description = meta.description,
                    careRecommendation = careTip,
                    medicalNote = meta.medicalNote,
                    disclaimer = "Hasil ini merupakan skrining awal berbasis AI (on-device TFLite) dan bukan pengganti diagnosis dokter.",
                    gender = gender,
                    faceDetected = faceDetected,
                    lowConfidence = lowConfidence,
                    confidenceWarning = warning,
                    annotatedBitmap = annotated,
                    probabilities = probabilities
                )
            )
        }
    }

    // Hitung seberapa tajam, terang, dan banyaknya warna kulit di gambar ukuran 224x224
    private fun measureImageQuality(bitmap224: Bitmap): Triple<Double, Double, Double> {
        val w = bitmap224.width
        val h = bitmap224.height
        val pixels = IntArray(w * h)
        bitmap224.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = DoubleArray(w * h)
        var lumSum = 0.0
        var skinCount = 0

        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = 0.299 * r + 0.587 * g + 0.114 * b
            gray[i] = lum
            lumSum += lum

            val cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
            val cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
            if (lum > 50.0 && cb in 77.0..127.0 && cr in 133.0..173.0) {
                skinCount++
            }
        }
        val meanBrightness = lumSum / pixels.size
        val skinRatio = skinCount.toDouble() / pixels.size

        var lapSum = 0.0
        var lapSqSum = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            val rowOffset = y * w
            for (x in 1 until w - 1) {
                val idx = rowOffset + x
                val lap = 4.0 * gray[idx] -
                    gray[idx - 1] -
                    gray[idx + 1] -
                    gray[idx - w] -
                    gray[idx + w]
                lapSum += lap
                lapSqSum += lap * lap
                count++
            }
        }
        val meanLap = lapSum / count
        val variance = (lapSqSum / count) - (meanLap * meanLap)
        return Triple(variance, meanBrightness, skinRatio)
    }

    // Gambar kotak hijau dan tulisan hasil tebakan di atas foto
    private fun drawBoundingBox(source: Bitmap, rect: Rect?, label: String): Bitmap {
        val mutable = source.copy(Bitmap.Config.ARGB_8888, true)
        if (rect == null) return mutable

        val canvas = Canvas(mutable)
        val stroke = max(4f, min(mutable.width, mutable.height) / 160f)
        val boxPaint = Paint().apply {
            color = Color.parseColor("#10B981")
            style = Paint.Style.STROKE
            strokeWidth = stroke
            isAntiAlias = true
        }
        canvas.drawRect(rect, boxPaint)

        val textSize = max(28f, min(mutable.width, mutable.height) / 28f)
        val bgPaint = Paint().apply {
            color = Color.parseColor("#CC065F46")
            style = Paint.Style.FILL
        }
        val textPaint = Paint().apply {
            color = Color.WHITE
            this.textSize = textSize
            isAntiAlias = true
            isFakeBoldText = true
        }
        val textWidth = textPaint.measureText(label)
        val topY = max(textSize + 16f, rect.top.toFloat())
        canvas.drawRect(
            rect.left.toFloat(),
            topY - textSize - 14f,
            rect.left.toFloat() + textWidth + 20f,
            topY,
            bgPaint
        )
        canvas.drawText(label, rect.left + 10f, topY - 10f, textPaint)
        return mutable
    }

    fun close() {
        interpreter?.close()
        interpreter = null
        faceDetector.close()
    }
}

