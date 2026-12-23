package com.karumbil.live

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("live", MODE_PRIVATE) }
    private lateinit var platform: Spinner
    private lateinit var quality: Spinner
    private lateinit var audio: Spinner
    private lateinit var shape: Spinner
    private lateinit var corner: Spinner
    private lateinit var server: EditText
    private lateinit var key: EditText

    private val servers = listOf(
        "rtmps://a.rtmps.youtube.com/live2/",
        "rtmps://live-api-s.facebook.com:443/rtmp/",
        "" // രണ്ടിലേക്കും: റിലേ സർവീസിന്റെ URL
    )

    private val pickLogo = registerForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("logo", uri.toString()).apply()
            toast("ലോഗോ ചേർത്തു")
        }
    }

    private val capture = registerForActivityResult(StartActivityForResult()) { r ->
        val data = r.data ?: return@registerForActivityResult
        if (r.resultCode != RESULT_OK) return@registerForActivityResult
        startForegroundService(Intent(this, LiveService::class.java)
            .putExtra("code", r.resultCode).putExtra("data", data)
            .putExtra("url", server.text.toString().trim().trimEnd('/') + "/" + key.text.toString().trim())
            .putExtra("quality", quality.selectedItemPosition)
            .putExtra("audio", audio.selectedItemPosition)
            .putExtra("portrait", shape.selectedItemPosition == 1)
            .putExtra("corner", corner.selectedItemPosition)
            .putExtra("logo", prefs.getString("logo", null)))
    }

    private val permissions = registerForActivityResult(RequestMultiplePermissions()) {
        if (it[Manifest.permission.RECORD_AUDIO] == true)
            capture.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        else toast("ഓഡിയോ പെർമിഷൻ വേണം")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 96) }
        fun label(t: String, size: Float = 16f) = box.addView(TextView(this).apply { text = t; textSize = size; setPadding(0, 32, 0, 8) })
        fun spinner(t: String, vararg items: String): Spinner {
            label(t)
            return Spinner(this).also {
                it.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
                box.addView(it)
            }
        }
        fun field(t: String, type: Int): EditText { label(t); return EditText(this).also { it.inputType = type; box.addView(it) } }
        fun button(t: String, run: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { run() } })

        label("കരുമ്പിൽ ലൈവ്", 28f)
        platform = spinner("എവിടേക്ക്", "YouTube", "Facebook", "രണ്ടും (റിലേ സർവീസ് വഴി)")
        server = field("സെർവർ URL", InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT)
        key = field("സ്ട്രീം കീ", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        quality = spinner("ക്വാളിറ്റി", "480p", "720p (നിർദ്ദേശിക്കുന്നത്)", "1080p")
        audio = spinner("ശബ്ദം", "ഫോണിലെ ശബ്ദം", "മൈക്ക്", "രണ്ടും")
        shape = spinner("സ്ക്രീൻ", "ലാൻഡ്സ്കേപ്പ്", "പോർട്രെയ്റ്റ്")
        corner = spinner("ലോഗോ സ്ഥാനം", "മുകളിൽ വലത്", "മുകളിൽ ഇടത്", "താഴെ വലത്", "താഴെ ഇടത്")
        quality.setSelection(1)
        platform.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, i: Int, id: Long) {
                server.setText(prefs.getString("server$i", servers[i]))
                key.setText(prefs.getString("key$i", ""))
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        button("ലോഗോ തിരഞ്ഞെടുക്കുക") { pickLogo.launch(arrayOf("image/*")) }
        button("ലൈവ് തുടങ്ങുക") {
            if (server.text.isBlank() || key.text.isBlank()) toast("URL-ഉം കീയും നൽകുക")
            else {
                val i = platform.selectedItemPosition
                prefs.edit().putString("server$i", server.text.toString()).putString("key$i", key.text.toString()).apply()
                permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
            }
        }
        button("ലൈവ് നിർത്തുക") { stopService(Intent(this, LiveService::class.java)) }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
