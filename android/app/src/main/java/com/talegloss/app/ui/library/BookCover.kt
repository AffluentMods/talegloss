package com.talegloss.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage

private val COVER_COLOURS = listOf(
    Color(0xFF8C3B1F) to Color(0xFFC9673F),
    Color(0xFF1F5C59) to Color(0xFF3E8F88),
    Color(0xFF3B3561) to Color(0xFF6A62A3),
    Color(0xFF6B4E16) to Color(0xFFB58A35),
    Color(0xFF4A2B3D) to Color(0xFF8E5476),
)

/** A cover image, or a typographic cover generated from the title when there is none. */
@Composable
fun BookCover(title: String, author: String, url: String?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.aspectRatio(2f / 3f).clip(shape)) {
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
    }
}

@Composable
private fun TypeCover(title: String, author: String) {
    val (a, b) = COVER_COLOURS[(title.hashCode() and 0x7fffffff) % COVER_COLOURS.size]
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(a, b))).padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            color = Color(0xFFFAF6EF),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        if (author.isNotBlank()) {
            Text(
                author,
                color = Color(0xCCFAF6EF),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
