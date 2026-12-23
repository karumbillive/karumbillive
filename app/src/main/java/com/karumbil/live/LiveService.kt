package com.karumbil.live

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.ContentValues
import android.graphics.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.opengl.GLES20
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.*
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.BaseFilterRender
import com.pedro.encoder.input.gl.render.filters.`object`.ImageFilterRender
import com.pedro.encoder.input.sources.audio.*
import com.pedro.encoder.input.sources.video.NoVideoSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.generic.GenericStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class LiveService : Service(), ConnectChecker {
    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var panel: LinearLayout? = null
    private var cropBoxView: View? = null
    private var args: Intent? = null
    private var pauseCover: ImageFilterRender? = null
    private var video: File? = null
    private var portrait = false
    private var seconds = 0
    private var finished = false
    private var clock: TextView? = null
    private var cropRect = RectF(0f, 0f, 1f, 1f)

    private val tick = object : Runnable {
        override fun run() {
            if (pauseCover == null) seconds++
            clock?.text = time()
            main.postDelayed(this, 1000)
        }
    }
    private val fade = Runnable { panel?.alpha = 0.4f }

    private fun time() = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        if (intent.action == "stop") { finishLive(); return START_NOT_STICKY }
        if (args != null) return START_NOT_STICKY
        args = intent
        cropRect = RectF(
            intent.getFloatExtra("crop_left", 0f).coerceIn(0f, 0.9f),
            intent.getFloatExtra("crop_top", 0f).coerceIn(0f, 0.9f),
            intent.getFloatExtra("crop_right", 1f).coerceIn(0.1f, 1f),
            intent.getFloatExtra("crop_bottom", 1f).coerceIn(0.1f, 1f)
        )
        try {
            notifyRunning()
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>("data")!!
            val p = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra("code", 0), data)!!
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = finishLive()
            }, main)
            projection = p
            showSetup()
        } catch (e: Exception) { say("Could not start: ${e.message}"); stopSelf() }
        return START_NOT_STICKY
    }

    private fun notifyRunning() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("live", "Live", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, LiveService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "live")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Karumbil Live")
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(1, n, type)
    }

    private fun showPanel(vararg views: View) {
        val old = panel
        val lp = (old?.layoutParams as? WindowManager.LayoutParams) ?: WindowManager.LayoutParams(-2, -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        main.removeCallbacks(fade)
        old?.let { windows.removeView(it) }
        panel = LinearLayout(this).apply {
            gravity = Gravity.CENTER; orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24); background = rounded(0xE6101C36.toInt())
            views.forEach { addView(it) }
        }
        windows.addView(panel, lp)
    }

    private fun showCropOverlay() {
        removeCropOverlay()
        val metrics = resources.displayMetrics
        val sw = metrics.widthPixels.toFloat()
        val sh = metrics.heightPixels.toFloat()
        val box = object : View(this) {
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = PINK
                style = Paint.Style.STROKE
                strokeWidth = 8f
            }
            private val dimPaint = Paint().apply {
                color = Color.argb(120, 0, 0, 0)
                style = Paint.Style.FILL
            }
            private var startX = 0f
            private var startY = 0f
            private var dragging = false
            private var current = RectF(cropRect.left * sw, cropRect.top * sh, cropRect.right * sw, cropRect.bottom * sh)

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawRect(0f, 0f, sw, current.top, dimPaint)
                canvas.drawRect(0f, current.bottom, sw, sh, dimPaint)
                canvas.drawRect(0f, current.top, current.left, current.bottom, dimPaint)
                canvas.drawRect(current.right, current.top, sw, current.bottom, dimPaint)
                canvas.drawRect(current, borderPaint)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.x.coerceIn(0f, sw)
                        startY = event.y.coerceIn(0f, sh)
                        dragging = true
                        current.set(startX, startY, startX + 20f, startY + 20f)
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> if (dragging) {
                        val ex = event.x.coerceIn(0f, sw)
                        val ey = event.y.coerceIn(0f, sh)
                        current.set(minOf(startX, ex), minOf(startY, ey), maxOf(startX, ex), maxOf(startY, ey))
                        invalidate()
                    }
                    MotionEvent.ACTION_UP -> {
                        dragging = false
                        if (current.width() > 80f && current.height() > 80f) {
                            cropRect.set(
                                (current.left / sw).coerceIn(0f, 0.9f),
                                (current.top / sh).coerceIn(0f, 0.9f),
                                (current.right / sw).coerceIn(0.1f, 1f),
                                (current.bottom / sh).coerceIn(0.1f, 1f)
                            )
                            say("Crop area selected")
                        }
                    }
                }
                return true
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        cropBoxView = box
        windows.addView(box, lp)
    }

    private fun removeCropOverlay() {
        cropBoxView?.let { windows.removeView(it) }
        cropBoxView = null
    }

    private fun text(t: String, size: Float = 16f) = TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(16, 8, 16, 8)
    }

    private fun button(t: String, color: Int = BLUE, run: () -> Unit) = text(t, 18f).apply {
        background = rounded(color); setPadding(36, 24, 36, 24)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(8, 8, 8, 8) }
        setOnClickListener { run() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply { views.forEach { addView(it) } }

    private fun showSetup() {
        val choice = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("Landscape", "Portrait").forEachIndexed { n, name ->
            choice.addView(RadioButton(this).apply { id = n + 1; text = name; setTextColor(Color.WHITE) })
        }
        choice.check(1)
        showPanel(
            text("Open your video, select area, then start"),
            choice,
            row(
                button("Select Area", BLUE) { showCropOverlay() },
                button("Reset Crop") { cropRect.set(0f, 0f, 1f, 1f); removeCropOverlay(); say("Crop reset") }
            ),
            text("00:00:00", 28f),
            row(
                button("\u25B6 Start", PINK) {
                    portrait = choice.checkedRadioButtonId == 2
                    removeCropOverlay()
                    try { goLive() } catch (e: Exception) { say("Could not start: ${e.message}"); stopSelf() }
                },
                button("Cancel") { removeCropOverlay(); stopSelf() }
            )
        )
    }

    private fun showControls() {
        val time = text(time(), 14f)
        clock = time
        showPanel(time, row(
            button("\u25B6") { pause(false) },
            button("\u23F8") { pause(true) },
            button("\u23F9", PINK) { finishLive() }))
        var x = 0f; var y = 0f
        time.setOnTouchListener { _, e ->
            val view = panel!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            if (e.action == MotionEvent.ACTION_DOWN) { x = e.rawX - lp.x; y = e.rawY - lp.y; view.alpha = 1f; main.removeCallbacks(fade) }
            if (e.action == MotionEvent.ACTION_MOVE) { lp.x = (e.rawX - x).toInt(); lp.y = (e.rawY - y).toInt(); windows.updateViewLayout(view, lp) }
            if (e.action == MotionEvent.ACTION_UP) main.postDelayed(fade, 3000)
            true
        }
        main.postDelayed(fade, 3000)
    }

    private fun goLive() {
        val i = args!!
        val p = projection!!
        val (w, h, auto) = listOf(
            Triple(854, 480, 1500), Triple(1280, 720, 3000), Triple(1920, 1080, 5000)
        )[i.getIntExtra("quality", 1)]
        val rate = listOf(auto, 2000, 3000, 4500, 6000)[i.getIntExtra("bitrate", 0)] * 1000
        val fps = if (i.getIntExtra("fps", 0) == 1) 60 else 30
        val s = GenericStream(baseContext, this, NoVideoSource(), MicrophoneSource())
        stream = s
        s.getGlInterface().setForceRender(true, fps)
        check(s.prepareVideo(w, h, rate, fps = fps, iFrameInterval = 2, rotation = if (portrait) 90 else 0) &&
            s.prepareAudio(44100, true, 128_000)) { "This quality is not supported on this phone" }
        s.changeVideoSource(ScreenSource(applicationContext, p))
        when (i.getIntExtra("audio", 0)) {
            0 -> s.changeAudioSource(InternalAudioSource(p))
            2 -> s.changeAudioSource(MixAudioSource(p))
        }
        if (cropRect.left > 0.005f || cropRect.top > 0.005f || cropRect.right < 0.995f || cropRect.bottom < 0.995f) {
            s.getGlInterface().addFilter(CropFilterRender(cropRect.left, cropRect.top, cropRect.right, cropRect.bottom))
        }
        addLogo(s, i.getStringExtra("logo"), i.getIntExtra("corner", 0))
        s.getStreamClient().setReTries(10)
        s.startStream(i.getStringExtra("url")!!)
        if (i.getBooleanExtra("record", true)) {
            val file = File(getExternalFilesDir(null), "KarumbilLive_${System.currentTimeMillis()}.mp4")
            s.startRecord(file.absolutePath) { }
            video = file
        }
        showControls()
        main.postDelayed(tick, 1000)
    }

    private fun pause(on: Boolean) {
        val s = stream ?: return
        if (on == (pauseCover != null)) return
        if (on) {
            val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            Canvas(bmp).apply {
                drawColor(Color.BLACK)
                drawText("We will be right back", 320f, 190f,
                    Paint().apply { color = Color.WHITE; textSize = 40f; textAlign = Paint.Align.CENTER; isAntiAlias = true })
            }
            val cover = ImageFilterRender()
            s.getGlInterface().addFilter(cover)
            cover.setImage(bmp)
            cover.setScale(100f, 100f)
            pauseCover = cover
        } else {
            s.getGlInterface().removeFilter(pauseCover!!)
            pauseCover = null
        }
        when (val a = s.audioSource) {
            is MicrophoneSource -> if (on) a.mute() else a.unMute()
            is InternalAudioSource -> if (on) a.mute() else a.unMute()
            is MixAudioSource -> if (on) a.mute() else a.unMute()
        }
        say(if (on) "Paused" else "Live again")
    }

    private fun finishLive() {
        if (finished) return
        finished = true
        main.removeCallbacks(tick)
        removeCropOverlay()
        stream?.let {
            if (it.isRecording) it.stopRecord()
            if (it.isStreaming) it.stopStream()
        }
        val file = video
        if (file == null || !file.exists()) { stopSelf(); return }
        showPanel(text("Stream ended  " + time()),
            row(button("Save video", PINK) { save(file) }, button("Discard") { file.delete(); stopSelf() }))
    }

    private fun save(file: File) {
        showPanel(text("Saving..."))
        Thread {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/KarumbilLive")
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
                contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                file.delete()
                say("Saved to Movies/KarumbilLive")
            } catch (e: Exception) { say("Save failed: ${e.message}") }
            main.post { stopSelf() }
        }.start()
    }

    private fun addLogo(s: GenericStream, uri: String?, corner: Int) {
        val bmp = if (uri == null) BitmapFactory.decodeResource(resources, R.drawable.logo)
            else contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) } ?: return
        val logo = ImageFilterRender()
        s.getGlInterface().addFilter(logo)
        logo.setImage(bmp)
        val width = listOf(14f, 20f, 28f)[args!!.getIntExtra("size", 0)]
        val frameRatio = if (portrait) 9f / 16 else 16f / 9
        logo.setScale(width, width * frameRatio * bmp.height / bmp.width)
        logo.setPosition(listOf(TranslateTo.TOP_RIGHT, TranslateTo.TOP_LEFT, TranslateTo.BOTTOM_RIGHT, TranslateTo.BOTTOM_LEFT)[corner])
    }

    private fun say(t: String) { main.post { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() } }

    override fun onConnectionStarted(url: String) {}
    override fun onConnectionSuccess() = say("You are live")
    override fun onConnectionFailed(reason: String) {
        main.post {
            if (stream?.getStreamClient()?.reTry(5000, reason) == true) say("Reconnecting")
            else { say("Connection failed: $reason"); finishLive() }
        }
    }
    override fun onNewBitrate(bitrate: Long) {}
    override fun onDisconnect() {}
    override fun onAuthError() = say("Check the stream key")
    override fun onAuthSuccess() {}

    override fun onDestroy() {
        finished = true
        main.removeCallbacks(tick)
        main.removeCallbacks(fade)
        removeCropOverlay()
        panel?.let { windows.removeView(it) }
        panel = null
        stream?.let { if (it.isRecording) it.stopRecord(); if (it.isStreaming) it.stopStream(); it.release() }
        projection?.stop()
        stream = null
        super.onDestroy()
    }

    private class CropFilterRender(
        private val left: Float,
        private val top: Float,
        private val right: Float,
        private val bottom: Float
    ) : BaseFilterRender() {
        private var program = 0
        private var positionHandle = 0
        private var texCoordHandle = 0
        private var samplerHandle = 0
        private var cropHandle = 0

        private val vertexShader = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """.trimIndent()

        private val fragmentShader = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uSampler;
            uniform vec4 uCrop;
            void main() {
                vec2 uv = vec2(
                    mix(uCrop.x, uCrop.z, vTexCoord.x),
                    mix(uCrop.y, uCrop.w, vTexCoord.y)
                );
                gl_FragColor = texture2D(uSampler, uv);
            }
        """.trimIndent()

        private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(floatArrayOf(
                    -1f, -1f, 0f, 0f,
                     1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                     1f,  1f, 1f, 1f
                ))
                position(0)
            }

        override fun initGlFilter(context: Context) {
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexShader)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShader)
            program = GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vs)
                GLES20.glAttachShader(it, fs)
                GLES20.glLinkProgram(it)
            }
            positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
            texCoordHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
            samplerHandle = GLES20.glGetUniformLocation(program, "uSampler")
            cropHandle = GLES20.glGetUniformLocation(program, "uCrop")
        }

        override fun drawFilter() {
            if (program == 0) return
            GLES20.glUseProgram(program)
            quadVertices.position(0)
            GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
            GLES20.glEnableVertexAttribArray(positionHandle)
            quadVertices.position(2)
            GLES20.glVertexAttribPointer(texCoordHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
            GLES20.glEnableVertexAttribArray(texCoordHandle)
            GLES20.glUniform1i(samplerHandle, 0)
            GLES20.glUniform4f(cropHandle, left, top, right, bottom)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        override fun release() {
            if (program != 0) {
                GLES20.glDeleteProgram(program)
                program = 0
            }
        }

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            return shader
        }
    }
}
