package com.talegloss.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.audio.Speed
import com.talegloss.app.data.ReaderPrefs
import com.talegloss.app.data.ReaderTheme
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterContentDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.ExerciseDto
import com.talegloss.app.data.api.LessonContentDto
import com.talegloss.app.data.api.LessonDto
import com.talegloss.app.data.api.PairDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.data.api.WordGlossDto
import com.talegloss.app.ui.learn.Feedback
import com.talegloss.app.ui.learn.LessonActions
import com.talegloss.app.ui.learn.LessonContent
import com.talegloss.app.ui.learn.LessonState
import com.talegloss.app.ui.learn.LiveTalkActions
import com.talegloss.app.ui.learn.LiveTalkContent
import com.talegloss.app.ui.learn.Piece
import com.talegloss.app.ui.learn.PieceKind
import com.talegloss.app.ui.learn.TalkPhase
import com.talegloss.app.ui.learn.TalkState
import com.talegloss.app.ui.learn.TalkTurn
import com.talegloss.app.ui.reader.Panel
import com.talegloss.app.ui.reader.ReaderActions
import com.talegloss.app.ui.reader.ReaderContent
import com.talegloss.app.ui.reader.ReaderState
import com.talegloss.app.ui.theme.TaleGlossTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The reader, a lesson and live talk rendered at phone sizes from fixed state, with no server,
 * view model or microphone. Each case checks that no text is cut off or pushed off screen, and
 * saves a PNG for a look by eye. Gradle's connected run uninstalls the app (and the PNGs) at the
 * end; to keep them, install both APKs and run:
 *
 *     adb shell am instrument -w -e class com.talegloss.app.ui.PhoneScreenshotTest com.talegloss.app.test/androidx.test.runner.AndroidJUnitRunner
 *     adb pull /sdcard/Android/data/com.talegloss.app/files/screenshots
 */
@RunWith(AndroidJUnit4::class)
class PhoneScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private val small = DpSize(360.dp, 640.dp)
    private val tall = DpSize(411.dp, 891.dp)

    // ---------- reader ----------

    @Test fun readerWithWordPanelSepiaSmallPhone() = shot("reader-sepia-360", small) {
        ReaderContent(readerState(), ReaderPrefs(theme = ReaderTheme.Sepia), PlayerState(), NoReader, onBack = {})
    }

    @Test fun readerWithWordPanelNightTallPhone() = shot("reader-night-411", tall) {
        ReaderContent(readerState(), ReaderPrefs(theme = ReaderTheme.Night), PlayerState(), NoReader, onBack = {})
    }

    @Test fun readerLargeFont() = shot("reader-font130-360", small, fontScale = 1.3f, strict = false) {
        ReaderContent(readerState(), ReaderPrefs(theme = ReaderTheme.Light), PlayerState(), NoReader, onBack = {})
    }

    // ---------- lesson ----------

    @Test fun lessonIntro() = shot("lesson-intro-360", small) {
        LessonContent(LessonState(lesson = lesson, loading = false), NoLesson, onClose = {})
    }

    @Test fun lessonWrongAnswer() = shot("lesson-wrong-360", small) {
        LessonContent(
            LessonState(
                lesson = lesson,
                loading = false,
                started = true,
                chosen = "Good night",
                feedback = Feedback(false, answer = "Good morning", note = "Buenos días is used until about noon."),
            ),
            NoLesson,
            onClose = {},
        )
    }

    @Test fun lessonBuildSentenceLargeFont() = shot("lesson-build-font130-360", small, fontScale = 1.3f, strict = false) {
        LessonContent(LessonState(lesson = lesson, loading = false, started = true, index = 1), NoLesson, onClose = {})
    }

    @Test fun lessonFinished() = shot("lesson-finished-360", small) {
        LessonContent(LessonState(lesson = lesson, loading = false, started = true, finished = true, correct = 2, xp = 12), NoLesson, onClose = {})
    }

    // ---------- live talk ----------

    @Test fun liveTalkSpeaking() = shot("live-speaking-360", small) {
        LiveTalkContent(talk(TalkPhase.Speaking), level = 0f, partial = "", vm = NoTalk, onTap = {}, onEnd = {}, onType = {})
    }

    @Test fun liveTalkListeningInEnglish() = shot("live-english-411", tall) {
        LiveTalkContent(talk(TalkPhase.Hearing).copy(askInEnglish = true), level = 0.4f, partial = "how do I say", vm = NoTalk, onTap = {}, onEnd = {}, onType = {})
    }

    @Test fun liveTalkTypingLargeFont() = shot("live-typing-font130-360", small, fontScale = 1.3f, strict = false) {
        LiveTalkContent(talk(TalkPhase.Ready).copy(typing = true), level = 0f, partial = "", vm = NoTalk, onTap = {}, onEnd = {}, onType = {})
    }

    @Test fun liveTalkCaptionsOff() = shot("live-captions-off-360", small) {
        LiveTalkContent(talk(TalkPhase.Thinking).copy(captions = false).let { it.copy(turns = it.turns + TalkTurn("¿Cuánto es?")) }, level = 0f, partial = "", vm = NoTalk, onTap = {}, onEnd = {}, onType = {})
    }

    // ---------- the check itself ----------

    @Test fun checkCatchesClippedText() = expectCutOff(TextOverflow.Clip)

    @Test fun checkCatchesEllipsizedText() = expectCutOff(TextOverflow.Ellipsis)

    private fun expectCutOff(overflow: TextOverflow) {
        val failed = runCatching {
            shot("self-check", small) {
                // A label squeezed to a fixed width, as a crowded row does.
                Box { Text("A label much too long for its box", Modifier.width(80.dp), maxLines = 1, softWrap = false, overflow = overflow) }
            }
        }.exceptionOrNull()
        assertTrue("$overflow text was not reported: $failed", failed is AssertionError && "cut off" in failed.message.orEmpty())
    }

    // ---------- harness ----------

    /**
     * Renders [content] at [size], saves it, and (when [strict]) fails if any text overflows its
     * box or reaches past the screen's edges. Large-font cases may shorten text on purpose, so
     * they only check the edges.
     */
    private fun shot(name: String, size: DpSize, fontScale: Float = 1f, strict: Boolean = true, content: @Composable () -> Unit) {
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size) then DeviceConfigurationOverride.FontScale(fontScale)) {
                TaleGlossTheme(language = "es-MX", darkTheme = false) {
                    content()
                }
            }
        }
        rule.waitForIdle()
        save(name, rule.onRoot().captureToImage().asAndroidBitmap())

        val root = rule.onRoot().fetchSemanticsNode()
        val width = root.boundsInRoot.width
        val height = root.boundsInRoot.height
        val problems = mutableListOf<String>()
        // A control outside any scrolling list must fit on the screen, or it can't be reached.
        visit(root, inScroll = false) { node, inScroll ->
            val tappable = node.config.getOrNull(SemanticsActions.OnClick) != null
            // Left out: a crowded row (FlowRow) that ran out of height doesn't place it at all.
            if (tappable && !inScroll && (node.size.width == 0 || node.size.height == 0)) {
                problems += "not shown: ${node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text) ?: node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)}"
            }
            if (tappable && !inScroll && unclipped(node).bottom > height + 1f) {
                problems += "below the screen: ${node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) ?: node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)} ${unclipped(node)}"
            }
        }
        visit(root, inScroll = false) { node, _ ->
            val text = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text } ?: return@visit
            val b: Rect = unclipped(node)
            if (b.width > 0 && !inScrollRow(node) && (b.left < -1f || b.right > width + 1f)) problems += "off screen: \"$text\" $b"
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            // Squeezed from above and below: much taller than the box it was given. (A few pixels
            // are normal: the app trims line height.)
            if (layouts.any { l -> l.lineCount > 0 && l.multiParagraph.height - l.size.height > 0.4f * l.multiParagraph.height / l.lineCount }) {
                problems += "squeezed: \"$text\""
            }
            if (strict) {
                // A line wider than its box, or shortened with an ellipsis. (didOverflowWidth and
                // height checks don't work here: the paragraph is laid out at the available width,
                // and the app trims line height, which reports overflow on every line.)
                // Also text left out of the lines entirely (maxLines reached with no ellipsis).
                val cut = layouts.any { l ->
                    l.getLineEnd(l.lineCount - 1) < l.layoutInput.text.text.trimEnd().length ||
                        (0 until l.lineCount).any { line -> l.isLineEllipsized(line) || l.getLineRight(line) - l.getLineLeft(line) > l.size.width + 1f }
                }
                if (cut) problems += "cut off: \"$text\""
            }
        }
        assertTrue("$name:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** Where the node really is: boundsInRoot is clipped to its ancestors, hiding overflow. */
    private fun unclipped(node: SemanticsNode) = Rect(node.positionInRoot, node.size.let { androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) })

    /** Inside a sideways scrolling row (chips), where running past the edge is expected. */
    private fun inScrollRow(node: SemanticsNode): Boolean {
        var p = node.parent
        while (p != null) {
            if (p.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange) != null) return true
            p = p.parent
        }
        return false
    }

    private fun visit(node: SemanticsNode, inScroll: Boolean, f: (SemanticsNode, Boolean) -> Unit) {
        f(node, inScroll)
        val scrolls = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) != null
        node.children.forEach { visit(it, inScroll || scrolls, f) }
    }

    private fun save(name: String, bitmap: Bitmap) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "screenshots")
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------- fixtures (made-up demo content) ----------

    private val lesson = LessonDto(
        id = "demo",
        language = "es-MX",
        level = "A1",
        unitIndex = 0,
        lessonIndex = 0,
        content = LessonContentDto(
            title = "First words",
            intro = "Say hello and goodbye, and ask how someone is. Spanish greetings change with the time of day.",
            vocabulary = listOf(PairDto("hola", "hello"), PairDto("buenos días", "good morning"), PairDto("¿cómo estás?", "how are you?"), PairDto("gracias", "thank you")),
            exercises = listOf(
                ExerciseDto("choose_translation", "What does this mean?", "Buenos días", "Good morning", listOf("Good night", "Good morning", "Goodbye", "Thank you"), "Good morning"),
                ExerciseDto("build_sentence", "Build the sentence", "Hola, buenos días", "Hello, good morning", listOf("días", "Hola,", "noches", "buenos", "gracias"), "Hola, buenos días"),
            ),
        ),
    )

    private fun sentence(id: String, text: String, translation: String) = SentenceDto(id, text, translation)

    private fun readerState(): ReaderState {
        val s0 = sentence("c0p0s0", "La señora García abre su pequeña tienda de tacos cada mañana.", "Mrs García opens her small taco shop every morning.")
        val s1 = sentence("c0p0s1", "Los vecinos llegan temprano porque el olor es irresistible.", "The neighbours arrive early because the smell is irresistible.")
        val p0 = ParagraphDto("c0p0", sentences = listOf(s0, s1))
        val p1 = ParagraphDto("c0p1", sentences = listOf(sentence("c0p1s0", "«¿Con todo?», pregunta ella, sonriendo.", "\"With everything?\" she asks, smiling.")))
        val book = BookDetailDto(id = "demo", kind = "generated", title = "La tienda de tacos", language = "es-MX", status = "ready", chapterCount = 3, hasTranslations = true)
        val chapter = ChapterDto(bookId = "demo", index = 0, title = "Una mañana", content = ChapterContentDto(listOf(p0, p1)), hasNext = true)
        return ReaderState(
            book = book,
            chapter = chapter,
            loading = false,
            panel = Panel.Word(
                sentence = s0,
                paragraph = p0,
                word = "tienda",
                loading = false,
                gloss = WordGlossDto("tienda", lemma = "tienda", pos = "noun", meaning = "shop, store"),
            ),
            selectedSentence = s0.id,
        )
    }

    private fun talk(phase: TalkPhase) = TalkState(
        phase = phase,
        conversationId = "demo",
        speed = Speed.Normal,
        turns = listOf(
            TalkTurn(
                you = "Hola, quiero dos tacos",
                tutor = "¡Buenas! ¿Qué le damos? That's how a taco vendor greets you. Now you try ordering.",
                pieces = listOf(
                    Piece("¡Buenas! ¿Qué le damos?", PieceKind.Target),
                    Piece("Hi! What can we get you?", PieceKind.Translation),
                    Piece("That's how a taco vendor greets you. Now you try ordering.", PieceKind.Note),
                    Piece("Dos de pastor, por favor.", PieceKind.Target),
                    Piece("Two al pastor, please.", PieceKind.Translation),
                ),
                corrections = listOf(CorrectionDto("quiero dos tacos", "quisiera dos tacos", "More polite when ordering.", "important")),
                vocabulary = listOf(VocabItemDto("¿Qué le damos?", "dar", "phrase", "What can we get you?")),
            ),
        ),
    )

    private object NoLesson : LessonActions {
        override fun start() {}
        override fun speak(text: String, slow: Boolean) {}
        override fun submit(answer: String) {}
        override fun gradeMatch(mistakes: Int) {}
        override fun next() {}
    }

    private object NoTalk : LiveTalkActions {
        override fun pause() {}
        override fun dismissError() {}
        override fun sendTyped(text: String) {}
        override fun setSpeed(speed: Speed) {}
        override fun setAskInEnglish(on: Boolean) {}
        override fun setMuted(on: Boolean) {}
        override fun setTyping(on: Boolean) {}
        override fun setInterruptByTalking(on: Boolean) {}
        override fun setExtraTime(on: Boolean) {}
        override fun setHandsFree(on: Boolean) {}
        override fun setCaptions(on: Boolean) {}
        override fun lookUp(word: String, line: String) {}
        override fun closeLookup() {}
        override fun saveLookup() {}
        override fun replay(text: String, slow: Boolean) {}
    }

    private object NoReader : ReaderActions {
        override fun onVisible(paragraphIndex: Int) {}
        override fun itemId(chapterIndex: Int) = "demo/$chapterIndex"
        override fun playFrom(sentenceId: String?) {}
        override fun togglePlay() {}
        override fun skipSentence(delta: Int) {}
        override fun setSpeed(speed: Float) {}
        override fun tapWord(paragraph: ParagraphDto, sentence: SentenceDto, word: String, range: IntRange) {}
        override fun translateSentence(paragraph: ParagraphDto, sentence: SentenceDto) {}
        override fun translateParagraph(paragraph: ParagraphDto, sentence: SentenceDto) {}
        override fun closePanel() {}
        override fun speak(text: String, slow: Boolean) {}
        override fun saveWord() {}
        override fun explainCurrent() {}
        override fun bookmark(sentence: SentenceDto) {}
        override fun dismissMessage() {}
        override fun updatePrefs(f: (ReaderPrefs) -> ReaderPrefs) {}
        override fun imageUrl(key: String): String? = null
        override fun next() {}
        override fun previous() {}
    }
}
