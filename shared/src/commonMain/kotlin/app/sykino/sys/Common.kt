// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn

/** A map several threads use at once (the same on every device). Reading it gives a copy taken at that moment. */
class ConcurrentMap<K, V> : MutableMap<K, V> {
    private val lock = Lock()
    private val m = LinkedHashMap<K, V>()

    constructor()
    constructor(from: Map<out K, V>) { m.putAll(from) }

    override val size: Int get() = lock.locked { m.size }
    override fun isEmpty(): Boolean = lock.locked { m.isEmpty() }
    override fun containsKey(key: K): Boolean = lock.locked { m.containsKey(key) }
    override fun containsValue(value: V): Boolean = lock.locked { m.containsValue(value) }
    override fun get(key: K): V? = lock.locked { m[key] }
    override fun put(key: K, value: V): V? = lock.locked { m.put(key, value) }
    override fun remove(key: K): V? = lock.locked { m.remove(key) }
    override fun putAll(from: Map<out K, V>) = lock.locked { m.putAll(from) }
    override fun clear() = lock.locked { m.clear() }
    override val keys: MutableSet<K> get() = lock.locked { LinkedHashSet(m.keys) }
    override val values: MutableCollection<V> get() = lock.locked { ArrayList(m.values) }
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = lock.locked { LinkedHashMap(m).entries }

    /** The value under [key], made by [make] (once, even with several asking at once) when there's none. */
    fun computeIfAbsent(key: K, make: (K) -> V): V = lock.locked { m[key] ?: make(key).also { m[key] = it } }
    fun getOrPut(key: K, make: () -> V): V = lock.locked { m[key] ?: make().also { m[key] = it } }
    fun putIfAbsent(key: K, value: V): V? = lock.locked { m[key] ?: run { m[key] = value; null } }
    /** Takes [key] away only while it still holds [value]. */
    fun remove(key: K, value: V): Boolean = lock.locked { if (m[key] == value) { m.remove(key); true } else false }
    fun removeIf(test: (Map.Entry<K, V>) -> Boolean): Boolean = lock.locked {
        val gone = m.entries.filter(test).map { it.key }
        gone.forEach { m.remove(it) }
        gone.isNotEmpty()
    }
    fun compute(key: K, f: (K, V?) -> V?): V? = lock.locked {
        val v = f(key, m[key])
        if (v == null) m.remove(key) else m[key] = v
        v
    }
    fun merge(key: K, value: V, f: (V, V) -> V?): V? = lock.locked {
        val old = m[key]
        val v = if (old == null) value else f(old, value)
        if (v == null) m.remove(key) else m[key] = v
        v
    }
    override fun toString(): String = lock.locked { m.toString() }
}

/** A set several threads use at once. Reading it gives a copy taken at that moment. */
class ConcurrentSet<E> : MutableSet<E> {
    private val lock = Lock()
    private val s = LinkedHashSet<E>()
    override val size: Int get() = lock.locked { s.size }
    override fun isEmpty(): Boolean = lock.locked { s.isEmpty() }
    override fun contains(element: E): Boolean = lock.locked { s.contains(element) }
    override fun containsAll(elements: Collection<E>): Boolean = lock.locked { s.containsAll(elements) }
    override fun add(element: E): Boolean = lock.locked { s.add(element) }
    override fun addAll(elements: Collection<E>): Boolean = lock.locked { s.addAll(elements) }
    override fun remove(element: E): Boolean = lock.locked { s.remove(element) }
    override fun removeAll(elements: Collection<E>): Boolean = lock.locked { s.removeAll(elements.toSet()) }
    override fun retainAll(elements: Collection<E>): Boolean = lock.locked { s.retainAll(elements.toSet()) }
    override fun clear() = lock.locked { s.clear() }
    override fun iterator(): MutableIterator<E> = lock.locked { LinkedHashSet(s) }.iterator()
    fun removeIf(test: (E) -> Boolean): Boolean = lock.locked { s.removeAll(s.filter(test).toSet()) }
    override fun toString(): String = lock.locked { s.toString() }
}

private const val UNRESERVED = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-*_"
private const val HEX = "0123456789ABCDEF"

/** Form-encodes [s] the way web forms do: a space as "+", everything but letters, digits and . - * _ as %XX (UTF-8). */
fun urlEncode(s: String): String {
    val sb = StringBuilder()
    for (b in s.encodeToByteArray()) {
        val c = (b.toInt() and 0xFF).toChar()
        when {
            c == ' ' -> sb.append('+')
            c in UNRESERVED -> sb.append(c)
            else -> sb.append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
        }
    }
    return sb.toString()
}

/** Reads form-encoded text ("+" a space, %XX a byte). */
fun urlDecode(s: String): String {
    val out = ArrayList<Byte>(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '+' -> { out.add(' '.code.toByte()); i++ }
            c == '%' && i + 3 <= s.length -> {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16) ?: throw IllegalArgumentException("bad escape in $s")
                out.add(v.toByte()); i += 3
            }
            else -> { c.toString().encodeToByteArray().forEach { out.add(it) }; i++ }
        }
    }
    return out.toByteArray().decodeToString()
}

/** The parts of a web address Sykino looks at; null parts when it has none. */
class WebAddress(val scheme: String?, val host: String?, val port: Int, val path: String, val query: String?, val userInfo: String?)

/** Reads [url] ("http://name:8096/path?q"); throws for text that isn't one (as java.net.URI did for spaces and the like). */
fun webAddress(url: String): WebAddress {
    if (url.any { it == ' ' || it == '"' || it == '<' || it == '>' || it == '\\' || it == '^' || it == '`' || it == '{' || it == '|' || it == '}' })
        throw IllegalArgumentException("Illegal character in $url")
    var rest = url
    val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(rest)?.groupValues?.get(1)
    if (scheme != null) rest = rest.substring(scheme.length + 1)
    var host: String? = null
    var port = -1
    var userInfo: String? = null
    if (rest.startsWith("//")) {
        rest = rest.substring(2)
        val end = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        var authority = rest.substring(0, end)
        rest = rest.substring(end)
        authority.lastIndexOf('@').takeIf { it >= 0 }?.let { userInfo = authority.substring(0, it); authority = authority.substring(it + 1) }
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            host = authority.substring(0, close + 1)
            authority.substring(close + 1).removePrefix(":").toIntOrNull()?.let { port = it }
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) { host = authority.substring(0, colon); port = authority.substring(colon + 1).toIntOrNull() ?: -1 }
            else host = authority
        }
        if (host.isNullOrEmpty()) host = null
    }
    val noFragment = rest.substringBefore('#')
    val path = noFragment.substringBefore('?')
    val query = if ('?' in noFragment) noFragment.substringAfter('?') else null
    return WebAddress(scheme, host, port, path, query, userInfo)
}

/** The host of [url] ("192.168.1.5", "name.ts.net"), null when it has none or isn't an address. */
fun urlHost(url: String): String? = runCatching { webAddress(url).host }.getOrNull()

/**
 * printf-style text ("%d", "%02d", "%.1f", "%s", "%x", "%,d", "%5.1f %%") with a dot for decimals on every device, so
 * numbers read the same everywhere (what the JVM's String.format did with Locale.ROOT).
 */
fun String.fmt(vararg args: Any?): String {
    val sb = StringBuilder()
    var i = 0
    var next = 0
    while (i < length) {
        val c = this[i]
        if (c != '%') { sb.append(c); i++; continue }
        i++
        if (i >= length) break
        if (this[i] == '%') { sb.append('%'); i++; continue }
        if (this[i] == 'n') { sb.append('\n'); i++; continue }
        var left = false; var zero = false; var comma = false; var plus = false
        while (i < length && this[i] in "-0,+") {
            when (this[i]) { '-' -> left = true; '0' -> zero = true; ',' -> comma = true; '+' -> plus = true }
            i++
        }
        var width = 0
        while (i < length && this[i].isDigit()) { width = width * 10 + (this[i] - '0'); i++ }
        var precision = -1
        if (i < length && this[i] == '.') {
            i++; precision = 0
            while (i < length && this[i].isDigit()) { precision = precision * 10 + (this[i] - '0'); i++ }
        }
        if (i >= length) break
        val conv = this[i++]
        val arg = args.getOrNull(next++)
        var text: String = when (conv) {
            'd' -> {
                val n = (arg as? Number)?.toLong() ?: arg.toString().toLong()
                val digits = kotlin.math.abs(n).toString().let { if (comma) groupThousands(it) else it }
                (if (n < 0) "-" else if (plus) "+" else "") + digits
            }
            'f' -> fixed((arg as Number).toDouble(), if (precision < 0) 6 else precision, comma, plus)
            'x', 'X' -> {
                val n: Long = when (arg) { is Byte -> (arg.toInt() and 0xFF).toLong(); is Short -> (arg.toInt() and 0xFFFF).toLong(); is Int -> arg.toLong() and 0xFFFFFFFFL; is Number -> arg.toLong(); else -> 0L }
                n.toString(16).let { if (conv == 'X') it.uppercase() else it }
            }
            's', 'S' -> arg.toString().let { if (precision >= 0) it.take(precision) else it }.let { if (conv == 'S') it.uppercase() else it }
            'c' -> arg.toString()
            'b' -> (arg != null && arg != false).toString()
            else -> "%$conv"
        }
        if (text.length < width) {
            text = when {
                left -> text.padEnd(width)
                zero && conv in "dfxX" -> {
                    val sign = if (text.startsWith("-") || text.startsWith("+")) text.take(1) else ""
                    sign + text.drop(sign.length).padStart(width - sign.length, '0')
                }
                else -> text.padStart(width)
            }
        }
        sb.append(text)
    }
    return sb.toString()
}

private fun groupThousands(digits: String): String {
    val sb = StringBuilder()
    digits.forEachIndexed { i, ch ->
        if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
        sb.append(ch)
    }
    return sb.toString()
}

private fun fixed(v: Double, precision: Int, comma: Boolean, plus: Boolean): String {
    if (v.isNaN()) return "NaN"
    if (v.isInfinite()) return if (v > 0) "Infinity" else "-Infinity"
    val neg = v < 0 || (v == 0.0 && 1.0 / v < 0)
    var scale = 1L
    repeat(precision) { scale *= 10 }
    // half-up rounding, as Java's formatter does
    val scaled = kotlin.math.floor(kotlin.math.abs(v) * scale + 0.5 + 1e-9)
    val whole = (scaled / scale).toLong()
    val frac = (scaled - whole.toDouble() * scale).toLong().coerceAtLeast(0)
    val w = whole.toString().let { if (comma) groupThousands(it) else it }
    val body = if (precision == 0) w else w + "." + frac.toString().padStart(precision, '0')
    return (if (neg && scaled != 0.0) "-" else if (plus) "+" else "") + body
}

/** Today where the device is. */
fun today(): LocalDate = kotlin.time.Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Now, as the device's own clock reads it. */
fun localNow(): LocalDateTime = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

/** [ms] since 1970 as the device's own clock read it then. */
fun localAt(ms: Long): LocalDateTime = kotlin.time.Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault())

/**
 * Writes a date (and time) with a pattern of the kind java.time took: d dd M MM MMM MMMM (LLL LLLL standalone) yy yyyy
 * E EEE EEEE H HH h mm ss a, and 'quoted' text. Names are in [language].
 */
fun formatPattern(pattern: String, date: LocalDate?, time: LocalTime? = null, language: String = "en"): String {
    val sb = StringBuilder()
    var i = 0
    while (i < pattern.length) {
        val c = pattern[i]
        if (c == '\'') {
            val end = pattern.indexOf('\'', i + 1).let { if (it < 0) pattern.length else it }
            if (end == i + 1) sb.append('\'') else sb.append(pattern, i + 1, end)
            i = end + 1
            continue
        }
        if (!c.isLetter()) { sb.append(c); i++; continue }
        var n = 1
        while (i + n < pattern.length && pattern[i + n] == c) n++
        i += n
        val d = date
        val t = time
        sb.append(when (c) {
            'd' -> d!!.day.toString().padStart(n, '0')
            'M', 'L' -> when {
                n >= 4 -> monthName(d!!.month.number, NameStyle.Full, language, standalone = c == 'L')
                n == 3 -> monthName(d!!.month.number, NameStyle.Short, language, standalone = c == 'L')
                else -> d!!.month.number.toString().padStart(n, '0')
            }
            'y', 'u' -> if (n == 2) (d!!.year % 100).toString().padStart(2, '0') else d!!.year.toString()
            'E' -> dayName(d!!.dayOfWeek.isoDayNumber, if (n >= 4) NameStyle.Full else NameStyle.Short, language)
            'H' -> t!!.hour.toString().padStart(n, '0')
            'h' -> ((t!!.hour + 11) % 12 + 1).toString().padStart(n, '0')
            'm' -> t!!.minute.toString().padStart(n, '0')
            's' -> t!!.second.toString().padStart(n, '0')
            'a' -> if (t!!.hour < 12) "AM" else "PM"
            else -> c.toString().repeat(n)
        })
    }
    return sb.toString()
}

fun LocalDate.format(pattern: String, language: String = "en"): String = formatPattern(pattern, this, null, language)
fun LocalDateTime.format(pattern: String, language: String = "en"): String = formatPattern(pattern, date, time, language)
fun LocalTime.format(pattern: String, language: String = "en"): String = formatPattern(pattern, null, this, language)
fun YearMonth.format(pattern: String, language: String = "en"): String = formatPattern(pattern, LocalDate(year, month, 1), null, language)
