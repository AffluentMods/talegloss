package com.talegloss.app.ui.learn

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.talegloss.app.ui.theme.LocalCandy

/** Something on the phone needs changing: what, and the ways on from here. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HelpNote(message: String, actions: List<Pair<String, () -> Unit>>, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    Surface(color = candy.accentTint, contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(18.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp)) {
            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            FlowRow(Modifier.offset(x = (-12).dp)) {
                actions.forEach { (label, run) -> TextButton(onClick = run) { Text(label, color = candy.accentText) } }
            }
        }
    }
}

/** This app's page in the phone's settings, where the microphone can be allowed again. */
internal fun Context.openAppSettings() {
    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}

/** Where voices are downloaded, or the phone's voice settings if it has no such screen. */
internal fun Context.openVoiceSettings() {
    if (!open(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))) open(Intent("com.android.settings.TTS_SETTINGS"))
}

private fun Context.open(intent: Intent): Boolean = runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
