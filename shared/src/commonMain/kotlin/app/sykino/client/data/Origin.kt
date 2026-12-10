// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.Script
import app.sykino.sys.iso3To2
import app.sykino.sys.scriptOf

/*
 * A film's original language. Jellyfin doesn't keep it, so it's worked out from what it does keep:
 * the original title's script (Japanese, Korean, Cyrillic…) and the countries that made it.
 */

/** Two-letter language codes the film was most likely made in, most likely first; empty when unknown. */
fun originLanguages(countries: List<String>, originalTitle: String?, name: String): List<String> =
    (listOfNotNull(scriptLanguage(originalTitle, name, countries)) + countries.flatMap { countryLanguages(it) }).distinct()

/** "eng", "ger", "deu", "en", "pt-BR"… as one two-letter code ("en", "de", "pt"); null when it doesn't say. */
fun languageCode(tag: String?): String? {
    val t = tag?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_')?.takeIf { it.isNotEmpty() && it != "und" && it != "mul" && it != "zxx" }
        ?: return null
    val two = if (t.length == 2) t else bibliographic[t] ?: iso3[t] ?: return t
    return when (two) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; "nb", "nn" -> "no"; else -> two }
}

private val iso3: Map<String, String> by lazy {
    iso3To2 + mapOf("cmn" to "zh", "yue" to "zh", "fil" to "tl", "nob" to "nb", "nno" to "nn")
}

// the older ISO 639-2/B codes many files use, which Java doesn't know
private val bibliographic = mapOf(
    "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs", "dut" to "nl", "fre" to "fr",
    "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi", "may" to "ms", "per" to "fa",
    "rum" to "ro", "slo" to "sk", "tib" to "bo", "wel" to "cy",
)

/** The language an original title's own script gives away, when it's not in Latin letters. */
private fun scriptLanguage(originalTitle: String?, name: String, countries: List<String>): String? {
    val t = originalTitle?.takeIf { it.isNotBlank() && it != name } ?: return null
    val made = countries.flatMap { countryLanguages(it) }
    fun has(vararg s: Script) = t.any { it.isLetter() && scriptOf(it) in s }
    return when {
        has(Script.Hiragana, Script.Katakana) -> "ja"
        has(Script.Hangul) -> "ko"
        has(Script.Han) -> if ("ja" in made) "ja" else "zh"
        has(Script.Cyrillic) -> made.firstOrNull { it in setOf("uk", "bg", "sr", "mk", "be", "kk") } ?: "ru"
        has(Script.Arabic) -> made.firstOrNull { it in setOf("fa", "ur") } ?: "ar"
        has(Script.Hebrew) -> "he"
        has(Script.Greek) -> "el"
        has(Script.Thai) -> "th"
        has(Script.Devanagari) -> "hi"
        has(Script.Tamil) -> "ta"
        has(Script.Telugu) -> "te"
        has(Script.Bengali) -> "bn"
        has(Script.Georgian) -> "ka"
        has(Script.Armenian) -> "hy"
        else -> null
    }
}

/** The languages a country's films are usually made in, by the country names Jellyfin stores (from TMDB). */
fun countryLanguages(country: String): List<String> = countries[country.trim().lowercase()] ?: emptyList()

private val countries: Map<String, List<String>> = buildMap {
    fun put(langs: String, vararg names: String) = names.forEach { put(it, langs.split(',')) }
    put("en", "united states of america", "united states", "usa", "us", "united kingdom", "uk", "great britain", "england",
        "scotland", "wales", "australia", "new zealand", "ireland", "jamaica")
    put("en,fr", "canada"); put("en,af", "south africa"); put("en", "nigeria"); put("tl,en", "philippines")
    put("fr", "france", "monaco", "senegal", "ivory coast", "côte d'ivoire"); put("fr,nl", "belgium"); put("de,fr,it", "switzerland")
    put("fr,lb,de", "luxembourg"); put("de", "germany", "west germany", "east germany", "austria", "liechtenstein")
    put("it", "italy"); put("es", "spain", "mexico", "argentina", "chile", "colombia", "peru", "cuba", "venezuela", "uruguay",
        "bolivia", "ecuador", "paraguay", "guatemala", "dominican republic", "costa rica", "puerto rico")
    put("pt", "portugal", "brazil", "angola", "mozambique"); put("nl", "netherlands"); put("da", "denmark"); put("sv", "sweden")
    put("no", "norway"); put("fi,sv", "finland"); put("is", "iceland"); put("pl", "poland"); put("cs", "czech republic", "czechia", "czechoslovakia")
    put("sk", "slovakia"); put("hu", "hungary"); put("ro", "romania"); put("bg", "bulgaria"); put("el", "greece"); put("el,tr", "cyprus")
    put("tr", "turkey", "türkiye"); put("ru", "russia", "russian federation", "soviet union", "belarus"); put("uk", "ukraine")
    put("hr", "croatia"); put("sr", "serbia", "yugoslavia"); put("sl", "slovenia"); put("bs", "bosnia and herzegovina"); put("mk", "north macedonia", "macedonia")
    put("sq", "albania"); put("et", "estonia"); put("lv", "latvia"); put("lt", "lithuania"); put("ka", "georgia"); put("hy", "armenia")
    put("ja", "japan"); put("ko", "south korea", "korea", "korea, republic of", "north korea"); put("zh", "china", "hong kong", "taiwan", "macao")
    put("hi", "india"); put("th", "thailand"); put("id", "indonesia"); put("ms", "malaysia"); put("vi", "vietnam", "viet nam")
    put("fa", "iran", "iran, islamic republic of"); put("he", "israel"); put("ar", "egypt", "saudi arabia", "lebanon", "jordan", "syria",
        "iraq", "tunisia", "algeria", "united arab emirates", "qatar", "palestinian territory", "palestine"); put("ar,fr", "morocco")
    put("ur", "pakistan"); put("bn", "bangladesh"); put("si", "sri lanka"); put("km", "cambodia"); put("mn", "mongolia"); put("kk", "kazakhstan")
}

private val commentary = Regex("""comment|kommentar|commento|audio ?descri|descriptive|beschreib|\bAD\b""", RegexOption.IGNORE_CASE)
private val markedOriginal = Regex("""original|\bVO(ST|STFR|F)?\b|\bOV\b|\bOmU\b|\bV\.?O\.?\b""", RegexOption.IGNORE_CASE)
private val markedDub = Regex("""\bdub|doblaj|doblad|dobbia|doublage|synchro|\bVF[FQI]?\b""", RegexOption.IGNORE_CASE)

/**
 * The sound a film starts with: its original language when that's known and the file has it, else the
 * file's own default track, else its first. Commentary and audio description tracks never start on their own.
 */
fun originalAudioStream(audio: List<Stream>, origin: List<String>): Stream? {
    val main = audio.filter { !commentary.containsMatchIn(it.title) }.ifEmpty { audio }
    // the file itself says which one is the original ("English (Original)", "VO")
    main.filter { markedOriginal.containsMatchIn(it.title) && !markedDub.containsMatchIn(it.title) }
        .let { marked -> (marked.firstOrNull { it.isDefault } ?: marked.firstOrNull())?.let { return it } }
    val undubbed = main.filter { !markedDub.containsMatchIn(it.title) }.ifEmpty { main }
    for (lang in origin) {
        val same = undubbed.filter { languageCode(it.language) == lang }
        (same.firstOrNull { it.isDefault } ?: same.firstOrNull())?.let { return it }
    }
    return undubbed.firstOrNull { it.isDefault } ?: undubbed.firstOrNull()
}

/**
 * A conversion's address as the one stream that was asked for. The server's address is a list of streams (HLS
 * "master"), and for an HDR film whose picture is copied as it is, the server adds a second, SDR H.264 one to that
 * list by itself (when it has tone mapping on); a player then picks between them as it likes, and phones picked the
 * SDR one, so a Dolby Vision or HDR10 film played flat on a screen that shows HDR. The stream itself ("main") is
 * exactly what this device asked for: the film's own picture, stepped down only where the request said so.
 */
fun oneStream(transcodingUrl: String): String =
    transcodingUrl.replaceFirst(Regex("/master\\.m3u8", RegexOption.IGNORE_CASE), "/main.m3u8")
