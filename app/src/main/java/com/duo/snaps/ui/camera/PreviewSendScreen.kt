package com.duo.snaps.ui.camera

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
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

    var draft by mutableStateOf<Draft?>(null)
        private set
    var rule by mutableStateOf(ViewRule.ONCE)
    var timedSeconds by mutableIntStateOf(5)
    var stage by mutableStateOf<String?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun setDraft(uri: Uri, isVideo: Boolean) {
        draft = Draft(uri, isVideo)
        stage = null
        progress = 0f
        error = null
    }

    fun send(spaceId: String, onSent: () -> Unit) {
        val d = draft ?: return
        if (stage != null) return
        viewModelScope.launch {
            error = null
            stage = "Preparing…"
            repo.sendMedia(
                spaceId = spaceId,
                source = d.uri,
                isVideo = d.isVideo,
                rule = rule,
                timedSeconds = timedSeconds,
                onStage = { stage = it },
                onProgress = { progress = it },
            ).onSuccess {
                draft = null
                stage = null
                onSent()
            }.onFailure { err ->
                error = err.localizedMessage ?: "Upload failed. Please try again."
                stage = null
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreviewSendScreen(
    vm: ComposeViewModel,
    spaceId: String,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val draft = vm.draft ?: run {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val haptics = LocalHapticFeedback.current
    val sending = vm.stage != null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (draft.isVideo) {
            VideoPlayer(url = draft.uri.toString(), loop = true, modifier = Modifier.fillMaxSize())
        } else {
            AsyncImage(
                model = draft.uri,
                contentDescription = "Captured snap preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        IconButton(
            onClick = onBack,
            enabled = !sending,
            modifier = Modifier
                .statusBarsPadding()
                .padding(12.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .testTag("preview_back_button"),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 600.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Text("Choose viewing rule", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (vm.rule) {
                        ViewRule.ONCE -> "Disappears & deletes from cloud right after 1 view."
                        ViewRule.TWICE -> "Partner can open it twice before auto-deletion."
                        ViewRule.TIMED -> "Auto-closes & deletes after ${vm.timedSeconds} seconds."
                        ViewRule.PERMANENT -> "Saved forever in your shared Memory Vault."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RuleChip("View once", Icons.Default.Visibility, vm.rule == ViewRule.ONCE, !sending, "rule_once") {
                        vm.rule = ViewRule.ONCE
                    }
                    RuleChip("View twice", Icons.Default.Visibility, vm.rule == ViewRule.TWICE, !sending, "rule_twice") {
                        vm.rule = ViewRule.TWICE
                    }
                    RuleChip("Timed", Icons.Default.Timer, vm.rule == ViewRule.TIMED, !sending, "rule_timed") {
                        vm.rule = ViewRule.TIMED
                    }
                    RuleChip("Permanent", Icons.Default.PhotoLibrary, vm.rule == ViewRule.PERMANENT, !sending, "rule_permanent") {
                        vm.rule = ViewRule.PERMANENT
                    }
                }

                if (vm.rule == ViewRule.TIMED) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 3, 5, 10).forEach { seconds ->
                            FilterChip(
                                selected = vm.timedSeconds == seconds,
                                onClick = { vm.timedSeconds = seconds },
                                enabled = !sending,
                                label = { Text("${seconds}s") },
                                modifier = Modifier.testTag("timed_${seconds}s_chip"),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                vm.error?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (sending) {
                    Text(vm.stage.orEmpty(), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    if (vm.stage == "Uploading…") {
                        LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    Button(
                        onClick = {
                            vm.send(spaceId) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDone()
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("send_snap_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Send Snap  (+1 ⭐)")
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        label = { Text(label) },
        modifier = Modifier.testTag(tag),
    )
}
