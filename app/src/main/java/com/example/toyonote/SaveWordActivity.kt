package com.example.translatetonotes

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

class SaveWordActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private var pendingSave: java.util.concurrent.Future<*>? = null
    private var clipboardHandled = false
    private lateinit var config: YonotePrefs.Config

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rawText = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }?.toString()?.trim().orEmpty()

        val readClipboard =
            intent?.getBooleanExtra(WordSelectionService.EXTRA_READ_CLIPBOARD, false) == true

        if (rawText.isEmpty() && !readClipboard) {
            finish()
            return
        }

        val cfg = YonotePrefs.load(this)
        if (!cfg.isReady) {
            Toast.makeText(
                this,
                "Please fill in the settings in the To Yonote app first",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        config = cfg

        if (rawText.isNotEmpty()) {
            clipboardHandled = true
            showSaveDialog(rawText, cfg)
        } else {
            val waiting = TextView(this).apply {
                text = "Reading clipboard..."
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#CC202124"))
                setPadding(40, 28, 40, 28)
                gravity = android.view.Gravity.CENTER
            }
            setContentView(waiting)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || clipboardHandled || isFinishing || isDestroyed) return
        if (intent?.getBooleanExtra(WordSelectionService.EXTRA_READ_CLIPBOARD, false) != true) return
        if (!::config.isInitialized) return

        clipboardHandled = true
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        } else {
            ""
        }

        if (text.isNotEmpty()) {
            showSaveDialog(text, config)
        } else {
            Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun showSaveDialog(rawText: String, cfg: YonotePrefs.Config) {
        // Tracks whether the user edited the field after the translation request began,
        // so a late-arriving fetch result does not overwrite their manual input.
        var translationEdited = false
        var transcriptionEdited = false
        fun trackUserEdit(onEdit: () -> Unit) = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                onEdit()
            }
        }

        val wordInput = EditText(this).apply {
            hint = "Word"
            setText(rawText)
        }
        val translationInput = EditText(this).apply {
            hint = "Translation (loading...)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            addTextChangedListener(trackUserEdit { translationEdited = true })
        }
        val variantsHint = TextView(this).apply {
            text = "Translation variants:"
            textSize = 12f
            setPadding(0, 8, 0, 0)
            visibility = View.GONE
        }
        val variantsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 4, 0, 8)
        }
        val transcriptionInput = EditText(this).apply {
            hint = "Transcription"
            addTextChangedListener(trackUserEdit { transcriptionEdited = true })
        }
        val statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, 8, 0, 0)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(wordInput)
            addView(translationInput)
            addView(variantsHint)
            addView(variantsContainer)
            addView(transcriptionInput)
            addView(statusText)
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Add to Yonote")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel") { _, _ -> pendingSave?.cancel(false); finish() }
            .setOnCancelListener { pendingSave?.cancel(false); finish() }
            .create()

        dialog.show()

        // Generate the row ID once per dialog. Retries after an uncertain result
        // (e.g. a timeout) reuse this same ID, so a save that actually committed
        // server-side is not duplicated by a second "add" targeting a new row.
        val rowId = UUID.randomUUID().toString()

        val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        saveBtn.setOnClickListener {
            val word = wordInput.text.toString().trim()
            val translation = translationInput.text.toString().trim()
            val transcription = transcriptionInput.text.toString().trim()

            if (word.isEmpty()) {
                statusText.text = "The Word field cannot be empty"
                return@setOnClickListener
            }

            saveBtn.isEnabled = false
            saveBtn.text = "Saving..."
            statusText.text = "Sending to Yonote..."

            pendingSave = executor.submit {
                val (ok, info) = postToYonote(cfg, rowId, word, translation, transcription)
                if (ok) {
                    // Persist the successful save order before the lifecycle guard so a
                    // closed activity still advances the order and avoids duplicate tableOrder.
                    YonotePrefs.bumpTableOrder(this, cfg.nextTableOrder)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (ok) {
                        Toast.makeText(this, "Saved to Yonote", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        finish()
                    } else {
                        statusText.text = info
                        saveBtn.isEnabled = true
                        saveBtn.text = "Save"
                    }
                }
            }
        }

        executor.execute {
            try {
                val (variants, transcription) = fetchTranslation(rawText, cfg.sourceLang, cfg.targetLang)
                runOnUiThread {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread

                    translationInput.hint = if (variants.isNotEmpty()) {
                        "Translation"
                    } else {
                        "No variants found — enter manually"
                    }
                    // Only apply fetched values to fields the user has not edited since
                    // the request began; all fetched variants are still offered below.
                    if (!transcriptionEdited) {
                        transcriptionInput.setText(transcription)
                    }

                    if (variants.isNotEmpty()) {
                        variantsHint.visibility = View.VISIBLE
                    }

                    val boxes = mutableListOf<CheckBox>()
                    fun syncTranslation() {
                        translationInput.setText(
                            boxes.filter { it.isChecked }.joinToString(", ") { it.text.toString() }
                        )
                    }

                    variants.forEachIndexed { idx, term ->
                        val cb = CheckBox(this).apply {
                            text = term
                            isChecked = idx == 0
                            setOnCheckedChangeListener { _, _ -> syncTranslation() }
                        }
                        boxes.add(cb)
                        variantsContainer.addView(cb)
                    }
                    if (variants.isNotEmpty() && !translationEdited) syncTranslation()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        translationInput.hint = "Failed to load translation"
                        statusText.text = "Translation error: ${e.message}"
                    }
                }
            }
        }
    }

    private fun nowIsoUtc(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun buildAddRowOp(
        cfg: YonotePrefs.Config,
        rowId: String,
        now: String,
        title: String = ""
    ): JSONObject {
        val rowVal = JSONObject().apply {
            put("id", rowId)
            put("type", "row")
            put("collectionId", cfg.collectionId)
            put("parentDocumentId", cfg.databaseId)
            put("title", title)
            put("text", "")
            put("textLoaded", false)
            put("icon", JSONObject.NULL)
            put("properties", JSONObject())
            put("values", JSONObject())
            put("tableOrder", cfg.nextTableOrder)
            put("collaboratorIds", JSONArray())
            put("child", JSONArray())
            put("style", JSONObject())
            put("cellStyle", JSONObject())
            put("tasks", JSONObject().apply {
                put("completed", 0)
                put("total", 0)
            })
            put("createdAt", now)
            put("updatedAt", now)
            put("archivedAt", JSONObject.NULL)
            put("displayConfig", JSONObject.NULL)
            put("o", JSONObject.NULL)
            put("numId", JSONObject.NULL)
            put("commentsCount", JSONObject.NULL)
            put("calendarChangesSubscriptionId", JSONObject.NULL)
            put("documentChangesSubscriptionId", "")
            put("isIconSelectingProgress", false)
            put("isDescriptionVisible", false)
            put("embedsDisabled", false)
        }

        return JSONObject().apply {
            put("path", "rows.$rowId")
            put("op", "add")
            put("val", rowVal)
        }
    }

    private fun buildCellUpdateOp(rowId: String, colId: String, value: String): JSONObject {
        val normalizedId = colId.trim()
        val path = if (normalizedId.equals("title", ignoreCase = true)) {
            "rows.$rowId.title"
        } else {
            "rows.$rowId.values.$normalizedId"
        }
        return JSONObject().apply {
            put("path", path)
            put("op", "update")
            put("val", value)
        }
    }

    private fun buildTransactionPayload(
        cfg: YonotePrefs.Config,
        rowId: String,
        word: String,
        translation: String,
        transcription: String
    ): String {
        val now = nowIsoUtc()
        val isWordTitle = cfg.colWordId.trim().equals("title", ignoreCase = true)
        val ops = JSONArray().apply {
            put(buildAddRowOp(cfg, rowId, now, title = if (isWordTitle) word else ""))
            put(buildCellUpdateOp(rowId, cfg.colWordId, word))
            put(buildCellUpdateOp(rowId, cfg.colTranslationId, translation))
            put(buildCellUpdateOp(rowId, cfg.colTranscriptionId, transcription))
        }
        return JSONObject().apply {
            put(cfg.databaseId, ops)
        }.toString()
    }

    private fun postToYonote(
        cfg: YonotePrefs.Config,
        rowId: String,
        word: String,
        translation: String,
        transcription: String
    ): Pair<Boolean, String> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = buildTransactionPayload(cfg, rowId, word, translation, transcription)

            conn = (URL(cfg.apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer ${cfg.token}")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val okFlag = try {
                    val json = JSONObject(body)
                    !json.has("ok") || json.optBoolean("ok", true)
                } catch (_: Exception) {
                    true
                }
                if (okFlag) true to "OK" else false to "Yonote returned an error: ${body.take(180)}"
            } else {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                false to "Yonote HTTP $code: ${errBody.take(180)}"
            }
        } catch (e: Exception) {
            false to "Network error: ${e.message}"
        } finally {
            conn?.disconnect()
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
