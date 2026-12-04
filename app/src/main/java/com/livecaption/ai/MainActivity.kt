package com.livecaption.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private val languages = listOf("العربية", "English", "Deutsch", "Русский", "Español")
    private val languageCodes = listOf("ar", "en", "de", "ru", "es")
    private lateinit var languageSpinner: Spinner
    private lateinit var backendInput: EditText
    private lateinit var tokenInput: EditText
    private val prefs by lazy { getSharedPreferences("livecaption", MODE_PRIVATE) }
    private val projectionRequest = 4102
    private val overlayRequest = 4103

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4104)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            setBackgroundColor(0xFFF8FAFC.toInt())
        }
        fun label(value: String) = TextView(this).apply {
            text = value; textSize = 15f; setTextColor(0xFF0F172A.toInt()); setPadding(0, 18, 0, 6)
        }
        root.addView(TextView(this).apply {
            text = "LiveCaption AI"; textSize = 28f; gravity = Gravity.CENTER
            setTextColor(0xFF0F172A.toInt())
        })
        root.addView(TextView(this).apply {
            text = "ترجمة صوت الفيديو إلى كابشن عائم"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(0xFF475569.toInt()); setPadding(0, 10, 0, 18)
        })
        root.addView(label("لغة الترجمة"))
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languages)
            setSelection(prefs.getInt("language_index", 0))
        }
        root.addView(languageSpinner)
        root.addView(label("رابط خادم الترجمة (HTTPS)"))
        backendInput = EditText(this).apply {
            hint = "https://your-backend.example.com"
            setSingleLine(true)
            setText(prefs.getString("backend_url", ""))
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        root.addView(backendInput)
        root.addView(label("رمز الوصول للخادم (إذا ضبطته في إعدادات الخادم)"))
        tokenInput = EditText(this).apply {
            hint = "App access token"
            setSingleLine(true)
            setText(prefs.getString("app_token", ""))
        }
        root.addView(tokenInput)
        root.addView(TextView(this).apply {
            text = "احفظ رابط الخادم بعد نشره. لا تضع مفتاح API هنا."; textSize = 12f
            setTextColor(0xFF64748B.toInt()); setPadding(0, 4, 0, 12)
        })
        root.addView(Button(this).apply {
            text = "حفظ الإعدادات"
            setOnClickListener {
                prefs.edit().putString("backend_url", backendInput.text.toString().trim().trimEnd('/'))
                    .putString("app_token", tokenInput.text.toString().trim())
                    .putInt("language_index", languageSpinner.selectedItemPosition).apply()
                Toast.makeText(this@MainActivity, "تم حفظ الإعدادات", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(Button(this).apply {
            text = "ابدأ الترجمة العائمة"
            setOnClickListener {
                prefs.edit().putString("backend_url", backendInput.text.toString().trim().trimEnd('/'))
                    .putString("app_token", tokenInput.text.toString().trim())
                    .putInt("language_index", languageSpinner.selectedItemPosition).apply()
                if (backendInput.text.toString().trim().isBlank()) {
                    Toast.makeText(this@MainActivity, "أدخل رابط خادم الترجمة أولاً", Toast.LENGTH_LONG).show()
                } else beginCapturePermissionFlow()
            }
        })
        root.addView(Button(this).apply {
            text = "إيقاف الترجمة"
            setOnClickListener { stopService(Intent(this@MainActivity, CaptureService::class.java)) }
        })
        root.addView(TextView(this).apply {
            text = "يدعم Android 10+. يعتمد التقاط الصوت على سماح التطبيق المصدر؛ بعض المحتوى المحمي أو التطبيقات قد تمنع الالتقاط."
            textSize = 12f; setTextColor(0xFF64748B.toInt()); setPadding(0, 20, 0, 0)
        })
        setContentView(root)
    }

    private fun beginCapturePermissionFlow() {
        if (!Settings.canDrawOverlays(this)) {
            startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), overlayRequest)
            return
        }
        requestProjection()
    }

    @Deprecated("Deprecated API retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == overlayRequest && Settings.canDrawOverlays(this)) requestProjection()
        if (requestCode == projectionRequest && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                putExtra(CaptureService.EXTRA_TARGET_LANGUAGE, languageCodes[languageSpinner.selectedItemPosition])
                putExtra(CaptureService.EXTRA_BACKEND_URL, prefs.getString("backend_url", ""))
                putExtra(CaptureService.EXTRA_APP_TOKEN, prefs.getString("app_token", ""))
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        }
    }

    private fun requestProjection() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
    }
}
