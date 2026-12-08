// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

/**
 * The few things each kind of device answers its own way (the clock, the environment, locks, the language), so the
 * rest of Sykino is the same code on phones, TVs, PCs and iPhones.
 */

/** Milliseconds since 1970 (the wall clock). */
fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

/** A steady clock in nanoseconds, for measuring how long something took (never goes back). */
expect fun nanoTime(): Long

/** An environment variable (test runs set some); null when it isn't set. */
expect fun sysEnv(name: String): String?

/**
 * A system property: "user.home", "user.name", "os.name", "os.version", or one a test run set ("jb.…"). Null when the
 * device has none.
 */
expect fun sysProp(name: String): String?

/** The device's language, two letters ("de"), "en" when it can't tell. */
expect fun deviceLanguage(): String

/** The device's region, two letters ("DE"), empty when it can't tell. */
expect fun deviceCountry(): String

/** A lock several threads take in turn (re-entrant: the thread holding it may take it again). */
expect class Lock() {
    fun lock()
    fun unlock()
}

@OptIn(kotlin.contracts.ExperimentalContracts::class)
inline fun <T> Lock.locked(block: () -> T): T {
    kotlin.contracts.contract { callsInPlace(block, kotlin.contracts.InvocationKind.EXACTLY_ONCE) }
    lock()
    try { return block() } finally { unlock() }
}

/** Secure random bytes (keys, secrets). */
expect fun secureRandomBytes(n: Int): ByteArray

/** Lowercase hex of [bytes]. */
fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

/** [s] with accents taken off ("Amélie" → "Amelie"): compatibility decomposition, marks dropped. */
expect fun stripAccents(s: String): String

/** The name of language [code] ("de") written in language [inLanguage] ("Deutsch", "German"…); [code] when unknown. */
expect fun languageName(code: String, inLanguage: String): String

/** Three-letter ISO 639-2 code of a two-letter one ("de" → "deu"); null when unknown. */
expect fun iso3Language(code: String): String?

/** Every two-letter language code the device knows. */
expect fun isoLanguages(): List<String>

/** The name of month 1..12 in [language]: [style] full ("January"), short ("Jan") or narrow ("J"); standalone for headings. */
expect fun monthName(month: Int, style: NameStyle, language: String, standalone: Boolean = false): String

/** The name of ISO weekday 1 (Monday)..7 in [language]. */
expect fun dayName(isoDay: Int, style: NameStyle, language: String): String

/** The ISO weekday (1 = Monday … 7 = Sunday) weeks start on where the device is. */
expect fun firstDayOfWeek(): Int

/** A time of day the way the device writes it ("14:05", "2:05 PM"), in [language]. */
expect fun shortTime(hour: Int, minute: Int, language: String): String

enum class NameStyle { Full, Short, Narrow }

/** A number for [o] that stays the same while it lives, whatever it holds (its identity, not its contents). */
expect fun identityHash(o: Any): Int

@PublishedApi internal val stripes = Array(64) { Lock() }

/** Runs [block] holding the lock that belongs to [lock] (what the JVM's synchronized(lock) did, on every device). */
@OptIn(kotlin.contracts.ExperimentalContracts::class)
inline fun <T> synced(lock: Any, block: () -> T): T {
    kotlin.contracts.contract { callsInPlace(block, kotlin.contracts.InvocationKind.EXACTLY_ONCE) }
    return stripes[(identityHash(lock) and 0x7fffffff) % stripes.size].locked(block)
}

/** Calls [onCrash] (the thread's name and what went wrong) when the app is about to go down with an error nobody caught. */
expect fun onUncaughtCrash(onCrash: (String, Throwable) -> Unit)

/** PBKDF2 with HMAC-SHA512 ([rounds] rounds, [bytes] long): how qBittorrent keeps its password. */
expect fun pbkdf2Sha512(password: String, salt: ByteArray, rounds: Int, bytes: Int): ByteArray

/** SHA-256 of [data]. */
expect fun sha256(data: ByteArray): ByteArray

/** How many processor cores the device has. */
expect fun processorCount(): Int

/** Prints [line] to the error output (the log a developer reads). */
expect fun logError(line: String)

/** Whether something listens at [host]:[port], within [timeoutMs]. */
expect suspend fun canConnect(host: String, port: Int, timeoutMs: Int): Boolean

/** This device's own network addresses (IPv4 and IPv6, without a zone). */
expect fun ownAddresses(): List<String>

/** A file built into the app ("sykino-notes.json"); null when there's none. */
expect fun bundledResource(name: String): ByteArray?

/** Three-letter language codes ("deu", "eng") to their two-letter ones. */
val iso3To2: Map<String, String> by lazy { isoLanguages().mapNotNull { l -> iso3Language(l)?.let { it to l } }.toMap() }

/** The writing systems a title's letters can give away. */
enum class Script { Hiragana, Katakana, Hangul, Han, Cyrillic, Arabic, Hebrew, Greek, Thai, Devanagari, Tamil, Telugu, Bengali, Georgian, Armenian }

/** Which of [Script] the letter [c] is written in; null for Latin and the rest. */
fun scriptOf(c: Char): Script? = when (c.code) {
    in 0x3040..0x309F -> Script.Hiragana
    in 0x30A0..0x30FF, in 0x31F0..0x31FF, in 0xFF66..0xFF9D -> Script.Katakana
    in 0x1100..0x11FF, in 0x3130..0x318F, in 0xA960..0xA97F, in 0xAC00..0xD7AF, in 0xD7B0..0xD7FF, in 0xFFA0..0xFFDC -> Script.Hangul
    in 0x2E80..0x2FDF, in 0x3005..0x3007, in 0x3021..0x3029, in 0x3038..0x303B, in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF -> Script.Han
    in 0x0400..0x052F, in 0x1C80..0x1C8F, in 0x2DE0..0x2DFF, in 0xA640..0xA69F -> Script.Cyrillic
    in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> Script.Arabic
    in 0x0590..0x05FF, in 0xFB1D..0xFB4F -> Script.Hebrew
    in 0x0370..0x03FF, in 0x1F00..0x1FFF -> Script.Greek
    in 0x0E00..0x0E7F -> Script.Thai
    in 0x0900..0x097F, in 0xA8E0..0xA8FF -> Script.Devanagari
    in 0x0B80..0x0BFF -> Script.Tamil
    in 0x0C00..0x0C7F -> Script.Telugu
    in 0x0980..0x09FF -> Script.Bengali
    in 0x10A0..0x10FF, in 0x2D00..0x2D2F, in 0x1C90..0x1CBF -> Script.Georgian
    in 0x0530..0x058F, in 0xFB13..0xFB17 -> Script.Armenian
    else -> null
}

/** This device's writing system when its language says one ("Hant" for traditional Chinese), else empty. */
expect fun deviceScript(): String

/** The device's own files. */
expect val systemFiles: okio.FileSystem

/** [child] inside the folder [parent], written the device's way. */
expect fun pathJoin(parent: String, child: String): String

/** The folder holding [path] (made absolute first); null at the top. */
expect fun pathParent(path: String): String?

/** [folder] is fit to hand out whole: not the home folder [home] or above it, and not a top folder like /mnt. */
expect fun dedicatedFolder(folder: String, home: String): Boolean

/** The size of the disk [path] is on and the space free on it, in bytes; zeros when it can't tell. */
expect fun diskSpace(path: String): Pair<Long, Long>

/** [text] as a QR code's squares, row by row (true is black), without its quiet edge; null when it can't be made. */
expect fun qrSquares(text: String): List<BooleanArray>?
