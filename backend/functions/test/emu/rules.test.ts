import { test, before, after } from "node:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import {
  initializeTestEnvironment, RulesTestEnvironment, assertFails, assertSucceeds,
} from "@firebase/rules-unit-testing";
import {
  doc, getDoc, setDoc, updateDoc, deleteDoc, collection, getDocs, collectionGroup, query, where,
} from "firebase/firestore";

/**
 * Security rules, tested directly against the emulator with real client SDK requests.
 * Each "cannot" in the requirement list has at least one test here, and every collection
 * is checked for client writes, which must all fail.
 */
let env: RulesTestEnvironment;
const H = "hRulesA";
const OTHER = "hRulesB";

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-soswitch-rules",
    firestore: { rules: readFileSync(join(__dirname, "../../../../firestore.rules"), "utf8") },
  });
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    for (const hid of [H, OTHER]) {
      await setDoc(doc(db, `households/${hid}`), { timezone: "Asia/Dubai", demoMode: true });
      await setDoc(doc(db, `households/${hid}/members/person-${hid}`), { role: "protected", tier: null, displayName: "P" });
      await setDoc(doc(db, `households/${hid}/members/admin-${hid}`), { role: "admin", tier: 1, displayName: "A" });
      await setDoc(doc(db, `households/${hid}/members/resp-${hid}`), { role: "responder", tier: 1, displayName: "R" });
      await setDoc(doc(db, `households/${hid}/members/resp-${hid}/server/fcm`), { tokens: ["secret-token"] });
      await setDoc(doc(db, `households/${hid}/devices/dev1`), { ownerUid: `person-${hid}`, status: "active" });
      await setDoc(doc(db, `households/${hid}/devices/dev1/coverage/c1`), { event: "online" });
      await setDoc(doc(db, `households/${hid}/incidents/inc1`), { state: "alerting", tier: 1 });
      await setDoc(doc(db, `households/${hid}/incidents/inc1/deliveries/resp-${hid}`), { deliveredAt: null });
      await setDoc(doc(db, `households/${hid}/incidents/inc1/timeline/000001`), { type: "opened" });
      await setDoc(doc(db, `households/${hid}/incidentKeys/inc1`), { incidentId: "inc1" });
      await setDoc(doc(db, `households/${hid}/audit/a1`), { type: "profile_read" });
      await setDoc(doc(db, `households/${hid}/e3Trials/t1`), { targetUid: `resp-${hid}` });
      await setDoc(doc(db, `households/${hid}/private/profile`), { medicalNotes: "synthetic" });
    }
    await setDoc(doc(db, `users/resp-${H}`), { households: [H] });
    await setDoc(doc(db, "invites/abc"), { householdId: H, role: "admin" });
  });
});

after(async () => {
  await env?.cleanup();
});

const as = (uid: string) => env.authenticatedContext(uid).firestore();
const anon = () => env.unauthenticatedContext().firestore();
const person = () => as(`person-${H}`);
const admin = () => as(`admin-${H}`);
const resp = () => as(`resp-${H}`);
const outsider = () => as(`resp-${OTHER}`);

test("unauthenticated users can read nothing", async () => {
  const db = anon();
  for (const p of [`households/${H}`, `households/${H}/members/person-${H}`, `households/${H}/incidents/inc1`,
    `households/${H}/devices/dev1`, `users/resp-${H}`]) {
    await assertFails(getDoc(doc(db, p)));
  }
});

test("a member can read their household, circle, devices, incidents, deliveries and timeline", async () => {
  const db = resp();
  for (const p of [`households/${H}`, `households/${H}/members/person-${H}`, `households/${H}/devices/dev1`,
    `households/${H}/devices/dev1/coverage/c1`, `households/${H}/incidents/inc1`,
    `households/${H}/incidents/inc1/deliveries/resp-${H}`, `households/${H}/incidents/inc1/timeline/000001`]) {
    await assertSucceeds(getDoc(doc(db, p)));
  }
  await assertSucceeds(getDocs(collection(db, `households/${H}/incidents`)));
  await assertSucceeds(getDoc(doc(db, `users/resp-${H}`)));
});

test("a member of another household can read nothing of this one", async () => {
  const db = outsider();
  for (const p of [`households/${H}`, `households/${H}/members/person-${H}`, `households/${H}/incidents/inc1`,
    `households/${H}/incidents/inc1/deliveries/resp-${H}`, `households/${H}/devices/dev1`, `households/${H}/audit/a1`,
    `users/resp-${H}`]) {
    await assertFails(getDoc(doc(db, p)));
  }
  await assertFails(getDocs(collection(db, `households/${H}/incidents`)));
});

test("listing households, and collection-group queries across households, are denied", async () => {
  await assertFails(getDocs(collection(resp(), "households")));
  await assertFails(getDocs(collectionGroup(resp(), "incidents")));
  await assertFails(getDocs(query(collectionGroup(resp(), "members"), where("role", "==", "admin"))));
  await assertFails(getDocs(collection(resp(), "users")));
});

test("push tokens, idempotency keys, invites and the private profile are unreadable by every client", async () => {
  for (const db of [person(), admin(), resp()]) {
    await assertFails(getDoc(doc(db, `households/${H}/members/resp-${H}/server/fcm`)));
    await assertFails(getDoc(doc(db, `households/${H}/incidentKeys/inc1`)));
    await assertFails(getDoc(doc(db, `households/${H}/private/profile`)));
    await assertFails(getDoc(doc(db, "invites/abc")));
  }
});

test("the audit trail and E3 trials: protected person and admin only", async () => {
  await assertSucceeds(getDoc(doc(person(), `households/${H}/audit/a1`)));
  await assertSucceeds(getDoc(doc(admin(), `households/${H}/audit/a1`)));
  await assertFails(getDoc(doc(resp(), `households/${H}/audit/a1`)));
  await assertSucceeds(getDoc(doc(admin(), `households/${H}/e3Trials/t1`)));
  await assertFails(getDoc(doc(resp(), `households/${H}/e3Trials/t1`)));
});

test("a responder cannot make themselves admin, or change anyone's role", async () => {
  await assertFails(updateDoc(doc(resp(), `households/${H}/members/resp-${H}`), { role: "admin" }));
  await assertFails(setDoc(doc(resp(), `households/${H}/members/resp-${H}`), { role: "admin", tier: 1, displayName: "R" }));
  await assertFails(updateDoc(doc(admin(), `households/${H}/members/resp-${H}`), { role: "admin" }));
  await assertFails(setDoc(doc(outsider(), `households/${H}/members/resp-${OTHER}`), { role: "admin" }));
});

test("no client can write incident state, deliveries, timeline, devices or coverage", async () => {
  for (const db of [person(), admin(), resp()]) {
    await assertFails(updateDoc(doc(db, `households/${H}/incidents/inc1`), { state: "resolved" }));
    await assertFails(setDoc(doc(db, `households/${H}/incidents/fake`), { state: "alerting" }));
    await assertFails(deleteDoc(doc(db, `households/${H}/incidents/inc1`)));
    await assertFails(updateDoc(doc(db, `households/${H}/incidents/inc1/deliveries/resp-${H}`), { deliveredAt: new Date() }));
    await assertFails(setDoc(doc(db, `households/${H}/incidents/inc1/deliveries/admin-${H}`), { deliveredAt: new Date() }));
    await assertFails(setDoc(doc(db, `households/${H}/incidents/inc1/timeline/999999`), { type: "resolved" }));
    await assertFails(setDoc(doc(db, `households/${H}/devices/fake`), { ownerUid: "x", publicKey: "k" }));
    await assertFails(updateDoc(doc(db, `households/${H}/devices/dev1`), { lastHeartbeatAt: new Date() }));
    await assertFails(setDoc(doc(db, `households/${H}/devices/dev1/coverage/c2`), { event: "online" }));
  }
});

test("no client can write households, profiles, audit, invites, tokens, or user records", async () => {
  for (const db of [person(), admin(), resp(), anon()]) {
    await assertFails(setDoc(doc(db, "households/new"), { demoMode: false }));
    await assertFails(updateDoc(doc(db, `households/${H}`), { demoMode: false }));
    await assertFails(setDoc(doc(db, `households/${H}/private/profile`), { medicalNotes: "x" }));
    await assertFails(setDoc(doc(db, `households/${H}/audit/forged`), { type: "x" }));
    await assertFails(deleteDoc(doc(db, `households/${H}/audit/a1`)));
    await assertFails(setDoc(doc(db, "invites/forged"), { householdId: H, role: "admin" }));
    await assertFails(setDoc(doc(db, `households/${H}/members/resp-${H}/server/fcm`), { tokens: ["x"] }));
    await assertFails(setDoc(doc(db, `users/resp-${H}`), { households: [OTHER] }));
    await assertFails(setDoc(doc(db, `households/${H}/e3Trials/t2`), { receipt: {} }));
  }
});
