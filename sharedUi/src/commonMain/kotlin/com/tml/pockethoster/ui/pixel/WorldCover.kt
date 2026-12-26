@file:OptIn(ExperimentalMaterial3Api::class)

package com.tml.pockethoster.ui.pixel

import com.tml.pockethoster.ui.components.*
import com.tml.pockethoster.ui.navigation.*

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.imageResource
import org.jetbrains.compose.resources.stringResource

/** Jersey 10 (SIL OFL 1.1, see files/licenses/jersey-ten-OFL.txt): only for short headings. */
@Composable
internal fun pixelTitle(): FontFamily {
    val font = Font(Res.font.jersey_ten)
    return remember(font) { FontFamily(font) }
}

/** World covers. Persist the stable [key], never the enum position, across app updates. */
internal enum class WorldCover(val key: String, val title: StringResource) {
    GROVE("grove", Res.string.cover_grove),
    CINDER("cinder", Res.string.cover_cinder),
    FROST("frost", Res.string.cover_frost),
    HARBOR("harbor", Res.string.cover_harbor),
    DUNES("dunes", Res.string.cover_dunes),
    SHRINE("shrine", Res.string.cover_shrine),
    SPORES("spores", Res.string.cover_spores),
    REEF("reef", Res.string.cover_reef),
    SKY("sky", Res.string.cover_sky),
    MILL("mill", Res.string.cover_mill),
    ECLIPSE("eclipse", Res.string.cover_eclipse),
    BLOSSOM("blossom", Res.string.cover_blossom);

    /** The GIF in the Compose resources (files/covers). */
    val path: String get() = "files/covers/cover_$key.gif"

    companion object {
        fun fromKey(value: String?): WorldCover = entries.firstOrNull { it.key == value } ?: GROVE
    }
}

/**
 * Each server's chosen cover, saved on the device under "world_covers/<server id>" (app
 * preferences only: never in a world, mod or the server's folder).
 */
internal object WorldCovers {
    private const val PREFIX = "world_covers/"
    private val chosen = mutableStateMapOf<String, WorldCover>()

    /** Reading it in composition recomposes when [save] changes the cover. */
    fun of(serverId: String): WorldCover = chosen[serverId] ?: WorldCover.fromKey(platformPrefGet(PREFIX + serverId))

    /** Null forgets a deleted server's cover. */
    fun save(serverId: String, cover: WorldCover?) {
        platformPrefPut(PREFIX + serverId, cover?.key)
        if (cover == null) chosen.remove(serverId) else chosen[serverId] = cover
    }
}

@Composable
internal fun rememberCover(serverId: String): WorldCover = WorldCovers.of(serverId)

/** Whether world covers and dashboard transitions move: the Animated worlds setting and the system's reduce motion. */
@Composable
internal fun worldMotion(): Boolean {
    val reduced = remember { systemReducedMotion() }
    return LocalAppAppearance.current.animatedWorlds && !reduced
}

/** A pixel-art icon, scaled with nearest-neighbour so it stays crisp. */
@Composable
internal fun PixelIcon(res: DrawableResource, modifier: Modifier) {
    Image(
        bitmap = imageResource(res),
        contentDescription = null,
        filterQuality = FilterQuality.None,
        modifier = modifier,
    )
}

/** A world cover, animated when [play], the Animated worlds setting and the tab's visibility allow it. */
@Composable
internal fun CoverArt(cover: WorldCover, modifier: Modifier, play: Boolean = true) {
    val animate = play && LocalTabVisible.current && worldMotion()
    Crossfade(cover, modifier, animationSpec = tween(if (animate) 260 else 0), label = "Cover change") { item ->
        key(item) { CoverFrame(item, animate) }
    }
}

/**
 * Decoded covers. First frames of all twelve stay (about 1.3 MiB); fully decoded animations are
 * kept for the few most recently used covers only. Decoding runs one at a time, off the main thread.
 */
private object CoverFrameCache {
    private const val ANIMATED_KEPT = 4
    private val lock = Mutex()
    private val stills = HashMap<WorldCover, CoverFrames>()
    private val animated = LinkedHashMap<WorldCover, CoverFrames>()

    suspend fun load(cover: WorldCover, animate: Boolean): CoverFrames? = lock.withLock {
        if (!animate) stills[cover]?.let { return@withLock it }
        if (animate) animated.remove(cover)?.let { animated[cover] = it; return@withLock it }
        val frames = try {
            val bytes = Res.readBytes(cover.path)
            withContext(Dispatchers.Default) { decodeCoverFrames(bytes, animate) }
        } catch (e: Exception) {
            null
        } ?: return@withLock null
        if (animate) {
            animated[cover] = frames
            while (animated.size > ANIMATED_KEPT) animated.remove(animated.keys.first())
            if (cover !in stills) stills[cover] = CoverFrames(listOf(frames.frames.first()), listOf(0))
        } else {
            stills[cover] = frames
        }
        frames
    }
}

// At most 12.5 fps; frames are drawn with nearest-neighbour scaling and cropped to fill.
private const val MIN_FRAME_MS = 80

@Composable
private fun CoverFrame(cover: WorldCover, play: Boolean) {
    val still by produceState<CoverFrames?>(null, cover) { value = CoverFrameCache.load(cover, animate = false) }
    val moving by produceState<CoverFrames?>(null, cover, play) {
        value = if (play) CoverFrameCache.load(cover, animate = true) else null
    }
    val frames = moving?.takeIf { play && it.frames.size > 1 }
    var index by remember(frames) { mutableIntStateOf(0) }
    if (frames != null) {
        LaunchedEffect(frames) {
            while (isActive) {
                delay(frames.durationsMs.getOrElse(index) { 100 }.coerceAtLeast(MIN_FRAME_MS).toLong())
                // Waits for the next frame, so nothing advances while the app isn't drawing.
                withFrameNanos { }
                index = (index + 1) % frames.frames.size
            }
        }
    }
    val image = frames?.frames?.getOrNull(index) ?: still?.frames?.firstOrNull()
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.None,
        )
    } else {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

/** The World cover row of a server's settings: the cover, its name, and a picker. */
@Composable
internal fun CoverSetting(cover: WorldCover, onSelect: (WorldCover) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Surface(
        onClick = { open = true },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(cover, Modifier.size(86.dp, 48.dp).clip(RoundedCornerShape(9.dp)), !open)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(stringResource(Res.string.world_cover), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(cover.title), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) CoverPicker(cover, onDismiss = { open = false }, onSelect = { onSelect(it); open = false })
}

/**
 * Picks a world cover from the twelve. Only the selected cover animates here, so the picker
 * never holds twelve decoded animations at once.
 */
@Composable
internal fun CoverPicker(selected: WorldCover, onDismiss: () -> Unit, onSelect: (WorldCover) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(.82f).padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.world_cover),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, stringResource(Res.string.create_landed_dismiss), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 134.dp),
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(WorldCover.entries, key = { it.key }) { cover ->
                        val chosen = cover == selected
                        Surface(
                            selected = chosen,
                            onClick = { onSelect(cover) },
                            shape = RoundedCornerShape(13.dp),
                            border = BorderStroke(
                                if (chosen) 2.dp else 1.dp,
                                if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Column {
                                CoverArt(cover, Modifier.fillMaxWidth().aspectRatio(224f / 120f), play = chosen)
                                Text(
                                    stringResource(cover.title),
                                    Modifier.padding(9.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
