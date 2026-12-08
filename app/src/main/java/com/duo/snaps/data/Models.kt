package com.duo.snaps.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import java.time.LocalDate
import java.time.temporal.WeekFields

enum class ViewRule { ONCE, TWICE, TIMED, PERMANENT }

/** spaces/{code} — parsed manually because of the `isFull` field name. */
data class Space(
    val id: String,
    val memberUids: List<String>,
    val isFull: Boolean,
    val streak: Int,
    val lastStreakDate: String,
)

@Suppress("UNCHECKED_CAST")
fun DocumentSnapshot.toSpace() = Space(
    id = id,
    memberUids = (get("memberUids") as? List<String>) ?: emptyList(),
    isFull = getBoolean("isFull") ?: false,
    streak = (getLong("streak") ?: 0L).toInt(),
    lastStreakDate = getString("lastStreakDate") ?: "",
)

/** spaces/{code}/stats/{uid} */
data class UserStats(
    val uid: String = "",
    val displayName: String = "",
    val allTime: Long = 0,
    val weekStars: Long = 0,
    val weekKey: String = "",
)

/** spaces/{code}/posts/{postId} */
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
    val createdAt: Timestamp? = null,
    val lastViewedAt: Timestamp? = null,
)

val MediaPost.isVideo get() = type == "VIDEO"
val MediaPost.isPermanent get() = rule == ViewRule.PERMANENT.name

fun currentWeekKey(d: LocalDate = LocalDate.now()): String {
    val w = WeekFields.ISO
    return "${d.get(w.weekBasedYear())}-W${d.get(w.weekOfWeekBasedYear())}"
}

fun UserStats?.stars(weekly: Boolean): Long = when {
    this == null -> 0
    !weekly -> allTime
    weekKey == currentWeekKey() -> weekStars
    else -> 0
}
