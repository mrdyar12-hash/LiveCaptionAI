package com.livecaption.ai

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val EXTRA_TARGET_LANGUAGE = "target_language"
        const val EXTRA_BACKEND_URL = "backend_url"
        const val EXTRA_APP_TOKEN = "app_token"
        private const val CHANNEL_ID = "livecaption_capture"
        private const val NOTIFICATION_ID = 71
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_BYTES = SAMPLE_RATE * 2 * 4 // four seconds, mono PCM16
    }

    private var projection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var overlay: TextView? = null
    private var windowManager: WindowManager? = null
    private val running = AtomicBoolean(false)
    private val audioQueue = ArrayBlockingQueue<ByteArray>(40)
    private var targetLanguage = "ar"
    private var backendUrl = ""
    private var appToken = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        targetLanguage = intent.getStringExtra(EXTRA_TARGET_LANGUAGE) ?: "ar"
        backendUrl = (intent.getStringExtra(EXTRA_BACKEND_URL) ?: "").trim().trimEnd('/')
        appToken = intent.getStringExtra(EXTRA_APP_TOKEN) ?: ""
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null || backendUrl.isBlank()) {
            stopSelf(); return START_NOT_STICKY
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, null)
        showOverlay()
        startAudioCapture()
        return START_NOT_STICKY
    }

    private fun startAudioCapture() {
        val mediaProjection = projection ?: return
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) { updateCaption("تعذر تهيئة التقاط الصوت على هذا الجهاز"); return }
        val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        audioRecord = AudioRecord.Builder().setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuffer * 4, CHUNK_BYTES))
            .setAudioPlaybackCaptureConfig(config).build()
        try {
            audioRecord?.startRecording()
            running.set(true)
            updateCaption("يتم الاستماع إلى صوت الفيديو…")
            thread(name = "PlaybackAudioCapture") {
                val shorts = ShortArray(2048)
                while (running.get()) {
                    val count = audioRecord?.read(shorts, 0, shorts.size) ?: 0
                    if (count > 0) {
                        val bytes = ByteArray(count * 2)
                        for (i in 0 until count) {
                            bytes[i * 2] = (shorts[i].toInt() and 0xff).toByte()
                            bytes[i * 2 + 1] = ((shorts[i].toInt() shr 8) and 0xff).toByte()
                        }
                        if (!audioQueue.offer(bytes)) {
                            audioQueue.poll()
                            audioQueue.offer(bytes)
                        }
                    } else if (count < 0) {
                        updateCaption("تعذر قراءة صوت الجهاز (${count})")
                        break
                    }
                }
            }
            thread(name = "CaptionStreamingWorker") { processAudioQueue() }
        } catch (e: SecurityException) {
            updateCaption("التطبيق الذي تشاهده لا يسمح بالتقاط صوته")
        } catch (e: Exception) {
            updateCaption("حدث خطأ أثناء التقاط الصوت: ${e.message ?: "غير معروف"}")
        }
    }

    private fun processAudioQueue() {
        val batch = ByteArrayOutputStream(CHUNK_BYTES)
        while (running.get()) {
            try {
                val next = audioQueue.take()
                batch.write(next)
                if (batch.size() >= CHUNK_BYTES) {
                    val pcm = batch.toByteArray()
                    batch.reset()
                    try {
                        val result = sendForTranslation(pcm)
                        if (result.isNotBlank()) updateCaption(result)
                    } catch (e: Exception) {
                        updateCaption("تعذر الاتصال بمحرك الترجمة. تحقق من الخادم والإنترنت.")
                    }
                }
            } catch (_: InterruptedException) { break }
        }
    }

    private fun sendForTranslation(pcm: ByteArray): String {
        val boundary = "----LiveCaption${UUID.randomUUID()}"
        val url = URL("$backendUrl/translate")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
            if (appToken.isNotBlank()) setRequestProperty("X-App-Token", appToken)
        }
        try {
            DataOutputStream(connection.outputStream).use { out ->
                out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"target_language\"\r\n\r\n$targetLanguage\r\n")
                out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
                out.write(wavHeader(pcm.size))
                out.write(pcm)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            if (code !in 200..299) throw IllegalStateException("HTTP $code: $body")
            return JSONObject(body).optString("text", "").trim()
        } finally { connection.disconnect() }
    }

    private fun wavHeader(dataLength: Int): ByteArray {
        val total = dataLength + 36
        val header = ByteArrayOutputStream(44)
        val out = DataOutputStream(header)
        fun ascii(s: String) = out.writeBytes(s)
        fun le16(v: Int) { out.writeByte(v and 0xff); out.writeByte((v shr 8) and 0xff) }
        fun le32(v: Int) { le16(v); le16(v shr 16) }
        ascii("RIFF"); le32(total); ascii("WAVEfmt "); le32(16); le16(1); le16(1)
        le32(SAMPLE_RATE); le32(SAMPLE_RATE * 2); le16(2); le16(16); ascii("data"); le32(dataLength)
        return header.toByteArray()
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val text = TextView(this).apply {
            this.text = "LiveCaption AI\nجاري الاتصال…"
            textSize = 18f; setTextColor(0xFFFFFFFF.toInt()); setPadding(24, 16, 24, 16)
            setBackgroundColor(0xDD111827.toInt()); gravity = Gravity.CENTER
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 110 }
        var startY = 0; var initialY = 0
        text.setOnTouchListener { view: View, event: MotionEvent ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startY = event.rawY.toInt(); initialY = params.y; true }
                MotionEvent.ACTION_MOVE -> { params.y = (initialY + startY - event.rawY.toInt()).coerceAtLeast(0); windowManager?.updateViewLayout(view, params); true }
                else -> false
            }
        }
        overlay = text
        try { windowManager?.addView(text, params) } catch (_: Exception) { }
    }

    private fun updateCaption(value: String) { overlay?.post { overlay?.text = value } }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Live caption audio capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("LiveCaption AI").setContentText("التقاط صوت الجهاز والترجمة قيد التشغيل")
            .setSmallIcon(android.R.drawable.ic_media_play).setOngoing(true).build()
    }

    override fun onDestroy() {
        running.set(false); audioQueue.clear(); audioQueue.offer(ByteArray(0))
        try { audioRecord?.stop() } catch (_: Exception) { }
        audioRecord?.release(); audioRecord = null
        try { overlay?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        overlay = null
        projection?.stop(); projection = null
        super.onDestroy()
    }
}
