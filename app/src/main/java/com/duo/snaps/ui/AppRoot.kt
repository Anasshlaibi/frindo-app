package com.duo.snaps.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.duo.snaps.Graph
import com.duo.snaps.ui.camera.CameraScreen
import com.duo.snaps.ui.camera.ComposeViewModel
import com.duo.snaps.ui.camera.PreviewSendScreen
import com.duo.snaps.ui.home.HomeScreen
import com.duo.snaps.ui.home.HomeViewModel
import com.duo.snaps.ui.onboarding.SignInScreen
import com.duo.snaps.ui.onboarding.SpaceScreen
import com.duo.snaps.ui.onboarding.SpaceSessionState
import com.duo.snaps.ui.onboarding.SpaceSessionViewModel
import com.duo.snaps.ui.onboarding.signOut
import com.duo.snaps.ui.viewer.ViewerScreen
import com.duo.snaps.ui.viewer.ViewerViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

@Composable
fun AppRoot(pendingPostId: String?, consumePost: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth -> currentUser = auth.currentUser }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        SignInScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        val uid = user.uid
        val handleSignOut: () -> Unit = {
            signOut(credentialManager = credentialManager, scope = scope) {
                currentUser = null
            }
        }
        key(uid) {
            AuthenticatedRoot(
                currentUserId = uid,
                pendingPostId = pendingPostId,
                consumePost = consumePost,
                onSignOut = handleSignOut,
            )
        }
    }
}

@Composable
private fun AuthenticatedRoot(
    currentUserId: String,
    pendingPostId: String?,
    consumePost: () -> Unit,
    onSignOut: () -> Unit,
) {
    val session: SpaceSessionViewModel = viewModel(
        key = "session_$currentUserId",
        factory = viewModelFactory {
            initializer { SpaceSessionViewModel(Graph.repo, currentUserId) }
        },
    )
    val state by session.state.collectAsStateWithLifecycle()

    when (val s = state) {
        SpaceSessionState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator()
        }
        SpaceSessionState.NoSpace -> SpaceScreen(vm = session, onSignOut = onSignOut)
        is SpaceSessionState.Error -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = s.message,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onSignOut) { Text("Sign out") }
        }
        is SpaceSessionState.InSpace -> MainNav(
            currentUserId = currentUserId,
            spaceId = s.spaceId,
            pendingPostId = pendingPostId,
            consumePost = consumePost,
            onSignOut = onSignOut,
        )
    }
}

@Composable
private fun MainNav(
    currentUserId: String,
    spaceId: String,
    pendingPostId: String?,
    consumePost: () -> Unit,
    onSignOut: () -> Unit,
) {
    val nav = rememberNavController()
    val activity = LocalContext.current as ComponentActivity
    val compose: ComposeViewModel = viewModel(
        viewModelStoreOwner = activity,
        key = "compose_$currentUserId",
        factory = viewModelFactory { initializer { ComposeViewModel(Graph.repo) } },
    )

    LaunchedEffect(pendingPostId) {
        pendingPostId?.let {
            nav.navigate("viewer/$it") { launchSingleTop = true }
            consumePost()
        }
    }

    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            val vm: HomeViewModel = viewModel(
                key = "home_${currentUserId}_$spaceId",
                factory = viewModelFactory {
                    initializer { HomeViewModel(Graph.repo, currentUserId, spaceId) }
                },
            )
            HomeScreen(
                vm = vm,
                onOpenCamera = { nav.navigate("camera") },
                onOpenPost = { nav.navigate("viewer/$it") },
                onSignOut = onSignOut,
            )
        }
        composable("camera") {
            CameraScreen(
                onCaptured = { uri, isVideo ->
                    compose.setDraft(uri, isVideo)
                    nav.navigate("preview")
                },
                onBack = { nav.popBackStack() },
            )
        }
        composable("preview") {
            PreviewSendScreen(
                vm = compose,
                spaceId = spaceId,
                onDone = { nav.popBackStack("home", false) },
                onBack = { nav.popBackStack() },
            )
        }
        composable("viewer/{postId}") { entry ->
            val postId = entry.arguments?.getString("postId").orEmpty()
            val vm: ViewerViewModel = viewModel(
                key = "viewer_${currentUserId}_$postId",
                factory = viewModelFactory {
                    initializer { ViewerViewModel(Graph.repo, currentUserId, spaceId, postId) }
                },
            )
            ViewerScreen(vm = vm, onClose = { nav.popBackStack() })
        }
    }
}
