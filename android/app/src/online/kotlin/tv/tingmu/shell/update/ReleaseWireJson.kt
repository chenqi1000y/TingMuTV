package tv.tingmu.shell.update

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.net.URI
import java.nio.ByteBuffer

/** Flat, finite v1 wire schema. No reflective mapping, HTML interpretation or numeric coercion. */
internal object ReleaseWireJson {
    const val MAX_BYTES = 40 * 1024
    private val textFields = setOf("packageName", "channel", "versionName", "notes", "apkUrl", "sha256")
    private val intFields = setOf("versionCode", "minSdk", "sizeBytes")
    private val integer = Regex("[1-9][0-9]{0,18}")

    fun parse(bytes: ByteArray): Release {
        require(bytes.size in 1..MAX_BYTES)
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        // RFC 8259 allows parsers to ignore a leading BOM; this endpoint requires plain UTF-8.
        require(!text.startsWith('\uFEFF'))
        val values = mutableMapOf<String, String>()
        JsonReader(text.reader()).use { r ->
            r.strictness = Strictness.STRICT
            r.beginObject()
            while (r.hasNext()) {
                val key = r.nextName()
                require(key !in values)
                values[key] = when (key) {
                    in textFields -> {
                        require(r.peek() == JsonToken.STRING)
                        r.nextString()
                    }
                    in intFields -> {
                        require(r.peek() == JsonToken.NUMBER)
                        r.nextString().also { require(integer.matches(it)) }
                    }
                    else -> throw IllegalArgumentException("unknown release field")
                }
            }
            r.endObject()
            require(r.peek() == JsonToken.END_DOCUMENT)
        }
        require(values.size == textFields.size + intFields.size)
        fun field(name: String) = values.getValue(name)
        return Release(
            field("packageName").also { require(it.length <= 255 && packagePattern.matches(it)) },
            field("channel").also { require(channelPattern.matches(it)) },
            field("versionCode").toLong(),
            field("versionName").also { require(it.isNotBlank() && it.length <= 128) },
            field("notes").also { require(it.length <= 4096) },
            field("minSdk").toInt(),
            URI(field("apkUrl").also { require(it.length in 1..4096) }),
            field("sizeBytes").toLong(),
            field("sha256").also { require(sha256Pattern.matches(it)) }
        )
    }
}
