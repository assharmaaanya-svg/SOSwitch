// the firestore data model from XII.2 with the refinements in decision 0012

export const ROLES = ["protected", "responder", "admin"] as const;
export type Role = (typeof ROLES)[number];

export const TIERS = [1, 2, 3] as const;
export type Tier = (typeof TIERS)[number];

// what led the phone to raise the alert. the phone only uploads after its verification gate
// ended in an alert, and gateOutcome says which exit that was so a report claiming none can
// be refused
export const TRIGGERS = ["checkin_timeout", "explicit_help", "alarm", "inactivity"] as const;
export type Trigger = (typeof TRIGGERS)[number];

export const GATE_OUTCOMES = ["checkin_timeout", "user_help", "cancel_window_elapsed"] as const;
export type GateOutcome = (typeof GATE_OUTCOMES)[number];

// alerting means open and unclaimed
export const INCIDENT_STATES = ["alerting", "claimed", "arrived", "resolved"] as const;
export type IncidentState = (typeof INCIDENT_STATES)[number];
export const OPEN_STATES: IncidentState[] = ["alerting", "claimed", "arrived"];

export const RESOLUTION_OUTCOMES = [
  "person_ok", "help_given", "false_alarm", "emergency_services", "other",
] as const;
export type ResolutionOutcome = (typeof RESOLUTION_OUTCOMES)[number];

// six different events happen to an alert after the backend decides to send it, and each has
// its own field because none implies the next. X.3 groups the first two as dispatched, but a
// send fcm rejected must not look like one it took
//
//   dispatchedAt          the backend called the transport
//   fcmAcceptedAt         fcm accepted the message for at least one of the member's tokens
//   deliveredAt           the responder's phone reported receiving it
//   notificationPostedAt  the phone reported showing a notification, which does not mean
//                         anyone saw it
//   openedAt              the responder opened the alert
//   respondedAt           the responder answered that they are going or cannot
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

// pushes carry no medical, address or evidence details as XIII.3 requires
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

// incident-report/1 from XVI.5 with the gate outcome added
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

// heartbeat format from XVI.5
export interface HeartbeatReport {
  schema: "heartbeat/1";
  householdId: string;
  deviceId: string;
  seq: number;
  uptimeSec: number;
  status: { mic: boolean; imu: boolean; net: boolean };
  appVersion: string;
}
