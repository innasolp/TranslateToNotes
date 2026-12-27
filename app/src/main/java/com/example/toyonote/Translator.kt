package com.example.translatetonotes

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

fun fetchTranslation(
    word: String,
    sourceLang: String = "auto",
    targetLang: String = "ru"
): Pair<List<String>, String> {
    val cleanWord = word.trim()
    val q = URLEncoder.encode(cleanWord, "UTF-8")
    val sl = URLEncoder.encode(sourceLang.ifBlank { "auto" }, "UTF-8")
    val tl = URLEncoder.encode(targetLang.ifBlank { "ru" }, "UTF-8")

    val url = URL(
        "https://translate.googleapis.com/translate_a/single" +
            "?client=gtx&sl=$sl&tl=$tl&dt=t&dt=bd&dt=rm&q=$q"
    )

    var conn: HttpURLConnection? = null
    val body = try {
        conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            throw RuntimeException("HTTP $code")
        }
        conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn?.disconnect()
    }

    val root = JSONArray(body)
    val variants = linkedSetOf<String>()
    var transcription = ""

    val mainArr = root.optJSONArray(0)
    if (mainArr != null) {
        val mainText = StringBuilder()
        for (i in 0 until mainArr.length()) {
            val chunk = mainArr.optJSONArray(i) ?: continue
            if (!chunk.isNull(0)) {
                mainText.append(chunk.optString(0, ""))
            }
            if (transcription.isEmpty() && !chunk.isNull(3)) {
                val translit = chunk.optString(3, "").trim()
                if (translit.isNotEmpty()) transcription = translit
            }
        }
        if (mainText.isNotBlank()) variants.add(mainText.toString().trim())
    }

    val dictArr = root.optJSONArray(1)
    if (dictArr != null) {
        for (i in 0 until dictArr.length()) {
            val terms = dictArr.optJSONArray(i)?.optJSONArray(1) ?: continue
            for (j in 0 until minOf(terms.length(), 6)) {
                if (!terms.isNull(j)) {
                    val term = terms.optString(j, "").trim()
                    if (term.isNotEmpty()) variants.add(term)
                }
            }
        }
    }

    val detectedLang = if (!root.isNull(2)) root.optString(2, "") else ""
    val isSingleWord = cleanWord.split(Regex("\\s+")).size == 1
    if ((sourceLang == "en" || detectedLang == "en") && isSingleWord) {
        val ipa = fetchEnglishIpa(cleanWord)
        if (ipa.isNotEmpty()) transcription = ipa
    }

    return variants.toList() to transcription
}

private fun fetchEnglishIpa(word: String): String {
    var conn: HttpURLConnection? = null
    return try {
        val encoded = URLEncoder.encode(word, "UTF-8")
        val url = URL("https://api.dictionaryapi.dev/api/v2/entries/en/$encoded")
        conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        if (conn.responseCode !in 200..299) return ""

        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val entry = JSONArray(text).optJSONObject(0) ?: return ""

        if (!entry.isNull("phonetic")) {
            val direct = entry.optString("phonetic", "").trim()
            if (direct.isNotEmpty()) return direct
        }

        val phonetics = entry.optJSONArray("phonetics") ?: return ""
        for (i in 0 until phonetics.length()) {
            val item = phonetics.optJSONObject(i) ?: continue
            if (!item.isNull("text")) {
                val ipa = item.optString("text", "").trim()
                if (ipa.isNotEmpty()) return ipa
            }
        }
        ""
    } catch (_: Exception) {
        ""
    } finally {
        conn?.disconnect()
    }
}
