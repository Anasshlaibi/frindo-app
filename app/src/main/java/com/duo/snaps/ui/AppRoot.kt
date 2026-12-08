package com.duo.snaps.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.duo.snaps.ui.onboarding.SessionState
import com.duo.snaps.ui.onboarding.SessionViewModel
import com.duo.snaps.ui.onboarding.SignInScreen
import com.duo.snaps.ui.onboarding.SpaceScreen
import com.duo.snaps.ui.viewer.ViewerScreen
import com.duo.snaps.ui.viewer.ViewerViewModel

@Composable
fun AppRoot(pendingPostId: String?, consumePost: () -> Unit) {
    val session: SessionViewModel = viewModel(factory = viewModelFactory { initializer { SessionViewModel(Graph.repo) } })
    val state by session.state.collectAsState()
    when (val s = state) {
        SessionState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        SessionState.SignedOut -> SignInScreen(session)
        SessionState.NoSpace -> SpaceScreen(session)
        is SessionState.InSpace -> MainNav(s.spaceId, pendingPostId, consumePost)
    }
}

@Composable
private fun MainNav(spaceId: String, pendingPostId: String?, consumePost: () -> Unit) {
    val nav = rememberNavController()
    val activity = LocalContext.current as ComponentActivity
    // Shared between the camera and preview/send screens.
    val compose: ComposeViewModel = viewModel(activity, factory = viewModelFactory { initializer { ComposeViewModel(Graph.repo) } })

    // Deep link from a push notification or the home-screen widget.
    LaunchedEffect(pendingPostId) {
        pendingPostId?.let { nav.navigate("viewer/$it") { launchSingleTop = true }; consumePost() }
    }

    NavHost(nav, startDestination = "home") {
        composable("home") {
            val vm: HomeViewModel = viewModel(key = spaceId, factory = viewModelFactory { initializer { HomeViewModel(Graph.repo, spaceId) } })
            HomeScreen(vm, onOpenCamera = { nav.navigate("camera") }, onOpenPost = { nav.navigate("viewer/$it") })
        }
        composable("camera") {
            CameraScreen(
                onCaptured = { uri, isVideo -> compose.setDraft(uri, isVideo); nav.navigate("preview") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("preview") {
            PreviewSendScreen(compose, spaceId, onDone = { nav.popBackStack("home", false) }, onBack = { nav.popBackStack() })
        }
        composable("viewer/{postId}") { entry ->
            val postId = entry.arguments?.getString("postId").orEmpty()
            val vm: ViewerViewModel = viewModel(key = postId, factory = viewModelFactory { initializer { ViewerViewModel(Graph.repo, spaceId, postId) } })
            ViewerScreen(vm, onClose = { nav.popBackStack() })
        }
    }
}
