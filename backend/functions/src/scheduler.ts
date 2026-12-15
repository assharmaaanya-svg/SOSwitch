import type { EscalationStage } from "./model";

// per incident timers backed by cloud tasks, injectable so tests can fire them at chosen
// moments. cloud tasks delivers at least once and not always on time, so escalate is written
// to be safe when run twice or late
export interface EscalationTask {
  hid: string;
  iid: string;
  stage: EscalationStage;
  // a release starts a new round and a claim starts a new eta round, so a task left over from
  // an earlier round no longer matches and does nothing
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

export class CloudTasksScheduler implements Scheduler {
  constructor(
    private readonly enqueue: (data: EscalationTask, opts: { scheduleDelaySeconds: number; id: string }) => Promise<void>,
  ) {}
  async schedule(task: EscalationTask, delayMs: number): Promise<void> {
    // a fixed task id lets cloud tasks drop a duplicate of the same stage, and the round is
    // part of it because an id cannot be reused for about an hour
    await this.enqueue(task, {
      scheduleDelaySeconds: Math.max(0, Math.ceil(delayMs / 1000)),
      id: `${task.hid}-${task.iid}-${task.stage}-${task.round}`.replace(/[^A-Za-z0-9_-]/g, "_"),
    });
  }
}
