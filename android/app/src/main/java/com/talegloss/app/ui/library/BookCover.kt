package com.talegloss.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.talegloss.app.ui.theme.TaleType

// Deep, quiet grounds for covers that have no artwork. Picked by title so a book keeps its colour.
private val GROUNDS = listOf(
    Color(0xFF233042),
    Color(0xFF2F3A2C),
    Color(0xFF3A2A3E),
    Color(0xFF1F3B3D),
    Color(0xFF3B3326),
    Color(0xFF2B2D45),
)

/** A cover image, or a typographic cover generated from the title when there is none. */
@Composable
fun BookCover(title: String, author: String, url: String?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp)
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
        // A faint spine highlight so covers read as books, not tiles.
        Box(
            Modifier
                .fillMaxHeight()
                .width(6.dp)
                .background(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent))),
        )
    }
}

@Composable
private fun TypeCover(title: String, author: String) {
    val ground = GROUNDS[(title.hashCode() and 0x7fffffff) % GROUNDS.size]
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(ground, Color(0xFF111318))))
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Box(Modifier.width(24.dp).height(2.dp).background(Color.White.copy(alpha = 0.55f)))
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            color = Color(0xFFF3F1EC),
            style = TaleType.bookTitleSmall,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        if (author.isNotBlank()) {
            Text(
                author,
                color = Color(0xB3F3F1EC),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().align(Alignment.Start),
            )
        }
    }
}
