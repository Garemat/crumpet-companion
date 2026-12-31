package io.github.garemat.crumpet.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.garemat.crumpet.ui.theme.Green
import java.io.File

const val MAX_ZOOM = 6f

/** Where the picture may be dragged to at this [zoom]: never so far that there's nothing of it left on that side. */
fun keptIn(moved: Offset, zoom: Float, size: IntSize): Offset {
    val x = size.width * (zoom - 1) / 2
    val y = size.height * (zoom - 1) / 2
    return Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
}

/** A picture from the chat, as big as the screen: pinch or double-tap to zoom. [onSave] = null when it's the user's own. */
@Composable
fun PictureViewer(path: String, about: String, onSave: (() -> Unit)?, onClose: () -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var moved by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val shown by animateFloatAsState(zoom, label = "zoom")
    val pinch = rememberTransformableState { by, pan, _ ->
        zoom = (zoom * by).coerceIn(1f, MAX_ZOOM)
        moved = keptIn(moved + pan, zoom, size)
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }) {
            AsyncImage(
                model = File(path),
                contentDescription = about,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { at ->
                            zoom = if (zoom > 1f) 1f else 2.5f
                            // What was tapped goes to the middle.
                            moved = if (zoom == 1f) Offset.Zero
                            else keptIn(Offset(size.width / 2 - at.x, size.height / 2 - at.y) * zoom, zoom, size)
                        })
                    }
                    .transformable(pinch)
                    .graphicsLayer {
                        scaleX = shown
                        scaleY = shown
                        translationX = moved.x
                        translationY = moved.y
                    },
            )
            Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.background(Color(0x99000000), androidx.compose.foundation.shape.CircleShape)) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                if (onSave != null) {
                    TextButton(onClick = onSave, modifier = Modifier.background(Color(0x99000000), androidx.compose.foundation.shape.CircleShape)) {
                        Text("Save", color = Green)
                    }
                }
            }
        }
    }
}
