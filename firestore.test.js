const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validBotPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 5000);
  return {
    userId: uid,
    name: "Echo Helper",
    username: "echo_helper_bot",
    description: "Replies to /start and echoes text.",
    botToken: "123456:ABC-DEF",
    pythonScript: "@bot.message_handler(commands=['start'])\ndef start(message):\n    bot.reply_to(message, 'Hello!')\n",
    status: "OFFLINE",
    templateId: "echo",
    uptimeSeconds: 0,
    messagesHandled: 0,
    errorCount: 0,
    lastError: "",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: cannot list, get, or create bots or logs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("bots").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_1").set(validBotPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_1").collection("logs").get()
  );
});

test("Authenticated owner: valid Kotlin bot create, partial config/status updates, and logs succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const botRef = aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_1");

  // Create valid bot (no @DocumentId `id` key, optional lastHeartbeatAt omitted)
  await assertSucceeds(botRef.set(validBotPayload(ALICE_UID)));

  // List own bots (unfiltered subcollection query matches rule)
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("bots").get());

  // Partial script/config edit
  await assertSucceeds(
    botRef.update({
      name: "Echo Helper v2",
      pythonScript: "@bot.message_handler(commands=['start'])\ndef start(m):\n    bot.reply_to(m, 'Hi!')\n",
      status: "OFFLINE",
      lastError: "",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Partial runtime telemetry update (going ONLINE with green indicator + heartbeat)
  await assertSucceeds(
    botRef.update({
      status: "ONLINE",
      uptimeSeconds: 42,
      messagesHandled: 3,
      lastHeartbeatAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Append log entry while parent bot exists
  const logRef = botRef.collection("logs").doc("log_1");
  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      botId: "bot_1",
      level: "SUCCESS",
      source: "DEPLOY",
      message: "Bot connected and polling Telegram updates.",
      createdAt: new Date(Date.now() - 200),
    })
  );

  // List logs
  await assertSucceeds(botRef.collection("logs").get());
});

test("Security bounds: reject cross-user access, shadow fields, @DocumentId id, future timestamps, and log updates", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("users").doc(BOB_UID).collection("bots").doc("bob_bot").set(
      validBotPayload(BOB_UID)
    );
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Cross-user isolation
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("bots").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("bots").doc("bob_bot").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("bots").doc("bob_bot").update({
      name: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field / @DocumentId id field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_bad_id").set(
      validBotPayload(ALICE_UID, { id: "bot_bad_id" })
    )
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_ghost").set(
      validBotPayload(ALICE_UID, { isAdmin: true })
    )
  );

  // Reject invalid status enum or future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_bad_status").set(
      validBotPayload(ALICE_UID, { status: "HACKED" })
    )
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_future").set(
      validBotPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) })
    )
  );

  // Reject orphaned log entry (parent bot does not exist)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("missing_bot").collection("logs").doc("log_orphan").set({
      userId: ALICE_UID,
      botId: "missing_bot",
      level: "INFO",
      source: "SYSTEM",
      message: "Orphan",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // Create valid bot & log, then verify immutable fields & immutable log rules
  const aliceBotRef = aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_imm");
  await assertSucceeds(aliceBotRef.set(validBotPayload(ALICE_UID)));

  // Reject changing createdAt or userId
  await assertFails(
    aliceBotRef.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    aliceBotRef.update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  const aliceLogRef = aliceBotRef.collection("logs").doc("log_imm");
  await assertSucceeds(
    aliceLogRef.set({
      userId: ALICE_UID,
      botId: "bot_imm",
      level: "INFO",
      source: "PYTHON",
      message: "Started",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Logs cannot be updated (append-only)
  await assertFails(aliceLogRef.update({ message: "Tampered" }));
});
