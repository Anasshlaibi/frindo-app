package com.duo.snaps.ui.viewer

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.duo.snaps.data.*
import com.duo.snaps.ui.components.VideoPlayer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.random.Random

sealed interface ViewerState {
    data object Loading : ViewerState
    data object Unavailable : ViewerState
    data class Ready(val post: MediaPost) : ViewerState
}

class ViewerViewModel(private val repo: Repository, private val spaceId: String, postId: String) : ViewModel() {
    val me = repo.uid.orEmpty()
    private val _state = MutableStateFlow<ViewerState>(ViewerState.Loading)
    val state: StateFlow<ViewerState> = _state
    private var current: MediaPost? = null
    private var finished = false

    init {
        viewModelScope.launch {
            val p = runCatching { repo.beginView(spaceId, postId) }.getOrNull()   // consumes one view
            current = p
            _state.value = if (p == null) ViewerState.Unavailable else ViewerState.Ready(p)
        }
    }

    /** Idempotent. Runs on the app-wide scope so deletion still completes after this screen is gone. */
    fun finish() {
        if (finished) return
        finished = true
        val p = current ?: return
        repo.appScope.launch { runCatching { repo.finishView(spaceId, p) } }
    }

    fun react(emoji: String, onBonus: () -> Unit) {
        val p = current ?: return
        viewModelScope.launch { if (runCatching { repo.react(spaceId, p, emoji) }.getOrDefault(false)) onBonus() }
    }
}

private data class Floating(val id: Long, val emoji: String, val startDp: Int)

@Composable
fun ViewerScreen(vm: ViewerViewModel, onClose: () -> Unit) {
    val activity = LocalContext.current as Activity
    val state by vm.state.collectAsState()

    // Block screenshots / screen recording immediately; lifted again only for permanent media.
    DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE); vm.finish() }
    }
    // Leaving the app mid-view counts as the view being over.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onClose() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val s = state) {
            ViewerState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            ViewerState.Unavailable -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("This one's gone ✨", color = Color.White, fontSize = 22.sp)
                Spacer(Modifier.height(12.dp))
                Button(onClose) { Text("Back") }
            }
            is ViewerState.Ready -> {
                LaunchedEffect(s.post.rule) {
                    if (s.post.isPermanent) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                ViewerContent(s.post, vm.me, onClose) { emoji, onBonus -> vm.react(emoji, onBonus) }
            }
        }
    }
}

@Composable
private fun BoxScope.ViewerContent(post: MediaPost, me: String, onClose: () -> Unit, react: (String, () -> Unit) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val timed = post.rule == ViewRule.TIMED.name
    var ready by remember { mutableStateOf(false) }
    val progress = remember { Animatable(1f) }

    // Timer starts only once the media is actually on screen, then auto-closes (and expires).
    LaunchedEffect(ready) {
        if (ready && timed) { progress.animateTo(0f, tween(post.timedSeconds * 1000, easing = LinearEasing)); onClose() }
    }

    if (post.isVideo) VideoPlayer(post.mediaUrl, loop = timed, modifier = Modifier.fillMaxSize(), onReady = { ready = true })
    else AsyncImage(post.mediaUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { ready = true })

    IconButton(onClose, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)) {
        Icon(Icons.Default.Close, "Close", tint = Color.White)
    }

    if (timed) {
        Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp).size(56.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 6.dp.toPx()
                drawCircle(Color.White.copy(alpha = .25f), style = Stroke(w))
                drawArc(Color.White, -90f, 360f * progress.value, false, Offset(w / 2, w / 2),
                    Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
            }
            Text("${ceil(progress.value * post.timedSeconds).toInt()}", color = Color.White, fontSize = 20.sp)
        }
    }

    // ----- live emoji reactions -----
    val floating = remember { mutableStateListOf<Floating>() }
    Box(Modifier.fillMaxSize()) {
        floating.forEach { f -> key(f.id) { FloatingEmoji(f) { floating.remove(f) } } }
    }
    if (post.senderUid != me) {
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp)
                .clip(CircleShape).background(Color.Black.copy(alpha = .45f)).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("❤️", "😂", "🔥", "😍").forEach { e ->
                EmojiButton(e) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    repeat(3) { floating.add(Floating(System.nanoTime() + it, e, Random.nextInt(16, 260))) }
                    react(e) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) } // bonus star earned
                }
            }
        }
    }
}

@Composable
private fun EmojiButton(emoji: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 1.4f else 1f, spring(Spring.DampingRatioMediumBouncy), label = "emoji")
    Text(emoji, fontSize = 32.sp, modifier = Modifier.scale(scale).clickable(src, null, onClick = onClick).padding(6.dp))
}

@Composable
private fun BoxScope.FloatingEmoji(f: Floating, onDone: () -> Unit) {
    val y = remember { Animatable(0f) }
    val a = remember { Animatable(1f) }
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { y.animateTo(-520f, tween(1700)) }
            launch { a.animateTo(0f, tween(1700)) }
        }
        onDone()
    }
    Text(
        f.emoji, fontSize = 40.sp,
        modifier = Modifier.align(Alignment.BottomStart).padding(start = f.startDp.dp, bottom = 120.dp)
            .offset { IntOffset(0, with(density) { y.value.dp.roundToPx() }) }.alpha(a.value),
    )
}
