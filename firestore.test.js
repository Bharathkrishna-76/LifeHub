const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_lifehub_123";
const BOB_UID = "bob_lifehub_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

test("Unauthenticated user cannot read or write any user-scoped collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = pastDate();

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("transactions")
      .doc("tx_1")
      .set({
        userId: ALICE_UID,
        title: "Coffee",
        amount: 250,
        type: "EXPENSE",
        category: "FOOD",
        monthKey: "2026-11",
        timestampEpochMs: Date.now() - 2000,
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("profile").doc("main").get()
  );
});

test("Transactions: Kotlin-aligned create, range query for selected month, partial update, and security guards", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);
  const txRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("transactions")
    .doc("tx_nov_001");

  // Valid create (no @DocumentId `id` key, optional `note` omitted when blank/null)
  await assertSucceeds(
    txRef.set({
      userId: ALICE_UID,
      title: "Matcha Latte",
      amount: 320.5,
      type: "EXPENSE",
      category: "FOOD",
      monthKey: "2026-11",
      timestampEpochMs: 1795500000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Month-scoped range query ordered by timestampEpochMs DESC limited to 50
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("transactions")
      .where("timestampEpochMs", ">=", 1793491200000)
      .where("timestampEpochMs", "<", 1796083200000)
      .orderBy("timestampEpochMs", "desc")
      .limit(50)
      .get()
  );

  // Incremental delta sync query ordered by updatedAt ASC (single-field index, Spark-plan friendly)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("transactions")
      .where("updatedAt", ">", pastDate(60000))
      .orderBy("updatedAt", "asc")
      .limit(100)
      .get()
  );

  // Valid partial update (edit transaction) preserving createdAt and userId
  await assertSucceeds(
    txRef.update({
      title: "Iced Matcha Latte",
      amount: 350.0,
      category: "FOOD",
      note: "With oat milk",
      updatedAt: pastDate(1000),
    })
  );

  // Reject ghost field (shadow update)
  await assertFails(
    txRef.update({
      isVerified: true,
      updatedAt: pastDate(500),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    txRef.update({
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  // Reject @DocumentId `id` in payload on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("transactions")
      .doc("tx_bad_id")
      .set({
        id: "tx_bad_id",
        userId: ALICE_UID,
        title: "Ghost ID",
        amount: 100,
        type: "EXPENSE",
        category: "FOOD",
        monthKey: "2026-11",
        timestampEpochMs: 1795500000000,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject tampered future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("transactions")
      .doc("tx_future")
      .set({
        userId: ALICE_UID,
        title: "Future Tx",
        amount: 100,
        type: "EXPENSE",
        category: "FOOD",
        monthKey: "2026-11",
        timestampEpochMs: 1795500000000,
        createdAt: new Date(Date.now() + 120000),
        updatedAt: new Date(Date.now() + 120000),
      })
  );

  // Cross-user isolation: Bob cannot read, list, update, or delete Alice's transactions
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_nov_001").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_nov_001").delete()
  );
});

test("Profile, Habits, Goals, Tasks, Reminders, Achievements, Settings: full CRUD & ownership isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = pastDate(8000);

  // Profile
  const profileRef = aliceDb.collection("users").doc(ALICE_UID).collection("profile").doc("main");
  await assertSucceeds(
    profileRef.set({
      userId: ALICE_UID,
      displayName: "Aarav",
      email: "aarav@example.com",
      monthlyBudget: 25000,
      currencySymbol: "₹",
      totalXp: 100,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    profileRef.update({ monthlyBudget: 30000, totalXp: 350, updatedAt: pastDate(1000) })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("profile").doc("main").get()
  );

  // Habit
  const habitRef = aliceDb.collection("users").doc(ALICE_UID).collection("habits").doc("hab_1");
  await assertSucceeds(
    habitRef.set({
      userId: ALICE_UID,
      title: "Morning Run",
      iconKey: "run",
      colorHex: "#00F5A0",
      targetDaysPerWeek: 5,
      currentStreak: 3,
      longestStreak: 7,
      completedDates: ["2026-11-23", "2026-11-24", "2026-11-25"],
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    habitRef.update({
      currentStreak: 4,
      completedDates: ["2026-11-23", "2026-11-24", "2026-11-25", "2026-11-26"],
      updatedAt: pastDate(1000),
    })
  );

  // Goal
  const goalRef = aliceDb.collection("users").doc(ALICE_UID).collection("goals").doc("goal_1");
  await assertSucceeds(
    goalRef.set({
      userId: ALICE_UID,
      title: "New Laptop",
      category: "LAPTOP",
      targetAmount: 80000,
      savedAmount: 15000,
      completed: false,
      targetMonth: "2027-03",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    goalRef.update({ savedAmount: 80000, completed: true, updatedAt: pastDate(1000) })
  );

  // Task
  const taskRef = aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1");
  await assertSucceeds(
    taskRef.set({
      userId: ALICE_UID,
      title: "Pay credit card bill",
      cadence: "DAILY",
      priority: "HIGH",
      status: "TODO",
      dueDateEpochMs: 1795600000000,
      recurring: false,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    taskRef.update({ status: "IN_PROGRESS", updatedAt: pastDate(1000) })
  );

  // Reminder
  const remRef = aliceDb.collection("users").doc(ALICE_UID).collection("reminders").doc("rem_1");
  await assertSucceeds(
    remRef.set({
      userId: ALICE_UID,
      title: "Apartment Rent",
      category: "RENT",
      amount: 18000,
      dueDateEpochMs: 1796100000000,
      recurringMonthly: true,
      paid: false,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(remRef.update({ paid: true, updatedAt: pastDate(1000) }));

  // Achievement
  const achRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("achievements")
    .doc("first_expense");
  await assertSucceeds(
    achRef.set({
      userId: ALICE_UID,
      code: "first_expense",
      xpAwarded: 100,
      unlocked: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Settings
  const setRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("settings")
    .doc("preferences");
  await assertSucceeds(
    setRef.set({
      userId: ALICE_UID,
      themeMode: "DARK",
      notificationsEnabled: true,
      currencySymbol: "₹",
      monthlyBudget: 25000,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    setRef.update({ themeMode: "LIGHT", updatedAt: pastDate(1000) })
  );

  // Cross-user write denial on goals
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("goals")
      .doc("goal_1")
      .update({ savedAmount: 0, updatedAt: pastDate(1000) })
  );
});

test("Hardened rules: anonymous auth blocked, singleton docIds enforced, invalid URLs/hex/enums/bounds/tampering denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const anonDb = testEnv
    .authenticatedContext("anon_user_999", {
      firebase: { sign_in_provider: "anonymous" },
    })
    .firestore();
  const now = pastDate(8000);

  // 1. Anonymous auth token must be rejected even on its own UID path
  await assertFails(
    anonDb
      .collection("users")
      .doc("anon_user_999")
      .collection("profile")
      .doc("main")
      .set({
        userId: "anon_user_999",
        displayName: "Anon",
        monthlyBudget: 1000,
        currencySymbol: "₹",
        totalXp: 0,
        createdAt: now,
        updatedAt: now,
      })
  );

  // 2. Arbitrary docId under profile/ or settings/ is rejected (only 'main' / 'preferences' allowed)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("profile")
      .doc("fake_admin_profile")
      .set({
        userId: ALICE_UID,
        displayName: "Spoof",
        monthlyBudget: 1000,
        currencySymbol: "₹",
        totalXp: 0,
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("settings")
      .doc("evil_settings")
      .set({
        userId: ALICE_UID,
        themeMode: "DARK",
        notificationsEnabled: true,
        currencySymbol: "₹",
        monthlyBudget: 1000,
        createdAt: now,
        updatedAt: now,
      })
  );

  // 3. Non-HTTPS photoUrl (e.g., javascript: or http:) is rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("profile")
      .doc("main")
      .set({
        userId: ALICE_UID,
        displayName: "Aarav",
        photoUrl: "javascript:alert(1)",
        monthlyBudget: 1000,
        currencySymbol: "₹",
        totalXp: 0,
        createdAt: now,
        updatedAt: now,
      })
  );

  // 4. Role escalation / ghost field injection on profile is rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("profile")
      .doc("main")
      .set({
        userId: ALICE_UID,
        displayName: "Aarav",
        role: "ADMIN",
        monthlyBudget: 1000,
        currencySymbol: "₹",
        totalXp: 0,
        createdAt: now,
        updatedAt: now,
      })
  );

  // 5. Invalid habit hex color and impossible streak (currentStreak > longestStreak) rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("habits")
      .doc("hab_bad_color")
      .set({
        userId: ALICE_UID,
        title: "Read",
        iconKey: "book",
        colorHex: "not-a-hex",
        targetDaysPerWeek: 5,
        currentStreak: 1,
        longestStreak: 1,
        completedDates: [],
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("habits")
      .doc("hab_bad_streak")
      .set({
        userId: ALICE_UID,
        title: "Read",
        iconKey: "book",
        colorHex: "#00F5A0",
        targetDaysPerWeek: 5,
        currentStreak: 10,
        longestStreak: 5,
        completedDates: [],
        createdAt: now,
        updatedAt: now,
      })
  );

  // 6. Invalid goal category enum rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("goals")
      .doc("goal_bad_cat")
      .set({
        userId: ALICE_UID,
        title: "Hacked Goal",
        category: "ADMIN_OVERRIDE",
        targetAmount: 1000,
        savedAmount: 0,
        completed: false,
        targetMonth: "2027-01",
        createdAt: now,
        updatedAt: now,
      })
  );

  // 7. Unlocked achievement cannot have xpAwarded inflated via update
  const achRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("achievements")
    .doc("first_expense");
  await assertSucceeds(
    achRef.set({
      userId: ALICE_UID,
      code: "first_expense",
      xpAwarded: 100,
      unlocked: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    achRef.update({
      xpAwarded: 9999,
      unlocked: true,
      updatedAt: pastDate(1000),
    })
  );

  // 8. Arbitrary top-level collection access is denied by default
  await assertFails(aliceDb.collection("admin_config").doc("keys").get());
  await assertFails(aliceDb.collection("admin_config").doc("keys").set({ hack: true }));
});

test("TripSplit: Kotlin-aligned create, list, update preserving immutable fields, delete, and strict guards", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const created = pastDate(10000);
  const createdAtMs = Date.now() - 10000;
  const tripRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("tripsplit")
    .doc("trip_xyz_001");

  const payloadV1 = JSON.stringify({
    v: 1,
    members: [{ id: "m1", name: "You", colorIndex: 0, isSelf: true }],
    expenses: [],
    walletEntries: [],
    settlements: [],
  });

  // 1. Valid create matching TripSplitCloudCodec.buildCreateFields
  await assertSucceeds(
    tripRef.set({
      userId: ALICE_UID,
      title: "xyz",
      destination: "Goa",
      origin: "Bengaluru",
      startDateLabel: "Dec 12",
      endDateLabel: "Dec 15",
      totalBudget: 25000,
      currencySymbol: "₹",
      coverName: "COASTAL",
      waypoints: ["Panaji", "Baga"],
      createdAtMs,
      updatedAtMs: createdAtMs,
      payloadJson: payloadV1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // 2. Owner list query ordered by createdAtMs DESC limited to 50
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("tripsplit")
      .orderBy("createdAtMs", "desc")
      .limit(50)
      .get()
  );

  // 3. Valid update (adding expense into payloadJson) matching TripSplitCloudCodec.buildUpdateFields
  const payloadV2 = JSON.stringify({
    v: 1,
    members: [{ id: "m1", name: "You", colorIndex: 0, isSelf: true }],
    expenses: [
      {
        id: "e1",
        title: "Beach Dinner",
        amount: 1450,
        categoryName: "DINING",
        paidByMemberId: "m1",
        paidFromWallet: false,
        splitModeName: "EQUAL",
        shares: [{ memberId: "m1", amount: 1450 }],
        dateMillis: Date.now() - 5000,
        locationNote: "Baga",
      },
    ],
    walletEntries: [],
    settlements: [],
  });
  await assertSucceeds(
    tripRef.update({
      title: "xyz",
      destination: "Goa",
      origin: "Bengaluru",
      startDateLabel: "Dec 12",
      endDateLabel: "Dec 15",
      totalBudget: 25000,
      currencySymbol: "₹",
      coverName: "COASTAL",
      waypoints: ["Panaji", "Baga"],
      updatedAtMs: Date.now() - 1000,
      payloadJson: payloadV2,
      updatedAt: pastDate(1000),
    })
  );

  // 4. Reject immutable createdAtMs tampering on update
  await assertFails(
    tripRef.update({
      createdAtMs: createdAtMs + 5000,
      updatedAtMs: Date.now() - 500,
      updatedAt: pastDate(500),
    })
  );

  // 5. Reject ghost field injection on update
  await assertFails(
    tripRef.update({
      isAdminTrip: true,
      updatedAtMs: Date.now() - 500,
      updatedAt: pastDate(500),
    })
  );

  // 6. Reject invalid coverName enum on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("tripsplit")
      .doc("trip_bad_cover")
      .set({
        userId: ALICE_UID,
        title: "Bad Cover",
        destination: "Mars",
        origin: "Earth",
        startDateLabel: "Jan 1",
        endDateLabel: "Jan 2",
        totalBudget: 1000,
        currencySymbol: "₹",
        coverName: "INVALID_COVER",
        waypoints: [],
        createdAtMs,
        updatedAtMs: createdAtMs,
        payloadJson: "{}",
        createdAt: created,
        updatedAt: created,
      })
  );

  // 7. Reject oversized payloadJson (> 400000 chars)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("tripsplit")
      .doc("trip_huge")
      .set({
        userId: ALICE_UID,
        title: "Huge",
        destination: "Goa",
        origin: "Blr",
        startDateLabel: "Jan 1",
        endDateLabel: "Jan 2",
        totalBudget: 1000,
        currencySymbol: "₹",
        coverName: "COASTAL",
        waypoints: [],
        createdAtMs,
        updatedAtMs: createdAtMs,
        payloadJson: "x".repeat(400005),
        createdAt: created,
        updatedAt: created,
      })
  );

  // 8. Cross-user & unauthenticated isolation: Bob and unauth cannot read, list, update, or delete
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tripsplit").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("tripsplit").doc("trip_xyz_001").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("tripsplit").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("tripsplit").doc("trip_xyz_001").delete()
  );

  // 9. Owner delete succeeds
  await assertSucceeds(tripRef.delete());
});


