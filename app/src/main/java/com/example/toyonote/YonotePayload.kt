package com.example.translatetonotes

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object YonotePayload {

    fun isTitleColumn(colId: String): Boolean =
        colId.trim().equals("title", ignoreCase = true)

    fun nowIsoUtc(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    fun buildAddRowOp(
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

    fun buildCellUpdateOp(rowId: String, colId: String, value: String): JSONObject {
        val normalizedId = colId.trim()
        val path = if (isTitleColumn(normalizedId)) {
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

    fun buildTransactionPayload(
        cfg: YonotePrefs.Config,
        rowId: String,
        word: String,
        translation: String,
        transcription: String,
        now: String = nowIsoUtc()
    ): String {
        val isWordTitle = isTitleColumn(cfg.colWordId)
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

    fun buildTitleUpdatePayload(
        databaseId: String,
        rowId: String,
        word: String
    ): String =
        JSONObject().apply {
            put(
                databaseId,
                JSONArray().put(buildCellUpdateOp(rowId, "title", word))
            )
        }.toString()
}