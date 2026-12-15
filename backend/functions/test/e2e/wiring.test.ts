import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync, sign } from "node:crypto";
import { initializeApp, deleteApp, FirebaseApp } from "firebase/app";
import { getAuth, connectAuthEmulator, signInAnonymously, Auth } from "firebase/auth";
import { getFunctions, connectFunctionsEmulator, httpsCallable, Functions } from "firebase/functions";
import { getFirestore as clientDb, connectFirestoreEmulator, doc, getDoc } from "firebase/firestore";
import { initializeApp as adminInit, getApps } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";

/**
 * End-to-end wiring through the Functions emulator: real callables, real auth tokens from
 * the Auth emulator, real rules, and the real Firestore trigger. It checks that the
 * deployed shape matches what the service tests exercise. It does NOT test FCM: in the
 * emulator the transport is log-only and reports every message as not accepted.
 */
const PROJECT = "demo-soswitch";
const apps: FirebaseApp[] = [];

function client(name: string) {
  const app = initializeApp({ projectId: PROJECT, apiKey: "demo-key", authDomain: "localhost" }, name);
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
  const fns = getFunctions(app);
  connectFunctionsEmulator(fns, "127.0.0.1", 5001);
  const db = clientDb(app);
  connectFirestoreEmulator(db, "127.0.0.1", 8080);
  return { app, auth, fns, db };
}
const call = (fns: Functions, name: string, data: unknown) => httpsCallable(fns, name)(data).then((r) => r.data as any);
async function code(p: Promise<unknown>): Promise<string> {
  try { await p; return "ok"; } catch (e: any) { return String(e.code).replace(/^functions\//, ""); }
}
async function signIn(auth: Auth) { return (await signInAnonymously(auth)).user.uid; }

before(() => { if (getApps().length === 0) adminInit({ projectId: PROJECT }); });
after(async () => { for (const a of apps) await deleteApp(a); });

test("callables: auth comes from the token, not the request body", async () => {
  const anon = client("anon");
  assert.equal(await code(call(anon.fns, "createHousehold", { timezone: "Asia/Dubai", displayName: "X", role: "admin" })), "unauthenticated");
  const a = client("a");
  await signIn(a.auth);
  const { householdId } = await call(a.fns, "createHousehold", { timezone: "Asia/Dubai", displayName: "Synthetic Admin", role: "admin" });
  assert.match(householdId, /^h_/);
  assert.equal((await getDoc(doc(a.db, `households/${householdId}`))).data()!.demoMode, true);
  const b = client("b");
  await signIn(b.auth);
  assert.equal(await code(getDoc(doc(b.db, `households/${householdId}`))), "permission-denied");
  assert.equal(await code(call(b.fns, "createInvite", { householdId, role: "admin", tier: 1 })), "permission-denied");
  assert.equal(await code(call(b.fns, "createInvite", { householdId, role: "admin", tier: 1, uid: "spoofed" })), "invalid-argument");
});

test("device report -> callable -> incident -> Firestore trigger fan-out, honestly recorded as NOT accepted", async () => {
  const admin = client("admin2");
  await signIn(admin.auth);
  const { householdId: hid } = await call(admin.fns, "createHousehold", { timezone: "Asia/Dubai", displayName: "Synthetic Admin", role: "admin" });
  const person = client("person2");
  await signIn(person.auth);
  const inv = await call(admin.fns, "createInvite", { householdId: hid, role: "protected" });
  await call(person.fns, "acceptInvite", { code: inv.code, displayName: "Synthetic Person" });
  await call(admin.fns, "registerToken", { householdId: hid, token: "fake-token-e2e-admin-000000" });
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const spki = publicKey.export({ type: "spki", format: "der" }).toString("base64");
  const { deviceId } = await call(person.fns, "registerDevice", { householdId: hid, publicKey: spki, appVersion: "0.1.0-e2e" });
  const bytes = Buffer.from(JSON.stringify({
    schema: "incident-report/1", householdId: hid, deviceId, localSeq: 1, trigger: "explicit_help",
    gateOutcome: "cancel_window_elapsed", detectedAtDevice: new Date().toISOString(), evidence: [],
    engineVersion: "0.1.0-e2e", modelVersions: {}, demoMode: true,
  }));
  const env = { payload: bytes.toString("base64"), sig: sign("sha256", bytes, privateKey).toString("base64") };
  assert.equal(await code(call(admin.fns, "ingestIncident", env)), "permission-denied", "the admin is not the device's owner");
  const r = await call(person.fns, "ingestIncident", env);
  assert.equal(r.created, true);

  const adb = getFirestore();
  const ref = adb.doc(`households/${hid}/incidents/${r.incidentId}`);
  let done = false;
  for (let i = 0; i < 60 && !done; i++) {
    done = ((await ref.get()).data()?.fanOutDoneSeq ?? 0) >= 1;
    if (!done) await new Promise((res) => setTimeout(res, 250));
  }
  assert.ok(done, "the fanOut trigger ran");
  const del = (await ref.collection("deliveries").get()).docs.map((x) => x.data());
  assert.equal(del.length, 1);
  assert.ok(del[0].dispatchedAt, "dispatch is recorded");
  assert.equal(del[0].fcmAcceptedAt, null, "the emulator never pretends FCM accepted anything");
  assert.deepEqual(del[0].fcmLast.errorCodes, ["transport/log-only"]);
  assert.equal(del[0].deliveredAt, null);
});
