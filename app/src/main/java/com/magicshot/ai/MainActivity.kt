package com.magicshot.ai

import android.Manifest.permission.*
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import androidx.camera.core.CameraSelector
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.video.*
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private lateinit var camera: LifecycleCameraController
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var strip: LinearLayout
    private var recording: Recording? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(CAMERA)) start() else status.text = "Allow camera permission in Settings"
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private val red = 0xFFFF1F3D.toInt()
    private var delay = 0
    private var torch = false
    private var front = false

    private fun shape(fill: Int, oval: Boolean = false) = GradientDrawable().apply {
        if (oval) this.shape = GradientDrawable.OVAL else cornerRadius = 12f
        setColor(fill); setStroke(if (oval) 10 else 3, red)
    }
    private fun label(value: String) = TextView(this).apply {
        text = value; setTextColor(red); typeface = Typeface.MONOSPACE; textSize = 14f
        gravity = Gravity.CENTER; setPadding(24, 20, 24, 20)
    }
    private fun chip(value: String, action: TextView.() -> Unit) = label(value).apply {
        background = shape(0xB0000000.toInt()); setOnClickListener { action() }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        camera = LifecycleCameraController(this)
        val preview = PreviewView(this).apply { controller = camera }
        status = label("> READY_ record 5-15 sec")
        strip = LinearLayout(this)
        button = Button(this).apply { background = shape(red, true); isEnabled = false; setOnClickListener { shutter() } }
        // Viewfinder corner brackets
        val overlay = object : View(this) {
            val pen = Paint().apply { color = red; strokeWidth = 6f }
            override fun onDraw(c: Canvas) {
                for (x in listOf(40f, width - 40f)) for (y in listOf(40f, height - 40f)) {
                    c.drawLine(x, y, if (x < width / 2) x + 80 else x - 80, y, pen)
                    c.drawLine(x, y, x, if (y < height / 2) y + 80 else y - 80, pen)
                }
            }
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(chip("TORCH") {
                torch = !torch; camera.enableTorch(torch); text = if (torch) "TORCH ON" else "TORCH"
            })
            addView(chip("TIMER 0s") { delay = if (delay == 0) 3 else 0; text = "TIMER ${delay}s" })
            addView(chip("FLIP") {
                if (recording == null && button.isEnabled) {
                    front = !front
                    camera.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                }
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.BLACK)
            addView(top, LinearLayout.LayoutParams(-1, -2))
            addView(FrameLayout(context).apply { addView(preview); addView(overlay) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(status, LinearLayout.LayoutParams(-1, -2))
            addView(strip, LinearLayout.LayoutParams(-1, 180))
            addView(button, LinearLayout.LayoutParams(200, 200).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, 16, 0, 24) })
        })
        permissions.launch(arrayOf(CAMERA, RECORD_AUDIO))
    }

    private fun shutter() {
        if (recording != null || delay == 0) toggle() else countdown(delay)
    }

    private fun countdown(n: Int) {
        button.isEnabled = false
        if (n == 0) { button.isEnabled = true; toggle(); return }
        status.text = "> STARTING IN $n"
        button.postDelayed({ countdown(n - 1) }, 1000)
    }

    private fun start() {
        camera.setEnabledUseCases(CameraController.VIDEO_CAPTURE)
        camera.videoCaptureQualitySelector = QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))
        camera.bindToLifecycle(this)
        button.isEnabled = true
    }

    private fun values(name: String, mime: String, folder: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun toggle() {
        recording?.let { it.stop(); recording = null; button.isEnabled = false; return }
        val output = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values("MS_${System.currentTimeMillis()}.mp4", "video/mp4", "Movies/MagicShot")).build()
        strip.removeAllViews()
        recording = camera.startRecording(output, AudioConfig.create(granted(RECORD_AUDIO)),
            ContextCompat.getMainExecutor(this)) { event ->
            if (event is VideoRecordEvent.Status) {
                status.text = "> REC ● ${event.recordingStats.recordedDurationNanos / 1_000_000_000}s"
            }
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                button.background = shape(red, true)
                analyse(event.outputResults.outputUri)
            }
        }
        button.background = shape(0xFF400008.toInt(), true)
        status.text = "> REC ●"
    }

    private fun analyse(video: Uri) {
        button.isEnabled = false
        status.text = "> AI SCANNING FRAMES..."
        thread {
            val reader = MediaMetadataRetriever()
            val detector = FaceDetection.getClient(FaceDetectorOptions.Builder()
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build())
            val poser = PoseDetection.getClient(PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE).build())
            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            val message = try {
                reader.setDataSource(this, video)
                val length = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                fun frame(ms: Long) = reader.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                var previous: IntArray? = null
                val found = (0 until length step maxOf(300L, length / 60)).mapNotNull { t ->
                    reader.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 720, 720)?.let { bmp ->
                        val image = InputImage.fromBitmap(bmp, 0)
                        val poseTask = poser.process(image)
                        val faces = Tasks.await(detector.process(image))
                        // The weakest face sets the score, so one blink lowers a group shot
                        val face = faces.minOfOrNull {
                            val eyes = minOf(it.leftEyeOpenProbability ?: 0f, it.rightEyeOpenProbability ?: 0f)
                            val front = 1 - minOf(Math.abs(it.headEulerAngleY) / 45f, 1f)
                            0.4 * (it.smilingProbability ?: 0f) + 0.4 * eyes + 0.2 * front
                        }
                        val small = thumbnail(bmp)
                        val motion = previous?.let { old -> small.indices.sumOf { Math.abs(small[it] - old[it]) } / (255.0 * small.size) } ?: 0.0
                        previous = small
                        val pose = Tasks.await(poseTask)
                        fun y(type: Int) = pose.getPoseLandmark(type)?.takeIf { it.inFrameLikelihood > 0.6f }?.position?.y
                        fun raised(wrist: Int, shoulder: Int): Boolean {
                            val w = y(wrist) ?: return false
                            return w < (y(shoulder) ?: return false)
                        }
                        val hip = y(PoseLandmark.LEFT_HIP)?.let { l -> y(PoseLandmark.RIGHT_HIP)?.let { (l + it) / 2 / bmp.height } }
                        val hands = raised(PoseLandmark.LEFT_WRIST, PoseLandmark.LEFT_SHOULDER) ||
                            raised(PoseLandmark.RIGHT_WRIST, PoseLandmark.RIGHT_SHOULDER)
                        Moment(t, face, sharpness(bmp), motion, hip, hands)
                    }
                }
                val maxSharp = found.maxOfOrNull { it.sharp }?.coerceAtLeast(1.0) ?: 1.0
                val maxMotion = found.maxOfOrNull { it.motion }?.coerceAtLeast(0.01) ?: 1.0
                // Hips well above their usual height suggest a jump
                val usualHip = found.mapNotNull { it.hip }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
                fun score(m: Moment): Double {
                    val jump = m.hip?.let { ((usualHip - it) * 5.0).coerceIn(0.0, 1.0) } ?: 0.0
                    val bonus = 0.3 * jump + if (m.hands) 0.1 else 0.0
                    val sharp = m.sharp / maxSharp
                    val action = m.motion / maxMotion
                    return bonus + (m.face?.let { 0.5 * it + 0.3 * sharp + 0.2 * action } ?: (0.6 * sharp + 0.4 * action))
                }
                val best = mutableListOf<Long>()
                for (m in found.sortedByDescending { score(it) }) {
                    if (best.size < 5 && best.none { Math.abs(it - m.t) < 800 }) best.add(m.t)
                }
                var saved = 0
                for (t in best) frame(t)?.let { save(it); saved++ }
                var tags = ""
                best.firstOrNull()?.let { t -> frame(t) }?.let { top ->
                    save(enhance(top))
                    tags = Tasks.await(labeler.process(InputImage.fromBitmap(top, 0))).take(3).joinToString { it.text }
                }
                "Saved $saved photos + 1 boosted copy. $tags"
            } catch (e: Exception) {
                "Could not process video: ${e.message}"
            } finally {
                reader.release()
                detector.close()
                poser.close()
                labeler.close()
            }
            runOnUiThread { status.text = message; button.isEnabled = true }
        }
    }

    private class Moment(val t: Long, val face: Double?, val sharp: Double, val motion: Double,
        val hip: Float?, val hands: Boolean)

    // Auto levels: stretch each photo's own dark-to-light range, plus a little colour
    private fun enhance(source: Bitmap): Bitmap {
        val small = thumbnail(source).sortedArray()
        val low = minOf(small[10], 60)
        val gain = (255f / maxOf(small[1013] - low, 1)).coerceIn(1f, 1.4f)
        val shift = -low * gain
        val color = ColorMatrix().apply { setSaturation(1.15f) }
        color.postConcat(ColorMatrix(floatArrayOf(
            gain, 0f, 0f, 0f, shift,  0f, gain, 0f, 0f, shift,
            0f, 0f, gain, 0f, shift,  0f, 0f, 0f, 1f, 0f)))
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(source, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(color) })
        return out
    }

    // Tiny grayscale copy, used to measure movement between frames
    private fun thumbnail(source: Bitmap): IntArray {
        val b = Bitmap.createScaledBitmap(source, 32, 32, true)
        return IntArray(1024) { i -> b.getPixel(i % 32, i / 32).let { ((it shr 16 and 255) + (it shr 8 and 255) + (it and 255)) / 3 } }
    }

    // Variance of a Laplacian filter: higher means less blur
    private fun sharpness(source: Bitmap): Double {
        val b = Bitmap.createScaledBitmap(source, 240, 240 * source.height / source.width, true)
        fun g(x: Int, y: Int) = b.getPixel(x, y).let { ((it shr 16 and 255) + (it shr 8 and 255) + (it and 255)) / 3 }
        var sum = 0.0; var squares = 0.0; var n = 0
        for (y in 1 until b.height - 1) for (x in 1 until b.width - 1) {
            val v = 4 * g(x, y) - g(x - 1, y) - g(x + 1, y) - g(x, y - 1) - g(x, y + 1)
            sum += v; squares += v * v; n++
        }
        return squares / n - (sum / n) * (sum / n)
    }

    private fun save(photo: Bitmap) {
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values("MS_${System.nanoTime()}.jpg", "image/jpeg", "Pictures/MagicShot"))!!
        contentResolver.openOutputStream(uri)!!.use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        runOnUiThread {
            strip.addView(ImageView(this).apply {
                setImageURI(uri)
                // Tap a result to open it full screen
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (e: ActivityNotFoundException) { status.text = "> No gallery app found" }
                }
            }, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
}
