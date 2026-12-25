// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.ConcurrentMap
import app.sykino.sys.ConcurrentSet
import app.sykino.sys.deviceLanguage
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

/** The languages Sykino's own words come in, in the order the picker lists them; [native]: each one's own name. */
enum class AppLanguage(val code: String, val native: String) {
    English("en", "English"), German("de", "Deutsch"), Albanian("sq", "Shqip"), Russian("ru", "Русский"),
    Hindi("hi", "हिन्दी"), Chinese("zh", "简体中文");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code } ?: English
        /** The device's own language when it's one of these, else English. */
        fun ofDevice() = of(deviceLanguage())
    }
}

/**
 * Sykino's own words in the picked language: every button, menu and message (film titles and stories stay as the
 * server has them). Each language is a file of "English<TAB>words" lines; a line with {} stands for any name or number
 * there ({1}, {2} put them in another order). Anything without a line stays in English.
 */
object Words {
    private var exact by mutableStateOf<Map<String, String>>(emptyMap())
    private var patterns: List<Pair<Regex, String>> = emptyList()
    private val seen = ConcurrentMap<String, String>()
    /** Names and stories from the server and Seerr ("Up", "Home", "On the Waterfront"): never taken for Sykino's words. */
    private val names = ConcurrentSet<String>()

    /** Marks film, show and episode names and stories as the server's, so they're shown as they are in every language. */
    fun keep(vararg said: String?) {
        if (names.size > 50_000) names.clear()
        for (s in said) if (!s.isNullOrBlank()) names += s
    }
    var language by mutableStateOf(AppLanguage.English); private set

    /** Loads [lang]'s words (English needs none). */
    suspend fun load(lang: AppLanguage) {
        val lines = if (lang == AppLanguage.English) emptyList()
            else runCatching { app.sykino.client.res.Res.readBytes("files/i18n/${lang.code}.txt").decodeToString().lines() }.getOrDefault(emptyList())
        val plain = HashMap<String, String>()
        val withGaps = ArrayList<Pair<Regex, String>>()
        for (line in lines) {
            val tab = line.indexOf('\t')
            if (tab <= 0 || line.startsWith("#")) continue
            val en = line.substring(0, tab).replace("\\n", "\n")
            val to = line.substring(tab + 1).replace("\\n", "\n")
            if (to.isBlank()) continue
            if ("{}" in en) withGaps += Regex(en.split("{}").joinToString("(.+?)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL) to to
            else plain[en] = to
        }
        seen.clear()
        // the longest first: "{} films playing right now" before "{} films"
        patterns = withGaps.sortedByDescending { it.first.pattern.length }
        exact = plain
        language = lang
    }

    /**
     * The words of the language picked in Settings ([settings]: its prefs), for what's said outside the screens
     * (notifications, also with Sykino closed). Loads them only when another language is in use.
     */
    suspend fun ready(settings: app.sykino.client.Prefs) {
        val lang = AppLanguage.of(settings.getString("language", null) ?: AppLanguage.ofDevice().code)
        if (lang != language || (lang != AppLanguage.English && exact.isEmpty())) load(lang)
    }

    /** [en] in the picked language. */
    fun tr(en: String): String {
        if (language == AppLanguage.English || en.isBlank() || en in names) return en
        exact[en]?.let { return it }
        seen[en]?.let { return it }
        // nothing to put into words (a clock, a count, a year): said as it is, without trying every pattern on it
        if (en.none { it.isLetter() }) return en
        val out = patterns.firstNotNullOfOrNull { (re, to) ->
            re.matchEntire(en)?.let { m ->
                var n = 0
                val parts = m.groupValues.drop(1)
                // {1}, {2}: in that order; plain {}: one after another. A part is a name or number, said as it is,
                // unless it's one of Sykino's own small words ("this film"), which start in lower case
                Regex("\\{(\\d*)\\}").replace(to) { g -> parts.getOrElse((g.groupValues[1].toIntOrNull() ?: ++n) - 1) { "" }
                    .let { part -> if (part.firstOrNull()?.isLowerCase() == true) tr(part) else part } }
            }
        } ?: en
        // kept so the patterns (a couple of hundred, tried one by one) run once per text. Full, it starts afresh: left
        // full it kept nothing new, and after a long sitting every text not seen before was matched against every
        // pattern again each time it was drawn
        if (seen.size >= 5000) seen.clear()
        seen[en] = out
        return out
    }
}

/** Material's Text, saying [text] in the picked language. */
@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null, style: TextStyle = LocalTextStyle.current,
) {
    val said = Words.tr(text)
    val drawn = withScriptFonts(said)
    if (drawn == null) androidx.compose.material3.Text(
        said, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
        overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style,
    )
    else androidx.compose.material3.Text(
        drawn, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
        overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout ?: {}, style = style,
    )
}

/** Material's Text for styled words (built by the caller, already in the picked language). */
@Composable
fun Text(
    text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE, minLines: Int = 1,
    inlineContent: Map<String, androidx.compose.foundation.text.InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {}, style: TextStyle = LocalTextStyle.current,
) = androidx.compose.material3.Text(
    text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
    fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
    overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines, inlineContent = inlineContent,
    onTextLayout = onTextLayout, style = style,
)

