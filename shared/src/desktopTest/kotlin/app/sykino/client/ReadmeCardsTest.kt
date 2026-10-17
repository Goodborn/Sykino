// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.ui.Jb
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/**
 * The README's feature sections as pictures in Sykino's own look (GitHub pages can't be styled):
 * What's inside, Better in Sykino and Only in Sykino. Only with JB_RENDER_DIR; into its readme/ folder
 * (trim the transparent space under each, e.g. `magick features.png -trim +repage`).
 */
class ReadmeCardsTest {
    private val gold = Jb.gold
    private val lens = Jb.lens
    private val violet = Color(0xFFB79CFF)
    private val green = Color(0xFF5BD6A0)
    private val rose = Color(0xFFFF8FB1)
    private val sky = Color(0xFF8FB5E6)

    private fun paint(dir: File, name: String, h: Int, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(2400, h, Density(2f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme { content() } }
        }
        scene.render(0L)
        scene.render(500_000_000L).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        runCatching { scene.close() }
    }

    /** A dark panel with a faint night sky and a warm glow in one corner, like the app's own pages. */
    @Composable
    private fun Panel(glowAt: Offset, content: @Composable () -> Unit) = Box(
        // as tall as what's in it; the empty canvas under it is trimmed off afterwards
        Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF121A40), Color(0xFF0A0D1E), Color(0xFF070910)), start = Offset(0f, 0f), end = Offset(2400f, 1400f)))
            .drawBehind {
                val c = Offset(size.width * glowAt.x, size.height * glowAt.y)
                drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.16f), lens.copy(alpha = 0.08f), Color.Transparent), center = c, radius = size.width * 0.45f),
                    size.width * 0.45f, c)
                val rnd = java.util.Random(11)
                repeat(70) {
                    drawCircle(Color.White, (0.6f + rnd.nextFloat() * 1.6f), Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height),
                        alpha = 0.15f + rnd.nextFloat() * 0.45f)
                }
            }
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
            .padding(horizontal = 36.dp, vertical = 30.dp),
    ) { content() }

    @Composable
    private fun Heading(text: String, accent: String, line: String) = Column {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Jb.text, letterSpacing = (-0.5).sp)
            Text(" $accent", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp,
                style = androidx.compose.ui.text.TextStyle(brush = Brush.linearGradient(listOf(gold, Color(0xFFFFE3A6)))))
        }
        Text(line, fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.padding(top = 4.dp))
    }

    @Composable
    private fun Badge(icon: ImageVector, tint: Color, size: Int = 42) = Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.32f).dp)).background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape((size * 0.32f).dp)),
        contentAlignment = Alignment.Center,
    ) { Image(icon, null, Modifier.size((size * 0.5f).dp), colorFilter = ColorFilter.tint(tint)) }

    private class Feature(val icon: ImageVector, val name: String, val line: String, val tint: Color)

    @Test
    fun paintReadmeCards() {
        val dir = System.getenv("JB_RENDER_DIR")?.let { File(it, "readme") } ?: return
        dir.mkdirs()

        val features = listOf(
            Feature(JbIcons.spark, "Original quality", "4K · HDR · Dolby Vision", gold),
            Feature(JbIcons.aspect, "Clarity", "Full to 480p, mid-film", lens),
            Feature(JbIcons.tv, "Film Pace", "matches the film", sky),
            Feature(JbIcons.soundLine, "Hush", "calmer, clearer voices", violet),
            Feature(JbIcons.forward, "Skip intro", "and credits", green),
            Feature(JbIcons.chapters, "Chapters", "with pictures", rose),
            Feature(JbIcons.subtitlesLine, "Subtitles", "size · box · timing", gold),
            Feature(JbIcons.moon, "Sleep timer", "fades out gently", violet),
            Feature(JbIcons.peopleLine, "Watch party", "one click from Home", green),
            Feature(JbIcons.user, "Profiles & Kids", "Kids made for you", rose),
            Feature(JbIcons.pauseLine, "Watching hours", "per profile", sky),
            Feature(JbIcons.lock, "Player lock", "for little hands", lens),
            Feature(JbIcons.download, "Downloads", "progress synced", green),
            Feature(JbIcons.server, "Server admin", "no dashboard", gold),
            Feature(JbIcons.refresh, "Updates itself", "no ads · no tracking", sky),
        )
        paint(dir, "features", 900) {
            Panel(Offset(0.92f, 0.05f)) {
                Column {
                    Heading("What's", "inside", "Everything a family needs for film night")
                    Spacer(Modifier.height(24.dp))
                    features.chunked(5).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { f ->
                                Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.045f))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(18.dp)).padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Badge(f.icon, f.tint)
                                    Column(Modifier.padding(start = 12.dp)) {
                                        Text(f.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Jb.text, maxLines = 1)
                                        Text(f.line, fontSize = 12.sp, color = Jb.textDim, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val better = listOf(
            Triple("Picture quality", "a bit rate in settings", "Clarity, by size, mid-film"),
            Triple("Frame rate", "a buried setting", "Film Pace, on from the start"),
            Triple("Stutter", "lower it and hope", "converted only if it stutters"),
            Triple("Kids", "the web dashboard", "a Kids profile, made for you"),
            Triple("Together", "a SyncPlay menu", "party cards on Home"),
            Triple("New server", "install, then a dashboard", "three answers, in the app"),
        )
        paint(dir, "better", 860) {
            Panel(Offset(0.08f, 0.1f)) {
                Column {
                    Heading("Better in", "Sykino", "Things other apps have, done the calm way")
                    Spacer(Modifier.height(22.dp))
                    better.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { (what, usual, ours) ->
                                Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.045f))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.width(150.dp)) {
                                        Text(what, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Jb.text)
                                        Text(usual, fontSize = 12.sp, color = Jb.textFaint, textDecoration = TextDecoration.LineThrough, maxLines = 1)
                                    }
                                    Text("→", fontSize = 18.sp, color = gold.copy(alpha = 0.8f), modifier = Modifier.padding(horizontal = 10.dp))
                                    Box(Modifier.weight(1f).clip(RoundedCornerShape(50))
                                        .background(Brush.horizontalGradient(listOf(gold.copy(alpha = 0.22f), lens.copy(alpha = 0.18f))))
                                        .border(1.dp, gold.copy(alpha = 0.35f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 9.dp)) {
                                        Text(ours, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val only = listOf(
            Feature(JbIcons.search, "Find a line", "type a quote, jump to the scene", gold),
            Feature(JbIcons.moon, "Night sky", "a calm screen outside watching hours", violet),
            Feature(JbIcons.stack, "Films going in", "posters arrive as the server adds them", rose),
            Feature(JbIcons.drive, "Server set-up", "Jellyfin installed from the app", green),
        )
        paint(dir, "only", 790) {
            Panel(Offset(0.5f, 0.0f)) {
                Column {
                    Heading("Only in", "Sykino", "You won't find these anywhere else")
                    Spacer(Modifier.height(22.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        only.forEach { f ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                                .background(Brush.verticalGradient(listOf(f.tint.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f))))
                                .border(1.dp, f.tint.copy(alpha = 0.3f), RoundedCornerShape(22.dp)).padding(vertical = 22.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(f.tint.copy(alpha = 0.18f))
                                    .border(1.dp, f.tint.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
                                    Image(f.icon, null, Modifier.size(30.dp), colorFilter = ColorFilter.tint(f.tint))
                                }
                                Text(f.name, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Jb.text, modifier = Modifier.padding(top = 14.dp))
                                Text(f.line, fontSize = 12.5.sp, color = Jb.textDim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
