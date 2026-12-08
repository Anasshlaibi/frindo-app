package com.duo.snaps.data

import android.content.Context
import android.net.Uri
import com.duo.snaps.widget.PartnerWidget
import androidx.glance.appwidget.updateAll
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Transaction
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate

class Repository(private val app: Context) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val storage = FirebaseStorage.getInstance()

    /** Outlives screens/ViewModels so expiry + deletion still completes after the viewer closes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val uid: String? get() = auth.currentUser?.uid
    val defaultName: String get() = auth.currentUser?.displayName.orEmpty()

    private fun spaceRef(code: String) = db.collection("spaces").document(code)
    private fun userRef(uid: String) = db.collection("users").document(uid)
    private fun postRef(code: String, id: String) = spaceRef(code).collection("posts").document(id)
    private fun statsRef(code: String, uid: String) = spaceRef(code).collection("stats").document(uid)

    // ---------- Auth ----------
    fun authUid(): Flow<String?> = callbackFlow {
        val l = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
        auth.addAuthStateListener(l)
        awaitClose { auth.removeAuthStateListener(l) }
    }.distinctUntilChanged()

    suspend fun signInAnonymously() { auth.signInAnonymously().await() }
    suspend fun signInWithGoogle(idToken: String) {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
    }

    fun saveToken(token: String) {
        val me = uid ?: return
        appScope.launch { runCatching { userRef(me).set(mapOf("fcmToken" to token), SetOptions.merge()).await() } }
    }
    fun refreshToken() {
        appScope.launch { runCatching { saveToken(FirebaseMessaging.getInstance().token.await()) } }
    }
    fun refreshWidget() { appScope.launch { runCatching { PartnerWidget().updateAll(app) } } }

    // ---------- Snapshot helpers ----------
    private fun DocumentReference.flow(): Flow<DocumentSnapshot> = callbackFlow {
        val reg = addSnapshotListener { s, e -> if (e == null && s != null) trySend(s) }
        awaitClose { reg.remove() }
    }
    private fun Query.flow(): Flow<QuerySnapshot> = callbackFlow {
        val reg = addSnapshotListener { s, e -> if (e == null && s != null) trySend(s) }
        awaitClose { reg.remove() }
    }

    fun observeSpaceId(uid: String): Flow<String?> = userRef(uid).flow().map { it.getString("spaceId") }
    fun observeSpace(code: String): Flow<Space?> = spaceRef(code).flow().map { if (it.exists()) it.toSpace() else null }
    fun observeStats(code: String): Flow<List<UserStats>> =
        spaceRef(code).collection("stats").flow().map { it.toObjects(UserStats::class.java) }
    fun observePosts(code: String): Flow<List<MediaPost>> =
        spaceRef(code).collection("posts").orderBy("createdAt", Query.Direction.DESCENDING).limit(50).flow()
            .map { it.toObjects(MediaPost::class.java) }
    fun observeVault(code: String): Flow<List<MediaPost>> =
        spaceRef(code).collection("posts").whereEqualTo("rule", ViewRule.PERMANENT.name).flow()
            .map { snap -> snap.toObjects(MediaPost::class.java).filter { !it.expired }.sortedByDescending { it.createdAt } }

    /** Who has posted today (re-evaluated every minute so it rolls over at midnight). */
    @Suppress("UNCHECKED_CAST")
    fun observeToday(code: String): Flow<Set<String>> =
        flow { while (true) { emit(LocalDate.now().toString()); delay(60_000) } }
            .distinctUntilChanged()
            .flatMapLatest { day ->
                spaceRef(code).collection("days").document(day).flow()
                    .map { ((it.get("uids") as? List<String>) ?: emptyList()).toSet() }
            }

    // ---------- Pairing ----------
    private val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O/1/I
    private fun randomCode(): String {
        val r = SecureRandom()
        return (1..6).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    suspend fun createSpace(nickname: String): String {
        val me = requireNotNull(uid)
        repeat(5) {
            val code = randomCode()
            val ref = spaceRef(code)
            val created = db.runTransaction(Transaction.Function<Boolean> { tx ->
                if (tx.get(ref).exists()) return@Function false
                tx.set(ref, mapOf(
                    "ownerUid" to me, "memberUids" to listOf(me), "isFull" to false,
                    "streak" to 0, "lastStreakDate" to "", "createdAt" to FieldValue.serverTimestamp(),
                ))
                true
            }).await()
            if (created) { finishPairing(code, me, nickname); return code }
        }
        error("Couldn't generate a unique code, please try again")
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun joinSpace(rawCode: String, nickname: String) {
        val me = requireNotNull(uid)
        val code = rawCode.trim().uppercase()
        val ref = spaceRef(code)
        val error = db.runTransaction(Transaction.Function<String?> { tx ->
            val snap = tx.get(ref)
            if (!snap.exists()) return@Function "No space found with that code"
            val members = (snap.get("memberUids") as? List<String>) ?: emptyList()
            when {
                me in members -> null
                snap.getBoolean("isFull") == true || members.size >= 2 -> "That space is already full"
                else -> { tx.update(ref, mapOf("memberUids" to members + me, "isFull" to true)); null }
            }
        }).await()
        if (error != null) throw IllegalStateException(error)
        finishPairing(code, me, nickname)
    }

    private suspend fun finishPairing(code: String, me: String, nickname: String) {
        val name = nickname.trim().ifEmpty { "Me" }
        // Stats first (needs membership, which now exists), then the user doc that flips the UI.
        statsRef(code, me).set(
            mapOf("uid" to me, "displayName" to name, "weekKey" to currentWeekKey()), SetOptions.merge()
        ).await()
        userRef(me).set(mapOf("spaceId" to code, "displayName" to name), SetOptions.merge()).await()
        refreshToken()
    }

    // ---------- Sending ----------
    suspend fun sendMedia(
        spaceId: String, source: Uri, isVideo: Boolean, rule: ViewRule, timedSeconds: Int,
        onStage: (String) -> Unit, onProgress: (Float) -> Unit,
    ) {
        val me = requireNotNull(uid)
        onStage("Compressing…")
        val file: File = if (isVideo) MediaCompressor.compressVideo(app, source) else MediaCompressor.compressImage(app, source)
        try {
            val postDoc = spaceRef(spaceId).collection("posts").document()
            val ext = file.extension
            val path = "spaces/$spaceId/${postDoc.id}.$ext"
            val mime = when (ext) { "mp4" -> "video/mp4"; "webp" -> "image/webp"; else -> "image/jpeg" }
            val ref = storage.reference.child(path)
            onStage("Uploading…")
            ref.putFile(Uri.fromFile(file), StorageMetadata.Builder().setContentType(mime).build())
                .addOnProgressListener { onProgress(it.bytesTransferred.toFloat() / it.totalByteCount.coerceAtLeast(1)) }
                .await()
            val url = ref.downloadUrl.await().toString()
            postDoc.set(mapOf(
                "senderUid" to me,
                "type" to if (isVideo) "VIDEO" else "PHOTO",
                "rule" to rule.name,
                "timedSeconds" to if (rule == ViewRule.TIMED) timedSeconds else 0,
                "viewsRemaining" to when (rule) { ViewRule.ONCE, ViewRule.TIMED -> 1; ViewRule.TWICE -> 2; ViewRule.PERMANENT -> -1 },
                "storagePath" to path, "mediaUrl" to url,
                "expired" to false, "bonusAwarded" to false,
                "reactions" to emptyMap<String, String>(), "lastReaction" to "",
                "createdAt" to FieldValue.serverTimestamp(),
            )).await()
            addStars(spaceId, me, 1)
            updateStreak(spaceId, me)
        } finally {
            file.delete()
        }
    }

    private fun writeStars(tx: Transaction, ref: DocumentReference, snap: DocumentSnapshot, n: Int) {
        val wk = currentWeekKey()
        val week = if (snap.getString("weekKey") == wk) snap.getLong("weekStars") ?: 0 else 0
        tx.set(ref, mapOf(
            "allTime" to (snap.getLong("allTime") ?: 0) + n, "weekStars" to week + n, "weekKey" to wk,
        ), SetOptions.merge())
    }

    private suspend fun addStars(spaceId: String, me: String, n: Int) {
        val ref = statsRef(spaceId, me)
        db.runTransaction(Transaction.Function<Unit> { tx -> writeStars(tx, ref, tx.get(ref), n) }).await()
    }

    /** Streak = consecutive days where BOTH members posted at least once. */
    @Suppress("UNCHECKED_CAST")
    private suspend fun updateStreak(spaceId: String, me: String) {
        val today = LocalDate.now().toString()
        val yesterday = LocalDate.now().minusDays(1).toString()
        val dayRef = spaceRef(spaceId).collection("days").document(today)
        val sRef = spaceRef(spaceId)
        db.runTransaction(Transaction.Function<Unit> { tx ->
            val day = tx.get(dayRef); val space = tx.get(sRef)
            val uids = ((day.get("uids") as? List<String>) ?: emptyList()).toMutableSet().apply { add(me) }
            tx.set(dayRef, mapOf("uids" to uids.toList()))
            val members = (space.get("memberUids") as? List<String>) ?: emptyList()
            val last = space.getString("lastStreakDate").orEmpty()
            if (members.size == 2 && uids.containsAll(members) && last != today) {
                val streak = space.getLong("streak") ?: 0
                tx.update(sRef, mapOf("streak" to if (last == yesterday) streak + 1 else 1, "lastStreakDate" to today))
            }
        }).await()
    }

    // ---------- Viewing ----------
    /** Opens a post: consumes one view atomically. Returns the post (with updated viewsRemaining) or null. */
    suspend fun beginView(spaceId: String, postId: String): MediaPost? {
        val me = uid ?: return null
        val ref = postRef(spaceId, postId)
        return db.runTransaction(Transaction.Function<MediaPost?> { tx ->
            val post = tx.get(ref).toObject(MediaPost::class.java) ?: return@Function null
            if (post.expired) return@Function null
            if (post.isPermanent) return@Function post
            if (post.senderUid == me || post.viewsRemaining <= 0) return@Function null
            tx.update(ref, mapOf("viewsRemaining" to post.viewsRemaining - 1, "lastViewedAt" to FieldValue.serverTimestamp()))
            post.copy(viewsRemaining = post.viewsRemaining - 1)
        }).await()
    }

    /** Called when the viewer closes (or timer ends). Expires the post if no views are left. */
    suspend fun finishView(spaceId: String, post: MediaPost) {
        if (!post.isPermanent && post.viewsRemaining <= 0) expirePost(spaceId, post)
    }

    /** Deletes the file from Storage, then marks the doc expired — zero ongoing cloud storage. */
    suspend fun expirePost(spaceId: String, post: MediaPost) {
        try {
            storage.reference.child(post.storagePath).delete().await()
        } catch (e: StorageException) {
            if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) throw e
        }
        postRef(spaceId, post.id).update(mapOf("expired" to true, "mediaUrl" to "")).await()
        refreshWidget()
    }

    /** Saves the reaction; returns true if the +1 "react within 1 hour" bonus star was awarded. */
    suspend fun react(spaceId: String, post: MediaPost, emoji: String): Boolean {
        val me = requireNotNull(uid)
        val pRef = postRef(spaceId, post.id)
        val sRef = statsRef(spaceId, me)
        return db.runTransaction(Transaction.Function<Boolean> { tx ->
            val p = tx.get(pRef).toObject(MediaPost::class.java) ?: return@Function false
            val stats = tx.get(sRef)
            val withinHour = p.createdAt?.let { System.currentTimeMillis() - it.toDate().time <= 3_600_000L } ?: false
            val award = p.senderUid != me && !p.bonusAwarded && withinHour
            val updates = mutableMapOf<String, Any>(
                "reactions.$me" to emoji,
                "lastReaction" to "$me|$emoji|${System.currentTimeMillis()}",
            )
            if (award) { updates["bonusAwarded"] = true; writeStars(tx, sRef, stats, 1) }
            tx.update(pRef, updates)
            award
        }).await()
    }
}
