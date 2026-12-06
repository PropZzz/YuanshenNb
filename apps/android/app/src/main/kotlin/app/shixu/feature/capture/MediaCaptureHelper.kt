package app.shixu.feature.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Local, transient media; never persisted beyond the active capture session. */
data class CaptureMedia(val kind: String, val mimeType: String, val dataBase64: String, val durationSeconds: Int? = null)

class MediaCaptureHelper(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var audioFile: File? = null
    private var startedAtMs: Long = 0

    suspend fun image(uri: Uri): CaptureMedia = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "请选择系统相册或分享的图片" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 20 * 1024 * 1024) { "原图超过 20 MiB，请先缩小图片" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("无法读取图片，请重新选择")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val size = captureImageSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = generateSequence(1) { it * 2 }.first { sample ->
                bounds.outWidth / sample <= 2560 && bounds.outHeight / sample <= 2560
            }
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("图片格式无法读取")
        try {
            val orientation = runCatching {
                bytes.inputStream().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val transform = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
                }
            }
            val scaled = Bitmap.createScaledBitmap(decoded, size.first, size.second, true)
            val oriented = Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, transform, true)
            try {
                val output = ByteArrayOutputStream()
                check(oriented.compress(Bitmap.CompressFormat.JPEG, 80, output)) { "无法压缩图片" }
                require(output.size() <= 3 * 1024 * 1024) { "压缩后的图片仍过大，请选择其他图片" }
                CaptureMedia("image", "image/jpeg", Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
            } finally {
                if (oriented !== scaled && oriented !== decoded) oriented.recycle()
                if (scaled !== decoded) scaled.recycle()
            }
        } finally { decoded.recycle() }
    }

    /** Must be called only by a visible Activity after RECORD_AUDIO is granted. */
    @androidx.annotation.RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    @Suppress("DEPRECATION")
    fun startRecording(onLimit: () -> Unit) {
        cancelRecording()
        val file = File.createTempFile("capture-", ".m4a", context.cacheDir)
        audioFile = file
        try {
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = next
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioSamplingRate(16000)
            next.setAudioChannels(1)
            next.setAudioEncodingBitRate(64000)
            next.setMaxDuration(60_000)
            next.setOutputFile(file.absolutePath)
            next.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onLimit() }
            next.prepare()
            next.start()
            startedAtMs = android.os.SystemClock.elapsedRealtime()
        } catch (error: Exception) {
            cancelRecording()
            throw error
        }
    }

    fun finishRecording(): CaptureMedia {
        val active = recorder ?: error("尚未开始录音")
        val file = audioFile ?: error("录音不可用")
        try {
            active.stop()
            require(file.length() in 1..(3 * 1024 * 1024)) { "录音为空或超过大小限制，请重新录音" }
            val duration = ((android.os.SystemClock.elapsedRealtime() - startedAtMs) / 1000).toInt().coerceIn(1, 60)
            return CaptureMedia("audio", "audio/mp4", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP), duration)
        } finally { cancelRecording() }
    }

    fun cancelRecording() {
        recorder?.let { active -> runCatching { active.reset() }; runCatching { active.release() } }
        recorder = null
        audioFile?.delete()
        audioFile = null
        startedAtMs = 0
    }
}
