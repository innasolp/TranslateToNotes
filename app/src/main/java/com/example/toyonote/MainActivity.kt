package com.example.translatetonotes

import android.content.Intent
import android.provider.Settings
import android.app.AlertDialog
import android.widget.CheckBox
import org.json.JSONObject
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.text.InputType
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

    fun save(ctx: Context, cfg: Config) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("api_url", cfg.apiUrl.trim())
            .putString("token", cfg.token.trim())
            .putString("db_id", cfg.databaseId.trim())
            .putString("collection_id", cfg.collectionId.trim())
            .putInt("next_table_order", cfg.nextTableOrder)
            .putString("col_word_id", cfg.colWordId.trim())
            .putString("col_translation_id", cfg.colTranslationId.trim())
            .putString("col_transcription_id", cfg.colTranscriptionId.trim())
            .putString("sl", cfg.sourceLang.trim().ifBlank { "auto" })
            .putString("tl", cfg.targetLang.trim().ifBlank { "ru" })
            .apply()
    }

    fun bumpTableOrder(ctx: Context, usedOrder: Int) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putInt("next_table_order", usedOrder + 1)
            .apply()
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
            "Bearer токен",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val showTokenCb = CheckBox(this).apply {
                text = "Показать токен"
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
            "Следующий tableOrder",
            current.nextTableOrder.toString(),
            YonotePrefs.DEFAULT_TABLE_ORDER.toString(),
            InputType.TYPE_CLASS_NUMBER
        )
        val (colWordBox, colWordEt) = field(
            "Column ID: Word",
            current.colWordId,
            "UUID колонки Word"
        )
        val (colTransBox, colTransEt) = field(
            "Column ID: Translation",
            current.colTranslationId,
            "UUID колонки Translation"
        )
        val (colPhonBox, colPhonEt) = field(
            "Column ID: Transcription",
            current.colTranscriptionId,
            "UUID колонки Transcription"
        )
        val (slBox, slEt) = field(
            "Исходный язык (sl)",
            current.sourceLang,
            "auto или en"
        )
        val (tlBox, tlEt) = field(
            "Язык перевода (tl)",
            current.targetLang,
            "ru"
        )

        val importBtn = Button(this).apply {
                        text = "Заполнить из JSON"
                        setOnClickListener {
                            val jsonInput = EditText(this@MainActivity).apply {
                                hint = """{"token":"...","colWordId":"...","colTranslationId":"...","colTranscriptionId":"..."}"""
                                minLines = 5
                                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Вставьте JSON с настройками")
                                .setView(jsonInput)
                                .setPositiveButton("Заполнить") { _, _ ->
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
                                            "Поля заполнены — проверьте и нажмите «Сохранить настройки»",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Некорректный JSON: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                .setNegativeButton("Отмена", null)
                                .show()
                        }
                    }


        val saveBtn = Button(this).apply {
            text = "Сохранить настройки"
            setOnClickListener {
                val fallbackOrder = YonotePrefs.load(this@MainActivity).nextTableOrder
                val parsedOrder = orderEt.text.toString().trim().toIntOrNull() ?: fallbackOrder
                val updated = YonotePrefs.Config(
                    apiUrl = urlEt.text.toString(),
                    token = tokenEt.text.toString(),
                    databaseId = dbEt.text.toString(),
                    collectionId = collectionEt.text.toString(),
                    nextTableOrder = parsedOrder,
                    colWordId = colWordEt.text.toString(),
                    colTranslationId = colTransEt.text.toString(),
                    colTranscriptionId = colPhonEt.text.toString(),
                    sourceLang = slEt.text.toString(),
                    targetLang = tlEt.text.toString()
                )
                YonotePrefs.save(this@MainActivity, updated)
                orderEt.setText(parsedOrder.toString())
                Toast.makeText(this@MainActivity, "Настройки сохранены", Toast.LENGTH_SHORT).show()
            }
        }

        val accessibilityBtn = Button(this).apply {
            text = "Включить кнопку поверх Stepik"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val hintText = TextView(this).apply {
            text = "После сохранения выделите слово в Stepik и нажмите «В Yonote» (при необходимости — внутри меню «⋮»)."
            textSize = 13f
            setPadding(0, 28, 0, 0)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(urlBox)
            addView(tokenBox)
            addView(showTokenCb)      // <- добавлено
            addView(dbBox)
            addView(collectionBox)
            addView(orderBox)
            addView(colWordBox)
            addView(colTransBox)
            addView(colPhonBox)
            addView(slBox)
            addView(tlBox)
            addView(importBtn)        // <- добавлено
            addView(saveBtn)
            addView(accessibilityBtn) // <- добавлено
            addView(hintText)
        }

        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(root)
            }
        )
    }
}
