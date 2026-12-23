package com.karumbil.live

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*

const val BLUE = 0xFF12479B.toInt()
const val PINK = 0xFFD6246E.toInt()

fun rounded(color: Int, radius: Float = 36f) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("live", MODE_PRIVATE) }
    private val servers = listOf("rtmps://a.rtmps.youtube.com/live2/", "rtmps://live-api-s.facebook.com:443/rtmp/", "")
    private val choices = mutableMapOf<String, Spinner>()
    private lateinit var box: LinearLayout
    private lateinit var card: LinearLayout
    private lateinit var server: EditText
    private lateinit var key: EditText
    private lateinit var record: Switch

    private val pickLogo = registerForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("logo", uri.toString()).apply()
            toast("Watermark updated")
        }
    }

    private val capture = registerForActivityResult(StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode != RESULT_OK || data == null) return@registerForActivityResult
        val i = Intent(this, LiveService::class.java)
            .putExtra("code", r.resultCode).putExtra("data", data)
            .putExtra("url", server.text.toString().trim().trimEnd('/') + "/" + key.text.toString().trim())
            .putExtra("record", record.isChecked)
            .putExtra("logo", prefs.getString("logo", null))
        choices.forEach { (name, s) -> i.putExtra(name, s.selectedItemPosition) }
        startForegroundService(i)
    }

    private val permissions = registerForActivityResult(RequestMultiplePermissions()) {
        if (it[Manifest.permission.RECORD_AUDIO] == true)
            capture.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        else toast("Audio permission is required")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 80, 40, 80) }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.logo); adjustViewBounds = true; maxHeight = 360 })

        section("Destination")
        spinner("platform", "Platform", "YouTube", "Facebook", "Both (via relay service)")
        server = field("Server URL", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        key = field("Stream key", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        section("Video and audio")
        spinner("quality", "Resolution", "480p", "720p (recommended)", "1080p")
        spinner("fps", "Frame rate", "30 fps", "60 fps")
        spinner("bitrate", "Video bitrate", "Automatic", "2000 kbps", "3000 kbps", "4500 kbps", "6000 kbps")
        spinner("audio", "Audio source", "Phone audio", "Microphone", "Phone audio + microphone")

        section("Watermark and recording")
        spinner("corner", "Logo position", "Top right", "Top left", "Bottom right", "Bottom left")
        spinner("size", "Logo size", "Small", "Medium", "Large")
        card.addView(button("Change logo", BLUE) { pickLogo.launch(arrayOf("image/*")) })
        record = Switch(this).apply { text = "Record a copy while live"; isChecked = true; setPadding(0, 24, 0, 24) }
        card.addView(record)

        box.addView(button("Start stream", PINK) { begin() })
        choices.getValue("quality").setSelection(1)
        choices.getValue("platform").onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                server.setText(prefs.getString("server$i", servers[i]))
                key.setText(prefs.getString("key$i", ""))
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(241, 243, 248)); addView(box) })
    }

    private fun begin() {
        if (server.text.isBlank() || key.text.isBlank()) return toast("Enter the server URL and stream key")
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then tap Start stream again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val i = choices.getValue("platform").selectedItemPosition
        prefs.edit().putString("server$i", server.text.toString()).putString("key$i", key.text.toString()).apply()
        permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
    }

    private fun section(title: String) {
        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(40, 32, 40, 32); background = rounded(Color.WHITE)
        }
        card.addView(TextView(this).apply { text = title; textSize = 19f; setTextColor(BLUE) })
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 })
    }

    private fun label(t: String) = card.addView(TextView(this).apply { text = t; setPadding(0, 24, 0, 0); setTextColor(Color.GRAY) })

    private fun spinner(name: String, title: String, vararg items: String) {
        label(title)
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        card.addView(s); choices[name] = s
    }

    private fun field(title: String, type: Int): EditText {
        label(title)
        return EditText(this).also { it.inputType = type; card.addView(it) }
    }

    private fun button(t: String, color: Int, run: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 17f; setTextColor(Color.WHITE); background = rounded(color)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 }
        setOnClickListener { run() }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
