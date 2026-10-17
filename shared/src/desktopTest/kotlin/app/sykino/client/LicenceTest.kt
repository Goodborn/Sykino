// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.ui.CreditsScreen
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The licence the app shows is the repo's own, and every source file says which licence it's under. */
class LicenceTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "NOTICE").isFile }

    @Test
    fun appShowsTheRepoLicence() {
        val shown = File(root, "shared/src/commonMain/composeResources/files/licenses/sykino.txt").readText()
        assertEquals(File(root, "NOTICE").readText() + "\n\n" + File(root, "LICENSE").readText(), shown,
            "remake it: { cat NOTICE; printf '\\n\\n'; cat LICENSE; } > shared/src/commonMain/composeResources/files/licenses/sykino.txt")
    }

    @Test
    fun everySourceFileHasTheHeader() {
        val sources = listOf("app/src", "shared/src", "desktop/src").flatMap { File(root, it).walk().toList() } +
            listOf("build.gradle.kts", "settings.gradle.kts", "app/build.gradle.kts", "shared/build.gradle.kts", "desktop/build.gradle.kts").map { File(root, it) }
        val missing = sources.filter { it.isFile && it.extension in setOf("kt", "kts") }
            .filterNot { it.useLines { lines -> lines.take(3).any { l -> l == "// SPDX-License-Identifier: GPL-3.0-or-later" } } }
        assertTrue(missing.isEmpty(), "no licence header (copy the first two lines of this file): ${missing.map { it.relativeTo(root) }}")
    }

    /** The licences page, Sykino's own first (only with JB_RENDER_DIR). */
    @Test
    fun paintCredits() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val scene = ImageComposeScene(1280, 900, Density(1f)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme { CreditsScreen {} } }
        }
        repeat(3) { scene.render(it * 500_000_000L) }
        scene.render(2_000_000_000L).encodeToData()?.bytes?.let { File(dir, "credits.png").writeBytes(it) }
        runCatching { scene.close() }
    }
}
