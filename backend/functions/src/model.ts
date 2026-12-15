/** Firestore data model, architecture Part XII.2, with the refinements in decision 0012. */

export const ROLES = ["protected", "responder", "admin"] as const;
export type Role = (typeof ROLES)[number];

export const TIERS = [1, 2, 3] as const;
export type Tier = (typeof TIERS)[number];

/**
 * XII.2 triggers: what led the phone to raise the alert. The phone only uploads after its
 * verification gate (Part VI.3) has ended in an alert; `gateOutcome` records which gate
 * exit that was, so the backend can refuse a report that claims none.
 */
export const TRIGGERS = ["checkin_timeout", "explicit_help", "alarm", "inactivity"] as const;
export type Trigger = (typeof TRIGGERS)[number];

export const GATE_OUTCOMES = ["checkin_timeout", "user_help", "cancel_window_elapsed"] as const;
export type GateOutcome = (typeof GATE_OUTCOMES)[number];

/** Incident state. "alerting" is open and unclaimed. */
export const INCIDENT_STATES = ["alerting", "claimed", "arrived", "resolved"] as const;
export type IncidentState = (typeof INCIDENT_STATES)[number];
export const OPEN_STATES: IncidentState[] = ["alerting", "claimed", "arrived"];

export const RESOLUTION_OUTCOMES = [
  "person_ok", "help_given", "false_alarm", "emergency_services", "other",
] as const;
export type ResolutionOutcome = (typeof RESOLUTION_OUTCOMES)[number];

/**
 * The six things that happen to one alert after the backend decides to send it. They are
 * different events and are stored as different fields; none implies the next. X.3 calls
 * the first two together "dispatched (FCM accepted)"; they are split here because a send
 * attempt that FCM rejects must not look like a send that FCM took.
 *
 *  1 dispatchedAt         the backend called the transport
 *  2 fcmAcceptedAt        FCM accepted the message for at least one of the member's tokens
 *  3 deliveredAt          the responder's device reported receiving it (onMessageReceived)
 *  4 notificationPostedAt the device reported posting a visible notification. This is NOT
 *                         proof that a person saw it: only that it was put on screen
 *  5 openedAt             the responder opened the alert (X.3 "seen")
 *  6 respondedAt          the responder answered "I'm going" or "I can't"
 */
export const RECEIPT_KINDS = ["delivered", "notification_posted", "opened"] as const;
export type ReceiptKind = (typeof RECEIPT_KINDS)[number];
export const RECEIPT_FIELD: Record<ReceiptKind, string> = {
  delivered: "deliveredAt",
  notification_posted: "notificationPostedAt",
  opened: "openedAt",
};

export const RESPONSES = ["going", "cannot"] as const;
export type ResponseKind = (typeof RESPONSES)[number];

export const DEVICE_STATUSES = ["active", "paused", "revoked"] as const;
export type DeviceStatus = (typeof DEVICE_STATUSES)[number];

export const ESCALATION_STAGES = ["deliver", "ack", "all", "eta"] as const;
export type EscalationStage = (typeof ESCALATION_STAGES)[number];

/** Push message kinds. Payloads carry no medical, address or evidence detail (XIII.3). */
export type PushKind =
  | "incident_alert" | "incident_update" | "help_status"
  | "circle_changed" | "coverage" | "e3_trial";

export interface EvidenceItem {
  type: string;
  group: string;
  score: number;
  llr: number;
  ageSec: number;
}

/** Device -> backend incident report, schema "incident-report/1" (XVI.5 + gateOutcome). */
export interface IncidentReport {
  schema: "incident-report/1";
  householdId: string;
  deviceId: string;
  localSeq: number;
  trigger: Trigger;
  gateOutcome: GateOutcome;
  detectedAtDevice: string;
  evidence: EvidenceItem[];
  engineVersion: string;
  modelVersions: Record<string, string>;
  demoMode: boolean;
}

/** Device -> backend heartbeat, XVI.5: {deviceId, seq, uptimeSec, status:{mic,imu,net}, appVersion}. */
export interface HeartbeatReport {
  schema: "heartbeat/1";
  householdId: string;
  deviceId: string;
  seq: number;
  uptimeSec: number;
  status: { mic: boolean; imu: boolean; net: boolean };
  appVersion: string;
}
