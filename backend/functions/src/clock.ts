/**
 * The backend's notion of "now". In production this is the function instance's clock,
 * which is Google's NTP-synchronised server time: XII.4 requires server time for every
 * state, never the device's, because a phone's clock can be wrong. Injected so that
 * escalation and watchdog behaviour can be tested at chosen instants.
 */
export interface Clock {
  nowMs(): number;
}

export const systemClock: Clock = { nowMs: () => Date.now() };

/** A clock that only moves when told to. For tests. */
export class ManualClock implements Clock {
  constructor(private t: number) {}
  nowMs(): number {
    return this.t;
  }
  advance(ms: number): void {
    this.t += ms;
  }
  set(ms: number): void {
    this.t = ms;
  }
}
