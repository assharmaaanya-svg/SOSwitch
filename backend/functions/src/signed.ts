import { createPublicKey, verify, KeyObject } from "node:crypto";
import { invalid, denied } from "./errors";
import { LIMITS } from "./config";
import { obj, str } from "./validate";

// a device proves which device it is by signing with a p-256 key that never leaves the
// android keystore. it sends the exact bytes it signed and the server verifies them before
// parsing, so kotlin and typescript never have to agree on how to serialise json, which is a
// common reason signatures verify on one side and not the other
//
// the payload names its own household and device so a signature cannot be replayed as
// another device. replaying the same message is handled by callers, since reports are
// idempotent and heartbeat sequence numbers must rise

export interface SignedEnvelope {
  payload: string; // base64 of utf-8 json
  sig: string;     // base64 der ecdsa signature over sha-256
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

// parsed without trusting it, only to find which device key to check against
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
