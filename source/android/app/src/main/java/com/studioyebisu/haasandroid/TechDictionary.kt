package com.studioyebisu.haasandroid

import android.content.Context
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal enum class WordPack(val id: String, val title: String, val digest: String = "") {
    ENGINEERING("engineering", "開発ツール"),
    AI("ai", "AIモデル・サービス"),
    EXTRA_AI("ai", "AI・機械学習", "2be7ce33e54d4925cb973f63e2335a3d855c2c9fe033dccf9bdd41af1faa2778"),
    DEV("dev", "開発基盤・運用", "f4440cbed97bfe8ef371385e2e9efeb30528185290b3f8e840d561431f849c2c"),
    WEB("web", "Web開発", "72002fc0c08dd8b9c287cf9d039b0e39a147dc5211031c4423fef28ef5d70b97"),
    CLOUD("cloud", "クラウド・SaaS", "22c18cafc2401582502e6c8a82b79705d8401f34e416853169465a5fe12e4a4a");

    val bundled get() = digest.isEmpty()
    val key get() = "pack.$name"
    val path get() = "dictionaries/$id.tsv"
    val url get() = "https://raw.githubusercontent.com/jiiiko000/google-ime-dict/ca17b71ee0973cd2915e1c573d12e913bad7ee9c/dict/%E6%8A%80%E8%A1%93/" + id + "_terms.txt"

    fun fetch(): String {
        require(!bundled)
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { stream ->
                val buffer = ByteArray(65537)
                var used = 0
                while (used < buffer.size) {
                    val count = stream.read(buffer, used, buffer.size - used)
                    if (count < 0) break
                    used += count
                }
                require(used in 1..65536)
                buffer.copyOf(used)
            }
            return verified(bytes)
        } finally {
            connection.disconnect()
        }
    }

    fun verified(bytes: ByteArray): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash == digest)
        return bytes.toString(Charsets.UTF_8).also { require(parse(it).isNotEmpty()) }
    }

    fun parse(data: String): Map<String, String> {
        val entries = linkedMapOf<String, String>()
        val ambiguous = mutableSetOf<String>()
        for (line in data.lineSequence()) {
            if (line.isBlank() || line.startsWith('#')) continue
            val columns = line.split('\t')
            require(columns.size == if (bundled) 2 else 3)
            val reading = columns[0].trim()
            val term = columns[1].trim()
            require(reading.length in 1..80 && term.length in 1..80)
            if (!bundled && (reading.length < 4 || term.none { it in 'A'..'Z' || it in 'a'..'z' })) continue
            val key = if (bundled) reading else reading.map {
                if (it in 'ぁ'..'ゖ') it + 96 else it
            }.joinToString("")
            if (key == term) continue
            if (entries.put(key, term)?.let { it != term } == true) ambiguous.add(key)
        }
        ambiguous.forEach(entries::remove)
        return entries
    }
}

internal class TermMatcher(standard: Map<String, String>, personal: Map<String, String>) {
    private val standardKeys = standard.keys - personal.keys
    private fun Char.asciiWord() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_'
    private val terms = (standard + personal).entries.filter { it.key.isNotBlank() }
        .sortedByDescending { it.key.length }.groupBy { it.key.first() }

    private fun matches(source: String, index: Int, key: String): Boolean {
        if (!source.startsWith(key, index)) return false
        if (key !in standardKeys) return true
        val next = source.getOrNull(index + key.length)
        if (key.endsWith("一周") && next == '年') return false
        if (key.first().asciiWord() && source.getOrNull(index - 1)?.asciiWord() == true) return false
        return !key.last().asciiWord() || next?.asciiWord() != true
    }

    fun replace(source: String) = buildString {
        var index = 0
        while (index < source.length) {
            val entry = terms[source[index]]?.firstOrNull { matches(source, index, it.key) }
            if (entry == null) append(source[index++])
            else {
                append(entry.value)
                index += entry.key.length
            }
        }
    }
}

internal object TechDictionary {
    private val priorityOrder = WordPack.entries.sortedBy { it.bundled }
    private val included = mutableMapOf<WordPack, Map<String, String>>()
    private var last: List<Any?>? = null
    private var matcher = TermMatcher(emptyMap(), emptyMap())

    @Synchronized fun entries(context: Context, pack: WordPack): Map<String, String> {
        if (!pack.bundled) return context.voicePrefs.getString(pack.key, null)?.let(pack::parse).orEmpty()
        return included.getOrPut(pack) {
            context.assets.open(pack.path).bufferedReader().use { pack.parse(it.readText()) }
        }
    }

    @Synchronized fun current(context: Context): TermMatcher {
        val prefs = context.voicePrefs
        val state = priorityOrder.map { if (it.bundled) prefs.getBoolean(it.key, true) else prefs.getString(it.key, null) } +
            prefs.getString(VoiceText.WORDS, null)
        if (last != state) {
            val terms = linkedMapOf<String, String>()
            for (pack in priorityOrder) {
                if (!pack.bundled || prefs.getBoolean(pack.key, true)) terms.putAll(entries(context, pack))
            }
            matcher = TermMatcher(terms, VoiceText.words(context))
            last = state
        }
        return matcher
    }
}
