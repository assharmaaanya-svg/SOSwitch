/**
 * Seeds one SYNTHETIC demo household into the EMULATOR for an E3 dry run. Refuses to run
 * anywhere else.
 */
import { initializeApp } from "firebase-admin/app";
import { getFirestore, Timestamp } from "firebase-admin/firestore";

if (!process.env.FIRESTORE_EMULATOR_HOST) {
  console.error("e3-dry-seed only runs against the emulator.");
  process.exit(1);
}
initializeApp({ projectId: "demo-soswitch" });
const db = getFirestore();
(async () => {
  const now = Timestamp.now();
  await db.doc("households/hE3Dry").set({ timezone: "Asia/Dubai", demoMode: true, createdAt: now, schema: 1 });
  await db.doc("households/hE3Dry/members/uE3Target").set({ role: "responder", tier: 1, displayName: "Synthetic Responder", joinedAt: now });
  await db.doc("households/hE3Dry/members/uE3Target/server/fcm").set({ tokens: ["fake-token-dry-run-000000"] });
  console.log("seeded hE3Dry / uE3Target");
})();
