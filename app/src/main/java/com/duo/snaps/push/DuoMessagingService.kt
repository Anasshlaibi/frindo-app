package com.duo.snaps.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.duo.snaps.Graph
import com.duo.snaps.MainActivity
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class DuoMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) { Graph.repo.saveToken(token) }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        val postId = d["postId"]
        // Keep the home-screen widget fresh whenever something arrives.
        Graph.repo.refreshWidget()

        val nm = NotificationManagerCompat.from(this)
        if (!nm.areNotificationsEnabled()) return
        val channel = "duo_snaps"
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(channel, "Snaps & reactions", NotificationManager.IMPORTANCE_HIGH))

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (d["type"] == "post" && postId != null) {
                putExtra(MainActivity.EXTRA_POST_ID, postId)
                data = Uri.parse("duo://post/$postId")
            }
        }
        val pi = PendingIntent.getActivity(this, postId.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(d["title"] ?: "Duo")
            .setContentText(d["body"].orEmpty())
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(postId.hashCode(), n) }
    }
}
