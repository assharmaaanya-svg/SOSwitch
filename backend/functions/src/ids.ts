import { createHash, randomBytes } from "node:crypto";

/**
 * XII.3: the incident ID is hash(deviceId, localIncidentSeq), so however many times a
 * phone retries one upload, it names one incident. The separator cannot occur inside a
 * validated deviceId ([A-Za-z0-9_-]), so ("a", 12) and ("a1", 2) cannot collide.
 */
export function incidentId(deviceId: string, localSeq: number): string {
  return "i_" + createHash("sha256").update(`${deviceId}:${localSeq}`).digest("hex").slice(0, 40);
}

/** Server-generated identifiers. Never accepted from clients. */
export function newId(prefix: string): string {
  return prefix + "_" + randomBytes(12).toString("base64url");
}

/**
 * Invite codes: 10 characters from an unambiguous alphabet, about 50 bits of entropy.
 * Only the SHA-256 of the code is stored, so a database reader cannot use a pending
 * invite.
 */
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export function newInviteCode(): string {
  const b = randomBytes(10);
  return Array.from(b, (x) => ALPHABET[x % ALPHABET.length]).join("");
}
export function inviteKey(code: string): string {
  return createHash("sha256").update(code.trim().toUpperCase()).digest("hex");
}

/** A token is stored under its hash, never as a document ID. */
export function tokenKey(token: string): string {
  return createHash("sha256").update(token).digest("hex").slice(0, 32);
}
