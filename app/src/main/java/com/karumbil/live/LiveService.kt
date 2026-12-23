package com.karumbil.live

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.widget.Toast
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageFilterRender
import com.pedro.encoder.input.sources.audio.*
import com.pedro.encoder.input.sources.video.NoVideoSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.generic.GenericStream

class LiveService : Service(), ConnectChecker {
    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (stream != null) return START_NOT_STICKY
        notifyRunning()
        try { start(intent) } catch (e: Exception) { say("തുടങ്ങാനായില്ല: ${e.message}"); stopSelf() }
        return START_NOT_STICKY
    }

    private fun notifyRunning() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("live", "Live", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, LiveService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "live")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("കരുമ്പിൽ ലൈവ്")
            .addAction(Notification.Action.Builder(null, "നിർത്തുക", stop).build())
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(1, n, type)
    }

    @Suppress("DEPRECATION")
    private fun start(i: Intent) {
        val (w, h, rate) = listOf(
            Triple(854, 480, 1_500_000), Triple(1280, 720, 3_000_000), Triple(1920, 1080, 5_000_000)
        )[i.getIntExtra("quality", 1)]
        val portrait = i.getBooleanExtra("portrait", false)
        val s = GenericStream(baseContext, this, NoVideoSource(), MicrophoneSource())
        stream = s
        s.getGlInterface().setForceRender(true, 30)
        check(s.prepareVideo(w, h, rate, fps = 30, iFrameInterval = 2, rotation = if (portrait) 90 else 0) &&
            s.prepareAudio(44100, true, 128_000)) { "ഈ ക്വാളിറ്റി ഫോണിൽ പറ്റില്ല" }
        val p = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(i.getIntExtra("code", 0), i.getParcelableExtra("data")!!)!!
        projection = p
        s.changeVideoSource(ScreenSource(applicationContext, p))
        when (i.getIntExtra("audio", 0)) {
            0 -> s.changeAudioSource(InternalAudioSource(p))
            2 -> s.changeAudioSource(MixAudioSource(p))
        }
        i.getStringExtra("logo")?.let { addLogo(s, Uri.parse(it), i.getIntExtra("corner", 0), if (portrait) h.toFloat() / w else w.toFloat() / h) }
        s.getStreamClient().setReTries(10)
        s.startStream(i.getStringExtra("url")!!)
    }

    private fun addLogo(s: GenericStream, uri: Uri, corner: Int, frameRatio: Float) {
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return
        val logo = ImageFilterRender()
        s.getGlInterface().addFilter(logo)
        logo.setImage(bmp)
        val width = 18f // ഫ്രെയിം വീതിയുടെ ശതമാനം
        logo.setScale(width, width * frameRatio * bmp.height / bmp.width)
        logo.setPosition(listOf(TranslateTo.TOP_RIGHT, TranslateTo.TOP_LEFT, TranslateTo.BOTTOM_RIGHT, TranslateTo.BOTTOM_LEFT)[corner])
    }

    private fun say(t: String) { main.post { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() } }

    override fun onConnectionStarted(url: String) {}
    override fun onConnectionSuccess() = say("ലൈവ് തുടങ്ങി")
    override fun onConnectionFailed(reason: String) {
        main.post {
            if (stream?.getStreamClient()?.reTry(5000, reason) == true) say("വീണ്ടും കണക്ട് ചെയ്യുന്നു")
            else { say("കണക്ഷൻ പരാജയപ്പെട്ടു: $reason"); stopSelf() }
        }
    }
    override fun onNewBitrate(bitrate: Long) {}
    override fun onDisconnect() {}
    override fun onAuthError() = say("സ്ട്രീം കീ പരിശോധിക്കുക")
    override fun onAuthSuccess() {}

    override fun onDestroy() {
        stream?.let { if (it.isStreaming) it.stopStream(); it.release() }
        projection?.stop()
        stream = null
        super.onDestroy()
    }
}
