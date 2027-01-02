package com.example.translatetonotes

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.BoundedMatcher
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.CoreMatchers.containsString
import org.hamcrest.Description
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MainActivityTest {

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
    fun fillFromJson_partialPayloadWithBom_fillsProvidedFieldsAndSaves() {
        val bomJson = "\uFEFF" + """
            {
              "token": "tok-123",
              "colWordId": "title",
              "colTranslationId": "col-tr",
              "colTranscriptionId": "col-ph"
            }
        """.trimIndent()

        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withText("Fill from JSON")).perform(scrollTo(), click())
            onView(withText("Paste settings JSON")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withHint(containsString("colWordId")))
                .inRoot(isDialog())
                .perform(replaceText(bomJson), closeSoftKeyboard())
            onView(withText("Fill")).inRoot(isDialog()).perform(click())

            onView(withHint("Bearer token")).check(matches(withText("tok-123")))
            onView(withHint("Word column UUID")).check(matches(withText("title")))
            onView(withHint(YonotePrefs.DEFAULT_API_URL))
                .check(matches(withText(YonotePrefs.DEFAULT_API_URL)))

            onView(withText("Save settings")).perform(scrollTo(), click())
        }

        val saved = YonotePrefs.load(context)
        assertTrue(saved.isReady)
        assertEquals("tok-123", saved.token)
        assertEquals("title", saved.colWordId)
        assertEquals("col-tr", saved.colTranslationId)
        assertEquals("col-ph", saved.colTranscriptionId)
    }

    @Test
    fun fillFromJson_fromFile_populatesDialogInputAndAppliesValues() {
        val tempFile = File(context.cacheDir, "yonote_test_config.json")
        tempFile.writeText(
            "\uFEFF" + """{"token":"file-token-42","colWordId":"title","colTranslationId":"tr-1","colTranscriptionId":"ph-1"}""",
            Charsets.UTF_8
        )

        Intents.init()
        try {
            val resultData = Intent().apply { data = Uri.fromFile(tempFile) }
            intending(hasAction(Intent.ACTION_OPEN_DOCUMENT))
                .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, resultData))

            ActivityScenario.launch(MainActivity::class.java).use {
                onView(withText("Fill from JSON")).perform(scrollTo(), click())
                onView(withText("From file")).inRoot(isDialog()).perform(click())
                onView(withHint(containsString("colWordId")))
                    .inRoot(isDialog())
                    .check(matches(withText(containsString("file-token-42"))))
                onView(withText("Fill")).inRoot(isDialog()).perform(click())
                onView(withText("Save settings")).perform(scrollTo(), click())
            }
        } finally {
            Intents.release()
            tempFile.delete()
        }

        val saved = YonotePrefs.load(context)
        assertEquals("file-token-42", saved.token)
        assertEquals("title", saved.colWordId)
        assertEquals("tr-1", saved.colTranslationId)
        assertEquals("ph-1", saved.colTranscriptionId)
    }

    @Test
    fun saveSettings_withoutEditingOrder_doesNotClobberBumpedOrder() {
        YonotePrefs.save(
            context,
            YonotePrefs.load(context).copy(
                token = "old-tok",
                colWordId = "title",
                colTranslationId = "tr",
                colTranscriptionId = "ph",
                nextTableOrder = 100
            ),
            writeOrder = true
        )

        ActivityScenario.launch(MainActivity::class.java).use {
            // Имитируем параллельное сохранение слова в SaveWordActivity
            YonotePrefs.bumpTableOrder(context, 100)

            onView(withHint("Bearer token"))
                .perform(scrollTo(), replaceText("new-tok"), closeSoftKeyboard())
            onView(withText("Save settings")).perform(scrollTo(), click())

            onView(withHint(YonotePrefs.DEFAULT_TABLE_ORDER.toString()))
                .check(matches(withText("101")))
        }

        val saved = YonotePrefs.load(context)
        assertEquals("new-tok", saved.token)
        assertEquals(101, saved.nextTableOrder)
    }

    @Test
    fun jsonDialog_survivesActivityRecreation_withDraft() {
        val draft = """{"token":"draft-123"}"""
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withText("Fill from JSON")).perform(scrollTo(), click())
            onView(withHint(containsString("colWordId")))
                .inRoot(isDialog())
                .perform(replaceText(draft), closeSoftKeyboard())

            scenario.recreate()

            onView(withText("Paste settings JSON")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withHint(containsString("colWordId")))
                .inRoot(isDialog())
                .check(matches(withText(draft)))
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
        }
    }

    @Test
    fun showTokenCheckbox_togglesPasswordVisibility() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withHint("Bearer token"))
                .check(matches(hasInputTypeVariation(InputType.TYPE_TEXT_VARIATION_PASSWORD)))
            onView(withText("Show token")).perform(scrollTo(), click())
            onView(withHint("Bearer token"))
                .check(matches(hasInputTypeVariation(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)))
        }
    }

    private fun hasInputTypeVariation(variation: Int) =
        object : BoundedMatcher<View, EditText>(EditText::class.java) {
            override fun describeTo(description: Description) {
                description.appendText("EditText with inputType variation $variation")
            }

            override fun matchesSafely(item: EditText): Boolean =
                (item.inputType and InputType.TYPE_MASK_VARIATION) == variation
        }
}