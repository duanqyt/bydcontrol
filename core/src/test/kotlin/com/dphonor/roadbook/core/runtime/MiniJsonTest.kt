package com.dphonor.roadbook.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MiniJson 单测：覆盖持久化编解码用到的 JSON 子集。
 */
class MiniJsonTest {

    @Test
    fun encodeObjectAndArray() {
        val obj = mapOf("id" to "A1", "at" to 123L, "ok" to true, "pending" to false)
        val text = MiniJson.encode(obj)
        assertTrue(text.contains("\"id\":\"A1\""))
        assertTrue(text.contains("\"at\":123"))
        assertTrue(text.contains("\"ok\":true"))

        val arr = listOf(mapOf("a" to 1), mapOf("b" to 2))
        val arrText = MiniJson.encode(arr)
        assertTrue(arrText.startsWith("["))
        assertTrue(arrText.endsWith("]"))
    }

    @Test
    fun decodeObjectWithMixedTypes() {
        val decoded = MiniJson.decode(
            "{\"id\":\"A1\",\"at\":123,\"ok\":true,\"rssi\":-60,\"ratio\":0.5}",
        ) as Map<*, *>
        assertEquals("A1", decoded["id"])
        assertEquals(123L, decoded["at"])
        assertEquals(true, decoded["ok"])
        assertEquals(-60L, decoded["rssi"])
        assertEquals(0.5, decoded["ratio"])
    }

    @Test
    fun decodeArray() {
        val decoded = MiniJson.decode("[{\"a\":1},{\"b\":2}]") as List<*>
        assertEquals(2, decoded.size)
        assertEquals(1L, (decoded[0] as Map<*, *>)["a"])
    }

    @Test
    fun roundTripThroughEncodeDecode() {
        val original = listOf(
            mapOf(
                "id" to "A0101-001",
                "at" to 1700000000000L,
                "action" to "LOCK",
                "ok" to true,
                "pending" to false,
                "rssi" to -70L,
                "verifiedLock" to true,
            ),
        )
        val restored = MiniJson.decode(MiniJson.encode(original))
        assertEquals(original, restored)
    }

    @Test
    fun specialCharsAreEscapedAndRestored() {
        val text = MiniJson.encode("含\"引号\"和\n换行")
        assertTrue(text.contains("\\\""))
        assertTrue(text.contains("\\n"))
        val restored = MiniJson.decode(text)
        assertEquals("含\"引号\"和\n换行", restored)
    }

    @Test
    fun invalidInputReturnsNull() {
        assertNull(MiniJson.decode(""))
        assertNull(MiniJson.decode(null))
        assertNull(MiniJson.decode("  "))
        assertNull(MiniJson.decode("{not json}"))
        assertNull(MiniJson.decode("{\"a\":}"))
    }
}
