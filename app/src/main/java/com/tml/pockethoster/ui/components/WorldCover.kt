@file:Suppress("DEPRECATION") // Movie is also available on API 26/27, before ImageDecoder.

package com.tml.pockethoster.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Movie
import android.os.SystemClock
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import com.tml.pockethoster.ui.theme.UiTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal val PixelTitle = FontFamily(Font(R.font.jersey_ten))

/** Persist stable keys, not resource IDs or enum positions, across APK upgrades. */
internal enum class WorldCover(val key: String, @param:RawRes val gif: Int, @param:StringRes val title: Int) {
    GROVE("grove", R.raw.cover_grove, R.string.cover_grove),
    CINDER("cinder", R.raw.cover_cinder, R.string.cover_cinder),
    FROST("frost", R.raw.cover_frost, R.string.cover_frost),
    HARBOR("harbor", R.raw.cover_harbor, R.string.cover_harbor),
    DUNES("dunes", R.raw.cover_dunes, R.string.cover_dunes),
    SHRINE("shrine", R.raw.cover_shrine, R.string.cover_shrine),
    SPORES("spores", R.raw.cover_spores, R.string.cover_spores),
    REEF("reef", R.raw.cover_reef, R.string.cover_reef),
    SKY("sky", R.raw.cover_sky, R.string.cover_sky),
    MILL("mill", R.raw.cover_mill, R.string.cover_mill),
    ECLIPSE("eclipse", R.raw.cover_eclipse, R.string.cover_eclipse),
    BLOSSOM("blossom", R.raw.cover_blossom, R.string.cover_blossom);

    fun decode(context: Context): Movie? {
        // Avoid relying on seeking within a compressed APK asset on older versions of Android.
        val encoded = context.resources.openRawResource(gif).use { it.readBytes() }
        return Movie.decodeByteArray(encoded, 0, encoded.size)
    }

    companion object {
        fun fromKey(value: String?) = entries.firstOrNull { it.key == value } ?: GROVE

        fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences("world_covers", Context.MODE_PRIVATE)

        fun save(context: Context, id: String, cover: WorldCover?) {
            // Null removes a deleted server's preference. Never write to a shared world or mod archive.
            prefs(context).edit().putString(id, cover?.key).apply()
        }
    }
}

@Composable
internal fun rememberCover(id: String): WorldCover {
    val prefs = WorldCover.prefs(LocalContext.current)
    fun read() = WorldCover.fromKey(prefs.getString(id, null))
    var cover by remember(id) { mutableStateOf(read()) }
    DisposableEffect(id, prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == id) cover = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return cover
}

@Composable
internal fun worldMotion() = LocalAppAppearance.current.animatedWorlds && ValueAnimator.areAnimatorsEnabled()

@Composable
internal fun PixelIcon(res: Int, modifier: Modifier) {
    Image(
        bitmap = androidx.compose.ui.graphics.ImageBitmap.imageResource(res),
        contentDescription = null,
        filterQuality = FilterQuality.None,
        modifier = modifier,
    )
}

@Composable
internal fun CoverArt(cover: WorldCover, modifier: Modifier, play: Boolean = true) {
    val animate = play && LocalTabVisible.current && worldMotion()
    Crossfade(cover, modifier, animationSpec = tween(if (animate) 260 else 0), label = "Cover change") { item ->
        key(item) { GifFrame(item, animate) }
    }
}

// At 224×120 the whole bitmap is 105 KiB. Decode once off the UI thread, not an array of
// all 80 frames. Movie works on API 26/27 too and lets us use nearest-neighbour pixel scaling.
@Composable
private fun GifFrame(cover: WorldCover, play: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val movie by produceState<Movie?>(null, cover, play) {
        value = if (play) withContext(Dispatchers.IO) { cover.decode(context)?.takeIf { it.width() > 0 && it.height() > 0 } } else null
    }
    val gif = movie
    if (gif == null) {
        // Android's older Movie decoder can be unavailable. Static covers must still work,
        // including with system animations disabled, without running a timer or decoding a Movie.
        val still by produceState<Bitmap?>(null, cover) {
            value = withContext(Dispatchers.IO) {
                context.resources.openRawResource(cover.gif).use { android.graphics.BitmapFactory.decodeStream(it) }
            }
        }
        still?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop, filterQuality = FilterQuality.None) }
        return
    }
    val bitmap = remember(gif) { Bitmap.createBitmap(gif.width(), gif.height(), Bitmap.Config.ARGB_8888) }
    val canvas = remember(bitmap) { android.graphics.Canvas(bitmap) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var position by remember(gif) { mutableIntStateOf(0) }
    LaunchedEffect(gif, view, play) {
        position = 0
        if (!play || gif.duration() <= 0) return@LaunchedEffect
        view.findViewTreeLifecycleOwner()?.lifecycle?.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val start = SystemClock.uptimeMillis()
            while (isActive) {
                position = ((SystemClock.uptimeMillis() - start) % gif.duration()).toInt()
                delay(80L) // Max 12.5 fps. The decoder picks the correct frame by elapsed time.
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        gif.setTime(position)
        gif.draw(canvas, 0f, 0f)
        val scale = maxOf(size.width / image.width, size.height / image.height)
        val w = (image.width * scale).roundToInt()
        val h = (image.height * scale).roundToInt()
        clipRect {
            drawImage(
                image, dstOffset = IntOffset((size.width.toInt() - w) / 2, (size.height.toInt() - h) / 2),
                dstSize = IntSize(w, h), filterQuality = FilterQuality.None,
            )
        }
    }
}

@Composable
internal fun CoverSetting(cover: WorldCover, onSelect: (WorldCover) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        onClick = { open = true }, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(cover, Modifier.size(86.dp, 48.dp).clip(RoundedCornerShape(9.dp)), !open)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.world_cover), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(cover.title), style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp))
        }
    }
    if (open) CoverPicker(cover, onDismiss = { open = false }, onSelect = { onSelect(it); open = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoverPicker(selected: WorldCover, onDismiss: () -> Unit, onSelect: (WorldCover) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = UiTokens.sheetContainerColor(), scrimColor = UiTokens.sheetScrimColor(),
    ) {
        Text(stringResource(R.string.world_cover), Modifier.padding(horizontal = 18.dp), style = MaterialTheme.typography.titleLarge)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 134.dp),
            contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxHeight(.8f).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(WorldCover.entries, key = { it.key }) { cover ->
                val chosen = cover == selected
                Surface(
                    selected = chosen, onClick = { onSelect(cover) }, shape = RoundedCornerShape(13.dp),
                    border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column {
                        CoverArt(cover, Modifier.fillMaxWidth().aspectRatio(224f / 120f))
                        Text(
                            stringResource(cover.title), Modifier.padding(9.dp), style = MaterialTheme.typography.labelLarge,
                            color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
