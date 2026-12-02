package com.talegloss.app.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage

// Bright covers for books that have no artwork: a colour, a darker shade for the shapes on it,
// picked by title so a book keeps its colour. White text passes 4.5:1 on all of them.
private val COVERS = listOf(
    Color(0xFFE1177F) to Color(0xFFB30062),
    Color(0xFF0F72EE) to Color(0xFF0056BC),
    Color(0xFF128938) to Color(0xFF006826),
    Color(0xFF8753FA) to Color(0xFF6C2DD7),
    Color(0xFF12847F) to Color(0xFF006561),
    Color(0xFFAD650F) to Color(0xFF874C00),
)

/** A cover image, or a bright typographic cover made from the title when there is none. */
@Composable
fun BookCover(title: String, author: String, url: String?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp)
    Box(
        modifier
            .aspectRatio(2f / 3f)
            .shadow(3.dp, shape, clip = false)
            .clip(shape)
            .border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape),
    ) {
        if (url != null) {
            SubcomposeAsyncImage(
                model = url,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = { TypeCover(title, author) },
                loading = { TypeCover(title, author) },
            )
        } else {
            TypeCover(title, author)
        }
        // A spine highlight so covers read as books, not tiles.
        Box(
            Modifier
                .fillMaxHeight()
                .width(7.dp)
                .background(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent))),
        )
    }
}

@Composable
private fun TypeCover(title: String, author: String) {
    val (ground, shade) = COVERS[(title.hashCode() and 0x7fffffff) % COVERS.size]
    Box(Modifier.fillMaxSize().background(ground)) {
        // Two big soft circles, like a paper-cut cover.
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(shade, radius = size.width * 0.62f, center = Offset(size.width * 0.95f, size.height * 0.98f))
            drawCircle(Color.White.copy(alpha = 0.16f), radius = size.width * 0.34f, center = Offset(size.width * 0.9f, size.height * 0.1f))
        }
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 12.dp)) {
            Text(
                title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (author.isNotBlank()) {
                Text(
                    author,
                    color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
