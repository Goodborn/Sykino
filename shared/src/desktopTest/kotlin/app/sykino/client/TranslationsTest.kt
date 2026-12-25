// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every sentence Sykino shows (a Text, a button, a dialog, a card's words, a notification's t(…)) has its line in every
 * language's file, so a new word is never left in English. A "$name" or "${…}" in the code is "{}" in the file, as
 * Words reads it; "a" + "b" joined in the code is one line. What fails lists each missing sentence and where it is.
 */
class TranslationsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
    private val i18n = File(root, "shared/src/commonMain/composeResources/files/i18n")

    /** Not Sykino's words: names, and the language picker's line that's in every language already. */
    private val names = setOf("Sykino", "sykino", "FlareSolverr", "AllDebrid", "Real-Debrid", "OpenVPN", "WireGuard", "Language · Sprache · Gjuha · Язык · भाषा · 语言")

    private val lit = """"((?:[^"\\$\n]|\\.|\$\{(?:[^{}\n]|\{[^{}\n]*\})*\}|\$[a-zA-Z_][\w.]*)*)""""
    private val said = Regex("""(?:\bText|JbButton|\bChip\([\w.]+,|\bt|Words\.tr|RailDialog|ConfirmDialog|InboxAction|ToggleRow|Hint|eyebrow\s*=|title\s*=|line\s*=|detail\s*=|notice\s*=|NotifyAsk\.ask|\bSetting|\bGroupRow|\bGlassButton|\bChip|\bRailPill|\bAlertPill|->|\belse)\s*\(?\s*""" +
        lit + """((?:\s*\+\s*$lit)*)(\s*\+\s*[^"\s])?""")
    private val more = Regex(lit)
    private val gap = Regex("""\$\{(?:[^{}]|\{[^{}]*\})*\}|\$[a-zA-Z_]\w*(?:\.[a-zA-Z_]\w*)*""")

    private fun sentences(): Map<String, String> {
        val dirs = listOf("shared/src/commonMain/kotlin", "shared/src/jvmShared/kotlin", "shared/src/iosMain/kotlin", "shared/src/androidMain/kotlin", "desktop/src/main/kotlin").map { File(root, it) }
        val found = linkedMapOf<String, String>()
        for (f in dirs.flatMap { d -> d.walkTopDown().filter { it.extension == "kt" }.toList() }) {
            for (m in said.findAll(f.readText())) {
                val whole = m.groupValues[1] + more.findAll(m.groupValues[2]).joinToString("") { it.groupValues[1] } +
                    // (group 3 is the last joined piece inside group 2; 4: the sentence goes on with a name or number)
                    (if (m.groupValues[4].isNotEmpty()) "\${}" else "")
                val s = whole.replace(gap, "{}").replace("\\n", "\n").replace("\\\"", "\"").replace(Regex("""\\u([0-9a-fA-F]{4})""")) { it.groupValues[1].toInt(16).toChar().toString() }
                // code caught by the pattern (a call's arguments, a comment marker), names, and nothing to say
                if (!Regex("[A-Za-z]{2}").containsMatchIn(s) || s.trim() == "{}" || s in names) continue
                if (listOf(").", "put(", "/*", ".contains(", "{ ", "\n    ").any { it in s }) continue
                // a sentence chosen in a when or an if: only on-screen code, and only what reads as a sentence (not a key or a path)
                val branch = m.value.trimStart().let { it.startsWith("->") || it.startsWith("else") }
                if (branch && (!f.path.contains("/ui/") || !Regex("^[A-Z{][^/=&]* ").containsMatchIn(s))) continue
                found.putIfAbsent(s, f.relativeTo(root).path)
            }
        }
        return found
    }

    private fun lines(code: String): Pair<Set<String>, List<Regex>> {
        val exact = mutableSetOf<String>(); val withGaps = mutableListOf<Regex>()
        for (line in File(i18n, "$code.txt").readLines()) {
            val tab = line.indexOf('\t')
            if (tab <= 0 || line.startsWith("#") || line.substring(tab + 1).isBlank()) continue
            val en = line.substring(0, tab).replace("\\n", "\n")
            exact += en
            // a gap in the file stands for a gap in the code, and nothing else: "{} of {}" isn't "Looked at {} of {}",
            // which would show half in English
            if ("{}" in en) withGaps += Regex("^" + en.split("{}").joinToString("(?:\\{\\}|[0-9]+)") { Regex.escape(it) } + "$", RegexOption.DOT_MATCHES_ALL)
        }
        return exact to withGaps
    }

    @Test fun everySentenceIsInEveryLanguage() {
        val all = sentences()
        assertTrue(all.size > 200, "the sentences were found (${all.size})")
        val missing = buildList {
            for (code in listOf("de", "sq", "ru", "hi", "zh")) {
                val (exact, withGaps) = lines(code)
                for ((s, where) in all) if (s !in exact && withGaps.none { it.matches(s) }) add("$code  $where  ${s.replace("\n", "\\n")}")
            }
        }
        assertTrue(missing.isEmpty(), "Add these to shared/src/commonMain/composeResources/files/i18n/<language>.txt (English<TAB>words):\n" + missing.joinToString("\n"))
    }
}
