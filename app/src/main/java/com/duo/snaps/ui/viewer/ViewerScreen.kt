package com.duo.snaps.ui.viewer

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.duo.snaps.data.MediaPost
import com.duo.snaps.data.Repository
import com.duo.snaps.data.ViewRule
import com.duo.snaps.data.isPermanent
import com.duo.snaps.data.isVideo
import com.duo.snaps.data.viewRule
import com.duo.snaps.ui.components.VideoPlayer
import com.duo.snaps.ui.theme.MonoFontFamily
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.random.Random

sealed interface ViewerState {
    data object Loading : ViewerState
    data object Unavailable : ViewerState
    data class Ready(val post: MediaPost) : ViewerState
}

class ViewerViewModel(
    private val repo: Repository,
    val me: String,
    private val spaceId: String,
    postId: String,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewerState>(ViewerState.Loading)
    val state: StateFlow<ViewerState> = _state.asStateFlow()

    private var current: MediaPost? = null
    private var finished = false

    init {
        viewModelScope.launch {
            val post = repo.beginView(spaceId, postId).getOrNull()
            current = post
            _state.value = if (post == null) ViewerState.Unavailable else ViewerState.Ready(post)
        }
    }

    /** Idempotent. Runs on the app-wide scope so storage deletion still completes after this screen closes. */
    fun finish() {
        if (finished) return
        finished = true
        val post = current ?: return
        repo.appScope.launch { repo.finishView(spaceId, post) }
    }

    fun react(emoji: String, onBonus: () -> Unit) {
        val post = current ?: return
        viewModelScope.launch {
            if (repo.react(spaceId, post, emoji).getOrDefault(false)) {
                onBonus()
            }
        }
    }
}

private data class FloatingEmojiItem(val id: Long, val emoji: String, val startDp: Int)

@Composable
fun ViewerScreen(vm: ViewerViewModel, onClose: () -> Unit) {
    val activity = LocalContext.current as Activity
    val state by vm.state.collectAsStateWithLifecycle()

    // Block screenshots / screen recording immediately; lifted again only for permanent media.
    DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            vm.finish()
        }
    }
    // Leaving the app mid-view finishes the view and triggers auto-deletion if no views remain.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when (val s = state) {
            ViewerState.Loading -> CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.Center),
            )
            ViewerState.Unavailable -> Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("This snap has disappeared", color = Color.White, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(14.dp))
                Button(onClick = onClose, modifier = Modifier.testTag("viewer_unavailable_back_button")) {
                    Text("Back to feed")
                }
            }
            is ViewerState.Ready -> {
                LaunchedEffect(s.post.rule) {
                    if (s.post.isPermanent) {
                        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
                ViewerContent(
                    post = s.post,
                    me = vm.me,
                    onClose = onClose,
                    onReact = { emoji, onBonus -> vm.react(emoji, onBonus) },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.ViewerContent(
    post: MediaPost,
    me: String,
    onClose: () -> Unit,
    onReact: (String, () -> Unit) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val timed = post.viewRule() == ViewRule.TIMED
    var ready by remember { mutableStateOf(false) }
    val progress = remember { Animatable(1f) }
    var showBonusToast by remember { mutableStateOf(false) }

    LaunchedEffect(showBonusToast) {
        if (showBonusToast) {
            delay(2200)
            showBonusToast = false
        }
    }

    // Countdown starts once the image or video is actually rendered on screen.
    LaunchedEffect(ready) {
        if (ready && timed) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = post.timedSeconds.coerceAtLeast(1) * 1000, easing = LinearEasing),
            )
            onClose()
        }
    }

    if (post.isVideo) {
        VideoPlayer(url = post.mediaUrl, loop = timed, modifier = Modifier.fillMaxSize(), onReady = { ready = true })
    } else {
        AsyncImage(
            model = post.mediaUrl,
            contentDescription = "Shared photo snap",
            contentScale = ContentScale.Fit,
            onSuccess = { ready = true },
            modifier = Modifier.fillMaxSize(),
        )
    }

    // Top controls: Close + privacy / remaining views pill + circular timer
    Row(
        modifier = Modifier
            .align(Alignment.TopStart)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .testTag("viewer_close_button"),
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close viewer", tint = Color.White)
        }

        if (!post.isPermanent) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.5f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Security, contentDescription = "Screenshot protected", tint = Color.White, modifier = Modifier.size(15.dp))
                    Text(
                        text = when {
                            timed -> "Timed • ${post.timedSeconds}s"
                            post.viewsRemaining > 0 -> "${post.viewsRemaining} view left after this"
                            else -> "Final view"
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }

    if (timed) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(16.dp)
                .size(58.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 5.dp.toPx()
                drawCircle(Color.White.copy(alpha = 0.25f), style = Stroke(stroke))
                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.value,
                    useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            Text(
                text = "${ceil(progress.value * post.timedSeconds).toInt()}",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
    }

    // Bonus star celebration pill
    AnimatedVisibility(
        visible = showBonusToast,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 74.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondary,
        ) {
            Text(
                text = "+1 ⭐ Fast Reaction Bonus!",
                color = MaterialTheme.colorScheme.onSecondary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    // Floating live emoji reactions
    val floating = remember { mutableStateListOf<FloatingEmojiItem>() }
    Box(Modifier.fillMaxSize()) {
        floating.forEach { item ->
            key(item.id) {
                FloatingEmoji(item) { floating.remove(item) }
            }
        }
    }

    if (post.senderUid != me) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf("❤️", "😂", "🔥", "😍").forEachIndexed { index, emoji ->
                EmojiButton(
                    emoji = emoji,
                    tag = "react_emoji_$index",
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        repeat(3) { i ->
                            floating.add(FloatingEmojiItem(System.nanoTime() + i, emoji, Random.nextInt(24, 260)))
                        }
                        onReact(emoji) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            showBonusToast = true
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun EmojiButton(emoji: String, tag: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 1.38f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy),
        label = "emoji_scale",
    )
    Box(
        modifier = Modifier
            .size(48.dp)
            .scale(scale)
            .semantics { contentDescription = "React with $emoji" }
            .testTag(tag)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = emoji, fontSize = 28.sp)
    }
}

@Composable
private fun BoxScope.FloatingEmoji(item: FloatingEmojiItem, onDone: () -> Unit) {
    val y = remember { Animatable(0f) }
    val alpha = remember { Animatable(1f) }
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { y.animateTo(-520f, tween(1700)) }
            launch { alpha.animateTo(0f, tween(1700)) }
        }
        onDone()
    }
    Text(
        text = item.emoji,
        fontSize = 38.sp,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = item.startDp.dp, bottom = 120.dp)
            .offset { IntOffset(0, with(density) { y.value.dp.roundToPx() }) }
            .alpha(alpha.value),
    )
}
