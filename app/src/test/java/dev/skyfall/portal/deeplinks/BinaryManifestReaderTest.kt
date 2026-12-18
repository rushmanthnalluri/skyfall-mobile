package dev.skyfall.portal.deeplinks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class BinaryManifestReaderTest {

    @Test
    fun `parses activity intent filter with ACTION_VIEW and data tags from binary AXML`() {
        val strings = listOf(
            "activity",
            "intent-filter",
            "action",
            "category",
            "data",
            "name",
            "exported",
            "autoVerify",
            "scheme",
            "host",
            "pathPrefix",
            "dev.sample.LinkActivity",
            "android.intent.action.VIEW",
            "android.intent.category.DEFAULT",
            "android.intent.category.BROWSABLE",
            "https",
            "skyfall.dev",
            "/launch/",
        )

        val axml = buildMinimalAxml(strings) { chunks ->
            // <activity name="dev.sample.LinkActivity" exported="true">
            chunks.add(
                startElement(
                    tagIdx = 0,
                    attrs = listOf(
                        attrString(5, 11),
                        attrBool(6, true),
                    ),
                ),
            )
            // <intent-filter autoVerify="true">
            chunks.add(
                startElement(
                    tagIdx = 1,
                    attrs = listOf(attrBool(7, true)),
                ),
            )
            // <action name="android.intent.action.VIEW" />
            chunks.add(startElement(2, listOf(attrString(5, 12))))
            chunks.add(endElement(2))
            // <category name="android.intent.category.DEFAULT" />
            chunks.add(startElement(3, listOf(attrString(5, 13))))
            chunks.add(endElement(3))
            // <category name="android.intent.category.BROWSABLE" />
            chunks.add(startElement(3, listOf(attrString(5, 14))))
            chunks.add(endElement(3))
            // <data scheme="https" host="skyfall.dev" pathPrefix="/launch/" />
            chunks.add(
                startElement(
                    4,
                    listOf(
                        attrString(8, 15),
                        attrString(9, 16),
                        attrString(10, 17),
                    ),
                ),
            )
            chunks.add(endElement(4))
            chunks.add(endElement(1))
            chunks.add(endElement(0))
        }

        val outcome = BinaryManifestReader.parse(axml)
        assertTrue(outcome.warnings.isEmpty())
        assertEquals(1, outcome.filters.size)
        val filter = outcome.filters[0]
        assertEquals("dev.sample.LinkActivity", filter.activity)
        assertEquals(true, filter.exported)
        assertTrue(filter.autoVerify)
        assertEquals(listOf("android.intent.action.VIEW"), filter.actions)
        assertEquals(
            listOf("android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"),
            filter.categories,
        )
        assertEquals("https", filter.dataElements[0]["scheme"])
        assertEquals("skyfall.dev", filter.dataElements[0]["host"])
        assertEquals("/launch/", filter.dataElements[0]["pathPrefix"])
    }

    private fun buildMinimalAxml(
        strings: List<String>,
        buildElements: (MutableList<ByteArray>) -> Unit,
    ): ByteArray {
        val poolChunk = buildUtf8StringPool(strings)
        val elementChunks = mutableListOf<ByteArray>()
        buildElements(elementChunks)

        val bodySize = poolChunk.size + elementChunks.sumOf { it.size }
        val totalSize = 8 + bodySize
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003.toShort())
            putShort(8.toShort())
            putInt(totalSize)
        }.array()

        return ByteArrayOutputStream().apply {
            write(header)
            write(poolChunk)
            elementChunks.forEach { write(it) }
        }.toByteArray()
    }

    private fun buildUtf8StringPool(strings: List<String>): ByteArray {
        val rawStrings = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        strings.forEachIndexed { idx, s ->
            offsets[idx] = rawStrings.size()
            val bytes = s.toByteArray(StandardCharsets.UTF_8)
            rawStrings.write(s.length)
            rawStrings.write(bytes.size)
            rawStrings.write(bytes)
            rawStrings.write(0)
        }
        while (rawStrings.size() % 4 != 0) rawStrings.write(0)

        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + rawStrings.size()

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001.toShort())
            putShort(headerSize.toShort())
            putInt(chunkSize)
            putInt(strings.size)
            putInt(0) // styleCount
            putInt(0x0100) // UTF8_FLAG
            putInt(stringsStart)
            putInt(0)
            offsets.forEach { putInt(it) }
            put(rawStrings.toByteArray())
        }
        return buf.array()
    }

    private fun attrString(nameIdx: Int, valIdx: Int): ByteArray = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(-1) // ns
        putInt(nameIdx)
        putInt(valIdx)
        putShort(8.toShort())
        put(0.toByte())
        put(0x03.toByte()) // TYPE_STRING
        putInt(valIdx)
    }.array()

    private fun attrBool(nameIdx: Int, value: Boolean): ByteArray = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(-1)
        putInt(nameIdx)
        putInt(-1)
        putShort(8.toShort())
        put(0.toByte())
        put(0x12.toByte()) // TYPE_INT_BOOLEAN
        putInt(if (value) -1 else 0)
    }.array()

    private fun startElement(tagIdx: Int, attrs: List<ByteArray>): ByteArray {
        val size = 36 + attrs.size * 20
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102.toShort())
            putShort(16.toShort())
            putInt(size)
            putInt(1) // lineNumber
            putInt(-1) // comment
            putInt(-1) // ns
            putInt(tagIdx)
            putShort(20.toShort()) // attributeStart relative to +16
            putShort(20.toShort()) // attributeSize
            putShort(attrs.size.toShort())
            putShort(0.toShort()) // idIndex
            putShort(0.toShort()) // classIndex
            putShort(0.toShort()) // styleIndex
            attrs.forEach { put(it) }
        }.array()
    }

    private fun endElement(tagIdx: Int): ByteArray {
        return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103.toShort())
            putShort(16.toShort())
            putInt(24)
            putInt(1)
            putInt(-1)
            putInt(-1)
            putInt(tagIdx)
        }.array()
    }
}
