package com.slate.tv.core

import com.slate.tv.core.HttpUrl.Companion.toHttpUrl
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CoreShimsTest {
    private fun source(text: String) = Buffer().apply { writeString(text) }

    @Test
    fun jsonReaderStreamsAndSkips() {
        val reader = JsonReader(source("""{"skip":[{"a":1}],"name":"Caf\u00e9 \ud83d\ude00","id":"7","n":null}"""))
        reader.beginObject()
        assertEquals("skip", reader.nextName())
        reader.skipValue()
        assertEquals("name", reader.nextName())
        assertEquals("Café 😀", reader.nextString())
        assertEquals("id", reader.nextName())
        assertEquals(7L, reader.nextLong())
        assertEquals("n", reader.nextName())
        reader.nextNull()
        reader.endObject()
        assertEquals(JsonToken.END_DOCUMENT, reader.peek())
    }

    @Test
    fun jsonReaderRejectsCutOffDocument() {
        val reader = JsonReader(source("""[{"a":1}"""))
        reader.beginArray()
        reader.skipValue()
        assertFailsWith<IOException> { reader.hasNext() }
    }

    /** Sync stores hashes of this text, so it must match what Android's org.json writes. */
    @Test
    fun jsonObjectWritesLikeOrgJson() {
        val json = JSONObject().put("url", "http://a/b").put("n", 2.0).put("x", JSONObject.NULL).put("gone", null)
        assertEquals("""{"url":"http:\/\/a\/b","n":2,"x":null}""", json.toString())
        assertEquals(json.toString(), JSONObject(json.toString()).toString())
    }

    @Test
    fun xmlParserReadsAttributesEntitiesAndCdata() {
        val xml = XmlPullParser(source("""<?xml version="1.0"?><tv><!-- c --><p ch="a&amp;b">x &#233;<![CDATA[<y>]]></p></tv>"""))
        assertEquals(XmlPullParser.START_TAG, xml.next())
        assertEquals(XmlPullParser.START_TAG, xml.next())
        assertEquals("a&b", xml.getAttributeValue("ch"))
        assertEquals(XmlPullParser.TEXT, xml.next())
        assertEquals("x é<y>", xml.text)
        assertEquals(XmlPullParser.END_TAG, xml.next())
        assertEquals(XmlPullParser.END_TAG, xml.next())
        assertEquals(XmlPullParser.END_DOCUMENT, xml.next())
    }

    @Test
    fun httpUrlEscapesLikeOkHttp() {
        val url = "HTTP://Host.example:80/a b?q=x%20y".toHttpUrl().newBuilder().addQueryParameter("k", "a&b c").build()
        assertEquals("http://host.example/a%20b?q=x%20y&k=a%26b%20c", url.toString())
        assertEquals("a+b%26", HttpUrl.formEncode("a b&"))
        assertEquals("a b&", HttpUrl.formDecode("a+b%26"))
    }
}
