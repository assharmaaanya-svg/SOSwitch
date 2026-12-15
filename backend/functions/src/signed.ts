import { createPublicKey, verify, KeyObject } from "node:crypto";
import { invalid, denied } from "./errors";
import { LIMITS } from "./config";
import { obj, str } from "./validate";

/**
 * Device-signed messages.
 *
 * A device proves which device it is by signing with a P-256 key that never leaves it
 * (the Android Keystore), whose public half was registered with the household. The device
 * sends the EXACT bytes it signed, base64-encoded, and the server verifies those bytes
 * before parsing them. Nothing is re-serialised, so the Kotlin and TypeScript sides never
 * have to agree on how to canonicalise JSON -- a classic source of signatures that verify
 * on one side and not the other.
 *
 * The payload names its own householdId and deviceId, so a signature captured from one
 * device cannot be replayed as another. Replay of the SAME message is handled by the
 * callers: incident reports are idempotent by ID, heartbeats by a rising sequence number.
 */

export interface SignedEnvelope {
  payload: string; // base64 of UTF-8 JSON
  sig: string;     // base64 of a DER-encoded ECDSA signature, SHA-256
}

export function envelope(v: unknown): SignedEnvelope {
  const o = obj(v, "request", ["payload", "sig"]);
  return {
    payload: str(o.payload, "payload", Math.ceil(LIMITS.maxPayloadBytes * 4 / 3) + 4),
    sig: str(o.sig, "sig", 200),
  };
}

function strictBase64(s: string, name: string): Buffer {
  if (!/^[A-Za-z0-9+/]*={0,2}$/.test(s) || s.length % 4 !== 0) throw invalid(`${name} is not base64.`);
  return Buffer.from(s, "base64");
}

/** Parse WITHOUT trusting: used only to find which device key to verify against. */
export function unverifiedPayload(env: SignedEnvelope): { bytes: Buffer; json: unknown } {
  const bytes = strictBase64(env.payload, "payload");
  if (bytes.length > LIMITS.maxPayloadBytes) throw invalid("payload too large.");
  let json: unknown;
  try {
    json = JSON.parse(bytes.toString("utf8"));
  } catch {
    throw invalid("payload is not JSON.");
  }
  return { bytes, json };
}

/** Accept only an EC P-256 public key in SPKI DER form. */
export function parseDevicePublicKey(spkiBase64: string): KeyObject {
  let key: KeyObject;
  try {
    key = createPublicKey({ key: strictBase64(spkiBase64, "publicKey"), format: "der", type: "spki" });
  } catch {
    throw invalid("publicKey is not a valid SPKI public key.");
  }
  if (key.asymmetricKeyType !== "ec" || key.asymmetricKeyDetails?.namedCurve !== "prime256v1") {
    throw invalid("publicKey must be an EC P-256 key.");
  }
  return key;
}

export function verifyDeviceSignature(bytes: Buffer, sigBase64: string, spkiBase64: string): void {
  const key = parseDevicePublicKey(spkiBase64);
  let ok = false;
  try {
    ok = verify("sha256", bytes, key, strictBase64(sigBase64, "sig"));
  } catch {
    ok = false;
  }
  if (!ok) throw denied("Device signature did not verify.");
}
