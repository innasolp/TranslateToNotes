package com.example.translatetonotes

import android.content.Intent
import android.provider.Settings
import android.app.AlertDialog
import android.widget.CheckBox
import org.json.JSONObject
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

object YonotePrefs {
    private const val NAME = "yonote_prefs"

    const val DEFAULT_API_URL = "https://chugunovaip85.yonote.ru/api/v2/database/transaction"
    const val DEFAULT_DATABASE_ID = "d3116bdb-c599-4900-8d22-f9327b84a305"
    const val DEFAULT_COLLECTION_ID = "c59f707c-c500-48d3-9618-5c2c229de47f"
    const val DEFAULT_TABLE_ORDER = 289

    fun load(ctx: Context): Config {
        val sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        return Config(
            apiUrl = sp.getString("api_url", DEFAULT_API_URL).orEmpty().ifBlank { DEFAULT_API_URL },
            token = sp.getString("token", "").orEmpty(),
            databaseId = sp.getString("db_id", DEFAULT_DATABASE_ID).orEmpty().ifBlank { DEFAULT_DATABASE_ID },
            collectionId = sp.getString("collection_id", DEFAULT_COLLECTION_ID).orEmpty().ifBlank { DEFAULT_COLLECTION_ID },
            nextTableOrder = sp.getInt("next_table_order", DEFAULT_TABLE_ORDER),
            colWordId = sp.getString("col_word_id", "").orEmpty(),
            colTranslationId = sp.getString("col_translation_id", "").orEmpty(),
            colTranscriptionId = sp.getString("col_transcription_id", "").orEmpty(),
            sourceLang = sp.getString("sl", "auto").orEmpty().ifBlank { "auto" },
            targetLang = sp.getString("tl", "ru").orEmpty().ifBlank { "ru" }
        )
    }

    fun save(ctx: Context, cfg: Config, writeOrder: Boolean = true) {
        val editor = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("api_url", cfg.apiUrl.trim())
            .putString("token", cfg.token.trim())
            .putString("db_id", cfg.databaseId.trim())
            .putString("collection_id", cfg.collectionId.trim())
            .putString("col_word_id", cfg.colWordId.trim())
            .putString("col_translation_id", cfg.colTranscriptionId.trim())
            .putString("col_transcription_id", cfg.colTranscriptionId.trim())
            .putString("sl", cfg.sourceLang.trim().ifBlank { "auto" })
            .putString("tl", cfg.targetLang.trim().ifBlank { "ru" })
        // Only persist next_table_order when the caller explicitly wants to write it, so an
        // unrelated settings save cannot clobber a newer order bumped by SaveWordActivity.
        if (writeOrder) editor.putInt("next_table_order", cfg.nextTableOrder)
        editor.apply()
    }

    private val orderLock = Any()

    fun bumpTableOrder(ctx: Context, usedOrder: Int) {
        // Atomic read-modify-write so concurrent/late saves can't lose updates, and
        // never lower the stored order when a late save carries a stale usedOrder.
        synchronized(orderLock) {
            val sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            val current = sp.getInt("next_table_order", DEFAULT_TABLE_ORDER)
            val candidate = usedOrder + 1
            if (candidate > current) {
                sp.edit().putInt("next_table_order", candidate).apply()
            }
        }
    }

    data class Config(
        val apiUrl: String,
        val token: String,
        val databaseId: String,
        val collectionId: String,
        val nextTableOrder: Int,
        val colWordId: String,
        val colTranslationId: String,
        val colTranscriptionId: String,
        val sourceLang: String,
        val targetLang: String
    ) {
        val isReady: Boolean
            get() = apiUrl.isNotBlank() &&
                token.isNotBlank() &&
                databaseId.isNotBlank() &&
                collectionId.isNotBlank() &&
                colWordId.isNotBlank() &&
                colTranslationId.isNotBlank() &&
                colTranscriptionId.isNotBlank()
    }
}

class MainActivity : Activity() {
    companion object {
        private const val STATE_FIELDS = "fields"
        private const val STATE_ORDER_EDITED = "orderEdited"
    }

    // Fields registered under stable keys so unsaved input survives recreation
    // (e.g. rotation), which rebuilds this screen from preferences.
    private val fields = linkedMapOf<String, EditText>()

    // Track explicit user edits to the order field so that saving other settings
    // cannot overwrite a newer stored order (bumped by SaveWordActivity).
    private var orderFieldEdited = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val current = YonotePrefs.load(this)

        fun field(
            label: String,
            value: String,
            hint: String,
            inputType: Int = InputType.TYPE_CLASS_TEXT
        ): Pair<LinearLayout, EditText> {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, 20)
            }
            val tv = TextView(this).apply {
                text = label
                textSize = 13f
            }
            val et = EditText(this).apply {
                setText(value)
                this.hint = hint
                this.inputType = inputType
                maxLines = 1
            }
            box.addView(tv)
            box.addView(et)
            return box to et
        }

        val (urlBox, urlEt) = field(
            "API URL",
            current.apiUrl,
            YonotePrefs.DEFAULT_API_URL,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        val (tokenBox, tokenEt) = field(
            "API Token",
            current.token,
            "Bearer token",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val showTokenCb = CheckBox(this).apply {
                text = "Show token"
                setOnCheckedChangeListener { _, isChecked ->
                    val pos = tokenEt.selectionEnd.coerceAtLeast(0)
                    tokenEt.inputType = if (isChecked) {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    } else {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    }
                    tokenEt.setSelection(pos.coerceAtMost(tokenEt.text.length))
                }
            }      
        
        val (dbBox, dbEt) = field(
            "Database ID (common)",
            current.databaseId,
            YonotePrefs.DEFAULT_DATABASE_ID
        )
        val (collectionBox, collectionEt) = field(
            "Collection ID",
            current.collectionId,
            YonotePrefs.DEFAULT_COLLECTION_ID
        )
        val (orderBox, orderEt) = field(
            "Next tableOrder",
            current.nextTableOrder.toString(),
            YonotePrefs.DEFAULT_TABLE_ORDER.toString(),
            InputType.TYPE_CLASS_NUMBER
        )
        val (colWordBox, colWordEt) = field(
            "Column ID: Word",
            current.colWordId,
            "Word column UUID"
        )
        val (colTransBox, colTransEt) = field(
            "Column ID: Translation",
            current.colTranslationId,
            "Translation column UUID"
        )
        val (colPhonBox, colPhonEt) = field(
            "Column ID: Transcription",
            current.colTranscriptionId,
            "Transcription column UUID"
        )
        val (slBox, slEt) = field(
            "Source language (sl)",
            current.sourceLang,
            "auto or en"
        )
        val (tlBox, tlEt) = field(
            "Target language (tl)",
            current.targetLang,
            "ru"
        )

        // Register fields under stable keys and restore unsaved values captured in
        // onSaveInstanceState before arming the order watcher, so a restored order
        // value is not mistaken for a new user edit.
        fields.putAll(
            linkedMapOf(
                "apiUrl" to urlEt,
                "token" to tokenEt,
                "databaseId" to dbEt,
                "collectionId" to collectionEt,
                "tableOrder" to orderEt,
                "colWordId" to colWordEt,
                "colTranslationId" to colTransEt,
                "colTranscriptionId" to colPhonEt,
                "sl" to slEt,
                "tl" to tlEt
            )
        )
        savedInstanceState?.getBundle(STATE_FIELDS)?.let { saved ->
            fields.forEach { (key, et) -> saved.getString(key)?.let { et.setText(it) } }
        }
        orderFieldEdited = savedInstanceState?.getBoolean(STATE_ORDER_EDITED) ?: false
        orderEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                orderFieldEdited = true
            }
        })

        val importBtn = Button(this).apply {
                        text = "Fill from JSON"
                        setOnClickListener {
                            val jsonInput = EditText(this@MainActivity).apply {
                                hint = """{"token":"...","colWordId":"...","colTranslationId":"...","colTranscriptionId":"..."}"""
                                minLines = 5
                                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Paste settings JSON")
                                .setView(jsonInput)
                                .setPositiveButton("Fill") { _, _ ->
                                    try {
                                        val json = JSONObject(jsonInput.text.toString().trim())
                                        if (!json.isNull("apiUrl")) urlEt.setText(json.optString("apiUrl"))
                                        if (!json.isNull("token")) tokenEt.setText(json.optString("token"))
                                        if (!json.isNull("databaseId")) dbEt.setText(json.optString("databaseId"))
                                        if (!json.isNull("collectionId")) collectionEt.setText(json.optString("collectionId"))
                                        if (!json.isNull("tableOrder")) {
                                            json.optString("tableOrder").trim().toIntOrNull()?.let {
                                                orderEt.setText(it.toString())
                                            }
                                        }
                                        if (!json.isNull("colWordId")) colWordEt.setText(json.optString("colWordId"))
                                        if (!json.isNull("colTranslationId")) colTransEt.setText(json.optString("colTranslationId"))
                                        if (!json.isNull("colTranscriptionId")) colPhonEt.setText(json.optString("colTranscriptionId"))
                                        if (!json.isNull("sl")) slEt.setText(json.optString("sl"))
                                        if (!json.isNull("tl")) tlEt.setText(json.optString("tl"))
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Fields filled — review and tap \"Save settings\"",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Invalid JSON: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    }


        val saveBtn = Button(this).apply {
            text = "Save settings"
            setOnClickListener {
                val explicitOrder = orderEt.text.toString().trim().toIntOrNull()
                // Write next_table_order only when the field was explicitly edited with a
                // valid value; otherwise leave the preference untouched so a concurrent
                // bump from SaveWordActivity is preserved.
                val writeOrder = orderFieldEdited && explicitOrder != null
                val updated = YonotePrefs.Config(
                    apiUrl = urlEt.text.toString(),
                    token = tokenEt.text.toString(),
                    databaseId = dbEt.text.toString(),
                    collectionId = collectionEt.text.toString(),
                    nextTableOrder = explicitOrder ?: YonotePrefs.load(this@MainActivity).nextTableOrder,
                    colWordId = colWordEt.text.toString(),
                    colTranslationId = colTransEt.text.toString(),
                    colTranscriptionId = colPhonEt.text.toString(),
                    sourceLang = slEt.text.toString(),
                    targetLang = tlEt.text.toString()
                )
                YonotePrefs.save(this@MainActivity, updated, writeOrder)
                // Reflect the latest stored order in the field (it may have advanced while
                // this screen was open). Runs before the flag reset below.
                orderEt.setText(YonotePrefs.load(this@MainActivity).nextTableOrder.toString())
                orderFieldEdited = false
                Toast.makeText(this@MainActivity, "Settings saved", Toast.LENGTH_SHORT).show()
            }
        }

        val accessibilityBtn = Button(this).apply {
            text = "Enable the button over Stepik"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val hintText = TextView(this).apply {
            text = "After saving, select a word in Stepik and tap \"To Yonote\" (if needed, inside the \"⋮\" menu)."
            textSize = 13f
            setPadding(0, 28, 0, 0)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(urlBox)
            addView(tokenBox)
            addView(showTokenCb)      // <- added
            addView(dbBox)
            addView(collectionBox)
            addView(orderBox)
            addView(colWordBox)
            addView(colTransBox)
            addView(colPhonBox)
            addView(slBox)
            addView(tlBox)
            addView(importBtn)        // <- added
            addView(saveBtn)
            addView(accessibilityBtn) // <- added
            addView(hintText)
        }

        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(root)
            }
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val saved = Bundle()
        fields.forEach { (key, et) -> saved.putString(key, et.text.toString()) }
        outState.putBundle(STATE_FIELDS, saved)
        outState.putBoolean(STATE_ORDER_EDITED, orderFieldEdited)
    }
}
