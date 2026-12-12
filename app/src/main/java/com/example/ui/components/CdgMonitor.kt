package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.cdg.CdgConstants
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.VuAmber
import kotlin.math.roundToInt

/**
 * Nearest-neighbor CD+G 300x216 screen renderer with optional tile grid (50x18),
 * safe-area guide (288x192), CRT scanlines, and pixel-accurate pointer callbacks for Canvas mode.
 */
@Composable
fun CdgMonitor(
    argbPixels: IntArray,
    frameRevision: Int,
    modifier: Modifier = Modifier,
    showTileGrid: Boolean = false,
    showSafeArea: Boolean = false,
    showCrtScanlines: Boolean = false,
    interactiveDrawing: Boolean = false,
    onPixelTap: ((Int, Int) -> Unit)? = null,
    onDragStart: ((Int, Int) -> Unit)? = null,
    onDragMove: ((Int, Int) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null
) {
    // Triple-buffered Bitmap ring so HWUI/Skia RenderThread never reads a Bitmap being mutated by setPixels
    val bitmapRing = remember {
        Array(3) {
            Bitmap.createBitmap(
                CdgConstants.SCREEN_WIDTH,
                CdgConstants.SCREEN_HEIGHT,
                Bitmap.Config.ARGB_8888
            )
        }
    }

    val imageBitmap = remember(frameRevision, argbPixels) {
        val slot = ((frameRevision % bitmapRing.size) + bitmapRing.size) % bitmapRing.size
        val target = bitmapRing[slot]
        if (argbPixels.size >= CdgConstants.PIXEL_COUNT) {
            target.setPixels(
                argbPixels,
                0,
                CdgConstants.SCREEN_WIDTH,
                0,
                0,
                CdgConstants.SCREEN_WIDTH,
                CdgConstants.SCREEN_HEIGHT
            )
        }
        target.prepareToDraw()
        target.asImageBitmap()
    }

    fun toCdgCoords(offset: Offset, size: IntSize): Pair<Int, Int> {
        val w = size.width.coerceAtLeast(1).toFloat()
        val h = size.height.coerceAtLeast(1).toFloat()
        val px = ((offset.x / w) * CdgConstants.SCREEN_WIDTH).roundToInt()
            .coerceIn(0, CdgConstants.SCREEN_WIDTH - 1)
        val py = ((offset.y / h) * CdgConstants.SCREEN_HEIGHT).roundToInt()
            .coerceIn(0, CdgConstants.SCREEN_HEIGHT - 1)
        return px to py
    }

    var pointerModifier = Modifier
        .fillMaxSize()
        .testTag("cdg_monitor_canvas")

    if (interactiveDrawing) {
        pointerModifier = pointerModifier
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val (px, py) = toCdgCoords(pos, size)
                    onPixelTap?.invoke(px, py)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val (px, py) = toCdgCoords(pos, size)
                        onDragStart?.invoke(px, py)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val (px, py) = toCdgCoords(change.position, size)
                        onDragMove?.invoke(px, py)
                    },
                    onDragEnd = { onDragEnd?.invoke() },
                    onDragCancel = { onDragEnd?.invoke() }
                )
            }
    }

    Box(
        modifier = modifier
            .aspectRatio(CdgConstants.SCREEN_WIDTH.toFloat() / CdgConstants.SCREEN_HEIGHT.toFloat())
            .clip(RoundedCornerShape(10.dp))
            .background(StudioObsidian)
            .border(1.5.dp, StudioBorder, RoundedCornerShape(10.dp))
    ) {
        Canvas(modifier = pointerModifier) {
            val dstW = size.width.roundToInt().coerceAtLeast(1)
            val dstH = size.height.roundToInt().coerceAtLeast(1)
            drawImage(
                image = imageBitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(CdgConstants.SCREEN_WIDTH, CdgConstants.SCREEN_HEIGHT),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.None // Strict nearest-neighbor!
            )

            val scaleX = size.width / CdgConstants.SCREEN_WIDTH
            val scaleY = size.height / CdgConstants.SCREEN_HEIGHT

            if (showCrtScanlines) {
                val step = (scaleY * 1.5f).coerceAtLeast(3f)
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = Color.Black.copy(alpha = 0.28f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f
                    )
                    y += step
                }
            }

            if (showTileGrid) {
                val gridColor = Color.White.copy(alpha = 0.16f)
                for (c in 1 until CdgConstants.TILES_X) {
                    val x = c * CdgConstants.TILE_WIDTH * scaleX
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                }
                for (r in 1 until CdgConstants.TILES_Y) {
                    val y = r * CdgConstants.TILE_HEIGHT * scaleY
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
            }

            if (showSafeArea) {
                drawRect(
                    color = VuAmber.copy(alpha = 0.75f),
                    topLeft = Offset(CdgConstants.SAFE_LEFT * scaleX, CdgConstants.SAFE_TOP * scaleY),
                    size = Size(CdgConstants.SAFE_WIDTH * scaleX, CdgConstants.SAFE_HEIGHT * scaleY),
                    style = Stroke(width = 2f)
                )
            }
        }
    }
}
