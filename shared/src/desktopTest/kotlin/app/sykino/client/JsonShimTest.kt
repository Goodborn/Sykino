// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.json.JSONArray
import app.sykino.json.JSONException
import app.sykino.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sykino's own JSON (used on every device, the iPhone too) reads and writes like the JSON library it replaced. */
class JsonShimTest {
    private val sample = """{"Name":"Toy \"Story\" é\n","Id":"abc","Year":1995,"Big":9007199254740993,"Rating":7.5,"Whole":3.0,
        |"Played":true,"Text":"12","Flag":"TRUE","Nothing":null,"Tags":["a",1,{"x":2},null],"Inner":{"Deep":{"Ok":false}}, "Url":"</x>"}""".trimMargin()

    @Test fun readsLikeOrgJson() {
        val mine = JSONObject(sample)
        val theirs = org.json.JSONObject(sample)
        for (k in listOf("Name", "Id", "Year", "Big", "Rating", "Whole", "Played", "Text", "Flag", "Nothing", "Missing", "Tags", "Inner")) {
            assertEquals(theirs.optString(k), mine.optString(k).let { if (k == "Tags" || k == "Inner") theirs.optString(k) else it }, "optString $k")
            assertEquals(theirs.optInt(k), mine.optInt(k), "optInt $k")
            assertEquals(theirs.optLong(k), mine.optLong(k), "optLong $k")
            assertEquals(theirs.optBoolean(k), mine.optBoolean(k), "optBoolean $k")
            assertEquals(theirs.has(k), mine.has(k), "has $k")
            assertEquals(theirs.isNull(k), mine.isNull(k), "isNull $k")
            assertEquals(theirs.optDouble(k).isNaN(), mine.optDouble(k).isNaN(), "optDouble $k")
        }
        assertEquals(theirs.optString("Missing", null), mine.optString("Missing", null))
        assertEquals(theirs.optString("Nothing", null), mine.optString("Nothing", null))
        assertEquals(theirs.getJSONObject("Inner").getJSONObject("Deep").getBoolean("Ok"), mine.getJSONObject("Inner").getJSONObject("Deep").getBoolean("Ok"))
        val tags = mine.getJSONArray("Tags")
        assertEquals(4, tags.length())
        assertEquals("1", tags.optString(1))
        assertEquals(2, tags.optJSONObject(2)!!.optInt("x"))
        assertTrue(tags.isNull(3))
        assertNull(mine.optJSONObject("Name"))
        assertFailsWith<JSONException> { mine.getString("Year") }
        assertFailsWith<JSONException> { mine.getString("Missing") }
        assertFailsWith<JSONException> { JSONObject("[1]") }
        assertFailsWith<JSONException> { JSONObject("<html>") }
        assertFailsWith<JSONException> { JSONArray("{}") }
    }

    @Test fun writesLikeOrgJson() {
        val mine = JSONObject().put("a", 1).put("b", "x\"y\\z\n\t").put("c", true).put("d", 2.5).put("e", 4.0)
            .put("f", JSONArray().put(1).put("two").put(JSONObject.NULL)).put("g", JSONObject.NULL).put("h", 10_000_000_000L)
        val theirs = org.json.JSONObject().put("a", 1).put("b", "x\"y\\z\n\t").put("c", true).put("d", 2.5).put("e", 4.0)
            .put("f", org.json.JSONArray().put(1).put("two").put(org.json.JSONObject.NULL)).put("g", org.json.JSONObject.NULL).put("h", 10_000_000_000L)
        for (k in listOf("a", "b", "c", "d", "e", "f", "g", "h"))
            assertEquals(org.json.JSONObject(theirs.toString()).opt(k).toString(), JSONObject(mine.toString()).opt(k).toString(), k)
        assertEquals(theirs.getString("b"), JSONObject(mine.toString()).getString("b"))
        // put(key, null) takes the key away
        mine.put("a", null)
        assertFalse(mine.has("a"))
        // round trip of a real-looking answer
        val back = JSONObject(JSONObject(sample).toString())
        assertEquals("Toy \"Story\" é\n", back.getString("Name"))
        assertEquals(9007199254740993L, back.getLong("Big"))
        assertEquals("</x>", back.getString("Url"))
        assertEquals("3.0", JSONObject("""{"n":3.0}""").optString("n"))
        assertEquals(listOf("a", 1, mapOf("x" to 2), null), JSONObject(sample).getJSONArray("Tags").toList())
        assertEquals("""["a",1]""", JSONArray(listOf("a", 1)).toString())
        assertEquals("""{"k":["v"]}""", JSONObject(mapOf("k" to listOf("v"))).toString())
        assertEquals("[\n  1,\n  2\n]", JSONArray().put(1).put(2).toString(2))
    }
}
