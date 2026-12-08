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
