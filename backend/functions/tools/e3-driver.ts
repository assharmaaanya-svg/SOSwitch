/**
 * E3 trial driver (XVII). Sends N high-priority test pushes, one at a time, to ONE
 * responder phone in a DEMO household, and preserves the raw record of every trial.
 *
 * It runs on Aanya's laptop with the Admin SDK, using Application Default Credentials
 * (`gcloud auth application-default login`): no service-account key file is created,
 * stored or committed.
 *
 *   Dry run against the emulators (sends nothing):
 *     firebase emulators:exec --only firestore --project demo-soswitch \
 *       "node lib/tools/e3-driver.js --dry-run --household H --target U --n 3 --interval-s 1 --settle-s 1 --out /tmp/x"
 *
 *   Real run (only after Aanya approves real notification tests):
 *     node lib/tools/e3-driver.js --project PROJECT --household H --target U --n 50 \
 *       --interval-s 60 --settle-s 1200 --out ~/Desktop/SOSwitch-Evidence/<date>-e3-run1 --confirm-real-sends
 *
 * Protocol and analysis: docs/experiments/e3-protocol.md, backend/e3/analyse_e3.py.
 */
import { createHash } from "node:crypto";
import { mkdirSync, writeFileSync, appendFileSync, readFileSync, existsSync } from "node:fs";
import { join } from "node:path";
import { initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { DEFAULT_CONFIG } from "../src/config";
import { systemClock } from "../src/clock";
import { FcmTransport, LogOnlyTransport } from "../src/transport";
import { RecordingScheduler } from "../src/scheduler";
import { sendTrial } from "../src/services/e3";

function args(argv: string[]): Record<string, string | true> {
  const out: Record<string, string | true> = {};
  for (let i = 0; i < argv.length; i++) {
    if (!argv[i].startsWith("--")) throw new Error(`unexpected argument ${argv[i]}`);
    const k = argv[i].slice(2);
    const v = argv[i + 1];
    if (v === undefined || v.startsWith("--")) out[k] = true;
    else { out[k] = v; i++; }
  }
  return out;
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

async function main() {
  const a = args(process.argv.slice(2));
  const need = (k: string) => { if (typeof a[k] !== "string") throw new Error(`--${k} is required`); return a[k] as string; };
  const dry = a["dry-run"] === true;
  const project = dry ? "demo-soswitch" : need("project");
  if (!dry && a["confirm-real-sends"] !== true) {
    throw new Error("Refusing to send real notifications without --confirm-real-sends.");
  }
  if (!dry && project.startsWith("demo-")) throw new Error("A demo- project cannot send real notifications; use --dry-run.");
  if (dry && !process.env.FIRESTORE_EMULATOR_HOST) throw new Error("--dry-run must run inside the emulator.");
  const hid = need("household");
  const target = need("target");
  const n = Number(a.n ?? 50);
  const intervalS = Number(a["interval-s"] ?? 60);
  const settleS = Number(a["settle-s"] ?? 1200);
  const out = need("out");
  const runId = (a["run-id"] as string) ?? `e3r${new Date().toISOString().replace(/[-:TZ.]/g, "").slice(0, 14)}`;
  if (!Number.isInteger(n) || n < 1 || n > 200) throw new Error("--n must be 1..200");
  if (!(intervalS >= 1) || !(settleS >= 0)) throw new Error("bad --interval-s or --settle-s");
  if (existsSync(join(out, "dispatch.jsonl"))) throw new Error(`${out} already holds a run; evidence is never overwritten.`);
  mkdirSync(out, { recursive: true });

  initializeApp({ projectId: project });
  const deps = {
    db: getFirestore(), clock: systemClock, config: DEFAULT_CONFIG, scheduler: new RecordingScheduler(),
    transport: dry ? new LogOnlyTransport() : new FcmTransport(getMessaging()),
  };
  const meta = {
    runId, project, household: hid, target, n, intervalS, settleS, dryRun: dry,
    startedAt: new Date().toISOString(), node: process.version, transport: deps.transport.name,
    alertTtlMs: DEFAULT_CONFIG.alertTtlMs,
  };
  writeFileSync(join(out, "run.json"), JSON.stringify(meta, null, 2) + "\n");
  console.log(`E3 run ${runId}: ${n} trials, every ${intervalS} s, to ${target}${dry ? " (DRY RUN, nothing sent)" : ""}`);

  for (let i = 1; i <= n; i++) {
    const started = Date.now();
    let line: Record<string, unknown>;
    try {
      const r = await sendTrial(deps, { hid, targetUid: target, runId, index: i });
      line = { index: i, ...r, at: new Date().toISOString() };
    } catch (e: any) {
      line = { index: i, error: String(e?.message ?? e).slice(0, 300), at: new Date().toISOString() };
    }
    appendFileSync(join(out, "dispatch.jsonl"), JSON.stringify(line) + "\n");
    console.log(JSON.stringify(line));
    if (i < n) await sleep(Math.max(0, intervalS * 1000 - (Date.now() - started)));
  }
  console.log(`Waiting ${settleS} s for late receipts before export...`);
  await sleep(settleS * 1000);

  const snap = await deps.db.collection(`households/${hid}/e3Trials`).where("runId", "==", runId).get();
  const trials = snap.docs.map((d) => {
    const x = d.data();
    return { trialId: d.id, ...x, dispatchedAt: undefined };
  }).sort((p: any, q: any) => p.index - q.index);
  writeFileSync(join(out, "trials.json"), JSON.stringify({ ...meta, exportedAt: new Date().toISOString(), trials }, null, 2) + "\n");
  const sums = ["run.json", "dispatch.jsonl", "trials.json"].map((f) =>
    `${createHash("sha256").update(readFileSync(join(out, f))).digest("hex")}  ${f}`).join("\n") + "\n";
  writeFileSync(join(out, "SHA256SUMS.txt"), sums);
  console.log(`Exported ${trials.length} trials to ${out}. Analyse with: python3 -I backend/e3/analyse_e3.py ${join(out, "trials.json")}`);
}

main().catch((e) => { console.error(String(e?.message ?? e)); process.exit(1); });
