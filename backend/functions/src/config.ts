// every timing value here is illustrative and should be set with users and checked in E9.
// keeping them as configuration lets a test or a later decision change them without touching
// the logic
export interface BackendConfig {
  // X.2 step 2 pushes tier 2 when no tier 1 phone has confirmed delivery by now
  tDeliverMs: number;
  // X.2 step 3 escalates to tier 2 when nobody has said they are going by now
  tAckMs: number;
  // X.2 step 4 notifies every tier when the incident is still unclaimed
  tAllMs: number;
  // a report this soon after an incident opened is merged into it
  mergeWindowMs: number;
  // a phone silent this long and not paused is offline
  watchdogSilenceMs: number;
  // this many offline and online flaps within flapWindowMs switch to a digest
  flapDigestThreshold: number;
  flapWindowMs: number;
  // incident reports accepted per device per window, to limit abuse
  incidentRateLimit: number;
  incidentRateWindowMs: number;
  // a stale alert is worse than none so alerts expire
  alertTtlMs: number;
  maxEtaMinutes: number;
  // an old invite code must not admit someone to the circle
  inviteTtlMs: number;
  // households are demo households unless this is true, and while it is false every alert
  // says [TEST] so nothing can be presented as protection
  allowNonDemoHouseholds: boolean;
  maxDevicesPerHousehold: number;
  maxPauseMinutes: number;
}

export const DEFAULT_CONFIG: BackendConfig = Object.freeze({
  tDeliverMs: 30_000,
  tAckMs: 90_000,
  tAllMs: 180_000,
  mergeWindowMs: 120_000,
  watchdogSilenceMs: 5 * 60_000,
  flapDigestThreshold: 3,
  flapWindowMs: 60 * 60_000,
  incidentRateLimit: 10,
  incidentRateWindowMs: 10 * 60_000,
  alertTtlMs: 15 * 60_000,
  maxEtaMinutes: 240,
  inviteTtlMs: 7 * 24 * 60 * 60_000,
  allowNonDemoHouseholds: false,
  maxDevicesPerHousehold: 5,
  maxPauseMinutes: 24 * 60,
});

// these bound untrusted input for safety and are not tuning parameters
export const LIMITS = Object.freeze({
  maxEvidenceItems: 20,
  maxEvidenceTypeLength: 64,
  maxAbsLlr: 50,
  maxEvidenceAgeSec: 3600,
  maxSourceDevicesPerIncident: 10,
  maxEvidencePerIncident: 100,
  maxDisplayNameLength: 60,
  maxPayloadBytes: 16_384,
  maxFcmTokensPerMember: 5,
  maxFcmTokenLength: 4096,
  maxProfileFieldLength: 2000,
  maxVersionStringLength: 40,
});
