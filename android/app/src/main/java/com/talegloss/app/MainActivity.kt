package com.talegloss.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.talegloss.app.data.AppLink
import com.talegloss.app.data.AppLinks
import com.talegloss.app.data.SharedText
import com.talegloss.app.ui.TaleGlossRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var sharedText: SharedText
    @Inject lateinit var links: AppLinks

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            // The root applies the theme, because its accent follows the language being learned.
            TaleGlossRoot()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }
        text?.let(sharedText::offer)
        when (intent?.getStringExtra(OPEN)) {
            "book" -> intent.getStringExtra(BOOK)?.let { links.offer(AppLink.Book(it)) }
            "review" -> links.offer(AppLink.Review)
            "playing" -> links.offer(AppLink.Playing)
        }
    }

    companion object {
        private const val OPEN = "com.talegloss.app.open"
        private const val BOOK = "com.talegloss.app.book"

        // The action differs per target, so Android keeps their pending intents apart.
        private fun open(context: Context, what: String) = Intent(context, MainActivity::class.java)
            .setAction("com.talegloss.app.OPEN_$what")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(OPEN, what)

        fun openBook(context: Context, id: String): Intent = open(context, "book").putExtra(BOOK, id)
        fun openReview(context: Context): Intent = open(context, "review")
        fun openPlaying(context: Context): Intent = open(context, "playing")
        fun openApp(context: Context): Intent = open(context, "app")
    }
}
