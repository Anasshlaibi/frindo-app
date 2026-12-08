// FCM can only be sent from a trusted server, so a Cloud Function pushes to the partner.
// Data-only messages: the app builds the notification itself so it can also refresh the widget.
const { onDocumentCreated, onDocumentUpdated } = require("firebase-functions/v2/firestore");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { getMessaging } = require("firebase-admin/messaging");

const DATABASE_ID = "ai-studio-android-frindoap-8f41403a-6c8d-40c0-ae92-262f46e94149";

initializeApp();
const db = getFirestore(DATABASE_ID);

async function send(uid, data) {
  const userRef = db.doc(`users/${uid}`);
  const token = (await userRef.get()).get("fcmToken");
  if (!token) return;
  try {
    await getMessaging().send({ token, data, android: { priority: "high" } });
  } catch (e) {
    if (e.code === "messaging/registration-token-not-registered") {
      await userRef.update({ fcmToken: FieldValue.delete(), updatedAt: FieldValue.serverTimestamp() });
    } else {
      console.error(e);
    }
  }
}

async function nameOf(spaceId, uid) {
  const s = await db.doc(`spaces/${spaceId}/stats/${uid}`).get();
  return s.get("displayName") || "Your person";
}

exports.onNewPost = onDocumentCreated(
  { document: "spaces/{spaceId}/posts/{postId}", database: DATABASE_ID },
  async (event) => {
    const post = event.data.data();
    const { spaceId, postId } = event.params;
    const space = await db.doc(`spaces/${spaceId}`).get();
    const partner = (space.get("memberUids") || []).find((u) => u !== post.senderUid);
    if (!partner) return;
    const name = await nameOf(spaceId, post.senderUid);
    await send(partner, {
      type: "post",
      spaceId,
      postId,
      title: `${name} sent a ${post.type === "VIDEO" ? "video" : "photo"}`,
      body: "Open it before it disappears!",
    });
  }
);

exports.onReaction = onDocumentUpdated(
  { document: "spaces/{spaceId}/posts/{postId}", database: DATABASE_ID },
  async (event) => {
    const before = event.data.before.data();
    const after = event.data.after.data();
    if (!after.lastReaction || before.lastReaction === after.lastReaction) return;
    const [reactor, emoji] = after.lastReaction.split("|");
    if (reactor === after.senderUid) return;
    const name = await nameOf(event.params.spaceId, reactor);
    await send(after.senderUid, {
      type: "reaction",
      spaceId: event.params.spaceId,
      postId: event.params.postId,
      title: `${name} reacted ${emoji}`,
      body: "Your snap made their day.",
    });
  }
);
