package com.duo.snaps.ui.home

import android.Manifest
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.duo.snaps.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime

data class HomeState(
    val space: Space?, val stats: List<UserStats>, val posts: List<MediaPost>,
    val vault: List<MediaPost>, val todayPosters: Set<String>,
)

class HomeViewModel(private val repo: Repository, val spaceId: String) : ViewModel() {
    val me = repo.uid.orEmpty()
    private val sweeping = mutableSetOf<String>()

    val state: StateFlow<HomeState?> = combine(
        repo.observeSpace(spaceId), repo.observeStats(spaceId), repo.observePosts(spaceId),
        repo.observeVault(spaceId), repo.observeToday(spaceId),
    ) { s, st, p, v, t -> HomeState(s, st, p, v, t) }
        .onEach { sweep(it.posts); repo.refreshWidget() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init { repo.refreshToken() }

    /** Safety net: if the app died mid-view, expire posts whose last view finished >2 min ago. */
    private fun sweep(posts: List<MediaPost>) {
        val now = System.currentTimeMillis()
        posts.filter {
            !it.expired && !it.isPermanent && it.viewsRemaining <= 0 &&
                (it.lastViewedAt?.toDate()?.time ?: Long.MAX_VALUE) < now - 120_000
        }.forEach { p ->
            if (sweeping.add(p.id)) repo.appScope.launch { runCatching { repo.expirePost(spaceId, p) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: HomeViewModel, onOpenCamera: () -> Unit, onOpenPost: (String) -> Unit) {
    val state by vm.state.collectAsState()
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current

    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) }

    var weekly by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }
    val s = state
    val myStats = s?.stats?.firstOrNull { it.uid == vm.me }
    val partnerStats = s?.stats?.firstOrNull { it.uid != vm.me }
    val partnerName = partnerStats?.displayName ?: "Partner"
    val full = s?.space?.isFull == true

    // Haptic + spring bump whenever MY star count goes up.
    var prevStars by remember { mutableStateOf<Long?>(null) }
    var bump by remember { mutableStateOf(false) }
    val myAll = myStats?.allTime ?: 0
    LaunchedEffect(myAll) {
        val p = prevStars
        if (p != null && myAll > p) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); bump = true; delay(250); bump = false }
        prevStars = myAll
    }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (full) onOpenCamera() },
                containerColor = if (full) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                icon = { Icon(Icons.Default.CameraAlt, null) },
                text = { Text(if (full) "Snap" else "Waiting for partner") },
            )
        },
    ) { pad ->
        if (s == null) { Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { CircularProgressIndicator() }; return@Scaffold }
        Column(Modifier.fillMaxSize().padding(pad).systemBarsPadding().padding(horizontal = 16.dp)) {
            if (!full) InviteBanner(s.space?.id.orEmpty()) {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "Join my private Duo space 📸 Code: ${s.space?.id}")
                }, "Share code"))
            }
            Scoreboard(
                meName = "You", partnerName = partnerName,
                meStars = myStats.stars(weekly), partnerStars = partnerStats.stars(weekly),
                weekly = weekly, onToggle = { weekly = it }, bump = bump,
            )
            Spacer(Modifier.height(10.dp))
            StreakCard(s.space, s.todayPosters, vm.me, partnerName)
            Spacer(Modifier.height(8.dp))
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Feed") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Memory Vault 💾") })
            }
            if (tab == 0) {
                LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (s.posts.isEmpty()) item { Text("Nothing yet — send the first snap!", Modifier.padding(24.dp)) }
                    items(s.posts, key = { it.id }) { PostCard(it, vm.me, partnerName, onOpenPost, Modifier.animateItem()) }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            } else {
                LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(s.vault, key = { it.id }) { p ->
                        Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.medium).clickable { onOpenPost(p.id) }) {
                            AsyncImage(p.mediaUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (p.isVideo) Icon(Icons.Default.PlayCircle, null, Modifier.align(Alignment.Center).size(32.dp), tint = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteBanner(code: String, onShare: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Waiting for your person…", style = MaterialTheme.typography.labelLarge)
                Text(code, fontSize = 32.sp, letterSpacing = 6.sp, style = MaterialTheme.typography.headlineMedium)
            }
            IconButton(onShare) { Icon(Icons.Default.Share, "Share code") }
        }
    }
}

@Composable
private fun Scoreboard(
    meName: String, partnerName: String, meStars: Long, partnerStars: Long,
    weekly: Boolean, onToggle: (Boolean) -> Unit, bump: Boolean,
) {
    val scale by animateFloatAsState(if (bump) 1.35f else 1f, spring(Spring.DampingRatioHighBouncy, Spring.StiffnessMedium), label = "bump")
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(weekly, { onToggle(true) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("This Week") }
                SegmentedButton(!weekly, { onToggle(false) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("All-Time") }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Player(meName, meStars, crown = meStars > partnerStars, Modifier.weight(1f).scale(scale))
                Text("VS", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Player(partnerName, partnerStars, crown = partnerStars > meStars, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Player(name: String, stars: Long, crown: Boolean, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (crown) "👑" else " ", fontSize = 22.sp)
        Text("⭐ $stars", fontSize = 30.sp, style = MaterialTheme.typography.headlineMedium)
        Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun StreakCard(space: Space?, todayPosters: Set<String>, me: String, partnerName: String) {
    val today = java.time.LocalDate.now().toString()
    val yesterday = java.time.LocalDate.now().minusDays(1).toString()
    val streak = if (space != null && (space.lastStreakDate == today || space.lastStreakDate == yesterday)) space.streak else 0
    val bothPosted = space?.lastStreakDate == today
    val iPosted = me in todayPosters
    val partnerPosted = todayPosters.any { it != me }

    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = LocalDateTime.now() } }
    val left = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay())
    val warn = space?.isFull == true && !bothPosted && left.toHours() < 6

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocalFireDepartment, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(8.dp))
            Text("$streak", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(if (streak == 1) "day streak" else "day streak", style = MaterialTheme.typography.labelLarge)
                val msg = when {
                    bothPosted -> "Both posted today ✅"
                    warn -> {
                        val who = if (!iPosted) "You still need" else if (!partnerPosted) "$partnerName still needs" else "Someone still needs"
                        "⏳ ${left.toHours()}h ${left.toMinutesPart()}m left — $who to post!"
                    }
                    iPosted -> "Waiting for $partnerName today"
                    else -> "Post today to keep it alive"
                }
                Text(msg, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PostCard(post: MediaPost, me: String, partnerName: String, onOpen: (String) -> Unit, modifier: Modifier) {
    val mine = post.senderUid == me
    val canOpen = !post.expired && (if (mine) post.isPermanent else post.isPermanent || post.viewsRemaining > 0)
    val rule = when (post.viewRule()) {
        ViewRule.ONCE -> "View once"
        ViewRule.TWICE -> "View twice"
        ViewRule.TIMED -> "${post.timedSeconds}s timed"
        ViewRule.PERMANENT -> "Saved to vault 💾"
    }
    val status = when {
        post.expired -> "Expired ✨"
        mine && post.isPermanent -> "Saved forever"
        mine -> if (post.lastViewedAt == null) "Delivered • not opened yet" else "Opened 👀"
        else -> "Tap to open"
    }
    val reaction = post.reactions.filterKeys { it != post.senderUid }.values.firstOrNull()
    Card(modifier.fillMaxWidth().clickable(enabled = canOpen) { onOpen(post.id) }, shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(if (post.expired) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f) else MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (post.isVideo) "🎬" else "📸", fontSize = 28.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (mine) "You" else partnerName, style = MaterialTheme.typography.titleSmall)
                Text("$rule • $status", style = MaterialTheme.typography.bodySmall)
            }
            if (reaction != null) Text(reaction, fontSize = 24.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                post.createdAt?.let { DateUtils.getRelativeTimeSpanString(it.toDate().time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() } ?: "just now",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
