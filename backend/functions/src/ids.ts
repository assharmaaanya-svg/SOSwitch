import { createHash, randomBytes } from "node:crypto";

// the incident id is a hash of the device id and its local incident number, so however often
// a phone retries one upload it names one incident. the separator cannot appear in a valid
// device id, so a and 12 can never collide with a1 and 2
export function incidentId(deviceId: string, localSeq: number): string {
  return "i_" + createHash("sha256").update(`${deviceId}:${localSeq}`).digest("hex").slice(0, 40);
}

// one id per member per fan-out round, so a retry of the same round reuses it and the phone
// can recognise a duplicate, while a later round such as a release gets a new id and alerts
// again
export function alertMessageId(hid: string, iid: string, fanOutSeq: number, uid: string): string {
  return "m_" + createHash("sha256").update(`${hid}:${iid}:${fanOutSeq}:${uid}`).digest("hex").slice(0, 32);
}

// generated on the server and never accepted from clients
export function newId(prefix: string): string {
  return prefix + "_" + randomBytes(12).toString("base64url");
}

// ten characters from an unambiguous alphabet give about 50 bits, and only the hash is
// stored so someone reading the database cannot use a pending invite
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export function newInviteCode(): string {
  const b = randomBytes(10);
  return Array.from(b, (x) => ALPHABET[x % ALPHABET.length]).join("");
}
export function inviteKey(code: string): string {
  return createHash("sha256").update(code.trim().toUpperCase()).digest("hex");
}

// tokens are stored under their hash and never used as a document id
export function tokenKey(token: string): string {
  return createHash("sha256").update(token).digest("hex").slice(0, 32);
}
