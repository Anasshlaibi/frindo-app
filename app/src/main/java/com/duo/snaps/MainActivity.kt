package com.duo.snaps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.duo.snaps.ui.AppRoot
import com.duo.snaps.ui.theme.DuoTheme

class MainActivity : ComponentActivity() {
    private val pendingPost = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingPost.value = intent.getStringExtra(EXTRA_POST_ID)
        setContent {
            DuoTheme { AppRoot(pendingPost.value) { pendingPost.value = null } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_POST_ID)?.let { pendingPost.value = it }
    }

    companion object { const val EXTRA_POST_ID = "postId" }
}
