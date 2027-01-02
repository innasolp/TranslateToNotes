package com.example.translatetonotes

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YonoteConfigTest {

    private fun validConfig() = YonotePrefs.Config(
        apiUrl = "https://example.yonote.ru/api/v2/database/transaction",
        token = "tok",
        databaseId = "db",
        collectionId = "col",
        nextTableOrder = 1,
        colWordId = "title",
        colTranslationId = "col-tr",
        colTranscriptionId = "col-ph",
        sourceLang = "auto",
        targetLang = "ru"
    )

    @Test
    fun isReady_trueWhenAllRequiredFieldsPresent() {
        assertTrue(validConfig().isReady)
    }

    @Test
    fun isReady_trueEvenWhenLanguagesBlank() {
        val cfg = validConfig().copy(sourceLang = "   ", targetLang = "")
        assertTrue(cfg.isReady)
    }

    @Test
    fun isReady_falseWhenAnyRequiredFieldBlank() {
        val base = validConfig()
        val broken = listOf(
            base.copy(apiUrl = ""),
            base.copy(apiUrl = "   "),
            base.copy(token = ""),
            base.copy(databaseId = " "),
            base.copy(collectionId = ""),
            base.copy(colWordId = ""),
            base.copy(colTranslationId = "   "),
            base.copy(colTranscriptionId = "")
        )
        broken.forEach { assertFalse("Expected isReady=false for $it", it.isReady) }
    }
}