package iffan.budhi.deteksiwajah

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import iffan.budhi.deteksiwajah.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var classifier: SkinClassifier
    private val historyService = SupabaseHistoryService()

    private var selectedBitmap: Bitmap? = null
    private var isCameraActive = false
    private var useFrontCamera = true
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null

    private val requestCameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startInlineCamera()
            } else {
                showError("Izin kamera ditolak. Aktifkan izin kamera di pengaturan atau gunakan Galeri.")
            }
        }

    private val pickGalleryLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                stopInlineCamera()
                loadBitmapFromUri(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        classifier = SkinClassifier(applicationContext)

        setupListeners()
        loadHistoryFromSupabase()
    }

    override fun onDestroy() {
        stopInlineCamera()
        classifier.close()
        super.onDestroy()
    }

    // Atur aksi tombol kamera, galeri, hapus foto, analisis, mode dekat, dan muat ulang riwayat
    private fun setupListeners() {
        binding.btnCamera.setOnClickListener {
            if (isCameraActive) {
                captureFromInlineCamera()
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    startInlineCamera()
                } else {
                    requestCameraPermission.launch(Manifest.permission.CAMERA)
                }
            }
        }

        binding.btnSwitchCamera.setOnClickListener {
            useFrontCamera = !useFrontCamera
            if (isCameraActive) {
                bindCameraUseCases()
            }
        }

        binding.btnGallery.setOnClickListener {
            pickGalleryLauncher.launch("image/*")
        }

        binding.btnReset.setOnClickListener {
            stopInlineCamera()
            selectedBitmap = null
            binding.imgPreview.setImageDrawable(null)
            binding.tvPlaceholder.visibility = View.VISIBLE
            binding.btnReset.visibility = View.GONE
            binding.cardResult.visibility = View.GONE
            binding.tvError.visibility = View.GONE
            binding.btnForceCloseUp.visibility = View.GONE
        }

        binding.btnAnalyze.setOnClickListener {
            analyzeCurrentImage(forceCloseUp = binding.switchCloseUp.isChecked)
        }

        binding.btnForceCloseUp.setOnClickListener {
            binding.switchCloseUp.isChecked = true
            analyzeCurrentImage(forceCloseUp = true)
        }

        binding.btnRefreshHistory.setOnClickListener {
            loadHistoryFromSupabase()
        }
    }

    // Nyalakan tampilan kamera langsung di dalam kotak foto
    private fun startInlineCamera() {
        selectedBitmap = null
        binding.imgPreview.setImageDrawable(null)
        binding.tvPlaceholder.visibility = View.GONE
        binding.previewView.visibility = View.VISIBLE
        binding.btnSwitchCamera.visibility = View.VISIBLE
        binding.btnReset.visibility = View.VISIBLE
        binding.cardResult.visibility = View.GONE
        binding.tvError.visibility = View.GONE

        isCameraActive = true
        binding.btnCamera.text = "Ambil Foto"

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            bindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCameraUseCases() {
        val provider = cameraProvider ?: return
        val preview = Preview.Builder().build().apply {
            surfaceProvider = binding.previewView.surfaceProvider
        }
        imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()

        val selector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        try {
            provider.unbindAll()
            provider.bindToLifecycle(this, selector, preview, imageCapture)
        } catch (e: Exception) {
            showError("Gagal membuka kamera: ${e.message}")
            stopInlineCamera()
        }
    }

    // Jepret foto dari kamera lalu simpan sementara sebelum dibaca ke gambar
    private fun captureFromInlineCamera() {
        val capture = imageCapture ?: return
        val photoFile = File(cacheDir, "inline_face_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

        binding.btnCamera.isEnabled = false
        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    binding.btnCamera.isEnabled = true
                    stopInlineCamera()
                    loadBitmapFromUri(Uri.fromFile(photoFile))
                }

                override fun onError(exception: ImageCaptureException) {
                    binding.btnCamera.isEnabled = true
                    showError("Gagal mengambil foto: ${exception.message}")
                }
            }
        )
    }

    private fun stopInlineCamera() {
        isCameraActive = false
        cameraProvider?.unbindAll()
        binding.previewView.visibility = View.GONE
        binding.btnSwitchCamera.visibility = View.GONE
        binding.btnCamera.text = "Kamera"
    }

    // Ambil foto dari penyimpanan dan perkecil ukurannya biar aplikasi tidak berat
    private fun loadBitmapFromUri(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) {
                    val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(contentResolver, uri)
                        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                            decoder.isMutableRequired = true
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                    } else {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    }
                    raw?.let { scaleDownIfNeeded(it, 1280) }
                }

                if (bmp == null) {
                    showError("Gagal membaca foto yang dipilih.")
                    return@launch
                }

                selectedBitmap = bmp
                binding.imgPreview.setImageBitmap(bmp)
                binding.tvPlaceholder.visibility = View.GONE
                binding.btnReset.visibility = View.VISIBLE
                binding.cardResult.visibility = View.GONE
                binding.tvError.visibility = View.GONE
                binding.btnForceCloseUp.visibility = View.GONE
            } catch (e: Exception) {
                showError("Gagal memuat gambar: ${e.message}")
            }
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
        val newW = (w * ratio).toInt().coerceAtLeast(1)
        val newH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    // Jalankan pengecekan kulit di belakang layar lalu simpan hasilnya ke Supabase
    private fun analyzeCurrentImage(forceCloseUp: Boolean = false) {
        val bmp = selectedBitmap
        if (bmp == null) {
            showError("Silakan pilih atau ambil foto wajah terlebih dahulu.")
            return
        }

        binding.progressAnalyze.visibility = View.VISIBLE
        binding.btnAnalyze.isEnabled = false
        binding.btnAnalyze.text = "Menganalisis Wajah & Kondisi Kulit..."
        binding.tvError.visibility = View.GONE
        binding.btnForceCloseUp.visibility = View.GONE

        lifecycleScope.launch {
            try {
                when (val outcome = classifier.classify(bmp, "umum", allowCloseUp = forceCloseUp)) {
                    is SkinAnalysisOutcome.Rejected -> {
                        binding.cardResult.visibility = View.GONE
                        showError(outcome.reason)
                        binding.btnForceCloseUp.visibility =
                            if (outcome.canFallbackToCloseUp) View.VISIBLE else View.GONE
                    }
                    is SkinAnalysisOutcome.Success -> {
                        binding.btnForceCloseUp.visibility = View.GONE
                        val result = outcome.result
                        renderPredictionResult(result)

                        val saved =
                            runCatching { historyService.insertHistory(result) }.getOrDefault(false)
                        if (saved) {
                            loadHistoryFromSupabase()
                        } else {
                            binding.tvHistoryStatus.text =
                                "Hasil tampil, tetapi gagal menyimpan ke Supabase (cek koneksi internet)."
                        }
                    }
                }
            } catch (e: Exception) {
                showError("Gagal menganalisis foto secara lokal: ${e.message}")
            } finally {
                binding.progressAnalyze.visibility = View.GONE
                binding.btnAnalyze.isEnabled = true
                binding.btnAnalyze.text = "Analisis Penyakit Kulit Wajah"
            }
        }
    }

    // Tampilkan hasil tebakan, peringatan kalau keyakinan rendah, gambar berkotak, dan daftar persen tiap kelas
    private fun renderPredictionResult(result: SkinPredictionResult) {
        binding.cardResult.visibility = View.VISIBLE
        binding.btnReset.visibility = View.VISIBLE

        binding.tvResultTitle.text = result.displayName
        binding.tvSeverityBadge.text = result.severity
        applySeverityStyle(result.severity)

        binding.tvConfidence.text = String.format(
            Locale.US,
            "Tingkat Keyakinan Model: %.2f%%",
            result.confidence
        )

        if (result.lowConfidence && result.confidenceWarning != null) {
            binding.tvLowConfidenceWarning.visibility = View.VISIBLE
            binding.tvLowConfidenceWarning.text = result.confidenceWarning
        } else {
            binding.tvLowConfidenceWarning.visibility = View.GONE
        }

        binding.tvFaceMode.text = if (result.faceDetected) {
            "Bounding Box Aktif"
        } else {
            "Mode Close-up"
        }

        binding.imgAnnotatedResult.setImageBitmap(result.annotatedBitmap)
        binding.tvDescription.text = result.description
        binding.tvCareRecommendation.text = result.careRecommendation
        binding.tvMedicalNote.text = "${result.medicalNote}\n\n${result.disclaimer}"

        renderProbabilities(result.probabilities)
    }

    private fun renderProbabilities(probabilities: List<ClassProbability>) {
        val container = binding.layoutProbabilities
        container.removeAllViews()

        probabilities.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 16
                }
            }

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val labelTv = TextView(this).apply {
                text = item.displayName
                textSize = 12.5f
                setTextColor(Color.parseColor("#0F172A"))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            val pctTv = TextView(this).apply {
                text = String.format(Locale.US, "%.1f%%", item.confidence)
                textSize = 12.5f
                setTextColor(Color.parseColor("#0F172A"))
                setTypeface(null, android.graphics.Typeface.BOLD)
            }

            header.addView(labelTv)
            header.addView(pctTv)

            val bar = ProgressBar(
                this,
                null,
                android.R.attr.progressBarStyleHorizontal
            ).apply {
                max = 100
                progress = item.confidence.toInt().coerceIn(0, 100)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    14
                ).apply {
                    topMargin = 6
                }
            }

            row.addView(header)
            row.addView(bar)
            container.addView(row)
        }
    }

    private fun applySeverityStyle(severity: String) {
        when (severity) {
            "Sehat" -> {
                binding.tvSeverityBadge.setBackgroundColor(Color.parseColor("#D1FAE5"))
                binding.tvSeverityBadge.setTextColor(Color.parseColor("#065F46"))
            }
            "Segera Konsultasi" -> {
                binding.tvSeverityBadge.setBackgroundColor(Color.parseColor("#FEE2E2"))
                binding.tvSeverityBadge.setTextColor(Color.parseColor("#991B1B"))
            }
            "Perlu Perhatian" -> {
                binding.tvSeverityBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                binding.tvSeverityBadge.setTextColor(Color.parseColor("#92400E"))
            }
            else -> {
                binding.tvSeverityBadge.setBackgroundColor(Color.parseColor("#E0F2FE"))
                binding.tvSeverityBadge.setTextColor(Color.parseColor("#075985"))
            }
        }
    }

    // Ambil daftar riwayat pemeriksaan terbaru dari Supabase
    private fun loadHistoryFromSupabase() {
        binding.tvHistoryStatus.text = "Memuat riwayat dari Supabase..."
        lifecycleScope.launch {
            try {
                val items = historyService.fetchHistory(limit = 15)
                renderHistoryList(items)
            } catch (e: Exception) {
                binding.tvHistoryStatus.text = "Gagal memuat riwayat Supabase: ${e.message}"
            }
        }
    }

    private fun renderHistoryList(items: List<SupabaseHistoryItem>) {
        val container = binding.layoutHistoryList
        container.removeAllViews()

        if (items.isEmpty()) {
            binding.tvHistoryStatus.text = "Belum ada riwayat pemeriksaan tersimpan."
            return
        }

        binding.tvHistoryStatus.text =
            "Tersinkronisasi dengan Supabase (${items.size} riwayat). Ketuk item untuk lihat foto & detail:"

        items.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(16, 16, 16, 16)
                setBackgroundColor(Color.parseColor("#F8FAFC"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 12
                }
                setOnClickListener {
                    showHistoryDetailDialog(item)
                }
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            val titleTv = TextView(this).apply {
                text = item.displayName
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }

            val timeShort = item.createdAt.take(16).replace('T', ' ')
            val subTv = TextView(this).apply {
                text = "$timeShort | ${item.severity}"
                setTextColor(Color.parseColor("#475569"))
                textSize = 12f
            }

            textCol.addView(titleTv)
            textCol.addView(subTv)

            val pctTv = TextView(this).apply {
                text = String.format(Locale.US, "%.1f%%", item.confidence)
                setTextColor(Color.parseColor("#0F766E"))
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(12, 0, 12, 0)
            }

            val deleteBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "Hapus"
                textSize = 11.5f
                setOnClickListener {
                    lifecycleScope.launch {
                        val ok = runCatching { historyService.deleteHistory(item.id) }.getOrDefault(false)
                        if (ok) loadHistoryFromSupabase()
                    }
                }
            }

            row.addView(textCol)
            row.addView(pctTv)
            row.addView(deleteBtn)
            container.addView(row)
        }
    }

    // Munculkan kotak rincian riwayat lengkap dengan foto yang tersimpan
    private fun showHistoryDetailDialog(item: SupabaseHistoryItem) {
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 32, 44, 16)
        }

        if (item.imageBase64.isNotEmpty()) {
            runCatching {
                val bytes = Base64.decode(item.imageBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()?.let { bmp ->
                val imgView = ImageView(this).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = 24
                    }
                }
                content.addView(imgView)
            }
        } else {
            val noPhotoTv = TextView(this).apply {
                text = "(Foto tidak tersedia untuk riwayat lama sebelum pembaruan)"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12.5f
                setPadding(0, 0, 0, 16)
            }
            content.addView(noPhotoTv)
        }

        val timeShort = item.createdAt.take(19).replace('T', ' ')
        val modeText = if (item.faceDetected) "Bounding Box Aktif" else "Mode Close-up"
        val infoTv = TextView(this).apply {
            text = buildString {
                append("Kondisi: ${item.displayName}\n")
                append("Confidence: ${String.format(Locale.US, "%.2f%%", item.confidence)}\n")
                append("Tingkat: ${item.severity}\n")
                append("Deteksi Wajah: $modeText\n")
                append("Waktu: $timeShort\n\n")
                append("Saran Perawatan:\n${item.careRecommendation}")
                if (item.probabilitiesSummary.isNotEmpty()) {
                    append("\n\nProbabilitas Semua Kelas:\n${item.probabilitiesSummary}")
                }
            }
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 13.5f
        }
        content.addView(infoTv)
        scroll.addView(content)

        AlertDialog.Builder(this)
            .setTitle("Detail Riwayat Pemeriksaan")
            .setView(scroll)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showError(msg: String) {
        binding.tvError.text = msg
        binding.tvError.visibility = View.VISIBLE
    }
}
