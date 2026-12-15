import type { Messaging } from "firebase-admin/messaging";

// the transport is injectable so dispatch can be tested without messaging anyone. it reports
// what fcm said for each token, and fcm accepting a message only means google's servers took
// it. delivery is only known from the phone's own receipt, which nothing here can observe

export interface OutboundPush {
  tokens: string[];
  // fcm requires every value to be a string
  data: Record<string, string>;
  ttlMs: number;
}

export interface TokenResult {
  token: string;
  accepted: boolean;
  messageId?: string;
  errorCode?: string;
  // true when fcm says the token will never work again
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

// real fcm at high priority as VIII.5 asks. messages are data only because a notification
// block makes android show the message itself in the background without calling the app, so
// the app could not record its delivery receipt first. the app therefore posts the visible
// notification for every high priority message, which android expects of such senders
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

// for tests, records every push and accepts it unless a token has a scripted outcome
export class RecordingTransport implements NotificationTransport {
  readonly name = "recording";
  readonly sent: OutboundPush[] = [];
  // accept-then-throw means fcm took the message but the answer never came back, which is
  // what a timeout after a successful send looks like from the backend
  readonly outcomes = new Map<string, "reject" | "dead" | "throw" | "accept-then-throw">();
  private seq = 0;

  async send(push: OutboundPush): Promise<TokenResult[]> {
    if (push.tokens.some((t) => this.outcomes.get(t) === "throw")) {
      throw new Error("simulated transport outage");
    }
    this.sent.push(JSON.parse(JSON.stringify(push)));
    if (push.tokens.some((t) => this.outcomes.get(t) === "accept-then-throw")) {
      throw new Error("simulated lost response after fcm accepted");
    }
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

// in the emulator nothing is sent and every message is reported as not accepted, so no run
// can be mistaken for delivery
export class LogOnlyTransport implements NotificationTransport {
  readonly name = "log-only";
  constructor(private readonly log: (m: string) => void = console.log) {}
  async send(push: OutboundPush): Promise<TokenResult[]> {
    this.log(`[log-only transport] kind=${push.data.kind} tokens=${push.tokens.length} (not sent)`);
    return push.tokens.map((token) => ({ token, accepted: false, errorCode: "transport/log-only" }));
  }
}
