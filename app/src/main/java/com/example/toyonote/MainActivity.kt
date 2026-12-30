package com.example.translatetonotes

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
            .putString("col_translation_id", cfg.colTranslationId.trim())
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
        private const val STATE_JSON_DIALOG_OPEN = "jsonDialogOpen"
        private const val STATE_JSON_DRAFT = "jsonDraft"
        private const val STATE_JSON_DRAFT_FILE_NAME = "jsonDraftFileName"
        // Set when a draft too large for the Bundle could not be persisted losslessly, so restore
        // can warn the user instead of presenting truncated (incomplete) content as the draft.
        private const val STATE_JSON_DRAFT_RESTORE_FAILED = "jsonDraftRestoreFailed"
        // Set when a picked-file read was still running as this state was saved; the old instance
        // cancels it on destroy, so restore must tell the user to select the file again.
        private const val STATE_JSON_READ_PENDING = "jsonReadPending"
        private const val REQUEST_PICK_JSON_FILE = 1001

        // Cap the imported file size and keep large drafts out of the saved-state Bundle so a
        // single draft cannot trigger a TransactionTooLargeException during recreation.
        private const val MAX_JSON_IMPORT_CHARS = 512 * 1024
        private const val MAX_BUNDLE_DRAFT_CHARS = 64 * 1024

        // Large drafts are written to a snapshot-unique file under this prefix; the exact file
        // name is stored in the Bundle so restore reads the file that snapshot owns.
        private const val DRAFT_FILE_PREFIX = "json_import_draft_"
        private const val DRAFT_FILE_SUFFIX = ".tmp"

        // Number of live MainActivity instances in this process. MainActivity uses the default
        // (standard) launch mode and is also started explicitly from SaveWordActivity, so more
        // than one instance can run at once. A fresh instance must not sweep draft files that a
        // concurrently running instance's saved state still references, so the stale sweep only
        // runs when this is the sole live instance. Touched only on the main thread.
        private var liveInstanceCount = 0

        // Names of draft files written for a saved state that can still be restored. The stale
        // sweep must not delete these even when their owning instance is no longer live (e.g. the
        // system destroyed it while its saved state awaits recreation), so the names are tracked
        // process-wide and cleared only when the file is consumed or discarded. Main-thread only.
        private val referencedDraftFiles = mutableSetOf<String>()
    }

    // Fields registered under stable keys so unsaved input survives recreation
    // (e.g. rotation), which rebuilds this screen from preferences.
    private val fields = linkedMapOf<String, EditText>()

    // Track explicit user edits to the order field so that saving other settings
    // cannot overwrite a newer stored order (bumped by SaveWordActivity).
    private var orderFieldEdited = false

    // Active JSON import dialog references so onActivityResult can populate the field
    // and onSaveInstanceState can reopen the dialog if recreated while picking a file.
    private var activeJsonDialog: AlertDialog? = null
    private var activeJsonInput: EditText? = null

    // File reads run off the UI thread; track the in-flight task and a generation token so
    // a superseded or post-dismissal result is never applied to the dialog.
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var pendingJsonRead: Future<*>? = null
    private var jsonReadGeneration = 0

    // True from the moment a picked-file read is submitted until its result is applied (both on
    // the main thread). onSaveInstanceState reads it to detect that a recreation would drop the
    // import, since onDestroy cancels the read before its content can reach the draft.
    private var jsonReadInFlight = false

    // Set while onDestroy is tearing the activity down so the dialog's dismiss listener does
    // not delete a draft file that a recreated instance still needs to read back.
    private var dismissingForDestroy = false

    // The snapshot-unique draft file this instance last wrote in onSaveInstanceState. Cleanup
    // deletes only this file, never one that another snapshot may still reference.
    private var ownedDraftFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        liveInstanceCount++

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

        fun showJsonImportDialog(initialText: String = "") {
            activeJsonDialog?.dismiss()

            val jsonInput = EditText(this@MainActivity).apply {
                hint = """{"token":"...","colWordId":"...","colTranslationId":"...","colTranscriptionId":"..."}"""
                minLines = 5
                maxLines = 12
                gravity = Gravity.TOP or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                if (initialText.isNotEmpty()) {
                    setText(initialText)
                    setSelection(text.length)
                }
            }
            val fromFileBtn = Button(this@MainActivity).apply {
                text = "From file"
                setOnClickListener {
                    activeJsonInput = jsonInput
                    openJsonFilePicker()
                }
            }
            val dialogContent = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 24, 48, 8)
                addView(fromFileBtn)
                addView(jsonInput)
            }

            val dialog = AlertDialog.Builder(this@MainActivity)
                .setTitle("Paste settings JSON")
                .setView(dialogContent)
                .setPositiveButton("Fill") { _, _ ->
                    try {
                        val raw = jsonInput.text.toString().removePrefix("\uFEFF").trim()
                        val json = JSONObject(raw)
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
                .setOnDismissListener {
                    if (activeJsonInput === jsonInput) {
                        activeJsonInput = null
                        activeJsonDialog = null
                        // This dialog no longer needs the picked-file read; drop the pending flag so
                        // a later recreation does not warn about an import the user already closed.
                        jsonReadInFlight = false
                    }
                    // The temp draft only exists to restore the dialog across recreation; once the
                    // dialog closes it is no longer referenced by any saved state, so drop the file
                    // this instance owns - unless this dismissal is part of the activity being
                    // destroyed for a configuration change, where the recreated instance still
                    // needs it.
                    if (!dismissingForDestroy) {
                        discardOwnedDraftFile()
                    }
                }
                .create()

            activeJsonDialog = dialog
            activeJsonInput = jsonInput
            dialog.show()
        }

        val importBtn = Button(this).apply {
            text = "Fill from JSON"
            setOnClickListener { showJsonImportDialog() }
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
            addView(showTokenCb)
            addView(dbBox)
            addView(collectionBox)
            addView(orderBox)
            addView(colWordBox)
            addView(colTransBox)
            addView(colPhonBox)
            addView(slBox)
            addView(tlBox)
            addView(importBtn)
            addView(saveBtn)
            addView(accessibilityBtn)
            addView(hintText)
        }

        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(root)
            }
        )

        if (savedInstanceState?.getBoolean(STATE_JSON_DIALOG_OPEN) == true) {
            val draftFileName = savedInstanceState.getString(STATE_JSON_DRAFT_FILE_NAME)
            var draftReadFailed = false
            val draft = if (draftFileName != null) {
                // Large drafts live in durable app-private storage under a snapshot-unique name;
                // load exactly the file this snapshot owns, then clean it up. The file is consumed
                // exactly once, so it leaves the referenced set and is deleted whether or not the
                // read succeeded.
                val draftFile = File(filesDir, draftFileName)
                referencedDraftFiles.remove(draftFileName)
                val read = runCatching { draftFile.readText() }
                runCatching { draftFile.delete() }
                read.getOrElse {
                    // The file this saved state references is gone or unreadable; warn instead of
                    // silently reopening an empty draft the user could mistake for their import.
                    draftReadFailed = true
                    ""
                }
            } else {
                savedInstanceState.getString(STATE_JSON_DRAFT).orEmpty()
            }
            showJsonImportDialog(draft)
            if (draftReadFailed) {
                Toast.makeText(
                    this,
                    "Couldn't read the saved JSON draft — reload it with \"From file\"",
                    Toast.LENGTH_LONG
                ).show()
            }
            // The previous snapshot could not persist the large draft losslessly; the dialog is
            // reopened empty and the user is told to reload it rather than silently receiving
            // truncated content.
            if (savedInstanceState.getBoolean(STATE_JSON_DRAFT_RESTORE_FAILED)) {
                Toast.makeText(
                    this,
                    "Couldn't restore the unsaved JSON draft — reload it with \"From file\"",
                    Toast.LENGTH_LONG
                ).show()
            }
            // A picked-file read was still running when the old instance was destroyed and got
            // canceled with it; only the previous draft is restored, so tell the user to pick the
            // file again rather than leaving them to assume the import succeeded.
            if (savedInstanceState.getBoolean(STATE_JSON_READ_PENDING)) {
                Toast.makeText(
                    this,
                    "Import was interrupted — select the file again with \"From file\"",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            // No saved state references a draft (fresh launch, or a state whose dialog was not
            // open); remove leftover files from a previous session - but only when this is the sole
            // live instance, and never one a saved state can still restore. A concurrently running
            // instance's saved state, or a destroyed instance's state awaiting recreation, may still
            // reference a large-draft file, which this fresh instance must not delete.
            if (liveInstanceCount == 1) {
                deleteStaleDraftFiles()
            }
        }
    }

    // Large drafts live in durable app-private storage. cacheDir is avoided because the system
    // may evict it while the app is backgrounded - exactly when the draft is needed to restore
    // the dialog after recreation. Each snapshot gets its own uniquely named file so cleanup
    // can never remove a file that a different snapshot still owns.
    private fun newDraftFile(): File =
        File.createTempFile(DRAFT_FILE_PREFIX, DRAFT_FILE_SUFFIX, filesDir)

    // Delete only the draft file this instance wrote for its latest snapshot.
    private fun discardOwnedDraftFile() {
        ownedDraftFile?.let {
            referencedDraftFiles.remove(it.name)
            runCatching { it.delete() }
        }
        ownedDraftFile = null
    }

    // Remove orphaned draft files from earlier sessions that no saved state references anymore.
    private fun deleteStaleDraftFiles() {
        runCatching {
            filesDir.listFiles { f ->
                f.name.startsWith(DRAFT_FILE_PREFIX) &&
                    f.name.endsWith(DRAFT_FILE_SUFFIX) &&
                    f.name !in referencedDraftFiles
            }?.forEach { runCatching { it.delete() } }
        }
    }

    private fun openJsonFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_JSON_FILE)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent.createChooser(fallback, "Select a JSON file"),
                    REQUEST_PICK_JSON_FILE
                )
            } catch (ex: Exception) {
                Toast.makeText(
                    this,
                    "Unable to open file picker: ${ex.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_JSON_FILE || resultCode != RESULT_OK) return

        val uri: Uri = data?.data ?: run {
            Toast.makeText(this, "No file selected", Toast.LENGTH_SHORT).show()
            return
        }

        val input = activeJsonInput
        if (input == null || activeJsonDialog?.isShowing != true) {
            Toast.makeText(
                this,
                "Import dialog closed — reopen it and select the file again",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        // Supersede any in-flight read, then open and read the file on a worker thread so a
        // large document cannot block the UI thread.
        pendingJsonRead?.cancel(true)
        val generation = ++jsonReadGeneration
        // Mark the read in flight before submitting; onSaveInstanceState runs on this same thread,
        // so it sees a consistent flag when deciding whether the import would be dropped.
        jsonReadInFlight = true
        pendingJsonRead = ioExecutor.submit {
            val result = runCatching { readJsonFileLimited(uri) }
            runOnUiThread {
                // Skip results that were superseded, arrived after the activity was gone,
                // or whose dialog has since been closed/replaced.
                if (generation != jsonReadGeneration) return@runOnUiThread
                jsonReadInFlight = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (activeJsonInput !== input || activeJsonDialog?.isShowing != true) {
                    Toast.makeText(
                        this,
                        "Import dialog closed — reopen it and select the file again",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                result.fold(
                    onSuccess = { content ->
                        input.setText(content)
                        input.setSelection(input.text.length)
                        Toast.makeText(
                            this,
                            "File loaded — tap \"Fill\"",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onFailure = { e ->
                        Toast.makeText(
                            this,
                            "Error reading file: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                )
            }
        }
    }

    // Read a picked JSON file on a worker thread, refusing anything beyond a conservative
    // size cap so a huge document cannot be pulled into memory or the saved-state Bundle.
    private fun readJsonFileLimited(uri: Uri): String {
        val stream = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open file stream")
        return stream.bufferedReader(Charsets.UTF_8).use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                if (sb.length + n > MAX_JSON_IMPORT_CHARS) {
                    throw IllegalStateException(
                        "File is too large (limit $MAX_JSON_IMPORT_CHARS characters)"
                    )
                }
                sb.append(buf, 0, n)
            }
            sb.toString().removePrefix("\uFEFF")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val saved = Bundle()
        fields.forEach { (key, et) -> saved.putString(key, et.text.toString()) }
        outState.putBundle(STATE_FIELDS, saved)
        outState.putBoolean(STATE_ORDER_EDITED, orderFieldEdited)
        val dialogOpen = activeJsonDialog?.isShowing == true
        outState.putBoolean(STATE_JSON_DIALOG_OPEN, dialogOpen)
        if (dialogOpen) {
            // Record that a picked-file read was still running: onDestroy cancels it, so the
            // recreated dialog would otherwise show only the previous draft with no hint that the
            // import was dropped. jsonReadInFlight is main-thread-only, like this callback.
            if (jsonReadInFlight) outState.putBoolean(STATE_JSON_READ_PENDING, true)
            val draft = activeJsonInput?.text?.toString().orEmpty()
            if (draft.length <= MAX_BUNDLE_DRAFT_CHARS) {
                // This inline snapshot supersedes any previous file-backed one; drop the old file
                // so a configuration-change destroy keeps only files the restored activity needs.
                discardOwnedDraftFile()
                outState.putString(STATE_JSON_DRAFT, draft)
            } else {
                // Keep the Bundle small: persist large drafts to durable app-private storage and
                // store only the unique file name instead of the whole string, so restore reads
                // exactly the file this snapshot owns.
                val file = runCatching { newDraftFile().apply { writeText(draft) } }.getOrNull()
                if (file != null) {
                    // This snapshot supersedes the previous one, whose file is now unreferenced.
                    discardOwnedDraftFile()
                    ownedDraftFile = file
                    referencedDraftFiles.add(file.name)
                    outState.putString(STATE_JSON_DRAFT_FILE_NAME, file.name)
                } else {
                    // Lossless persistence failed and the draft is too large for the Bundle. Do not
                    // store a truncated prefix: restoring incomplete JSON would silently corrupt the
                    // user's settings. Record the failure so restore warns the user to reload instead.
                    // This snapshot references no file, so drop the previously owned one as well.
                    discardOwnedDraftFile()
                    outState.putBoolean(STATE_JSON_DRAFT_RESTORE_FAILED, true)
                }
            }
        }
    }

    override fun onDestroy() {
        dismissingForDestroy = true
        pendingJsonRead?.cancel(true)
        ioExecutor.shutdownNow()
        activeJsonDialog?.dismiss()
        activeJsonDialog = null
        activeJsonInput = null
        // Only drop the owned draft file when the activity is truly finishing: on a configuration
        // change or a system-initiated background destroy the saved state still references the
        // file, and the recreated instance reads it back.
        if (isFinishing) {
            discardOwnedDraftFile()
        }
        liveInstanceCount--
        super.onDestroy()
    }
}