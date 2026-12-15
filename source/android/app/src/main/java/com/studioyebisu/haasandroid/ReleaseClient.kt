package com.studioyebisu.haasandroid

import android.util.JsonReader
import android.util.JsonToken
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URL
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

internal object ReleaseClient {
    fun check(cancelled: () -> Boolean): AppRelease? {
        if (cancelled()) throw CancellationException()
        val connection = URL(ReleasePolicy.MANIFEST).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (connection.responseCode != 200 || connection.contentLengthLong > ReleasePolicy.MANIFEST_LIMIT) {
                throw IOException("Release information unavailable")
            }
            val data = connection.inputStream.use { readBounded(it, cancelled) }
            return parse(data)
        } finally {
            connection.disconnect()
        }
    }

    internal fun readBounded(input: InputStream, cancelled: () -> Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            if (cancelled()) throw CancellationException()
            val count = input.read(buffer)
            if (count == -1) return output.toByteArray()
            if (count == 0 || output.size() + count > ReleasePolicy.MANIFEST_LIMIT) throw IOException()
            output.write(buffer, 0, count)
        }
    }

    internal fun parse(data: ByteArray): AppRelease? =
        JsonReader(InputStreamReader(data.inputStream(), Charsets.UTF_8.newDecoder())).use { reader ->
            val fields = mutableMapOf<String, String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                val token = when (name) {
                    "versionCode", "size" -> JsonToken.NUMBER
                    "versionName", "sha256", "status" -> JsonToken.STRING
                    else -> {
                        reader.skipValue()
                        continue
                    }
                }
                require(name !in fields && reader.peek() == token)
                fields[name] = reader.nextString()
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT)
            ReleasePolicy.fromManifest(fields)
        }
}
