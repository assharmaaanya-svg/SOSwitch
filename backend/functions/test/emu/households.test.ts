import { test } from "node:test";
import assert from "node:assert/strict";
import * as hh from "../../src/services/households";
import * as dev from "../../src/services/devices";
import * as prof from "../../src/services/profile";
import { paths } from "../../src/paths";
import { household, makeDeps, newKeyPair, rejectsWith, uniq } from "./helpers";

// the admin sdk ignores security rules, so each of these checks only exists because the
// service code makes it

test("every service refuses an unauthenticated caller", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await rejectsWith(hh.createHousehold(d, undefined, { timezone: "Asia/Dubai", displayName: "X", role: "admin" }), "unauthenticated");
  await rejectsWith(hh.createInvite(d, undefined, { householdId: h.hid, role: "responder", tier: 1 }), "unauthenticated");
  await rejectsWith(hh.acceptInvite(d, undefined, { code: "AAAAAAAAAA", displayName: "X" }), "unauthenticated");
  await rejectsWith(prof.readProfile(d, undefined, { householdId: h.hid }), "unauthenticated");
  await rejectsWith(dev.registerDevice(d, { uid: "" }, { householdId: h.hid, publicKey: "x", appVersion: "1" }), "unauthenticated");
});

test("a non-member gets the same answer whether or not the household exists", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const stranger = { uid: uniq("uStranger") };
  await rejectsWith(hh.createInvite(d, stranger, { householdId: h.hid, role: "responder", tier: 1 }), "permission-denied");
  await rejectsWith(hh.createInvite(d, stranger, { householdId: "hDoesNotExist", role: "responder", tier: 1 }), "permission-denied");
});

test("only the protected person or an admin can invite, and only an admin can invite a protected person", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await rejectsWith(hh.createInvite(d, { uid: h.r1[0] }, { householdId: h.hid, role: "responder", tier: 1 }), "permission-denied");
  await rejectsWith(hh.createInvite(d, { uid: h.r1[0] }, { householdId: h.hid, role: "admin", tier: 1 }), "permission-denied");
  assert.ok((await hh.createInvite(d, { uid: h.person }, { householdId: h.hid, role: "responder", tier: 2 })).code);
  await rejectsWith(hh.createInvite(d, { uid: h.person }, { householdId: h.hid, role: "protected" }), "permission-denied");
  await rejectsWith(hh.createInvite(d, { uid: h.admin }, { householdId: h.hid, role: "protected" }), "failed-precondition");
});

test("invites: single use, expire, and an unknown, used or expired code look identical", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { code } = await hh.createInvite(d, { uid: h.admin }, { householdId: h.hid, role: "responder", tier: 1 });
  await hh.acceptInvite(d, { uid: uniq("uA") }, { code, displayName: "First" });
  await rejectsWith(hh.acceptInvite(d, { uid: uniq("uB") }, { code, displayName: "Second" }), "not-found");
  await rejectsWith(hh.acceptInvite(d, { uid: uniq("uC") }, { code: "ZZZZZZZZZZ", displayName: "Guess" }), "not-found");
  const late = await hh.createInvite(d, { uid: h.admin }, { householdId: h.hid, role: "responder", tier: 1 });
  d.clock.advance(d.config.inviteTtlMs);
  await rejectsWith(hh.acceptInvite(d, { uid: uniq("uD") }, { code: late.code, displayName: "Late" }), "not-found");
});

test("two people racing for one invite: exactly one joins", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { code } = await hh.createInvite(d, { uid: h.admin }, { householdId: h.hid, role: "responder", tier: 1 });
  const res = await Promise.allSettled([1, 2, 3, 4].map((i) => hh.acceptInvite(d, { uid: uniq(`uRace${i}`) }, { code, displayName: `R${i}` })));
  assert.equal(res.filter((r) => r.status === "fulfilled").length, 1);
});

test("nobody can change their own role; a responder cannot promote anyone; the protected person cannot be demoted", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  await rejectsWith(hh.updateMember(d, { uid: h.r1[0] }, { householdId: h.hid, uid: h.r1[0], role: "admin" }), "permission-denied");
  await rejectsWith(hh.updateMember(d, { uid: h.r1[0] }, { householdId: h.hid, uid: h.r1[1], role: "admin" }), "permission-denied");
  await rejectsWith(hh.updateMember(d, { uid: h.admin }, { householdId: h.hid, uid: h.admin, tier: 3 }), "permission-denied");
  await rejectsWith(hh.updateMember(d, { uid: h.admin }, { householdId: h.hid, uid: h.person, role: "responder" }), "permission-denied");
  await rejectsWith(hh.updateMember(d, { uid: h.admin }, { householdId: h.hid, uid: h.r1[0], role: "protected" }), "invalid-argument");
  await hh.updateMember(d, { uid: h.person }, { householdId: h.hid, uid: h.r1[0], tier: 2 });
  assert.equal((await paths.member(d.db, h.hid, h.r1[0]).get()).data()!.tier, 2);
});

test("every circle change is audited and pushed to the protected person and admins", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await hh.updateMember(d, { uid: h.admin }, { householdId: h.hid, uid: h.r1[0], tier: 3 });
  const pushed = d.transport.ofKind("circle_changed");
  assert.equal(pushed.length, 2);
  const audits = (await paths.audit(d.db, h.hid).where("type", "==", "member_updated").get()).docs;
  assert.equal(audits.length, 1);
  assert.equal(audits[0].data().by, h.admin);
});

test("removal: a member may leave; the protected person can neither leave nor be removed", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  await hh.removeMember(d, { uid: h.r1[0] }, { householdId: h.hid, uid: h.r1[0] });
  assert.equal((await paths.member(d.db, h.hid, h.r1[0]).get()).exists, false);
  assert.equal((await paths.tokens(d.db, h.hid, h.r1[0]).get()).exists, false, "tokens go with the member");
  await rejectsWith(hh.removeMember(d, { uid: h.r1[1] }, { householdId: h.hid, uid: h.admin }), "permission-denied");
  await rejectsWith(hh.removeMember(d, { uid: h.person }, { householdId: h.hid, uid: h.person }), "permission-denied");
  await rejectsWith(hh.removeMember(d, { uid: h.admin }, { householdId: h.hid, uid: h.person }), "permission-denied");
});

test("prototype safety: a non-demo household cannot be created while the flag is off", async () => {
  const d = makeDeps();
  await rejectsWith(hh.createHousehold(d, { uid: uniq("u") }, { timezone: "Asia/Dubai", displayName: "X", role: "admin", demoMode: false }), "failed-precondition");
  await rejectsWith(hh.createHousehold(d, { uid: uniq("u") }, { timezone: "Not/AZone", displayName: "X", role: "admin" }), "invalid-argument");
});

test("push tokens: own only, capped, and never duplicated", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const me = { uid: h.r1[0] };
  for (let i = 0; i < 8; i++) await hh.registerToken(d, me, { householdId: h.hid, token: `fake-token-rotation-${i}-xxxxxx` });
  await hh.registerToken(d, me, { householdId: h.hid, token: "fake-token-rotation-7-xxxxxx" });
  const tokens = (await paths.tokens(d.db, h.hid, h.r1[0]).get()).data()!.tokens;
  assert.equal(tokens.length, 5);
  assert.equal(new Set(tokens).size, 5);
  await rejectsWith(hh.registerToken(d, { uid: uniq("uX") }, { householdId: h.hid, token: "fake-token-intruder-xxxxxx" }), "permission-denied");
});

test("devices: only the protected person registers one, only a P-256 key is accepted, and the count is bounded", async () => {
  const d = makeDeps({ maxDevicesPerHousehold: 2 });
  const h = await household(d, [1, 0, 0]);
  const kp = newKeyPair();
  await rejectsWith(dev.registerDevice(d, { uid: h.r1[0] }, { householdId: h.hid, publicKey: kp.spki, appVersion: "1" }), "permission-denied");
  await rejectsWith(dev.registerDevice(d, { uid: h.person }, { householdId: h.hid, publicKey: "AAAA", appVersion: "1" }), "invalid-argument");
  await dev.registerDevice(d, { uid: h.person }, { householdId: h.hid, publicKey: kp.spki, appVersion: "1" });
  await rejectsWith(dev.registerDevice(d, { uid: h.person }, { householdId: h.hid, publicKey: kp.spki, appVersion: "1" }), "failed-precondition");
});

test("restricted profile: owner/admin any time; responder only for an open incident they were alerted to; every read audited", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await prof.setProfile(d, { uid: h.person }, { householdId: h.hid, address: "Synthetic address 1", accessNotes: "synthetic note" });
  await rejectsWith(prof.setProfile(d, { uid: h.r1[0] }, { householdId: h.hid, address: "x" }), "permission-denied");
  assert.equal((await prof.readProfile(d, { uid: h.admin }, { householdId: h.hid })).address, "Synthetic address 1");
  await rejectsWith(prof.readProfile(d, { uid: h.r1[0] }, { householdId: h.hid }), "permission-denied");
  await rejectsWith(prof.readProfile(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: "i_nope" }), "permission-denied");
  await rejectsWith(prof.readProfile(d, { uid: uniq("uOut") }, { householdId: h.hid }), "permission-denied");
  const reads = (await paths.audit(d.db, h.hid).where("type", "==", "profile_read").get()).docs;
  assert.equal(reads.length, 1, "only the successful read is audited");
  assert.equal(JSON.stringify(reads[0].data()).includes("synthetic note"), false, "the audit never holds the contents");
});

test("medical notes are refused, never returned, and removed from an older stored profile", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await rejectsWith(prof.setProfile(d, { uid: h.person }, { householdId: h.hid, medicalNotes: "synthetic" }), "invalid-argument");
  await rejectsWith(prof.setProfile(d, { uid: h.admin }, { householdId: h.hid, address: "Synthetic 2", medicalNotes: "synthetic" }), "invalid-argument");
  // a profile written before the removal, seeded directly as the server could have stored it
  await paths.profile(d.db, h.hid).set({ address: "Synthetic 3", medicalNotes: "synthetic legacy" });
  const read = await prof.readProfile(d, { uid: h.person }, { householdId: h.hid });
  assert.deepEqual(Object.keys(read).sort(), ["accessNotes", "address"]);
  assert.equal(JSON.stringify(read).includes("legacy"), false);
  await prof.setProfile(d, { uid: h.person }, { householdId: h.hid, accessNotes: "ring twice" });
  const stored = (await paths.profile(d.db, h.hid).get()).data()!;
  assert.equal("medicalNotes" in stored, false, "the next save deletes the old field");
  assert.equal(stored.address, "Synthetic 3");
});
