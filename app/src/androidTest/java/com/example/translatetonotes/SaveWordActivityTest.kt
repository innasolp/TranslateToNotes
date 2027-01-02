package com.example.translatetonotes

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.NoMatchingRootException
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasComponent
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SaveWordActivityTest {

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

    private fun seedReadyConfig() {
        YonotePrefs.save(
            context,
            YonotePrefs.load(context).copy(
                token = "tok-test",
                colWordId = "title",
                colTranslationId = "col-tr",
                colTranscriptionId = "col-ph"
            )
        )
    }

    @Test
    fun emptyIntent_withoutClipboardFlag_finishesImmediately() {
        seedReadyConfig()
        val intent = Intent(context, SaveWordActivity::class.java)
        ActivityScenario.launch<SaveWordActivity>(intent).use { scenario ->
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }
    }

    @Test
    fun unconfiguredPrefs_redirectsAndFinishesSaveWordActivity() {
        val intent = Intent(context, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_PROCESS_TEXT
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, "hello")
        }

        Intents.init()
        try {
            intending(hasComponent(MainActivity::class.java.name))
                .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))

            ActivityScenario.launch<SaveWordActivity>(intent).use { scenario ->
                assertEquals(Lifecycle.State.DESTROYED, scenario.state)
            }

            intended(hasComponent(MainActivity::class.java.name))
        } finally {
            Intents.release()
        }
    }

    @Test
    fun processTextIntent_opensDialogWithPrefilledWord() {
        seedReadyConfig()
        val intent = Intent(context, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_PROCESS_TEXT
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, "serendipity")
        }

        ActivityScenario.launch<SaveWordActivity>(intent).use {
            onView(withText("Add to Yonote")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withHint("Word")).inRoot(isDialog()).check(matches(withText("serendipity")))
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
        }
    }

    @Test
    fun sendIntent_opensDialogWithPrefilledWord() {
        seedReadyConfig()
        val intent = Intent(context, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "ubiquitous")
        }

        ActivityScenario.launch<SaveWordActivity>(intent).use {
            onView(withText("Add to Yonote")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withHint("Word")).inRoot(isDialog()).check(matches(withText("ubiquitous")))
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
        }
    }

    @Test
    fun clipboardFlag_readsClipboardOnFocusAndPrefillsWord() {
        seedReadyConfig()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("word", "ephemeral"))
        }

        val intent = Intent(context, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_PROCESS_TEXT
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, "")
            putExtra(WordSelectionService.EXTRA_READ_CLIPBOARD, true)
        }

        ActivityScenario.launch<SaveWordActivity>(intent).use {
            waitForWordInDialog("ephemeral")
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
        }
    }

    private fun waitForWordInDialog(expected: String, attempts: Int = 20) {
        var lastError: Throwable? = null
        repeat(attempts) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            try {
                onView(withHint("Word")).inRoot(isDialog()).check(matches(withText(expected)))
                return
            } catch (e: AssertionError) {
                lastError = e
            } catch (e: NoMatchingRootException) {
                lastError = e
            } catch (e: NoMatchingViewException) {
                lastError = e
            }
            Thread.sleep(150L)
        }
        throw lastError ?: AssertionError("Dialog did not display expected word: $expected")
    }
}