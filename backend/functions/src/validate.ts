import { invalid } from "./errors";
import { LIMITS } from "./config";
import {
  EvidenceItem, GATE_OUTCOMES, HeartbeatReport, IncidentReport, TRIGGERS,
} from "./model";

/**
 * Validation of untrusted input. Every function either returns a value of the declared
 * type or throws invalid-argument. Nothing here is lenient: an unknown field, a wrong
 * type or an out-of-range number is rejected rather than coerced, because a coerced
 * emergency report is a report nobody actually sent.
 */

export function isPlainObject(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v)
    && Object.getPrototypeOf(v) === Object.prototype;
}

export function obj(v: unknown, name: string, allowed: readonly string[]): Record<string, unknown> {
  if (!isPlainObject(v)) throw invalid(`${name} must be an object.`);
  for (const k of Object.keys(v)) {
    if (!allowed.includes(k)) throw invalid(`${name} has an unexpected field "${k}".`);
  }
  return v;
}

export function str(v: unknown, name: string, max: number, min = 1): string {
  if (typeof v !== "string") throw invalid(`${name} must be a string.`);
  if (v.length < min || v.length > max) throw invalid(`${name} must be ${min}-${max} characters.`);
  if (/[\u0000-\u001f\u007f]/.test(v)) throw invalid(`${name} contains control characters.`);
  return v;
}

export function id(v: unknown, name: string): string {
  const s = str(v, name, 128);
  if (!/^[A-Za-z0-9_-]+$/.test(s)) throw invalid(`${name} has invalid characters.`);
  return s;
}

/** An identifier that must also fit a tighter length bound. Rejected, never truncated. */
export function idMax(v: unknown, name: string, max: number): string {
  const s = id(v, name);
  if (s.length > max) throw invalid(`${name} must be at most ${max} characters.`);
  return s;
}

export function int(v: unknown, name: string, min: number, max: number): number {
  if (typeof v !== "number" || !Number.isSafeInteger(v) || v < min || v > max) {
    throw invalid(`${name} must be an integer in [${min}, ${max}].`);
  }
  return v;
}

export function num(v: unknown, name: string, min: number, max: number): number {
  if (typeof v !== "number" || !Number.isFinite(v) || v < min || v > max) {
    throw invalid(`${name} must be a finite number in [${min}, ${max}].`);
  }
  return v;
}

export function bool(v: unknown, name: string): boolean {
  if (typeof v !== "boolean") throw invalid(`${name} must be a boolean.`);
  return v;
}

export function oneOf<T extends string | number>(v: unknown, name: string, options: readonly T[]): T {
  if (!options.includes(v as T)) throw invalid(`${name} must be one of ${options.join(", ")}.`);
  return v as T;
}

/** E.164: "+" then 8-15 digits, first digit not zero. */
export function e164(v: unknown, name: string): string {
  const s = str(v, name, 16);
  if (!/^\+[1-9][0-9]{7,14}$/.test(s)) throw invalid(`${name} must be an E.164 number.`);
  return s;
}

/** IANA time-zone name, checked against the runtime's own time-zone database. */
export function timeZone(v: unknown, name: string): string {
  const s = str(v, name, 64);
  try {
    new Intl.DateTimeFormat("en", { timeZone: s });
  } catch {
    throw invalid(`${name} is not a recognised time zone.`);
  }
  return s;
}

export function isoTimestamp(v: unknown, name: string): string {
  const s = str(v, name, 40);
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?(Z|[+-]\d\d:\d\d)$/.test(s) || Number.isNaN(Date.parse(s))) {
    throw invalid(`${name} must be an ISO-8601 timestamp.`);
  }
  return s;
}

function evidenceItem(v: unknown, i: number): EvidenceItem {
  const o = obj(v, `evidence[${i}]`, ["type", "group", "score", "llr", "ageSec"]);
  return {
    type: idMax(o.type, `evidence[${i}].type`, LIMITS.maxEvidenceTypeLength),
    group: oneOf(o.group, `evidence[${i}].group`,
      ["IMPACT", "IMMOBILITY", "VOICE", "ALARM", "RESPONSE", "ROUTINE"] as const),
    score: num(o.score, `evidence[${i}].score`, 0, 1),
    llr: num(o.llr, `evidence[${i}].llr`, -LIMITS.maxAbsLlr, LIMITS.maxAbsLlr),
    ageSec: num(o.ageSec, `evidence[${i}].ageSec`, 0, LIMITS.maxEvidenceAgeSec),
  };
}

export function incidentReport(v: unknown): IncidentReport {
  const o = obj(v, "report", [
    "schema", "householdId", "deviceId", "localSeq", "trigger", "gateOutcome",
    "detectedAtDevice", "evidence", "engineVersion", "modelVersions", "demoMode",
  ]);
  if (o.schema !== "incident-report/1") throw invalid("Unsupported report schema.");
  if (!Array.isArray(o.evidence)) throw invalid("evidence must be an array.");
  if (o.evidence.length > LIMITS.maxEvidenceItems) throw invalid("Too many evidence items.");
  const mv = obj(o.modelVersions ?? {}, "modelVersions",
    Object.keys(isPlainObject(o.modelVersions) ? o.modelVersions : {}));
  const modelVersions: Record<string, string> = {};
  if (Object.keys(mv).length > 10) throw invalid("Too many model versions.");
  for (const [k, val] of Object.entries(mv)) {
    modelVersions[id(k, "modelVersions key")] = str(val, `modelVersions.${k}`, LIMITS.maxVersionStringLength);
  }
  return {
    schema: "incident-report/1",
    householdId: id(o.householdId, "householdId"),
    deviceId: id(o.deviceId, "deviceId"),
    localSeq: int(o.localSeq, "localSeq", 0, Number.MAX_SAFE_INTEGER),
    trigger: oneOf(o.trigger, "trigger", TRIGGERS),
    gateOutcome: oneOf(o.gateOutcome, "gateOutcome", GATE_OUTCOMES),
    detectedAtDevice: isoTimestamp(o.detectedAtDevice, "detectedAtDevice"),
    evidence: o.evidence.map(evidenceItem),
    engineVersion: str(o.engineVersion, "engineVersion", LIMITS.maxVersionStringLength),
    modelVersions,
    demoMode: bool(o.demoMode, "demoMode"),
  };
}

export function heartbeatReport(v: unknown): HeartbeatReport {
  const o = obj(v, "heartbeat", ["schema", "householdId", "deviceId", "seq", "uptimeSec", "status", "appVersion"]);
  if (o.schema !== "heartbeat/1") throw invalid("Unsupported heartbeat schema.");
  const s = obj(o.status, "status", ["mic", "imu", "net"]);
  return {
    schema: "heartbeat/1",
    householdId: id(o.householdId, "householdId"),
    deviceId: id(o.deviceId, "deviceId"),
    seq: int(o.seq, "seq", 0, Number.MAX_SAFE_INTEGER),
    uptimeSec: int(o.uptimeSec, "uptimeSec", 0, 10 * 365 * 24 * 3600),
    status: { mic: bool(s.mic, "status.mic"), imu: bool(s.imu, "status.imu"), net: bool(s.net, "status.net") },
    appVersion: str(o.appVersion, "appVersion", LIMITS.maxVersionStringLength),
  };
}
