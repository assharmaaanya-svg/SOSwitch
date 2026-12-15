import type { Firestore } from "firebase-admin/firestore";

/** Firestore layout. Decision 0012 records where and why it departs from XII.2. */
export const paths = {
  user: (db: Firestore, uid: string) => db.collection("users").doc(uid),
  invite: (db: Firestore, key: string) => db.collection("invites").doc(key),
  household: (db: Firestore, hid: string) => db.collection("households").doc(hid),
  members: (db: Firestore, hid: string) => paths.household(db, hid).collection("members"),
  member: (db: Firestore, hid: string, uid: string) => paths.members(db, hid).doc(uid),
  /** Server-only: FCM tokens are kept out of the member document that the circle can read. */
  tokens: (db: Firestore, hid: string, uid: string) =>
    paths.member(db, hid, uid).collection("server").doc("fcm"),
  devices: (db: Firestore, hid: string) => paths.household(db, hid).collection("devices"),
  device: (db: Firestore, hid: string, did: string) => paths.devices(db, hid).doc(did),
  coverage: (db: Firestore, hid: string, did: string) => paths.device(db, hid, did).collection("coverage"),
  incidents: (db: Firestore, hid: string) => paths.household(db, hid).collection("incidents"),
  incident: (db: Firestore, hid: string, iid: string) => paths.incidents(db, hid).doc(iid),
  /** Server-only idempotency records: reportId -> the incident it became or joined. */
  incidentKey: (db: Firestore, hid: string, key: string) =>
    paths.household(db, hid).collection("incidentKeys").doc(key),
  deliveries: (db: Firestore, hid: string, iid: string) => paths.incident(db, hid, iid).collection("deliveries"),
  delivery: (db: Firestore, hid: string, iid: string, uid: string) => paths.deliveries(db, hid, iid).doc(uid),
  timeline: (db: Firestore, hid: string, iid: string) => paths.incident(db, hid, iid).collection("timeline"),
  audit: (db: Firestore, hid: string) => paths.household(db, hid).collection("audit"),
  profile: (db: Firestore, hid: string) => paths.household(db, hid).collection("private").doc("profile"),
};
