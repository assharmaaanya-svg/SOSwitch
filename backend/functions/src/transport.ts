import type { Messaging } from "firebase-admin/messaging";

/**
 * How a push leaves the backend. Injectable, so that dispatch behaviour can be tested
 * without sending a real emergency message to anyone.
 *
 * A transport reports what FCM SAID, per token: accepted (with FCM's message ID) or
 * rejected (with its error code). Acceptance by FCM is NOT delivery to a phone: it means
 * Google's servers took the message. Delivery is known only from the device's own
 * receipt. Nothing in this file can observe delivery.
 */

export interface OutboundPush {
  tokens: string[];
  /** Data-only message. Every value is a string, as FCM requires. */
  data: Record<string, string>;
  ttlMs: number;
}

export interface TokenResult {
  token: string;
  accepted: boolean;
  messageId?: string;
  errorCode?: string;
  /** True when FCM says the token will never work again and should be removed. */
  tokenDead?: boolean;
}

export interface NotificationTransport {
  readonly name: string;
  send(push: OutboundPush): Promise<TokenResult[]>;
}

const DEAD_TOKEN_CODES = new Set([
  "messaging/registration-token-not-registered",
  "messaging/invalid-registration-token",
]);

/**
 * Real FCM, high priority (VIII.5). DATA-ONLY on purpose: with a `notification` block,
 * Android displays the message itself while the app is in the background and the app's
 * onMessageReceived never runs -- so the app could not write its delivery receipt first,
 * as VIII.5 requires. The app is therefore responsible for posting the visible
 * notification for every high-priority message, which Android expects of high-priority
 * senders.
 */
export class FcmTransport implements NotificationTransport {
  readonly name = "fcm";
  constructor(private readonly messaging: Messaging) {}

  async send(push: OutboundPush): Promise<TokenResult[]> {
    if (push.tokens.length === 0) return [];
    const res = await this.messaging.sendEachForMulticast({
      tokens: push.tokens,
      data: push.data,
      android: { priority: "high", ttl: push.ttlMs },
    });
    return res.responses.map((r, i) => ({
      token: push.tokens[i],
      accepted: r.success,
      messageId: r.messageId,
      errorCode: r.error?.code,
      tokenDead: r.error ? DEAD_TOKEN_CODES.has(r.error.code) : false,
    }));
  }
}

/** Records every push and accepts it, or applies a scripted outcome per token. For tests. */
export class RecordingTransport implements NotificationTransport {
  readonly name = "recording";
  readonly sent: OutboundPush[] = [];
  /** token -> outcome; tokens not listed are accepted. */
  readonly outcomes = new Map<string, "reject" | "dead" | "throw">();
  private seq = 0;

  async send(push: OutboundPush): Promise<TokenResult[]> {
    if (push.tokens.some((t) => this.outcomes.get(t) === "throw")) {
      throw new Error("simulated transport outage");
    }
    this.sent.push(JSON.parse(JSON.stringify(push)));
    return push.tokens.map((token) => {
      const o = this.outcomes.get(token);
      if (o === "reject") return { token, accepted: false, errorCode: "messaging/internal-error" };
      if (o === "dead") {
        return { token, accepted: false, errorCode: "messaging/registration-token-not-registered", tokenDead: true };
      }
      return { token, accepted: true, messageId: `sim-${++this.seq}` };
    });
  }

  ofKind(kind: string): OutboundPush[] {
    return this.sent.filter((p) => p.data.kind === kind);
  }
}

/**
 * Used in the emulator: logs, accepts nothing, sends nothing. A message it handles is
 * reported as NOT accepted, so no code path can mistake an emulator run for delivery.
 */
export class LogOnlyTransport implements NotificationTransport {
  readonly name = "log-only";
  constructor(private readonly log: (m: string) => void = console.log) {}
  async send(push: OutboundPush): Promise<TokenResult[]> {
    this.log(`[log-only transport] kind=${push.data.kind} tokens=${push.tokens.length} (not sent)`);
    return push.tokens.map((token) => ({ token, accepted: false, errorCode: "transport/log-only" }));
  }
}
