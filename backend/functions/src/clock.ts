// XII.4 requires server time for every state because a phone clock can be wrong, and the
// clock is injected so tests can choose the moment
export interface Clock {
  nowMs(): number;
}

export const systemClock: Clock = { nowMs: () => Date.now() };

// for tests, a clock that only moves when told to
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
