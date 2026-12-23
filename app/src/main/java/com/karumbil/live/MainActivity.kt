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
    private lateinit var cropLeft: EditText
    private lateinit var cropTop: EditText
    private lateinit var cropRight: EditText
    private lateinit var cropBottom: EditText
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
        val cropMode = choices.getValue("crop").selectedItemPosition
        val (l, t, rPct, b) = resolveCropRect(cropMode)
        val i = Intent(this, LiveService::class.java)
            .putExtra("code", r.resultCode).putExtra("data", data)
            .putExtra("url", server.text.toString().trim().trimEnd('/') + "/" + key.text.toString().trim())
            .putExtra("record", record.isChecked)
            .putExtra("logo", prefs.getString("logo", null))
            .putExtra("crop_mode", cropMode)
            .putExtra("crop_left", l)
            .putExtra("crop_top", t)
            .putExtra("crop_right", rPct)
            .putExtra("crop_bottom", b)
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

        section("Video crop area (Facebook / Screen)")
        spinner(
            "crop",
            "Crop preset",
            "Full screen",
            "Trim top & bottom bars",
            "Center video box (Facebook)",
            "Custom % (set below)"
        )
        val cropRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cropLeft = smallField(cropRow1, "Left %", prefs.getString("crop_left", "0") ?: "0")
        cropTop = smallField(cropRow1, "Top %", prefs.getString("crop_top", "15") ?: "15")
        card.addView(cropRow1)

        val cropRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cropRight = smallField(cropRow2, "Right %", prefs.getString("crop_right", "100") ?: "100")
        cropBottom = smallField(cropRow2, "Bottom %", prefs.getString("crop_bottom", "85") ?: "85")
        card.addView(cropRow2)

        card.addView(button("Apply Facebook Center Preset", BLUE) {
            choices.getValue("crop").setSelection(3)
            cropLeft.setText("8")
            cropTop.setText("18")
            cropRight.setText("92")
            cropBottom.setText("82")
            toast("Center crop preset applied")
        })

        section("Watermark and recording")
        spinner("corner", "Logo position", "Top right", "Top left", "Bottom right", "Bottom left")
        spinner("size", "Logo size", "Small", "Medium", "Large")
        card.addView(button("Change logo", BLUE) { pickLogo.launch(arrayOf("image/*")) })
        record = Switch(this).apply { text = "Record a copy while live"; isChecked = true; setPadding(0, 24, 0, 24) }
        card.addView(record)

        box.addView(button("Start stream", PINK) { begin() })
        choices.getValue("quality").setSelection(1)
        choices.getValue("crop").setSelection(prefs.getInt("crop_mode", 0))
        choices.getValue("platform").onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                server.setText(prefs.getString("server$i", servers[i]))
                key.setText(prefs.getString("key$i", ""))
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(241, 243, 248)); addView(box) })
    }

    private fun resolveCropRect(mode: Int): FloatArray {
        return when (mode) {
            1 -> floatArrayOf(0f, 0.14f, 1f, 0.86f)
            2 -> floatArrayOf(0.08f, 0.18f, 0.92f, 0.82f)
            3 -> {
                val l = (cropLeft.text.toString().toFloatOrNull() ?: 0f).coerceIn(0f, 90f) / 100f
                val t = (cropTop.text.toString().toFloatOrNull() ?: 0f).coerceIn(0f, 90f) / 100f
                val r = (cropRight.text.toString().toFloatOrNull() ?: 100f).coerceIn(l * 100f + 10f, 100f) / 100f
                val b = (cropBottom.text.toString().toFloatOrNull() ?: 100f).coerceIn(t * 100f + 10f, 100f) / 100f
                floatArrayOf(l, t, r, b)
            }
            else -> floatArrayOf(0f, 0f, 1f, 1f)
        }
    }

    private fun begin() {
        if (server.text.isBlank() || key.text.isBlank()) return toast("Enter the server URL and stream key")
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow \"Display over other apps\", then tap Start stream again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val i = choices.getValue("platform").selectedItemPosition
        prefs.edit()
            .putString("server$i", server.text.toString())
            .putString("key$i", key.text.toString())
            .putInt("crop_mode", choices.getValue("crop").selectedItemPosition)
            .putString("crop_left", cropLeft.text.toString())
            .putString("crop_top", cropTop.text.toString())
            .putString("crop_right", cropRight.text.toString())
            .putString("crop_bottom", cropBottom.text.toString())
            .apply()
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

    private fun smallField(parent: LinearLayout, hintText: String, defaultVal: String): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(defaultVal)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6, 12, 6, 0) }
            parent.addView(this)
        }
    }

    private fun button(t: String, color: Int, run: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 17f; setTextColor(Color.WHITE); background = rounded(color)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 }
        setOnClickListener { run() }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
