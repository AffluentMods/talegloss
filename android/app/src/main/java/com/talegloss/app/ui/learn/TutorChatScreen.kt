package com.talegloss.app.ui.learn

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.theme.LanguageLook
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

@Composable
fun TutorChatScreen(onBack: () -> Unit, onTalk: (String) -> Unit = {}, vm: TutorChatViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val look = Languages.look(s.language)
    var noDictation by remember { mutableStateOf(false) }
    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { heard ->
            vm.setDraft((vm.state.value.draft + " " + heard).trim())
        }
    }

    LaunchedEffect(s.messages.size, s.sending) {
        // The list holds the greeting only while empty, then the messages and the typing dots.
        val count = s.messages.size + if (s.sending) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }

    CompositionLocalProvider(LocalLanguage provides look) {
        Column(Modifier.fillMaxSize().imePadding()) {
            BackHeader(s.title.ifBlank { stringResource(R.string.learn_chat_title) }, onBack) {
                s.conversationId?.takeIf { s.opened }?.let { id ->
                    IconButton(onClick = { onTalk(id) }) { Icon(Icons.Outlined.Mic, stringResource(R.string.learn_talk_out_loud), tint = LocalCandy.current.accentText) }
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (s.loading) item(key = "loading") { SkeletonLines(4, Modifier.padding(top = 12.dp)) }
                // "Say hello" only once it's sure the conversation is really empty.
                if (s.messages.isEmpty() && s.opened) item(key = "greeting") { Greeting(look) }
                items(s.messages, key = { it.id }) { m ->
                    if (m.role == "user") YouBubble(m.content, m.corrections, cardsAdded = m.cardsAdded, onWord = vm::lookUp)
                    else Reply(m, s.translations[m.id], if (s.canTranslate) ({ vm.translate(m) }) else null, onSpeak = { vm.speak(m.content) }) { w -> vm.lookUp(w, m.content) }
                }
                if (s.sending) item(key = "typing") { TypingBubble() }
            }
            ErrorNote(s.error, Modifier.padding(horizontal = 20.dp), onRetry = if (s.opened) null else vm::open)
            if (noDictation) HelpNote(stringResource(R.string.learn_chat_no_dictation), listOf(stringResource(R.string.common_ok) to { noDictation = false }), Modifier.padding(horizontal = 20.dp))
            Row(Modifier.navigationBarsPadding().padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val prompt = stringResource(R.string.learn_chat_dictation_prompt, look.englishName)
                MessageField(
                    s.draft,
                    vm::setDraft,
                    stringResource(R.string.talk_answer_hint, look.englishName.substringBefore(" (")),
                    Modifier.weight(1f),
                    trailing = {
                        IconButton(onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, s.language)
                                .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
                            noDictation = runCatching { dictation.launch(intent) }.isFailure
                        }) { Icon(Icons.Outlined.Mic, stringResource(R.string.learn_chat_dictate)) }
                    },
                )
                SendKey(onClick = vm::send, enabled = s.draft.isNotBlank() && !s.sending && s.opened, modifier = Modifier.padding(start = 8.dp))
            }
        }
        s.lookup?.let { l -> LookupSheet(l, l.word.lowercase() in s.saved, vm::closeLookup, { slow -> vm.speak(l.word, slow) }, vm::saveLookup, vm::retryLookup) }
    }
}

@Composable
private fun Greeting(look: LanguageLook) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Art("mascot_wave", Modifier.size(132.dp).padding(bottom = 12.dp))
        Text(look.hello.ifBlank { stringResource(R.string.learn_say_hello) }, style = TaleType.studyLarge.copy(localeList = look.locale), textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.learn_chat_empty, look.englishName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp, start = 12.dp, end = 12.dp),
        )
    }
}

/** The tutor's message, with its new words glossed where they stand. Tap any word for more. */
@Composable
private fun Reply(m: MessageDto, translation: Translation?, onTranslate: (() -> Unit)?, onSpeak: () -> Unit, onWord: (String) -> Unit) {
    val marks = remember(m) { glossesIn(m.content, m.newVocabulary) }
    Column(Modifier.fillMaxWidth().padding(end = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TutorSide {
            Row {
                TappableLine(
                    AnnotatedString(m.content),
                    TaleType.study.copy(localeList = LocalLanguage.current.locale),
                    onWord,
                    Modifier.weight(1f, fill = false),
                    marks,
                )
                IconButton(onClick = onSpeak, modifier = Modifier.offset(x = 10.dp, y = (-6).dp).size(40.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.learn_chat_say_it), modifier = Modifier.size(20.dp), tint = LocalCandy.current.accentText)
                }
            }
            translation?.text?.takeIf { translation.shown }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            if (onTranslate != null) {
                val label = when {
                    translation == null -> R.string.learn_chat_translate
                    translation.failed -> R.string.learn_chat_translate_failed
                    translation.text == null -> R.string.learn_chat_translating
                    translation.shown -> R.string.learn_chat_translate_hide
                    else -> R.string.learn_chat_translate
                }
                TextButton(onClick = onTranslate, enabled = translation == null || translation.failed || translation.text != null, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.offset(x = (-12).dp)) {
                    Text(stringResource(label), color = LocalCandy.current.accentText)
                }
            }
        }
        if (m.cardsAdded.isNotEmpty()) CardsAdded(m.cardsAdded)
    }
}
