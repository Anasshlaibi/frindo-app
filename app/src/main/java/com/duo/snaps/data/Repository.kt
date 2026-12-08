package com.duo.snaps.data

import android.content.Context
import android.net.Uri
import androidx.glance.appwidget.updateAll
import com.duo.snaps.R
import com.duo.snaps.widget.PartnerWidget
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.snapshots
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate

class Repository(
    private val app: Context,
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val storage: FirebaseStorage = FirebaseStorage.getInstance(),
) {
    constructor(context: Context) : this(
        app = context.applicationContext,
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
    )

    /** Outlives screens/ViewModels so expiry + deletion still completes after the viewer closes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val uid: String? get() = auth.currentUser?.uid
    val defaultName: String get() = auth.currentUser?.displayName.orEmpty().take(30)

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google before continuing.")

    private fun spaceRef(code: String) = db.collection("spaces").document(code)
    private fun userRef(uid: String) = db.collection("users").document(uid)
    private fun postRef(code: String, id: String) = spaceRef(code).collection("posts").document(id)
    private fun statsRef(code: String, uid: String) = spaceRef(code).collection("stats").document(uid)

    // ---------- Auth State ----------
    fun authUserFlow(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }.distinctUntilChanged { old, new -> old?.uid == new?.uid }

    fun saveToken(token: String) {
        val me = uid ?: return
        if (token.isBlank() || token.length > 512) return
        val path = "users/$me"
        appScope.launch {
            try {
                userRef(me).set(
                    mapOf("fcmToken" to token, "updatedAt" to FieldValue.serverTimestamp()),
                    SetOptions.merge(),
                ).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.WRITE, path)
            }
        }
    }

    fun refreshToken() {
        appScope.launch {
            runCatching { FirebaseMessaging.getInstance().token.await() }
                .onSuccess { saveToken(it) }
        }
    }

    fun refreshWidget() {
        appScope.launch { runCatching { PartnerWidget().updateAll(app) } }
    }

    // ---------- Realtime Firestore Observations ----------
    fun observeSpaceId(targetUid: String): Flow<String?> {
        require(targetUid.isNotBlank()) { "Authenticated UID required." }
        val path = "users/$targetUid"
        return userRef(targetUid).snapshots()
            .map { it.getString("spaceId") }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                if (auth.currentUser?.uid == targetUid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                }
                throw error
            }
    }

    fun observeSpace(code: String): Flow<Space?> {
        val path = "spaces/$code"
        val activeUid = uid
        return spaceRef(code).snapshots()
            .map { if (it.exists()) it.toSpace() else null }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                if (activeUid != null && auth.currentUser?.uid == activeUid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                }
                throw error
            }
    }

    fun observeStats(code: String): Flow<List<UserStats>> {
        val path = "spaces/$code/stats"
        val activeUid = uid
        return spaceRef(code).collection("stats").snapshots()
            .map { snap -> snap.toObjects(UserStats::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                if (activeUid != null && auth.currentUser?.uid == activeUid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                }
                throw error
            }
    }

    fun observePosts(code: String): Flow<List<MediaPost>> {
        val path = "spaces/$code/posts"
        val activeUid = uid
        return spaceRef(code).collection("posts")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(50)
            .snapshots()
            .map { snap -> snap.toObjects(MediaPost::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                if (activeUid != null && auth.currentUser?.uid == activeUid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                }
                throw error
            }
    }

    fun observeVault(code: String): Flow<List<MediaPost>> {
        val path = "spaces/$code/posts"
        val activeUid = uid
        return spaceRef(code).collection("posts")
            .whereEqualTo("rule", ViewRule.PERMANENT.name)
            .snapshots()
            .map { snap ->
                snap.toObjects(MediaPost::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .filter { !it.expired }
                    .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
            }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                if (activeUid != null && auth.currentUser?.uid == activeUid) {
                    handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                }
                throw error
            }
    }

    /** Who has posted today (re-evaluated every minute so it rolls over at midnight). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeToday(code: String): Flow<Set<String>> {
        val activeUid = uid
        return flow {
            while (true) {
                emit(LocalDate.now().toString())
                delay(60_000)
            }
        }
            .distinctUntilChanged()
            .flatMapLatest { day ->
                val path = "spaces/$code/days/$day"
                spaceRef(code).collection("days").document(day).snapshots()
                    .map { snap ->
                        (snap.get("uids") as? List<*>)?.filterIsInstance<String>().orEmpty().toSet()
                    }
                    .catch { error ->
                        val firestoreError = unwrapFirestoreError(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        if (activeUid != null && auth.currentUser?.uid == activeUid) {
                            handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                        }
                        throw error
                    }
            }
    }

    // ---------- Pairing ----------
    private val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // avoids confusing 0/O/1/I
    private val spaceCodeRegex = Regex("^[A-Z0-9]{6}$")

    fun generateSpaceCode(): String {
        val r = SecureRandom()
        return (1..6).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    /**
     * Unified 1-tap room entry: creates the space if the 6-char code is unused,
     * joins & permanently locks it (isFull = true) if waiting for a 2nd user,
     * or re-enters if already a member.
     */
    suspend fun enterSpace(rawCode: String, nickname: String): Result<String> {
        val code = rawCode.trim().uppercase()
        val activePath = "spaces/$code"
        return try {
            val me = requireUserId()
            val cleanName = nickname.trim().ifEmpty { defaultName.substringBefore(" ") }.ifEmpty { "You" }.take(30)
            require(spaceCodeRegex.matches(code)) { "Space code must be 6 letters or numbers." }

            val ref = spaceRef(code)
            val error = db.runTransaction(Transaction.Function<String?> { tx ->
                val snap = tx.get(ref)
                if (!snap.exists()) {
                    tx.set(
                        ref,
                        mapOf(
                            "ownerUid" to me,
                            "memberUids" to listOf(me),
                            "isFull" to false,
                            "streak" to 0,
                            "lastStreakDate" to "",
                            "createdAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    null
                } else {
                    val members = (snap.get("memberUids") as? List<*>)?.filterIsInstance<String>().orEmpty()
                    when {
                        me in members -> null
                        snap.getBoolean("isFull") == true || members.size >= 2 ->
                            "That space is already full (2/2 people)."
                        else -> {
                            tx.update(ref, mapOf("memberUids" to members + me, "isFull" to true))
                            null
                        }
                    }
                }
            }).await()

            if (error != null) return Result.failure(IllegalStateException(error))
            finishPairing(code, me, cleanName)
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.WRITE, activePath)
            val friendly = if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                "That space code is already full (2/2 people). Try generating a new code!"
            } else {
                e.localizedMessage ?: "Couldn't enter space."
            }
            Result.failure(IllegalStateException(friendly, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, activePath)
            Result.failure(e)
        }
    }

    suspend fun createSpace(nickname: String): Result<String> {
        var activePath = "spaces"
        return try {
            val me = requireUserId()
            val cleanName = nickname.trim().ifEmpty { defaultName.substringBefore(" ") }.ifEmpty { "You" }.take(30)

            repeat(5) {
                val code = generateSpaceCode()
                val ref = spaceRef(code)
                activePath = ref.path
                val created = db.runTransaction(Transaction.Function<Boolean> { tx ->
                    if (tx.get(ref).exists()) return@Function false
                    tx.set(
                        ref,
                        mapOf(
                            "ownerUid" to me,
                            "memberUids" to listOf(me),
                            "isFull" to false,
                            "streak" to 0,
                            "lastStreakDate" to "",
                            "createdAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    true
                }).await()
                if (created) {
                    finishPairing(code, me, cleanName)
                    return Result.success(code)
                }
            }
            Result.failure(IllegalStateException("Couldn't generate a unique invite code. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, activePath)
            Result.failure(e)
        }
    }

    suspend fun joinSpace(rawCode: String, nickname: String): Result<String> =
        enterSpace(rawCode, nickname)

    private suspend fun finishPairing(code: String, me: String, name: String) {
        val sRef = statsRef(code, me)
        val wk = currentWeekKey()
        db.runTransaction(Transaction.Function<Unit> { tx ->
            val snap = tx.get(sRef)
            if (!snap.exists()) {
                tx.set(
                    sRef,
                    mapOf(
                        "uid" to me,
                        "displayName" to name,
                        "allTime" to 0L,
                        "weekStars" to 0L,
                        "weekKey" to wk,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            } else {
                tx.update(
                    sRef,
                    mapOf(
                        "displayName" to name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            Unit
        }).await()

        userRef(me).set(
            mapOf(
                "spaceId" to code,
                "displayName" to name,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        ).await()
        refreshToken()
    }

    // ---------- Sending ----------
    suspend fun sendMedia(
        spaceId: String,
        source: Uri,
        isVideo: Boolean,
        rule: ViewRule,
        timedSeconds: Int,
        onStage: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ): Result<Unit> {
        var activePath = "spaces/$spaceId/posts"
        var file: File? = null
        return try {
            val me = requireUserId()
            val sanitizedTimed = if (rule == ViewRule.TIMED && timedSeconds in listOf(1, 3, 5, 10)) timedSeconds else 0
            onStage("Compressing…")
            val compressed = if (isVideo) {
                MediaCompressor.compressVideo(app, source)
            } else {
                MediaCompressor.compressImage(app, source)
            }
            file = compressed

            val postDoc = spaceRef(spaceId).collection("posts").document()
            activePath = postDoc.path
            val ext = compressed.extension
            val path = "spaces/$spaceId/${postDoc.id}.$ext"
            val mime = when (ext) {
                "mp4" -> "video/mp4"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val ref = storage.reference.child(path)
            onStage("Uploading…")
            ref.putFile(Uri.fromFile(compressed), StorageMetadata.Builder().setContentType(mime).build())
                .addOnProgressListener {
                    onProgress(it.bytesTransferred.toFloat() / it.totalByteCount.coerceAtLeast(1))
                }
                .await()
            val url = ref.downloadUrl.await().toString()

            postDoc.set(
                mapOf(
                    "senderUid" to me,
                    "type" to if (isVideo) "VIDEO" else "PHOTO",
                    "rule" to rule.name,
                    "timedSeconds" to sanitizedTimed,
                    "viewsRemaining" to when (rule) {
                        ViewRule.ONCE, ViewRule.TIMED -> 1
                        ViewRule.TWICE -> 2
                        ViewRule.PERMANENT -> -1
                    },
                    "storagePath" to path,
                    "mediaUrl" to url,
                    "expired" to false,
                    "bonusAwarded" to false,
                    "reactions" to emptyMap<String, String>(),
                    "lastReaction" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()

            addStars(spaceId, me, 1)
            updateStreak(spaceId, me)
            refreshWidget()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            val msg = if (e.errorCode == StorageException.ERROR_BUCKET_NOT_FOUND ||
                e.errorCode == StorageException.ERROR_PROJECT_NOT_FOUND ||
                e.errorCode == StorageException.ERROR_NOT_AUTHORIZED
            ) {
                "Enable Firebase Storage and deploy storage.rules in the Firebase Console to upload media."
            } else {
                e.localizedMessage ?: "Media upload failed."
            }
            Result.failure(IllegalStateException(msg, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, activePath)
            Result.failure(e)
        } finally {
            file?.delete()
        }
    }

    private fun writeStars(tx: Transaction, ref: DocumentReference, snap: DocumentSnapshot, uid: String, delta: Long) {
        val wk = currentWeekKey()
        val week = if (snap.getString("weekKey") == wk) snap.getLong("weekStars") ?: 0L else 0L
        val allTime = (snap.getLong("allTime") ?: 0L) + delta
        if (!snap.exists()) {
            tx.set(
                ref,
                mapOf(
                    "uid" to uid,
                    "displayName" to defaultName.ifBlank { "You" },
                    "allTime" to allTime,
                    "weekStars" to week + delta,
                    "weekKey" to wk,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
        } else {
            tx.update(
                ref,
                mapOf(
                    "allTime" to allTime,
                    "weekStars" to week + delta,
                    "weekKey" to wk,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
        }
    }

    private suspend fun addStars(spaceId: String, me: String, delta: Long) {
        val ref = statsRef(spaceId, me)
        try {
            db.runTransaction(Transaction.Function<Unit> { tx ->
                writeStars(tx, ref, tx.get(ref), me, delta)
            }).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    /** Streak = consecutive days where BOTH members posted at least once. */
    private suspend fun updateStreak(spaceId: String, me: String) {
        val today = LocalDate.now().toString()
        val yesterday = LocalDate.now().minusDays(1).toString()
        val dayRef = spaceRef(spaceId).collection("days").document(today)
        val sRef = spaceRef(spaceId)
        try {
            db.runTransaction(Transaction.Function<Unit> { tx ->
                val day = tx.get(dayRef)
                val space = tx.get(sRef)
                val existingUids = (day.get("uids") as? List<*>)?.filterIsInstance<String>().orEmpty()
                val updatedUids = (existingUids + me).distinct()
                if (!day.exists()) {
                    tx.set(
                        dayRef,
                        mapOf("uids" to updatedUids, "updatedAt" to FieldValue.serverTimestamp()),
                    )
                } else {
                    tx.update(
                        dayRef,
                        mapOf("uids" to updatedUids, "updatedAt" to FieldValue.serverTimestamp()),
                    )
                }
                val members = (space.get("memberUids") as? List<*>)?.filterIsInstance<String>().orEmpty()
                val last = space.getString("lastStreakDate").orEmpty()
                if (members.size == 2 && updatedUids.containsAll(members) && last != today) {
                    val streak = space.getLong("streak") ?: 0L
                    val nextStreak = if (last == yesterday) streak + 1L else 1L
                    tx.update(
                        sRef,
                        mapOf("streak" to nextStreak, "lastStreakDate" to today),
                    )
                }
            }).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, dayRef.path)
            throw e
        }
    }

    // ---------- Viewing ----------
    /** Opens a post: consumes one view atomically. Returns the post (with updated viewsRemaining) or null. */
    suspend fun beginView(spaceId: String, postId: String): Result<MediaPost?> {
        val ref = postRef(spaceId, postId)
        return try {
            val me = requireUserId()
            val result = db.runTransaction(Transaction.Function<MediaPost?> { tx ->
                val snap = tx.get(ref)
                val post = snap.toObject(MediaPost::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@Function null
                if (post.expired) return@Function null
                if (post.isPermanent) return@Function post
                if (post.senderUid == me || post.viewsRemaining <= 0) return@Function null
                tx.update(
                    ref,
                    mapOf(
                        "viewsRemaining" to post.viewsRemaining - 1,
                        "lastViewedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                post.copy(viewsRemaining = post.viewsRemaining - 1)
            }).await()
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            Result.failure(e)
        }
    }

    /** Called when the viewer closes (or timer ends). Expires the post if no views are left. */
    suspend fun finishView(spaceId: String, post: MediaPost): Result<Unit> {
        if (post.isPermanent || post.viewsRemaining > 0) return Result.success(Unit)
        return expirePost(spaceId, post)
    }

    /** Deletes the file from Storage, then marks the doc expired — zero ongoing cloud storage. */
    suspend fun expirePost(spaceId: String, post: MediaPost): Result<Unit> {
        val ref = postRef(spaceId, post.id)
        return try {
            if (post.storagePath.isNotBlank()) {
                try {
                    storage.reference.child(post.storagePath).delete().await()
                } catch (e: StorageException) {
                    if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) throw e
                }
            }
            ref.update(mapOf("expired" to true, "mediaUrl" to "")).await()
            refreshWidget()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            Result.failure(e)
        }
    }

    /** Saves the reaction; returns true if the +1 "react within 1 hour" bonus star was awarded. */
    suspend fun react(spaceId: String, post: MediaPost, emoji: String): Result<Boolean> {
        val pRef = postRef(spaceId, post.id)
        return try {
            val me = requireUserId()
            val sRef = statsRef(spaceId, me)
            val awarded = db.runTransaction(Transaction.Function<Boolean> { tx ->
                val p = tx.get(pRef).toObject(MediaPost::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: return@Function false
                val stats = tx.get(sRef)
                val withinHour = p.createdAt?.let {
                    System.currentTimeMillis() - it.toDate().time <= 3_600_000L
                } ?: false
                val award = p.senderUid != me && !p.bonusAwarded && withinHour
                val updates = mutableMapOf<String, Any>(
                    "reactions.$me" to emoji,
                    "lastReaction" to "$me|$emoji|${System.currentTimeMillis()}",
                )
                if (award) {
                    updates["bonusAwarded"] = true
                    writeStars(tx, sRef, stats, me, 1L)
                }
                tx.update(pRef, updates)
                award
            }).await()
            Result.success(awarded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, pRef.path)
            Result.failure(e)
        }
    }
}
