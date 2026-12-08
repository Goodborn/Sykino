// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.sykino.sys

import kotlinx.cinterop.addressOf
import kotlin.native.identityHashCode
import kotlinx.cinterop.usePinned
import platform.Foundation.NSCalendar
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateComponents
import platform.Foundation.NSLocale
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSString
import platform.Foundation.NSHomeDirectory
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.countryCode
import platform.Foundation.ISOLanguageCodes
import platform.Foundation.localizedStringForLanguageCode
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.preferredLanguages
import platform.UIKit.UIDevice

actual fun nanoTime(): Long = platform.posix.clock_gettime_nsec_np(platform.posix.CLOCK_UPTIME_RAW.toUInt()).toLong()

actual fun sysEnv(name: String): String? = NSProcessInfo.processInfo.environment[name] as? String

actual fun sysProp(name: String): String? = when (name) {
    "user.home" -> NSHomeDirectory()
    "user.name" -> "mobile"
    "os.name" -> "iOS"
    "os.version" -> UIDevice.currentDevice.systemVersion
    // a test run passes "jb.…" ones as JB_… launch environment (simulator tests)
    else -> sysEnv(name.uppercase().replace('.', '_'))
}

private fun preferred(): String = (NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"

actual fun deviceLanguage(): String = preferred().substringBefore('-').ifEmpty { "en" }
actual fun deviceCountry(): String = NSLocale.currentLocale.countryCode ?: ""

actual class Lock actual constructor() {
    private val l = NSRecursiveLock()
    actual fun lock() = l.lock()
    actual fun unlock() = l.unlock()
}

actual fun secureRandomBytes(n: Int): ByteArray {
    val out = ByteArray(n)
    if (n > 0) out.usePinned { platform.Security.SecRandomCopyBytes(platform.Security.kSecRandomDefault, n.toULong(), it.addressOf(0)) }
    return out
}

private val MARKS = Regex("[\\u0300-\\u036f\\u1ab0-\\u1aff\\u1dc0-\\u1dff\\u20d0-\\u20ff\\ufe20-\\ufe2f]")
@Suppress("CAST_NEVER_SUCCEEDS")
actual fun stripAccents(s: String): String = (s as NSString).decomposedStringWithCanonicalMapping.replace(MARKS, "")

actual fun languageName(code: String, inLanguage: String): String =
    NSLocale(localeIdentifier = inLanguage).localizedStringForLanguageCode(code)?.ifBlank { null } ?: code

// ISO 639-1 → 639-2/T for the languages subtitles and audio tracks come in (Apple has no lookup for it)
private val ISO3 = mapOf(
    "aa" to "aar", "ab" to "abk", "af" to "afr", "ak" to "aka", "am" to "amh", "ar" to "ara", "as" to "asm", "az" to "aze",
    "be" to "bel", "bg" to "bul", "bn" to "ben", "bo" to "bod", "bs" to "bos", "ca" to "cat", "cs" to "ces", "cy" to "cym",
    "da" to "dan", "de" to "deu", "el" to "ell", "en" to "eng", "eo" to "epo", "es" to "spa", "et" to "est", "eu" to "eus",
    "fa" to "fas", "fi" to "fin", "fil" to "fil", "fo" to "fao", "fr" to "fra", "ga" to "gle", "gl" to "glg", "gu" to "guj",
    "he" to "heb", "hi" to "hin", "hr" to "hrv", "hu" to "hun", "hy" to "hye", "id" to "ind", "is" to "isl", "it" to "ita",
    "ja" to "jpn", "ka" to "kat", "kk" to "kaz", "km" to "khm", "kn" to "kan", "ko" to "kor", "ku" to "kur", "ky" to "kir",
    "la" to "lat", "lb" to "ltz", "lo" to "lao", "lt" to "lit", "lv" to "lav", "mk" to "mkd", "ml" to "mal", "mn" to "mon",
    "mr" to "mar", "ms" to "msa", "mt" to "mlt", "my" to "mya", "nb" to "nob", "ne" to "nep", "nl" to "nld", "nn" to "nno",
    "no" to "nor", "or" to "ori", "pa" to "pan", "pl" to "pol", "ps" to "pus", "pt" to "por", "ro" to "ron", "ru" to "rus",
    "si" to "sin", "sk" to "slk", "sl" to "slv", "so" to "som", "sq" to "sqi", "sr" to "srp", "sv" to "swe", "sw" to "swa",
    "ta" to "tam", "te" to "tel", "tg" to "tgk", "th" to "tha", "tk" to "tuk", "tl" to "tgl", "tr" to "tur", "tt" to "tat",
    "uk" to "ukr", "ur" to "urd", "uz" to "uzb", "vi" to "vie", "xh" to "xho", "yi" to "yid", "yo" to "yor", "zh" to "zho",
    "zu" to "zul",
)

actual fun iso3Language(code: String): String? = ISO3[code.substringBefore('-').lowercase()]

actual fun isoLanguages(): List<String> =
    NSLocale.ISOLanguageCodes.mapNotNull { (it as? String)?.takeIf { c -> c.length == 2 } }

private fun formatter(language: String) = NSDateFormatter().apply { locale = NSLocale(localeIdentifier = language) }

actual fun monthName(month: Int, style: NameStyle, language: String, standalone: Boolean): String {
    val f = formatter(language)
    val names = when (style) {
        NameStyle.Full -> if (standalone) f.standaloneMonthSymbols else f.monthSymbols
        NameStyle.Short -> if (standalone) f.shortStandaloneMonthSymbols else f.shortMonthSymbols
        NameStyle.Narrow -> if (standalone) f.veryShortStandaloneMonthSymbols else f.veryShortMonthSymbols
    }
    return names.getOrNull(month - 1) as? String ?: month.toString()
}

actual fun dayName(isoDay: Int, style: NameStyle, language: String): String {
    val f = formatter(language)
    // Apple's lists start on Sunday
    val names = when (style) {
        NameStyle.Full -> f.weekdaySymbols
        NameStyle.Short -> f.shortWeekdaySymbols
        NameStyle.Narrow -> f.veryShortWeekdaySymbols
    }
    return names.getOrNull(isoDay % 7) as? String ?: isoDay.toString()
}

actual fun firstDayOfWeek(): Int = NSCalendar.currentCalendar.firstWeekday.toInt().let { if (it == 1) 7 else it - 1 }

actual fun shortTime(hour: Int, minute: Int, language: String): String {
    val c = NSDateComponents().apply { setHour(hour.toLong()); setMinute(minute.toLong()) }
    val date = NSCalendar.currentCalendar.dateFromComponents(c) ?: return "$hour:${minute.toString().padStart(2, '0')}"
    val f = formatter(language).apply {
        dateStyle = platform.Foundation.NSDateFormatterNoStyle
        timeStyle = platform.Foundation.NSDateFormatterShortStyle
    }
    return f.stringFromDate(date)
}

@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
actual fun identityHash(o: Any): Int = o.identityHashCode()
