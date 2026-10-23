package app.sykino.client.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Filter
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.abs
import kotlin.math.roundToInt

/** Picks something to watch from what the current filters show: posters whirl past on a reel and slow down onto the winner. */
@Composable
fun RandomPick(
    api: Jellyfin, types: String, filter: Filter, splitOff: Boolean, section: Section,
    onPick: (Item) -> Unit, onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val appear by rememberAppear()
    var round by remember { mutableIntStateOf(0) }
    var pool by remember { mutableStateOf<List<Item>?>(null) }
    // starts from the Watched filter on the page; the switch here changes it for this spin only
    var skipSeen by remember { mutableStateOf(filter.watched == Filter.Watched.Unwatched) }
    LaunchedEffect(round, skipSeen) {
        pool = null
        val f = when { skipSeen -> filter.copy(watched = Filter.Watched.Unwatched); filter.watched == Filter.Watched.Unwatched -> filter.copy(watched = Filter.Watched.Any); else -> filter }
        val got = api.library(types, 0, f, limit = if (splitOff) 2000 else 400, random = true).first
        pool = (if (splitOff) got.filter { it.isAnime == (section == Section.Anime) } else got).shuffled()
    }
    val gap = 14.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val cellW = minOf(200.dp, (maxWidth - 48.dp - gap * 2) / 2.7f)
    val spin = remember { Animatable(0f) }
    var landed by remember { mutableStateOf(false) }
    val reel = remember(pool) { pool?.let { p -> if (p.isEmpty()) p else List(36) { p[it % p.size] }.let { r -> r.dropLast(1) + p.first() } } }
    val winnerIndex = (reel?.size ?: 1) - 1
    LaunchedEffect(reel) {
        landed = false
        spin.snapTo(0f)
        if (reel == null || reel.size < 2) return@LaunchedEffect
        spin.animateTo(winnerIndex.toFloat(), tween(4200, easing = CubicBezierEasing(0.1f, 0.7f, 0.1f, 1f)))
        landed = true
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.78f)).clickableQuiet(onDismiss),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(24.dp).clickableQuiet {}) {
            Row(Modifier.width(cellW * 3 + gap * 2), verticalAlignment = Alignment.CenterVertically) {
                Text(if (landed) "Tonight's pick" else "Picking something…", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                JbButton(null, onDismiss, icon = JbIcons.close, round = true, iconSize = 18.dp, description = "Close", modifier = Modifier.size(40.dp))
            }
            Text(if (skipSeen) "Skipping ones I've watched" else "Including ones I've watched", fontSize = 13.sp,
                color = if (skipSeen) Jb.onAccent else Jb.textDim, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (skipSeen) Jb.accent else Color.White.copy(alpha = 0.1f))
                    .clickableQuiet { skipSeen = !skipSeen }.padding(horizontal = 14.dp, vertical = 8.dp))
            when {
                pool == null -> LogoLoader(40.dp)
                pool!!.isEmpty() -> Text("Nothing to pick from with these filters.", color = Jb.textDim)
                else -> {
                    val density = LocalDensity.current
                    val step = with(density) { (cellW + gap).toPx() }
                    Box(Modifier.width(cellW * 3 + gap * 2).height(cellW * 1.5f + 40.dp).clip(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                        // the reel moves left; the poster nearest the middle is big, the rest shrink and dim
                        reel!!.forEachIndexed { i, item ->
                            val d = i - spin.value
                            if (abs(d) < 2.6f) {
                                val near = (1f - abs(d).coerceAtMost(1f))
                                val winner = landed && i == winnerIndex
                                Box(Modifier.width(cellW).height(cellW * 1.5f)
                                    .graphicsLayer {
                                        translationX = d * step
                                        val sc = 0.78f + 0.3f * near + (if (winner) 0.06f else 0f)
                                        scaleX = sc; scaleY = sc
                                        alpha = 0.35f + 0.65f * near
                                    }
                                    .clip(RoundedCornerShape(10.dp)).background(Jb.surface)
                                    .then(if (winner) Modifier.border(2.dp, Jb.accent, RoundedCornerShape(10.dp)) else Modifier)) {
                                    item.imageTags["Primary"]?.let { tag ->
                                        api.image(item.id, "Primary", with(density) { (cellW * 1.2f).roundToPx() }, tag)?.let {
                                            AsyncImage(ImageRequest.Builder(LocalPlatformContext.current).data(it).build(), null,
                                                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        }
                                    } ?: Text(item.name, color = Jb.textFaint, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(8.dp))
                                }
                            }
                        }
                    }
                    val win = reel!![winnerIndex]
                    Column(Modifier.graphicsLayer { alpha = if (landed) 1f else 0f }, horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(win.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text(win.subtitle, color = Jb.textDim, fontSize = 14.sp)
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            JbButton("Open", { onPick(win) }, primary = true, enabled = landed)
                            JbButton("Spin again", { round++ }, enabled = landed)
                        }
                    }
                }
            }
            if (pool?.isEmpty() == true) JbButton("Close", onDismiss)
        }
    }
    }
}
