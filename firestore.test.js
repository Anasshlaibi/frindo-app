const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE = "alice_uid_1";
const BOB = "bob_uid_2";
const INTRUDER = "charlie_uid_3";
const SPACE_CODE = "DUO789";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 2000) {
  return new Date(Date.now() - msAgo);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

async function seedFullSpace() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("spaces").doc(SPACE_CODE).set({
      ownerUid: ALICE,
      memberUids: [ALICE, BOB],
      isFull: true,
      streak: 1,
      lastStreakDate: "2026-12-07",
      createdAt: pastDate(60_000),
    });
  });
}

test("Unauthenticated requests are denied across all collections", async () => {
  await seedFullSpace();
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").doc(ALICE).get());
  await assertFails(db.collection("spaces").doc(SPACE_CODE).get());
  await assertFails(db.collection("spaces").doc(SPACE_CODE).collection("posts").get());
  await assertFails(db.collection("spaces").doc(SPACE_CODE).collection("stats").get());
});

test("Users collection: owner can read/write valid profile; others and ghost fields denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).set({
      spaceId: SPACE_CODE,
      displayName: "Alice",
      updatedAt: pastDate(),
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).set(
      { fcmToken: "token_abc_123", updatedAt: pastDate(500) },
      { merge: true }
    )
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).get());

  // Cross-user access & enumeration blocked
  await assertFails(bobDb.collection("users").doc(ALICE).get());
  await assertFails(aliceDb.collection("users").get());

  // Ghost field & future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE).update({
      displayName: "Alice2",
      updatedAt: new Date(Date.now() + 60_000),
    })
  );
});

test("Space 1-on-1 pairing lock: create -> second user joins -> third user permanently blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER).firestore();

  // Alice creates a 6-char space
  await assertSucceeds(
    aliceDb.collection("spaces").doc(SPACE_CODE).set({
      ownerUid: ALICE,
      memberUids: [ALICE],
      isFull: false,
      streak: 0,
      lastStreakDate: "",
      createdAt: pastDate(10_000),
    })
  );

  // Listing spaces is always denied
  await assertFails(bobDb.collection("spaces").get());

  // Bob can fetch open space by code and join (locking isFull = true)
  await assertSucceeds(bobDb.collection("spaces").doc(SPACE_CODE).get());
  await assertSucceeds(
    bobDb.collection("spaces").doc(SPACE_CODE).update({
      memberUids: [ALICE, BOB],
      isFull: true,
    })
  );

  // Third person CANNOT read or join a full space
  await assertFails(intruderDb.collection("spaces").doc(SPACE_CODE).get());
  await assertFails(
    intruderDb.collection("spaces").doc(SPACE_CODE).update({
      memberUids: [ALICE, BOB, INTRUDER],
      isFull: true,
    })
  );

  // Member cannot unlock isFull back to false
  await assertFails(
    aliceDb.collection("spaces").doc(SPACE_CODE).update({
      isFull: false,
    })
  );

  // Member can update shared streak
  await assertSucceeds(
    aliceDb.collection("spaces").doc(SPACE_CODE).update({
      streak: 1,
      lastStreakDate: "2026-12-08",
    })
  );
});

test("Stats subcollection: members read both scores, only write their own", async () => {
  await seedFullSpace();
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER).firestore();

  await assertSucceeds(
    aliceDb.collection("spaces").doc(SPACE_CODE).collection("stats").doc(ALICE).set({
      uid: ALICE,
      displayName: "Alice",
      allTime: 1,
      weekStars: 1,
      weekKey: "2026-W50",
      updatedAt: pastDate(),
    })
  );

  // Bob can list & read Alice's stats, but cannot modify Alice's stats
  await assertSucceeds(bobDb.collection("spaces").doc(SPACE_CODE).collection("stats").get());
  await assertFails(
    bobDb.collection("spaces").doc(SPACE_CODE).collection("stats").doc(ALICE).update({
      allTime: 999,
      updatedAt: pastDate(500),
    })
  );

  // Intruder denied
  await assertFails(intruderDb.collection("spaces").doc(SPACE_CODE).collection("stats").get());
});

test("Posts subcollection: create, consume view, react, expire (terminal lock), and intruder denial", async () => {
  await seedFullSpace();
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER).firestore();
  const postRefAlice = aliceDb.collection("spaces").doc(SPACE_CODE).collection("posts").doc("post_1");
  const postRefBob = bobDb.collection("spaces").doc(SPACE_CODE).collection("posts").doc("post_1");

  // Alice uploads a View-Once photo (NO `id` field because Kotlin uses @DocumentId)
  await assertSucceeds(
    postRefAlice.set({
      senderUid: ALICE,
      type: "PHOTO",
      rule: "ONCE",
      timedSeconds: 0,
      viewsRemaining: 1,
      storagePath: `spaces/${SPACE_CODE}/post_1.webp`,
      mediaUrl: "https://example.com/post_1.webp",
      expired: false,
      bonusAwarded: false,
      reactions: {},
      lastReaction: "",
      createdAt: pastDate(5000),
    })
  );

  // Rejects extra `id` field on create
  await assertFails(
    aliceDb.collection("spaces").doc(SPACE_CODE).collection("posts").doc("post_bad").set({
      id: "post_bad",
      senderUid: ALICE,
      type: "PHOTO",
      rule: "ONCE",
      timedSeconds: 0,
      viewsRemaining: 1,
      storagePath: `spaces/${SPACE_CODE}/post_bad.webp`,
      mediaUrl: "https://example.com/post_bad.webp",
      expired: false,
      bonusAwarded: false,
      reactions: {},
      lastReaction: "",
      createdAt: pastDate(5000),
    })
  );

  // Matches Kotlin Repository queries: orderBy createdAt DESC & where rule == PERMANENT
  await assertSucceeds(
    bobDb.collection("spaces").doc(SPACE_CODE).collection("posts").orderBy("createdAt", "desc").limit(50).get()
  );
  await assertSucceeds(
    bobDb.collection("spaces").doc(SPACE_CODE).collection("posts").where("rule", "==", "PERMANENT").get()
  );

  // Intruder cannot read or create posts
  await assertFails(intruderDb.collection("spaces").doc(SPACE_CODE).collection("posts").get());

  // Bob opens post (consumes 1 view -> 0)
  await assertSucceeds(
    postRefBob.update({
      viewsRemaining: 0,
      lastViewedAt: pastDate(1000),
    })
  );

  // Bob reacts and triggers +1 bonus star flag
  await assertSucceeds(
    postRefBob.update({
      [`reactions.${BOB}`]: "🔥",
      lastReaction: `${BOB}|🔥|1700000000000`,
      bonusAwarded: true,
    })
  );

  // Post expires after views reach 0
  await assertSucceeds(
    postRefBob.update({
      expired: true,
      mediaUrl: "",
    })
  );

  // Terminal state lock: expired post cannot be un-expired
  await assertFails(
    postRefBob.update({
      expired: false,
      mediaUrl: "https://example.com/restored.webp",
    })
  );
});

test("Days subcollection: tracks both members posting today, rejects tampering", async () => {
  await seedFullSpace();
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const intruderDb = testEnv.authenticatedContext(INTRUDER).firestore();
  const day = "2026-12-08";

  await assertSucceeds(
    aliceDb.collection("spaces").doc(SPACE_CODE).collection("days").doc(day).set({
      uids: [ALICE],
      updatedAt: pastDate(3000),
    })
  );
  await assertSucceeds(
    bobDb.collection("spaces").doc(SPACE_CODE).collection("days").doc(day).set({
      uids: [ALICE, BOB],
      updatedAt: pastDate(1000),
    })
  );
  // Cannot drop existing poster
  await assertFails(
    bobDb.collection("spaces").doc(SPACE_CODE).collection("days").doc(day).set({
      uids: [BOB],
      updatedAt: pastDate(500),
    })
  );
  // Intruder denied
  await assertFails(
    intruderDb.collection("spaces").doc(SPACE_CODE).collection("days").doc(day).get()
  );
});
