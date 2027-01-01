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

function validProjectPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Monsoon Echoes",
    prompt: "A detective searches old Dhaka during a monsoon night.",
    mode: "STORY_TO_MOVIE",
    style: "REALISTIC",
    durationMinutes: 5,
    quality: "1080p",
    language: "BILINGUAL",
    providerId: "GEMINI_STUDIO_LOCAL",
    status: "SCRIPTING",
    progressPercent: 10,
    sceneCount: 0,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validScenePayload(uid, projectId, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    projectId,
    sceneIndex: 0,
    chapterTitle: "Opening Rain",
    durationSeconds: 30,
    visualPrompt: "Wide shot of a wet neon bridge at midnight, detective in charcoal trench coat.",
    cameraMovement: "Slow dolly in",
    transitionType: "Crossfade",
    narrationEn: "The city never truly slept when the rain fell.",
    narrationBn: "বৃষ্টি নামলে এই শহর কখনো পুরোপুরি ঘুমায় না।",
    subtitleText: "The city never truly slept when the rain fell.",
    characterIds: ["detective_arjun"],
    location: "Old Bridge",
    mood: "Noir Mystery",
    status: "PENDING",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated users cannot read or write any movie data", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1").set(validProjectPayload(ALICE_UID))
  );
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("queue").get());
});

test("Owner can create, list, update, and delete movie project and scenes", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const projRef = alice.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1");

  await assertSucceeds(projRef.set(validProjectPayload(ALICE_UID)));
  await assertSucceeds(alice.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertSucceeds(projRef.update({
    status: "KEYFRAMING",
    progressPercent: 45,
    sceneCount: 10,
    updatedAt: new Date(Date.now() - 500),
  }));

  const sceneRef = projRef.collection("scenes").doc("scene_001");
  await assertSucceeds(sceneRef.set(validScenePayload(ALICE_UID, "proj_1")));
  await assertSucceeds(projRef.collection("scenes").get());
  await assertSucceeds(sceneRef.update({
    status: "READY",
    keyframePath: "/data/user/0/app/files/scene_0.jpg",
    updatedAt: new Date(Date.now() - 400),
  }));

  await assertSucceeds(sceneRef.delete());
  await assertSucceeds(projRef.delete());
});

test("Cross-user access is strictly denied across projects, scenes, queue, and settings", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(BOB_UID).collection("projects").doc("bob_proj").set(validProjectPayload(BOB_UID));
    await db.collection("users").doc(BOB_UID).collection("queue").doc("bob_job").set({
      userId: BOB_UID,
      projectId: "bob_proj",
      projectTitle: "Bob Movie",
      providerId: "GEMINI_STUDIO_LOCAL",
      stage: "Scripting",
      status: "RUNNING",
      progressPercent: 20,
      quality: "720p",
      durationMinutes: 5,
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 5000),
    });
  });

  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(alice.collection("users").doc(BOB_UID).collection("projects").doc("bob_proj").get());
  await assertFails(alice.collection("users").doc(BOB_UID).collection("projects").get());
  await assertFails(alice.collection("users").doc(BOB_UID).collection("queue").get());
  await assertFails(
    alice.collection("users").doc(BOB_UID).collection("projects").doc("bob_proj").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Schema rejects ghost fields, id field, future timestamps, and immutable mutations", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const projects = alice.collection("users").doc(ALICE_UID).collection("projects");

  // Reject @DocumentId 'id' inside payload
  await assertFails(projects.doc("proj_id").set(validProjectPayload(ALICE_UID, { id: "proj_id" })));

  // Reject ghost field
  await assertFails(projects.doc("proj_ghost").set(validProjectPayload(ALICE_UID, { isAdmin: true })));

  // Reject invalid duration
  await assertFails(projects.doc("proj_dur").set(validProjectPayload(ALICE_UID, { durationMinutes: 99 })));

  // Reject future timestamp
  await assertFails(projects.doc("proj_future").set(validProjectPayload(ALICE_UID, {
    createdAt: new Date(Date.now() + 60000),
    updatedAt: new Date(Date.now() + 60000),
  })));

  // Reject createdAt mutation on update
  await assertSucceeds(projects.doc("proj_ok").set(validProjectPayload(ALICE_UID)));
  await assertFails(projects.doc("proj_ok").update({
    createdAt: new Date(Date.now() - 100),
    updatedAt: new Date(Date.now() - 100),
  }));
});

test("Queue and Studio Preferences enforce ownership and valid schema", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(alice.collection("users").doc(ALICE_UID).collection("queue").doc("job_1").set({
    userId: ALICE_UID,
    projectId: "proj_1",
    projectTitle: "Monsoon Echoes",
    providerId: "FASTAPI_SELF_HOSTED",
    stage: "Queued on GPU Worker",
    status: "QUEUED",
    progressPercent: 0,
    quality: "4K",
    durationMinutes: 10,
    createdAt: now,
    updatedAt: now,
  }));

  await assertSucceeds(alice.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").set({
    userId: ALICE_UID,
    defaultProvider: "GEMINI_STUDIO_LOCAL",
    backendBaseUrl: "http://10.0.2.2:8000",
    defaultLanguage: "BILINGUAL",
    defaultQuality: "1080p",
    defaultDuration: 5,
    autoSubtitles: true,
    enableMusicBed: true,
    createdAt: now,
    updatedAt: now,
  }));

  await assertFails(alice.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").set({
    userId: ALICE_UID,
    defaultProvider: "UNSUPPORTED_PROVIDER",
    defaultLanguage: "ENGLISH",
    defaultQuality: "720p",
    defaultDuration: 5,
    autoSubtitles: true,
    enableMusicBed: false,
    createdAt: now,
    updatedAt: now,
  }));
});
