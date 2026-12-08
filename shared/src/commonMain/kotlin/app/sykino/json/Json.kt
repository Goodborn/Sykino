// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.json

/**
 * Sykino's JSON objects, the same on every device (the iPhone too). They read and behave like the JSON library
 * the phone and PC apps grew up on (missing text reads as "", a number as 0, put(key, null) takes the key away),
 * so the code that reads servers' answers stays as it was.
 */
open class JSONException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class JSONObject() {
    @PublishedApi internal val map = LinkedHashMap<String, Any?>()

    constructor(text: String) : this() {
        val v = JsonReader(text).readTop()
        if (v !is JSONObject) throw JSONException("A JSONObject text must begin with '{'")
        map.putAll(v.map)
    }

    constructor(from: Map<*, *>) : this() {
        from.forEach { (k, v) -> if (k != null && v != null) map[k.toString()] = wrap(v) }
    }

    /** Copies only [names] from [from] (the old JSONObject(JSONObject, String[]) form). */
    constructor(from: JSONObject, names: Array<String>) : this() {
        names.forEach { n -> from.opt(n)?.let { map[n] = it } }
    }


    fun length(): Int = map.size
    fun isEmpty(): Boolean = map.isEmpty()
    fun has(key: String): Boolean = map.containsKey(key)
    fun keys(): MutableIterator<String> = map.keys.iterator()
    fun keySet(): MutableSet<String> = map.keys
    fun names(): JSONArray? = if (map.isEmpty()) null else JSONArray(map.keys.toList())
    fun isNull(key: String): Boolean = map[key].let { it == null || it === NULL }
    fun opt(key: String): Any? = map[key]
    fun remove(key: String): Any? = map.remove(key)
    fun clear() = map.clear()

    fun get(key: String): Any = map[key] ?: throw JSONException("JSONObject[\"$key\"] not found.")

    fun put(key: String, value: Any?): JSONObject {
        if (value == null) map.remove(key) else map[key] = wrapChecked(value)
        return this
    }
    fun put(key: String, value: Boolean): JSONObject = put(key, value as Any)
    fun put(key: String, value: Int): JSONObject = put(key, value as Any)
    fun put(key: String, value: Long): JSONObject = put(key, value as Any)
    fun put(key: String, value: Double): JSONObject = put(key, value as Any)
    fun putOpt(key: String?, value: Any?): JSONObject { if (key != null && value != null) put(key, value); return this }

    fun optString(key: String): String = optString(key, "")
    fun optString(key: String, def: String): String = map[key].let { if (it == null || it === NULL) def else it.jsonText() }
    fun optString(key: String, def: Nothing?): String? = map[key].let { if (it == null || it === NULL) def else it.jsonText() }
    fun getString(key: String): String = when (val v = get(key)) {
        is String -> v
        else -> throw JSONException("JSONObject[\"$key\"] is not a string.")
    }

    fun optInt(key: String, def: Int = 0): Int = toNumber(map[key])?.let { numberToInt(it) } ?: def
    fun getInt(key: String): Int = toNumber(get(key))?.let { numberToInt(it) } ?: throw JSONException("JSONObject[\"$key\"] is not an int.")
    fun optLong(key: String, def: Long = 0L): Long = toNumber(map[key])?.let { numberToLong(it) } ?: def
    fun getLong(key: String): Long = toNumber(get(key))?.let { numberToLong(it) } ?: throw JSONException("JSONObject[\"$key\"] is not a long.")
    fun optDouble(key: String, def: Double = Double.NaN): Double = toNumber(map[key])?.toDouble() ?: def
    fun getDouble(key: String): Double = toNumber(get(key))?.toDouble() ?: throw JSONException("JSONObject[\"$key\"] is not a number.")
    fun optFloat(key: String, def: Float = Float.NaN): Float = toNumber(map[key])?.toFloat() ?: def
    fun optNumber(key: String): Number? = toNumber(map[key])
    fun optBoolean(key: String, def: Boolean = false): Boolean = toBoolean(map[key]) ?: def
    fun getBoolean(key: String): Boolean = toBoolean(get(key)) ?: throw JSONException("JSONObject[\"$key\"] is not a Boolean.")

    fun optJSONObject(key: String): JSONObject? = map[key] as? JSONObject
    fun optJSONObject(key: String, def: JSONObject?): JSONObject? = map[key] as? JSONObject ?: def
    fun getJSONObject(key: String): JSONObject = get(key) as? JSONObject ?: throw JSONException("JSONObject[\"$key\"] is not a JSONObject.")
    fun optJSONArray(key: String): JSONArray? = map[key] as? JSONArray
    fun optJSONArray(key: String, def: JSONArray?): JSONArray? = map[key] as? JSONArray ?: def
    fun getJSONArray(key: String): JSONArray = get(key) as? JSONArray ?: throw JSONException("JSONObject[\"$key\"] is not a JSONArray.")

    /** Adds 1 to the number under [key] (0 when missing). */
    fun increment(key: String): JSONObject {
        when (val v = map[key]) {
            null -> put(key, 1)
            is Int -> put(key, v + 1)
            is Long -> put(key, v + 1)
            is Double -> put(key, v + 1)
            else -> throw JSONException("Unable to increment [\"$key\"].")
        }
        return this
    }

    /** Puts [value] under [key], or adds it to the list already there. */
    fun accumulate(key: String, value: Any?): JSONObject {
        val cur = map[key]
        when {
            cur == null -> put(key, if (value is JSONArray) JSONArray().put(value) else value)
            cur is JSONArray -> cur.put(value)
            else -> put(key, JSONArray().put(cur).put(value))
        }
        return this
    }
    fun append(key: String, value: Any?): JSONObject {
        when (val cur = map[key]) {
            null -> put(key, JSONArray().put(value))
            is JSONArray -> cur.put(value)
            else -> throw JSONException("JSONObject[\"$key\"] is not a JSONArray.")
        }
        return this
    }

    fun toMap(): Map<String, Any?> = map.mapValuesTo(LinkedHashMap()) { unwrap(it.value) }

    /** The same keys and values (numbers compared as numbers). */
    fun similar(other: Any?): Boolean {
        if (other !is JSONObject || other.map.keys != map.keys) return false
        return map.all { (k, v) -> similarValue(v, other.map[k]) }
    }

    override fun toString(): String = StringBuilder().also { write(it, 0, 0) }.toString()
    fun toString(indent: Int): String = StringBuilder().also { write(it, indent, 0) }.toString()

    internal fun write(sb: StringBuilder, indent: Int, level: Int) {
        if (map.isEmpty()) { sb.append("{}"); return }
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(',')
            first = false
            if (indent > 0) { sb.append('\n'); repeat((level + 1) * indent) { sb.append(' ') } }
            quoteTo(k, sb)
            sb.append(':')
            if (indent > 0) sb.append(' ')
            writeValue(v, sb, indent, level + 1)
        }
        if (indent > 0) { sb.append('\n'); repeat(level * indent) { sb.append(' ') } }
        sb.append('}')
    }

    companion object {
        /** JSON's null, kept as a value (a key that's there but empty). */
        val NULL: Any = JsonNull

        fun quote(s: String?): String = if (s == null) "\"\"" else StringBuilder().also { quoteTo(s, it) }.toString()
        fun wrap(o: Any?): Any? = when (o) {
            null -> NULL
            is JSONObject, is JSONArray, JsonNull, is String, is Boolean -> o
            is Int, is Long, is Double -> o
            is Byte -> o.toInt()
            is Short -> o.toInt()
            is Float -> o.toDouble()
            is Number -> o.toDouble()
            is Char -> o.toString()
            is Map<*, *> -> JSONObject(o)
            is Collection<*> -> JSONArray(o)
            is Array<*> -> JSONArray(o.toList())
            is IntArray -> JSONArray(o.toList())
            is LongArray -> JSONArray(o.toList())
            is DoubleArray -> JSONArray(o.toList())
            is Enum<*> -> o.name
            else -> o.toString()
        }
        fun numberToString(n: Number): String = numberText(n)
        fun valueToString(v: Any?): String = StringBuilder().also { writeValue(wrap(v), it, 0, 0) }.toString()
    }
}

class JSONArray() : Iterable<Any?> {
    @PublishedApi internal val list = ArrayList<Any?>()

    constructor(text: String) : this() {
        val v = JsonReader(text).readTop()
        if (v !is JSONArray) throw JSONException("A JSONArray text must start with '['")
        list.addAll(v.list)
    }

    constructor(from: Collection<*>) : this() {
        from.forEach { list.add(JSONObject.wrap(it)) }
    }

    constructor(from: Iterable<*>) : this() {
        from.forEach { list.add(JSONObject.wrap(it)) }
    }

    override fun iterator(): Iterator<Any?> = list.iterator()

    fun length(): Int = list.size
    fun isEmpty(): Boolean = list.isEmpty()
    fun opt(i: Int): Any? = list.getOrNull(i)
    fun get(i: Int): Any = list.getOrNull(i) ?: throw JSONException("JSONArray[$i] not found.")
    fun isNull(i: Int): Boolean = opt(i).let { it == null || it === JsonNull }
    fun remove(i: Int): Any? = if (i in list.indices) list.removeAt(i) else null
    fun clear() = list.clear()

    fun put(value: Any?): JSONArray { list.add(wrapChecked(value ?: JsonNull)); return this }
    fun put(value: Boolean): JSONArray = put(value as Any)
    fun put(value: Int): JSONArray = put(value as Any)
    fun put(value: Long): JSONArray = put(value as Any)
    fun put(value: Double): JSONArray = put(value as Any)
    fun put(index: Int, value: Any?): JSONArray {
        if (index < 0) throw JSONException("JSONArray[$index] not found.")
        val v = wrapChecked(value ?: JsonNull)
        if (index < list.size) list[index] = v
        else { while (list.size < index) list.add(JsonNull); list.add(v) }
        return this
    }
    fun putAll(values: Collection<*>): JSONArray { values.forEach { put(it) }; return this }
    fun putAll(values: JSONArray): JSONArray { list.addAll(values.list); return this }

    fun optString(i: Int): String = optString(i, "")
    fun optString(i: Int, def: String): String = opt(i).let { if (it == null || it === JsonNull) def else it.jsonText() }
    fun optString(i: Int, def: Nothing?): String? = opt(i).let { if (it == null || it === JsonNull) def else it.jsonText() }
    fun getString(i: Int): String = get(i) as? String ?: throw JSONException("JSONArray[$i] is not a String.")
    fun optInt(i: Int, def: Int = 0): Int = toNumber(opt(i))?.let { numberToInt(it) } ?: def
    fun getInt(i: Int): Int = toNumber(get(i))?.let { numberToInt(it) } ?: throw JSONException("JSONArray[$i] is not a number.")
    fun optLong(i: Int, def: Long = 0L): Long = toNumber(opt(i))?.let { numberToLong(it) } ?: def
    fun getLong(i: Int): Long = toNumber(get(i))?.let { numberToLong(it) } ?: throw JSONException("JSONArray[$i] is not a number.")
    fun optDouble(i: Int, def: Double = Double.NaN): Double = toNumber(opt(i))?.toDouble() ?: def
    fun getDouble(i: Int): Double = toNumber(get(i))?.toDouble() ?: throw JSONException("JSONArray[$i] is not a number.")
    fun optBoolean(i: Int, def: Boolean = false): Boolean = toBoolean(opt(i)) ?: def
    fun getBoolean(i: Int): Boolean = toBoolean(get(i)) ?: throw JSONException("JSONArray[$i] is not a boolean.")
    fun optJSONObject(i: Int): JSONObject? = opt(i) as? JSONObject
    fun getJSONObject(i: Int): JSONObject = get(i) as? JSONObject ?: throw JSONException("JSONArray[$i] is not a JSONObject.")
    fun optJSONArray(i: Int): JSONArray? = opt(i) as? JSONArray
    fun getJSONArray(i: Int): JSONArray = get(i) as? JSONArray ?: throw JSONException("JSONArray[$i] is not a JSONArray.")

    fun join(separator: String): String = list.joinToString(separator) { StringBuilder().also { sb -> writeValue(it, sb, 0, 0) }.toString() }
    fun toList(): List<Any?> = list.map { unwrap(it) }
    fun similar(other: Any?): Boolean =
        other is JSONArray && other.list.size == list.size && list.indices.all { similarValue(list[it], other.list[it]) }

    override fun toString(): String = StringBuilder().also { write(it, 0, 0) }.toString()
    fun toString(indent: Int): String = StringBuilder().also { write(it, indent, 0) }.toString()

    internal fun write(sb: StringBuilder, indent: Int, level: Int) {
        if (list.isEmpty()) { sb.append("[]"); return }
        sb.append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) sb.append(',')
            if (indent > 0) { sb.append('\n'); repeat((level + 1) * indent) { sb.append(' ') } }
            writeValue(v, sb, indent, level + 1)
        }
        if (indent > 0) { sb.append('\n'); repeat(level * indent) { sb.append(' ') } }
        sb.append(']')
    }
}

private object JsonNull {
    override fun toString() = "null"
    override fun equals(other: Any?) = other == null || other === this
    override fun hashCode() = 0
}

private fun wrapChecked(v: Any): Any {
    if (v is Double && (v.isNaN() || v.isInfinite())) throw JSONException("JSON does not allow non-finite numbers.")
    if (v is Float && (v.isNaN() || v.isInfinite())) throw JSONException("JSON does not allow non-finite numbers.")
    return JSONObject.wrap(v)!!
}

// a number read as text keeps its own form ("3.0"); written out as JSON it's the shortest ("3")
private fun Any.jsonText(): String = toString()

private fun numberText(n: Number): String = when (n) {
    is Double -> if (n == kotlin.math.floor(n) && kotlin.math.abs(n) < 1e15) n.toLong().toString() else n.toString()
    is Float -> numberText(n.toDouble())
    else -> n.toString()
}


private fun toNumber(v: Any?): Number? = when (v) {
    is Number -> v
    is String -> v.trim().let { t -> t.toLongOrNull() ?: t.toDoubleOrNull()?.takeIf { !it.isNaN() } }
    else -> null
}

private fun numberToInt(n: Number): Int = when (n) {
    is Int -> n
    is Long -> n.toInt()
    else -> n.toDouble().toInt()
}

private fun numberToLong(n: Number): Long = when (n) {
    is Long -> n
    is Int -> n.toLong()
    else -> n.toDouble().toLong()
}

private fun toBoolean(v: Any?): Boolean? = when (v) {
    is Boolean -> v
    is String -> when {
        v.equals("true", ignoreCase = true) -> true
        v.equals("false", ignoreCase = true) -> false
        else -> null
    }
    else -> null
}

private fun unwrap(v: Any?): Any? = when (v) {
    is JSONObject -> v.toMap()
    is JSONArray -> v.toList()
    JsonNull -> null
    else -> v
}

private fun similarValue(a: Any?, b: Any?): Boolean = when {
    a is JSONObject -> a.similar(b)
    a is JSONArray -> a.similar(b)
    a is Number && b is Number -> a.toDouble() == b.toDouble()
    else -> a == b
}

private fun writeValue(v: Any?, sb: StringBuilder, indent: Int, level: Int) {
    when (v) {
        null, JsonNull -> sb.append("null")
        is String -> quoteTo(v, sb)
        is JSONObject -> v.write(sb, indent, level)
        is JSONArray -> v.write(sb, indent, level)
        is Number -> sb.append(numberText(v))
        is Boolean -> sb.append(v)
        else -> quoteTo(v.toString(), sb)
    }
}

private const val HEX = "0123456789abcdef"

private fun quoteTo(s: String, sb: StringBuilder) {
    sb.append('"')
    var prev = ' '
    for (c in s) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '/' -> { if (prev == '<') sb.append('\\'); sb.append(c) }
            '\b' -> sb.append("\\b")
            '\t' -> sb.append("\\t")
            '\n' -> sb.append("\\n")
            '\u000C' -> sb.append("\\f")
            '\r' -> sb.append("\\r")
            else -> if (c < ' ' || c in '\u0080'..'\u009f' || c in ' '..'⃿') {
                sb.append("\\u")
                val code = c.code
                for (shift in intArrayOf(12, 8, 4, 0)) sb.append(HEX[(code shr shift) and 0xF])
            } else sb.append(c)
        }
        prev = c
    }
    sb.append('"')
}

/** Reads JSON text (strict JSON, plus what servers sometimes send: a leading byte-order mark, trailing text ignored). */
private class JsonReader(private val s: String) {
    private var i = 0

    fun readTop(): Any {
        if (s.startsWith('﻿')) i = 1
        skip()
        if (i >= s.length) throw JSONException("A JSON text must begin with '{' or '[' at 0")
        return value()
    }

    private fun fail(what: String): Nothing = throw JSONException("$what at $i [character ${i + 1}]")

    private fun skip() {
        while (i < s.length) {
            val c = s[i]
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++ else break
        }
    }

    private fun value(): Any {
        skip()
        if (i >= s.length) fail("Missing value")
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", JsonNull)
            else -> if (c == '-' || c in '0'..'9') num() else fail("Unexpected character '$c'")
        }
    }

    private fun word(w: String, v: Any): Any {
        if (!s.startsWith(w, i)) fail("Unexpected value")
        i += w.length
        return v
    }

    private fun obj(): JSONObject {
        val o = JSONObject()
        i++ // {
        skip()
        if (i < s.length && s[i] == '}') { i++; return o }
        while (true) {
            skip()
            if (i >= s.length || s[i] != '"') fail("Expected a string key")
            val k = str()
            skip()
            if (i >= s.length || s[i] != ':') fail("Expected a ':' after a key")
            i++
            o.map[k] = value()
            skip()
            if (i >= s.length) fail("Unterminated object")
            when (s[i]) {
                ',' -> i++
                '}' -> { i++; return o }
                else -> fail("Expected a ',' or '}'")
            }
        }
    }

    private fun arr(): JSONArray {
        val a = JSONArray()
        i++ // [
        skip()
        if (i < s.length && s[i] == ']') { i++; return a }
        while (true) {
            a.list.add(value())
            skip()
            if (i >= s.length) fail("Unterminated array")
            when (s[i]) {
                ',' -> i++
                ']' -> { i++; return a }
                else -> fail("Expected a ',' or ']'")
            }
        }
    }

    private fun str(): String {
        i++ // opening quote
        val start = i
        // the common case: no escapes, one substring
        while (i < s.length) {
            val c = s[i]
            if (c == '"') return s.substring(start, i).also { i++ }
            if (c == '\\') break
            i++
        }
        val sb = StringBuilder().append(s, start, i)
        while (i < s.length) {
            val c = s[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (i >= s.length) fail("Unterminated string")
                    when (val e = s[i++]) {
                        '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                        'r' -> sb.append('\r'); 't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) fail("Illegal escape")
                            val code = s.substring(i, i + 4).toIntOrNull(16) ?: fail("Illegal escape")
                            sb.append(code.toChar()); i += 4
                        }
                        else -> fail("Illegal escape '\\$e'")
                    }
                }
                else -> sb.append(c)
            }
        }
        fail("Unterminated string")
    }

    private fun num(): Any {
        val start = i
        if (s[i] == '-') i++
        var decimal = false
        while (i < s.length) {
            val c = s[i]
            if (c in '0'..'9') i++
            else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') { decimal = true; i++ }
            else break
        }
        val t = s.substring(start, i)
        if (!decimal) {
            t.toIntOrNull()?.let { return it }
            t.toLongOrNull()?.let { return it }
            if (t == "-0") return -0.0
        }
        return t.toDoubleOrNull() ?: fail("Bad number '$t'")
    }
}
