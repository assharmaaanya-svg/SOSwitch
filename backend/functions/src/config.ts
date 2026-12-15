/**
 * Every timing value here is ILLUSTRATIVE (architecture Part X.2, XII.3, XII.4) and is
 * to be set with users and checked in E9. They are configuration, not constants, so a
 * test or a future decision can change them without touching logic.
 */
export interface BackendConfig {
  /** X.2 step 2: no tier-1 delivery receipt within this long -> push tier 2. */
  tDeliverMs: number;
  /** X.2 step 3: nobody has said "I'm going" within this long -> escalate to tier 2. */
  tAckMs: number;
  /** X.2 step 4: still unclaimed -> notify every tier. */
  tAllMs: number;
  /** XII.3: a report within this window of an open incident is merged, not fanned out. */
  mergeWindowMs: number;
  /** XII.3 watchdog: a device silent this long (and not paused) is offline. */
  watchdogSilenceMs: number;
  /** XII.4: this many offline/online flaps within flapWindowMs switches to a digest. */
  flapDigestThreshold: number;
  flapWindowMs: number;
  /** XIII.3 denial of service: incident reports accepted per device per window. */
  incidentRateLimit: number;
  incidentRateWindowMs: number;
  /** FCM time-to-live for an emergency alert. A stale alert is worse than none. */
  alertTtlMs: number;
  /** Upper bound on an ETA a responder may state. */
  maxEtaMinutes: number;
  /** Invites expire; an old code must not admit someone to the circle. */
  inviteTtlMs: number;
  /**
   * Prototype safety: households are demo households unless this is true (X.5). While it
   * is false, every alert is prefixed [TEST] and nothing can be presented as protection.
   */
  allowNonDemoHouseholds: boolean;
  maxDevicesPerHousehold: number;
  /** Longest monitoring pause a user may set before it resumes on its own. */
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

/** Hard limits on untrusted input. These are safety bounds, not tunable behaviour. */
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
