package com.duo.snaps.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.duo.snaps.MainActivity
import com.duo.snaps.data.MediaPost
import com.duo.snaps.data.isPermanent
import com.duo.snaps.data.isVideo
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Shows the partner's latest ACTIVE (non-expired) photo.
 * Privacy default: a View-once/twice/timed photo would defeat FLAG_SECURE if it sat on the home screen,
 * so those show a "new snap waiting" card (tap opens it in-app). Flip the flag to show them anyway.
 */
private const val SHOW_EPHEMERAL_ON_WIDGET = false

private data class WidgetState(val label: String, val postId: String? = null, val bitmap: Bitmap? = null)

class PartnerWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = load(context)
        provideContent { GlanceTheme { Content(context, state) } }
    }

    private suspend fun load(ctx: Context): WidgetState = withContext(Dispatchers.IO) {
        runCatching {
            val me = FirebaseAuth.getInstance().currentUser?.uid ?: return@runCatching WidgetState("Open Duo to sign in")
            val db = FirebaseFirestore.getInstance()
            val spaceId = db.collection("users").document(me).get().await().getString("spaceId")
                ?: return@runCatching WidgetState("Pair up in Duo 💌")
            val posts = db.collection("spaces").document(spaceId).collection("posts")
                .orderBy("createdAt", Query.Direction.DESCENDING).limit(10).get().await()
                .toObjects(MediaPost::class.java)
            val latest = posts.firstOrNull {
                it.senderUid != me && !it.expired && (it.isPermanent || it.viewsRemaining > 0)
            } ?: return@runCatching WidgetState("No new snaps yet 💌")

            val showImage = !latest.isVideo && (latest.isPermanent || SHOW_EPHEMERAL_ON_WIDGET)
            if (!showImage) return@runCatching WidgetState(
                if (latest.isVideo) "New video waiting 🎬" else "New snap waiting 📸", latest.id
            )
            val result = ctx.imageLoader.execute(
                ImageRequest.Builder(ctx).data(latest.mediaUrl).size(720, 720).allowHardware(false).build()
            )
            WidgetState("From your person 💛", latest.id, (result as? SuccessResult)?.drawable?.toBitmap())
        }.getOrElse { WidgetState("Tap to open Duo") }
    }

    @Composable
    private fun Content(ctx: Context, s: WidgetState) {
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            s.postId?.let { putExtra(MainActivity.EXTRA_POST_ID, it); data = Uri.parse("duo://post/$it") }
        }
        Box(
            modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp)
                .background(GlanceTheme.colors.widgetBackground)
                .clickable(actionStartActivity(intent)),
            contentAlignment = Alignment.BottomStart,
        ) {
            if (s.bitmap != null) {
                Image(ImageProvider(s.bitmap), "Latest snap", GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Box(GlanceModifier.fillMaxSize().padding(12.dp),
                contentAlignment = if (s.bitmap != null) Alignment.BottomStart else Alignment.Center) {
                Text(
                    s.label,
                    style = TextStyle(
                        color = if (s.bitmap != null) ColorProvider(Color.White) else GlanceTheme.colors.onSurface,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    ),
                )
            }
        }
    }
}

class PartnerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PartnerWidget()
}
