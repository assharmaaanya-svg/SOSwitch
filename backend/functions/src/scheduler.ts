import type { EscalationStage } from "./model";

/**
 * Per-incident timers (XII.1: Cloud Tasks). Injectable so that the escalation logic can
 * be tested by calling it at chosen instants instead of waiting for real timers.
 *
 * An escalation task must be safe to run twice and safe to run late: Cloud Tasks
 * delivers at least once, not exactly once, and not exactly on time. escalate() is
 * written to that contract; this interface does not promise more.
 */
export interface EscalationTask {
  hid: string;
  iid: string;
  stage: EscalationStage;
  /**
   * Which escalation round this task belongs to. A release starts a new round, and a new
   * claim a new ETA round, so a task left over from an earlier round finds it no longer
   * matches the incident and does nothing.
   */
  round: number;
}

export interface Scheduler {
  schedule(task: EscalationTask, delayMs: number): Promise<void>;
}

export class RecordingScheduler implements Scheduler {
  readonly scheduled: Array<EscalationTask & { delayMs: number }> = [];
  async schedule(task: EscalationTask, delayMs: number): Promise<void> {
    this.scheduled.push({ ...task, delayMs });
  }
  stages(iid: string): string[] {
    return this.scheduled.filter((t) => t.iid === iid).map((t) => t.stage);
  }
}

/** Production: a Cloud Tasks queue bound to the escalationTask function. */
export class CloudTasksScheduler implements Scheduler {
  constructor(
    private readonly enqueue: (data: EscalationTask, opts: { scheduleDelaySeconds: number; id: string }) => Promise<void>,
  ) {}
  async schedule(task: EscalationTask, delayMs: number): Promise<void> {
    // A deterministic task ID lets Cloud Tasks drop a duplicate enqueue of the same stage
    // of the same round. Cloud Tasks refuses to reuse an ID for about an hour, which is
    // why the round is part of it.
    await this.enqueue(task, {
      scheduleDelaySeconds: Math.max(0, Math.ceil(delayMs / 1000)),
      id: `${task.hid}-${task.iid}-${task.stage}-${task.round}`.replace(/[^A-Za-z0-9_-]/g, "_"),
    });
  }
}
