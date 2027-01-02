package com.example.translatetonotes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YonotePayloadTest {

    private fun sampleConfig(colWordId: String = "title") = YonotePrefs.Config(
        apiUrl = "https://example.yonote.ru/api/v2/database/transaction",
        token = "test-token",
        databaseId = "db-1",
        collectionId = "col-collection-1",
        nextTableOrder = 42,
        colWordId = colWordId,
        colTranslationId = "col-trans",
        colTranscriptionId = "col-phon",
        sourceLang = "en",
        targetLang = "ru"
    )

    @Test
    fun buildCellUpdateOp_usesTitlePath_caseInsensitiveAndTrimmed() {
        listOf("title", "TITLE", "  Title  ").forEach { colId ->
            val op = YonotePayload.buildCellUpdateOp("r1", colId, "hello")
            assertEquals("rows.r1.title", op.getString("path"))
            assertEquals("update", op.getString("op"))
            assertEquals("hello", op.getString("val"))
        }
    }

    @Test
    fun buildCellUpdateOp_usesValuesPath_forColumnUuid() {
        val op = YonotePayload.buildCellUpdateOp("r1", "  col-uuid-123  ", "привет")
        assertEquals("rows.r1.values.col-uuid-123", op.getString("path"))
        assertEquals("update", op.getString("op"))
        assertEquals("привет", op.getString("val"))
    }

    @Test
    fun buildAddRowOp_setsRequiredMetadataAndNullFields() {
        val cfg = sampleConfig()
        val now = "2027-01-01T12:00:00.000Z"
        val op = YonotePayload.buildAddRowOp(cfg, "row-42", now, title = "serendipity")

        assertEquals("rows.row-42", op.getString("path"))
        assertEquals("add", op.getString("op"))

        val rowVal = op.getJSONObject("val")
        assertEquals("row-42", rowVal.getString("id"))
        assertEquals("row", rowVal.getString("type"))
        assertEquals("col-collection-1", rowVal.getString("collectionId"))
        assertEquals("db-1", rowVal.getString("parentDocumentId"))
        assertEquals("serendipity", rowVal.getString("title"))
        assertEquals(42, rowVal.getInt("tableOrder"))
        assertEquals(now, rowVal.getString("createdAt"))
        assertEquals(now, rowVal.getString("updatedAt"))
        assertTrue(rowVal.isNull("icon"))
        assertFalse(rowVal.getBoolean("textLoaded"))
        assertEquals(0, rowVal.getJSONObject("tasks").getInt("completed"))
        assertEquals(0, rowVal.getJSONObject("tasks").getInt("total"))
    }

    @Test
    fun buildTransactionPayload_whenWordIsTitle_writesRowTitleAndTitleUpdate() {
        val cfg = sampleConfig(colWordId = "title")
        val raw = YonotePayload.buildTransactionPayload(
            cfg = cfg,
            rowId = "row-1",
            word = "serendipity",
            translation = "удачное стечение обстоятельств",
            transcription = "/ˌsɛrənˈdɪpɪti/",
            now = "2027-01-01T12:00:00.000Z"
        )

        val root = JSONObject(raw)
        val ops = root.getJSONArray("db-1")
        assertEquals(4, ops.length())

        assertEquals("serendipity", ops.getJSONObject(0).getJSONObject("val").getString("title"))

        val wordOp = ops.getJSONObject(1)
        assertEquals("rows.row-1.title", wordOp.getString("path"))
        assertEquals("serendipity", wordOp.getString("val"))

        val transOp = ops.getJSONObject(2)
        assertEquals("rows.row-1.values.col-trans", transOp.getString("path"))
        assertEquals("удачное стечение обстоятельств", transOp.getString("val"))

        val phonOp = ops.getJSONObject(3)
        assertEquals("rows.row-1.values.col-phon", phonOp.getString("path"))
        assertEquals("/ˌsɛrənˈdɪpɪti/", phonOp.getString("val"))
    }

    @Test
    fun buildTransactionPayload_whenWordIsUuid_keepsRowTitleEmptyAndUsesValuesPath() {
        val cfg = sampleConfig(colWordId = "col-word-uuid")
        val raw = YonotePayload.buildTransactionPayload(
            cfg = cfg,
            rowId = "row-2",
            word = "ubiquitous",
            translation = "вездесущий",
            transcription = "",
            now = "2027-01-01T12:00:00.000Z"
        )

        val ops = JSONObject(raw).getJSONArray("db-1")
        assertEquals("", ops.getJSONObject(0).getJSONObject("val").getString("title"))
        assertEquals("rows.row-2.values.col-word-uuid", ops.getJSONObject(1).getString("path"))
    }

    @Test
    fun buildTitleUpdatePayload_matchesExpectedBrowserFormat() {
        val raw = YonotePayload.buildTitleUpdatePayload("db-1", "row-99", "fffff")
        val ops = JSONObject(raw).getJSONArray("db-1")

        assertEquals(1, ops.length())
        val op = ops.getJSONObject(0)
        assertEquals("rows.row-99.title", op.getString("path"))
        assertEquals("update", op.getString("op"))
        assertEquals("fffff", op.getString("val"))
    }

    @Test
    fun nowIsoUtc_matchesIso8601UtcFormat() {
        val ts = YonotePayload.nowIsoUtc()
        assertTrue(
            "Unexpected timestamp format: $ts",
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$""").matches(ts)
        )
    }
}