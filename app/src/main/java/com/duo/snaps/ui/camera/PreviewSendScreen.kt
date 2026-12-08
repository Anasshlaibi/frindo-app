package com.duo.snaps.ui.camera

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.duo.snaps.data.Repository
import com.duo.snaps.data.ViewRule
import com.duo.snaps.ui.components.VideoPlayer
import kotlinx.coroutines.launch

class ComposeViewModel(private val repo: Repository) : ViewModel() {
    data class Draft(val uri: Uri, val isVideo: Boolean)

    var draft by mutableStateOf<Draft?>(null); private set
    var rule by mutableStateOf(ViewRule.ONCE)
    var timedSeconds by mutableIntStateOf(5)
    var stage by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(0f); private set
    var error by mutableStateOf<String?>(null); private set

    fun setDraft(uri: Uri, isVideo: Boolean) { draft = Draft(uri, isVideo); stage = null; error = null }

    fun send(spaceId: String, onSent: () -> Unit) {
        val d = draft ?: return
        if (stage != null) return
        viewModelScope.launch {
            error = null; stage = "Preparing…"
            runCatching {
                repo.sendMedia(spaceId, d.uri, d.isVideo, rule, timedSeconds, { stage = it }, { progress = it })
            }.onSuccess { draft = null; stage = null; onSent() }
                .onFailure { error = it.message ?: "Upload failed"; stage = null }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreviewSendScreen(vm: ComposeViewModel, spaceId: String, onDone: () -> Unit, onBack: () -> Unit) {
    val draft = vm.draft ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val haptics = LocalHapticFeedback.current
    val sending = vm.stage != null

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (draft.isVideo) VideoPlayer(draft.uri.toString(), loop = true, modifier = Modifier.fillMaxSize())
        else AsyncImage(draft.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)

        IconButton(onBack, Modifier.statusBarsPadding().padding(8.dp), enabled = !sending) {
            Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
        }

        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.navigationBarsPadding().padding(20.dp)) {
                Text("How should it be viewed?", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RuleChip("👁 View once", vm.rule == ViewRule.ONCE, !sending) { vm.rule = ViewRule.ONCE }
                    RuleChip("👁👁 View twice", vm.rule == ViewRule.TWICE, !sending) { vm.rule = ViewRule.TWICE }
                    RuleChip("⏱ Timed", vm.rule == ViewRule.TIMED, !sending) { vm.rule = ViewRule.TIMED }
                    RuleChip("💾 Permanent", vm.rule == ViewRule.PERMANENT, !sending) { vm.rule = ViewRule.PERMANENT }
                }
                if (vm.rule == ViewRule.TIMED) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 3, 5, 10).forEach { s -> RuleChip("${s}s", vm.timedSeconds == s, !sending) { vm.timedSeconds = s } }
                    }
                }
                Spacer(Modifier.height(16.dp))
                vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(8.dp)) }
                if (sending) {
                    Text(vm.stage.orEmpty())
                    Spacer(Modifier.height(6.dp))
                    if (vm.stage == "Uploading…") LinearProgressIndicator({ vm.progress }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Button(
                        onClick = { vm.send(spaceId) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onDone() } },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Icon(Icons.Default.Send, null); Spacer(Modifier.width(8.dp)); Text("Send  (+1 ⭐)") }
                }
            }
        }
    }
}

@Composable
private fun RuleChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, label = { Text(label) }, enabled = enabled)
}
