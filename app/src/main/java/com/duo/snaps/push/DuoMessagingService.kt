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
import com.duo.snaps.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class DuoMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Graph.repo.saveToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        val postId = d["postId"]
        Graph.repo.refreshWidget()

        val nm = NotificationManagerCompat.from(this)
        if (!nm.areNotificationsEnabled()) return
        val channel = "duo_snaps"
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(
                NotificationChannel(channel, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_HIGH)
            )

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (d["type"] == "post" && postId != null) {
                putExtra(MainActivity.EXTRA_POST_ID, postId)
                data = Uri.parse("duo://post/$postId")
            }
        }
        val requestCode = (postId ?: "duo_push").hashCode()
        val pi = PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notification_snap)
            .setContentTitle(d["title"] ?: getString(R.string.app_name))
            .setContentText(d["body"].orEmpty())
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(requestCode, n) }
    }
}
