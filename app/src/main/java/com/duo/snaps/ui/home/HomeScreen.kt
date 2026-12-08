package com.duo.snaps.ui.home

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.duo.snaps.R
import com.duo.snaps.data.MediaPost
import com.duo.snaps.data.Repository
import com.duo.snaps.data.Space
import com.duo.snaps.data.UserStats
import com.duo.snaps.data.ViewRule
import com.duo.snaps.data.isPermanent
import com.duo.snaps.data.isVideo
import com.duo.snaps.data.stars
import com.duo.snaps.data.unwrapFirestoreError
import com.duo.snaps.data.viewRule
import com.duo.snaps.ui.theme.MonoFontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

data class HomeData(
    val space: Space?,
    val stats: List<UserStats>,
    val posts: List<MediaPost>,
    val vault: List<MediaPost>,
    val todayPosters: Set<String>,
)

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Success(val data: HomeData) : HomeUiState
    data class Error(val message: String) : HomeUiState
}

class HomeViewModel(
    private val repo: Repository,
    val me: String,
    val spaceId: String,
) : ViewModel() {

    private val sweeping = mutableSetOf<String>()

    val uiState: StateFlow<HomeUiState> = combine(
        repo.observeSpace(spaceId),
        repo.observeStats(spaceId),
        repo.observePosts(spaceId),
        repo.observeVault(spaceId),
        repo.observeToday(spaceId),
    ) { space, stats, posts, vault, todayPosters ->
        HomeData(space, stats, posts, vault, todayPosters)
    }
        .onEach { data ->
            sweep(data.posts)
            repo.refreshWidget()
        }
        .map<HomeData, HomeUiState> { HomeUiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing home space $spaceId", root)
            emit(HomeUiState.Error(root.localizedMessage ?: "Couldn't load your space."))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), HomeUiState.Loading)

    init {
        repo.refreshToken()
    }

    /** Safety net: if the app died mid-view, expire posts whose last view finished >2 min ago. */
    private fun sweep(posts: List<MediaPost>) {
        val now = System.currentTimeMillis()
        posts.filter {
            !it.expired && !it.isPermanent && it.viewsRemaining <= 0 &&
                (it.lastViewedAt?.toDate()?.time ?: Long.MAX_VALUE) < now - 120_000L
        }.forEach { post ->
            if (sweeping.add(post.id)) {
                repo.appScope.launch { repo.expirePost(spaceId, post) }
            }
        }
    }

    private companion object {
        const val TAG = "HomeViewModel"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenCamera: () -> Unit,
    onOpenPost: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var weekly by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }

    val homeData = (uiState as? HomeUiState.Success)?.data
    val myStats = homeData?.stats?.firstOrNull { it.uid == vm.me }
    val partnerStats = homeData?.stats?.firstOrNull { it.uid != vm.me }
    val partnerName = partnerStats?.displayName?.ifBlank { "Partner" } ?: "Partner"
    val isFull = homeData?.space?.isFull == true

    // Haptic + spring bump whenever MY star count goes up.
    var prevStars by remember { mutableStateOf<Long?>(null) }
    var bump by remember { mutableStateOf(false) }
    val myAllTime = myStats?.allTime ?: 0L
    LaunchedEffect(myAllTime) {
        val previous = prevStars
        if (previous != null && myAllTime > previous) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            bump = true
            delay(280)
            bump = false
        }
        prevStars = myAllTime
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = if (isFull) "Space locked for two" else "Waiting for partner",
                                    tint = if (isFull) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = vm.spaceId,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = MonoFontFamily,
                                        letterSpacing = 1.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onSignOut,
                        modifier = Modifier.testTag("home_sign_out_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = stringResource(R.string.sign_out),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (isFull) {
                        onOpenCamera()
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("Share your invite code (${vm.spaceId}) so your partner can join first!")
                        }
                    }
                },
                containerColor = if (isFull) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (isFull) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                icon = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                text = { Text(if (isFull) stringResource(R.string.snap_fab) else "Waiting…") },
                modifier = Modifier.testTag("snap_fab_button"),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (val current = uiState) {
                HomeUiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is HomeUiState.Error -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = current.message,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                is HomeUiState.Success -> {
                    val data = current.data
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 600.dp)
                            .padding(horizontal = 16.dp),
                    ) {
                        if (!isFull) {
                            InviteBanner(
                                code = data.space?.id.orEmpty().ifBlank { vm.spaceId },
                                onCopy = { code ->
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Duo Invite Code", code))
                                    scope.launch { snackbarHostState.showSnackbar("Invite code $code copied!") }
                                },
                                onShare = { code ->
                                    ctx.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(
                                                    Intent.EXTRA_TEXT,
                                                    "Join my private Duo space! Invite code: $code",
                                                )
                                            },
                                            ctx.getString(R.string.share_code),
                                        )
                                    )
                                },
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        ScoreboardCard(
                            meName = myStats?.displayName?.ifBlank { "You" } ?: "You",
                            partnerName = partnerName,
                            meStars = myStats.stars(weekly),
                            partnerStars = partnerStats.stars(weekly),
                            weekly = weekly,
                            onToggle = { weekly = it },
                            bump = bump,
                        )

                        Spacer(Modifier.height(10.dp))

                        StreakCard(
                            space = data.space,
                            todayPosters = data.todayPosters,
                            me = vm.me,
                            partnerName = partnerName,
                        )

                        Spacer(Modifier.height(10.dp))

                        PrimaryTabRow(
                            selectedTabIndex = tab,
                            containerColor = MaterialTheme.colorScheme.background,
                        ) {
                            Tab(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                text = { Text(stringResource(R.string.tab_feed)) },
                                modifier = Modifier.testTag("tab_feed"),
                            )
                            Tab(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                text = { Text("${stringResource(R.string.tab_vault)} (${data.vault.size})") },
                                modifier = Modifier.testTag("tab_vault"),
                            )
                        }

                        if (tab == 0) {
                            LazyColumn(
                                contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (data.posts.isEmpty()) {
                                    item { EmptyFeedState(isFull = isFull) }
                                } else {
                                    items(data.posts, key = { it.id }) { post ->
                                        PostCard(
                                            post = post,
                                            me = vm.me,
                                            partnerName = partnerName,
                                            onOpen = onOpenPost,
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                            }
                        } else {
                            if (data.vault.isEmpty()) {
                                EmptyVaultState()
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(3),
                                    contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(data.vault, key = { it.id }) { post ->
                                        Box(
                                            modifier = Modifier
                                                .aspectRatio(1f)
                                                .clip(MaterialTheme.shapes.small)
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                                .clickable { onOpenPost(post.id) }
                                                .testTag("vault_item_${post.id}"),
                                        ) {
                                            AsyncImage(
                                                model = post.mediaUrl,
                                                contentDescription = if (post.isVideo) "Saved video memory" else "Saved photo memory",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            if (post.isVideo) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayCircle,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier
                                                        .align(Alignment.Center)
                                                        .size(36.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteBanner(
    code: String,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.waiting_for_partner),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = code,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = MonoFontFamily,
                        letterSpacing = 5.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            IconButton(
                onClick = { onCopy(code) },
                modifier = Modifier.testTag("copy_invite_code_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource(R.string.copy_code),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            IconButton(
                onClick = { onShare(code) },
                modifier = Modifier.testTag("share_invite_code_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = stringResource(R.string.share_code),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScoreboardCard(
    meName: String,
    partnerName: String,
    meStars: Long,
    partnerStars: Long,
    weekly: Boolean,
    onToggle: (Boolean) -> Unit,
    bump: Boolean,
) {
    val scale by animateFloatAsState(
        targetValue = if (bump) 1.28f else 1f,
        animationSpec = spring(Spring.DampingRatioHighBouncy, Spring.StiffnessMedium),
        label = "star_bump",
    )
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.surfaceContainer,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        ),
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(gradient),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(
                    selected = weekly,
                    onClick = { onToggle(true) },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    modifier = Modifier.testTag("scoreboard_weekly_toggle"),
                ) {
                    Text(stringResource(R.string.this_week))
                }
                SegmentedButton(
                    selected = !weekly,
                    onClick = { onToggle(false) },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    modifier = Modifier.testTag("scoreboard_alltime_toggle"),
                ) {
                    Text(stringResource(R.string.all_time))
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerScoreColumn(
                    name = meName,
                    stars = meStars,
                    isLeader = meStars > partnerStars,
                    modifier = Modifier
                        .weight(1f)
                        .scale(scale),
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "VS",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
                PlayerScoreColumn(
                    name = partnerName,
                    stars = partnerStars,
                    isLeader = partnerStars > meStars,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PlayerScoreColumn(
    name: String,
    stars: Long,
    isLeader: Boolean,
    modifier: Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = if (isLeader) "👑" else " ", fontSize = 20.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "$stars",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StreakCard(
    space: Space?,
    todayPosters: Set<String>,
    me: String,
    partnerName: String,
) {
    val today = LocalDate.now().toString()
    val yesterday = LocalDate.now().minusDays(1).toString()
    val streak = if (space != null && (space.lastStreakDate == today || space.lastStreakDate == yesterday)) {
        space.streak
    } else {
        0
    }
    val bothPosted = space?.lastStreakDate == today
    val iPosted = me in todayPosters
    val partnerPosted = todayPosters.any { it != me }

    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }
    val left = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay())
    val warn = space?.isFull == true && !bothPosted && left.toHours() < 6

    val containerColor = if (warn) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (warn) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.LocalFireDepartment,
                        contentDescription = "Daily streak flame",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "$streak-day streak",
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                )
                val msg = when {
                    bothPosted -> "Both of you snapped today!"
                    warn -> {
                        val who = if (!iPosted) "You still need" else if (!partnerPosted) "$partnerName still needs" else "Someone still needs"
                        "${left.toHours()}h ${left.toMinutesPart()}m left — $who to snap!"
                    }
                    iPosted -> "Waiting for $partnerName to snap today"
                    else -> "Snap today to keep your flame alive"
                }
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DailyStatusPill("You", iPosted, contentColor)
                DailyStatusPill(partnerName.take(8), partnerPosted, contentColor)
            }
        }
    }
}

@Composable
private fun DailyStatusPill(label: String, done: Boolean, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint.copy(alpha = 0.8f))
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = if (done) "$label posted today" else "$label has not posted today",
            tint = if (done) MaterialTheme.colorScheme.primary else tint.copy(alpha = 0.45f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun PostCard(
    post: MediaPost,
    me: String,
    partnerName: String,
    onOpen: (String) -> Unit,
    modifier: Modifier,
) {
    val mine = post.senderUid == me
    val canOpen = !post.expired && (if (mine) post.isPermanent else post.isPermanent || post.viewsRemaining > 0)
    val ruleLabel = when (post.viewRule()) {
        ViewRule.ONCE -> "View once"
        ViewRule.TWICE -> "View twice (${post.viewsRemaining.coerceAtLeast(0)} left)"
        ViewRule.TIMED -> "${post.timedSeconds}s timed"
        ViewRule.PERMANENT -> "Saved to Vault"
    }
    val statusLabel = when {
        post.expired -> "Expired & deleted"
        mine && post.isPermanent -> "Saved forever"
        mine -> if (post.lastViewedAt == null) "Delivered" else "Opened"
        else -> "Tap to view"
    }
    val reaction = post.reactions.filterKeys { it != post.senderUid }.values.firstOrNull()
    val ruleIcon = when (post.viewRule()) {
        ViewRule.TIMED -> Icons.Default.Timer
        ViewRule.PERMANENT -> Icons.Default.PhotoLibrary
        else -> Icons.Default.Visibility
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (post.expired) {
                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f)
            } else if (!mine && canOpen) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = canOpen) { onOpen(post.id) }
            .testTag("post_card_${post.id}"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (post.expired) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (post.isVideo) Icons.Default.PlayCircle else ruleIcon,
                        contentDescription = if (post.isVideo) "Video snap" else "Photo snap",
                        tint = if (post.expired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    text = if (mine) "You" else partnerName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$ruleLabel • $statusLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (reaction != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                ) {
                    Text(
                        text = reaction,
                        fontSize = 20.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            Text(
                text = post.createdAt?.let {
                    DateUtils.getRelativeTimeSpanString(
                        it.toDate().time,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS,
                    ).toString()
                } ?: "just now",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyFeedState(isFull: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_feed_1796758229369),
            contentDescription = "Instant camera with two stars and a small flame",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth(0.65f)
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(24.dp)),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = if (isFull) "No snaps yet!" else "Invite your favorite person",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (isFull) {
                "Tap Snap below to send your first photo or short video and earn +1 star."
            } else {
                "Share your 6-character code above. Once they join, you can start snapping!"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyVaultState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Default.PhotoLibrary,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text("Your Memory Vault is empty", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Choose Permanent when sending a snap to keep favorite moments here forever.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
