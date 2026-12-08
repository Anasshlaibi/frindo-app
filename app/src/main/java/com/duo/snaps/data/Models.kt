package com.duo.snaps.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.time.LocalDate
import java.time.temporal.WeekFields

enum class ViewRule { ONCE, TWICE, TIMED, PERMANENT }

/** spaces/{code} — parsed via typed snapshot accessors so `isFull` maps safely. */
@Keep
data class Space(
    val id: String = "",
    val ownerUid: String = "",
    val memberUids: List<String> = emptyList(),
    val isFull: Boolean = false,
    val streak: Int = 0,
    val lastStreakDate: String = "",
    val createdAt: Timestamp? = null,
)

fun DocumentSnapshot.toSpace(): Space {
    val rawMembers = (get("memberUids") as? List<*>)?.filterIsInstance<String>().orEmpty()
    return Space(
        id = id,
        ownerUid = getString("ownerUid").orEmpty(),
        memberUids = rawMembers,
        isFull = getBoolean("isFull") ?: false,
        streak = (getLong("streak") ?: 0L).toInt(),
        lastStreakDate = getString("lastStreakDate").orEmpty(),
        createdAt = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
    )
}

/** spaces/{code}/stats/{uid} */
@Keep
@IgnoreExtraProperties
data class UserStats(
    val uid: String = "",
    val displayName: String = "",
    val allTime: Long = 0L,
    val weekStars: Long = 0L,
    val weekKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

/** spaces/{code}/posts/{postId} */
@Keep
@IgnoreExtraProperties
data class MediaPost(
    @DocumentId val id: String = "",
    val senderUid: String = "",
    val type: String = "PHOTO",          // PHOTO | VIDEO
    val rule: String = "ONCE",           // ViewRule name
    val timedSeconds: Int = 0,
    val viewsRemaining: Int = 0,         // -1 for permanent
    val storagePath: String = "",
    val mediaUrl: String = "",
    val expired: Boolean = false,
    val bonusAwarded: Boolean = false,
    val reactions: Map<String, String> = emptyMap(),
    val lastReaction: String = "",       // "uid|emoji|millis" (triggers the push)
    @ServerTimestamp val createdAt: Timestamp? = null,
    val lastViewedAt: Timestamp? = null,
)

val MediaPost.isVideo: Boolean get() = type == "VIDEO"
val MediaPost.isPermanent: Boolean get() = viewRule() == ViewRule.PERMANENT

fun MediaPost.viewRule(): ViewRule =
    ViewRule.entries.firstOrNull { it.name == rule } ?: ViewRule.ONCE

fun currentWeekKey(d: LocalDate = LocalDate.now()): String {
    val w = WeekFields.ISO
    return "${d.get(w.weekBasedYear())}-W${d.get(w.weekOfWeekBasedYear())}"
}

fun UserStats?.stars(weekly: Boolean): Long = when {
    this == null -> 0L
    !weekly -> allTime
    weekKey == currentWeekKey() -> weekStars
    else -> 0L
}
