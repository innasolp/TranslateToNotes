package com.example.translatetonotes

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class YonotePrefsTest {

    private lateinit var context: Context
    private var backup: Map<String, *>? = null

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        val sp = context.getSharedPreferences("yonote_prefs", Context.MODE_PRIVATE)
        backup = sp.all.toMap()
        sp.edit().clear().commit()
    }

    @After
    fun tearDown() {
        val sp = context.getSharedPreferences("yonote_prefs", Context.MODE_PRIVATE)
        val editor = sp.edit().clear()
        backup?.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> @Suppress("UNCHECKED_CAST") editor.putStringSet(key, value as Set<String>)
            }
        }
        editor.commit()
    }

    @Test
    fun load_returnsDefaults_whenPrefsEmpty() {
        val cfg = YonotePrefs.load(context)
        assertEquals(YonotePrefs.DEFAULT_API_URL, cfg.apiUrl)
        assertEquals(YonotePrefs.DEFAULT_DATABASE_ID, cfg.databaseId)
        assertEquals(YonotePrefs.DEFAULT_COLLECTION_ID, cfg.collectionId)
        assertEquals(YonotePrefs.DEFAULT_TABLE_ORDER, cfg.nextTableOrder)
        assertEquals("auto", cfg.sourceLang)
        assertEquals("ru", cfg.targetLang)
        assertFalse(cfg.isReady)
    }

    @Test
    fun saveAndLoad_trimsValuesAndAppliesLanguageFallbacks() {
        YonotePrefs.save(
            context,
            YonotePrefs.Config(
                apiUrl = "  https://example.yonote.ru/api/v2/database/transaction  ",
                token = "  my-token  ",
                databaseId = "  db-id  ",
                collectionId = "  col-id  ",
                nextTableOrder = 15,
                colWordId = "  title  ",
                colTranslationId = "  col-tr  ",
                colTranscriptionId = "  col-ph  ",
                sourceLang = "   ",
                targetLang = ""
            )
        )

        val loaded = YonotePrefs.load(context)
        assertEquals("https://example.yonote.ru/api/v2/database/transaction", loaded.apiUrl)
        assertEquals("my-token", loaded.token)
        assertEquals("db-id", loaded.databaseId)
        assertEquals("col-id", loaded.collectionId)
        assertEquals(15, loaded.nextTableOrder)
        assertEquals("title", loaded.colWordId)
        assertEquals("col-tr", loaded.colTranslationId)
        assertEquals("col-ph", loaded.colTranscriptionId)
        assertEquals("auto", loaded.sourceLang)
        assertEquals("ru", loaded.targetLang)
        assertTrue(loaded.isReady)
    }

    @Test
    fun save_withWriteOrderFalse_preservesExistingOrder() {
        val base = YonotePrefs.load(context).copy(
            token = "tok",
            colWordId = "title",
            colTranslationId = "tr",
            colTranscriptionId = "ph",
            nextTableOrder = 500
        )
        YonotePrefs.save(context, base, writeOrder = true)

        YonotePrefs.save(context, base.copy(token = "tok-2", nextTableOrder = 10), writeOrder = false)

        val loaded = YonotePrefs.load(context)
        assertEquals("tok-2", loaded.token)
        assertEquals(500, loaded.nextTableOrder)
    }

    @Test
    fun bumpTableOrder_incrementsAndNeverLowers() {
        val base = YonotePrefs.load(context).copy(nextTableOrder = 100)
        YonotePrefs.save(context, base, writeOrder = true)

        YonotePrefs.bumpTableOrder(context, 100)
        assertEquals(101, YonotePrefs.load(context).nextTableOrder)

        YonotePrefs.bumpTableOrder(context, 50)
        assertEquals(101, YonotePrefs.load(context).nextTableOrder)

        YonotePrefs.bumpTableOrder(context, 120)
        assertEquals(121, YonotePrefs.load(context).nextTableOrder)
    }

    @Test
    fun bumpTableOrder_isThreadSafeUnderConcurrency() {
        val base = YonotePrefs.load(context).copy(nextTableOrder = 200)
        YonotePrefs.save(context, base, writeOrder = true)

        val pool = Executors.newFixedThreadPool(8)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(100)

        try {
            for (usedOrder in 200 until 300) {
                pool.execute {
                    try {
                        startGate.await()
                        YonotePrefs.bumpTableOrder(context, usedOrder)
                    } finally {
                        doneGate.countDown()
                    }
                }
            }

            startGate.countDown()
            assertTrue(doneGate.await(10, TimeUnit.SECONDS))
        } finally {
            // Runs even if the assertion fails: cancel queued work and wait for
            // active tasks to finish so no task can call bumpTableOrder after
            // tearDown restores preferences. shutdownNow() alone does not wait.
            pool.shutdownNow()
            pool.awaitTermination(10, TimeUnit.SECONDS)
        }

        assertEquals(300, YonotePrefs.load(context).nextTableOrder)
    }
}