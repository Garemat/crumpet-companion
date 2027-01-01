package io.github.garemat.crumpet.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.garemat.crumpet.ui.Attachments
import io.github.garemat.crumpet.ui.theme.Green
import io.github.garemat.crumpet.ui.theme.Ink
import io.github.garemat.crumpet.ui.theme.Muted
import io.github.garemat.crumpet.ui.theme.SurfaceHigh
import java.io.File

/** The + beside the text box: photos or files, unless only photos are any use. */
@Composable
fun AttachButton(onlyPhotos: Boolean, onPhotos: () -> Unit, onFiles: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { if (onlyPhotos) onPhotos() else open = true },
            modifier = Modifier.size(48.dp).clip(CircleShape).background(SurfaceHigh),
        ) { Icon(Icons.Filled.Add, if (onlyPhotos) "Add photos" else "Add photos or files", tint = Green) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = SurfaceHigh) {
            DropdownMenuItem(
                text = { Text("Photos", color = Ink, fontSize = 16.sp) },
                leadingIcon = { Icon(Icons.Filled.Image, null, tint = Green) },
                onClick = { open = false; onPhotos() },
            )
            DropdownMenuItem(
                text = { Text("Files", color = Ink, fontSize = 16.sp) },
                leadingIcon = { Icon(Icons.Filled.AttachFile, null, tint = Green) },
                onClick = { open = false; onFiles() },
            )
        }
    }
}

/** What's going with the next message, each with a way to take it off again. */
@Composable
fun Staged(files: List<Uri>, onRemove: (Uri) -> Unit) {
    val ctx = LocalContext.current
    Row(
        Modifier.padding(vertical = 6.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (uri in files) {
            val name = remember(uri) { Attachments.name(ctx, uri) }
            Row(
                Modifier.clip(RoundedCornerShape(14.dp)).background(SurfaceHigh),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (remember(uri) { Attachments.isPicture(ctx, uri) }) {
                    AsyncImage(uri, "Photo to send", Modifier.size(56.dp), contentScale = ContentScale.Crop)
                } else {
                    Spacer(Modifier.width(12.dp))
                    Icon(Icons.Filled.AttachFile, null, tint = Green, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(name, color = Ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                }
                IconButton(onClick = { onRemove(uri) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Close, "Remove $name", tint = Muted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Several pictures sent together, two to a row. */
@Composable
fun Pictures(paths: List<String>, onPicture: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    for (pair in paths.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (path in pair) AsyncImage(
            File(path), "Sent image",
            Modifier.size(if (pair.size == 1) 222.dp else 108.dp, 108.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "See it bigger") { onPicture(path) },
            contentScale = ContentScale.Crop,
        )
    }
}
