package com.tml.pockethoster.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.tml.pockethoster.ui.app.WorldCoverId
import com.tml.pockethoster.ui.app.WorldCoverStore
import java.awt.AlphaComposite
import java.awt.Color as AwtColor
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Persists per-server biome cover selections in `<rootDir>/world-covers.properties`.
 * Exposes Compose-observable [revision] so picking a cover updates cards immediately.
 */
class DesktopWorldCoverStore(private val file: File) : WorldCoverStore {
    private val lock = Any()
    private val map = LinkedHashMap<String, String>()
    private var revState by mutableIntStateOf(0)

    override val revision: Int get() = revState

    init {
        reload()
    }

    private fun reload() {
        synchronized(lock) {
            map.clear()
            if (!file.isFile) return
            runCatching {
                val props = Properties().apply { file.inputStream().use(::load) }
                for (name in props.stringPropertyNames()) {
                    val v = props.getProperty(name)?.trim().orEmpty()
                    if (v.isNotEmpty()) map[name] = v
                }
            }
        }
    }

    override fun getCoverKey(serverId: String): String = synchronized(lock) {
        map[serverId] ?: WorldCoverId.GROVE.key
    }

    override fun setCoverKey(serverId: String, coverKey: String?) {
        synchronized(lock) {
            if (coverKey == null) {
                map.remove(serverId)
            } else {
                map[serverId] = WorldCoverId.fromKey(coverKey).key
            }
            runCatching {
                file.parentFile?.mkdirs()
                val props = Properties()
                map.forEach { (k, v) -> props.setProperty(k, v) }
                file.outputStream().use { props.store(it, "tML Pocket Hoster World Covers") }
            }
        }
        revState++
    }
}

/**
 * Tiny bounded cache for static first-frame biome stills (~105 KB each, max 12 covers = ~1.2 MB).
 * Flushed automatically on server Start alongside [DesktopImageCache] to preserve 4 GB laptop RAM.
 */
object DesktopGifCache {
    private val stillCache = ConcurrentHashMap<String, ImageBitmap>()

    fun resourcePath(coverKey: String): String {
        val safeKey = WorldCoverId.fromKey(coverKey).key
        return "/covers/cover_$safeKey.gif"
    }

    fun loadGifBytes(coverKey: String): ByteArray? = runCatching {
        DesktopGifCache::class.java.getResourceAsStream(resourcePath(coverKey))?.use { it.readBytes() }
    }.getOrNull()

    fun loadStillFrame(coverKey: String): ImageBitmap? {
        val safeKey = WorldCoverId.fromKey(coverKey).key
        stillCache[safeKey]?.let { return it }
        val bytes = loadGifBytes(safeKey) ?: return null
        val img = runCatching {
            ImageIO.read(ByteArrayInputStream(bytes))?.toComposeImageBitmap()
        }.getOrNull() ?: return null
        stillCache[safeKey] = img
        return img
    }

    fun clear() {
        stillCache.clear()
    }
}

/**
 * Low-RAM streaming GIF cover renderer for Desktop:
 * - When [play] is false (compact cards, picker grid, tray hidden, or Animated Worlds off), shows
 *   only the cached 224x120 first frame with zero background timers.
 * - When [play] is true, streams ONE 224x120 frame at a time into a single reusable ARGB buffer
 *   (~105 KB) instead of decoding all 48-80 frames into RAM.
 */
@Composable
fun DesktopGifCoverArt(
    coverKey: String,
    play: Boolean,
    modifier: Modifier = Modifier,
) {
    val cover = remember(coverKey) { WorldCoverId.fromKey(coverKey) }
    val still by produceState<ImageBitmap?>(null, cover.key) {
        value = withContext(Dispatchers.IO) { DesktopGifCache.loadStillFrame(cover.key) }
    }
    var activeFrame by remember(cover.key) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(cover.key, play) {
        if (!play) {
            activeFrame = null
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            val bytes = DesktopGifCache.loadGifBytes(cover.key) ?: return@withContext
            val readers = ImageIO.getImageReadersByFormatName("gif")
            if (!readers.hasNext()) return@withContext
            val reader = readers.next()
            try {
                ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
                    reader.setInput(stream, false, false)
                    val frameCount = runCatching { reader.getNumImages(true) }.getOrDefault(1)
                    if (frameCount <= 1) return@withContext

                    val first = reader.read(0)
                    val canvasW = first.width.coerceAtLeast(1)
                    val canvasH = first.height.coerceAtLeast(1)
                    val master = BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB)
                    val g = master.createGraphics()
                    var prevBackup: BufferedImage? = null
                    var prevDisposal = "none"
                    var prevX = 0
                    var prevY = 0
                    var prevW = canvasW
                    var prevH = canvasH

                    try {
                        var idx = 0
                        while (isActive) {
                            if (idx == 0) {
                                g.composite = AlphaComposite.Clear
                                g.fillRect(0, 0, canvasW, canvasH)
                                g.composite = AlphaComposite.SrcOver
                            } else {
                                when (prevDisposal) {
                                    "restoreToBackgroundColor" -> {
                                        g.composite = AlphaComposite.Clear
                                        g.fillRect(prevX, prevY, prevW, prevH)
                                        g.composite = AlphaComposite.SrcOver
                                    }
                                    "restoreToPrevious" -> {
                                        prevBackup?.let { backup ->
                                            g.composite = AlphaComposite.Src
                                            g.drawImage(backup, 0, 0, null)
                                            g.composite = AlphaComposite.SrcOver
                                        }
                                    }
                                }
                            }

                            val meta = runCatching { reader.getImageMetadata(idx) }.getOrNull()
                            val info = parseGifFrameInfo(meta)

                            if (info.disposal == "restoreToPrevious") {
                                if (prevBackup == null) {
                                    prevBackup = BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB)
                                }
                                val bg = prevBackup.createGraphics()
                                bg.composite = AlphaComposite.Src
                                bg.drawImage(master, 0, 0, null)
                                bg.dispose()
                            }

                            val frameImg = reader.read(idx)
                            g.drawImage(frameImg, info.left, info.top, null)
                            prevDisposal = info.disposal
                            prevX = info.left
                            prevY = info.top
                            prevW = frameImg.width
                            prevH = frameImg.height

                            val snapshot = master.toComposeImageBitmap()
                            withContext(Dispatchers.Main) {
                                activeFrame = snapshot
                            }

                            delay(info.delayMs.coerceAtLeast(80L))
                            idx = (idx + 1) % frameCount
                        }
                    } finally {
                        g.dispose()
                    }
                }
            } catch (_: Throwable) {
                // Fall back silently to static first frame if a frame decode fails.
            } finally {
                runCatching { reader.dispose() }
            }
        }
    }

    val displayed = activeFrame ?: still
    if (displayed == null) {
        Box(
            modifier = modifier.background(
                Brush.verticalGradient(listOf(cover.fallbackTop, cover.fallbackBottom)),
            ),
        )
        return
    }

    if (!play) {
        Image(
            bitmap = displayed,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.None,
            modifier = modifier,
        )
    } else {
        Canvas(modifier = modifier) {
            val scale = maxOf(size.width / displayed.width, size.height / displayed.height)
            val w = (displayed.width * scale).roundToInt()
            val h = (displayed.height * scale).roundToInt()
            clipRect {
                drawImage(
                    image = displayed,
                    dstOffset = IntOffset((size.width.toInt() - w) / 2, (size.height.toInt() - h) / 2),
                    dstSize = IntSize(w, h),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }
}

private data class GifFrameInfo(
    val left: Int = 0,
    val top: Int = 0,
    val delayMs: Long = 90L,
    val disposal: String = "none",
)

private fun parseGifFrameInfo(meta: javax.imageio.metadata.IIOMetadata?): GifFrameInfo {
    if (meta == null) return GifFrameInfo()
    return runCatching {
        val root = meta.getAsTree("javax_imageio_gif_image_1.0") as? IIOMetadataNode ?: return GifFrameInfo()
        var left = 0
        var top = 0
        var delayMs = 90L
        var disposal = "none"
        for (i in 0 until root.length) {
            val node = root.item(i) as? IIOMetadataNode ?: continue
            when (node.nodeName) {
                "ImageDescriptor" -> {
                    left = node.getAttribute("imageLeftPosition").toIntOrNull() ?: 0
                    top = node.getAttribute("imageTopPosition").toIntOrNull() ?: 0
                }
                "GraphicControlExtension" -> {
                    val cs = node.getAttribute("delayTime").toIntOrNull() ?: 9
                    delayMs = (if (cs <= 0) 9 else cs) * 10L
                    disposal = node.getAttribute("disposalMethod").ifBlank { "none" }
                }
            }
        }
        GifFrameInfo(left = left, top = top, delayMs = delayMs, disposal = disposal)
    }.getOrDefault(GifFrameInfo())
}
