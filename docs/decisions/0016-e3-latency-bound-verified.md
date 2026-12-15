# 0016. E3 latency bound: formal derivation and three analysis defects

**Date:** 15 December 2026
**Status:** implemented and tested on synthetic records. E3 itself has **not** been run
and is not complete.
**Architecture:** Part XVII (E3 targets), Part VIII.5 (receipt before notification)

## What was reviewed

The clock independent method in `docs/experiments/e3-protocol.md` section 4 said that
L = U − H is an upper bound on delivery latency. Section 4 now derives that claim from
explicit assumptions, with each clock running at a bounded rate error, and works through
clock drift, reboots, WorkManager delays, upload retries, network interruptions, invalid
values and missing deliveries. The E3 targets are unchanged: a median of at most 5 s, a
90th percentile of at most 15 s and no lost sends over 50 sends in Doze.

## Result of the derivation

L is an exact upper bound only when both clocks run at exactly the right rate. With rate
errors of at most rs and rp the bound becomes

    D ≤ [ L + (rs + rp) H / (1 − rp) ] / (1 − rs)

and when the hold time H cannot be used it becomes D ≤ U / (1 − rs). The correction is
about 1 ms for a 5 s hold and about 0.24 s for a 20 minute hold at 100 ppm per clock, so
it matters only for long holds, but a target met only because drift was ignored would be
a false pass. The target check now uses the drift-safe value and the report shows both.

## Defects found and fixed

1. **A reboot turned a delivered push into a lost one.** The responder app required the
   upload reading to be at least the receipt reading and threw otherwise. After a reboot
   `elapsedRealtime` restarts, so the worker threw, the receipt was never uploaded and the
   analysis would have counted the trial as lost. The phone now records the boot count at
   both moments and sends the receipt with the hold marked unknown and a reason. The
   backend accepts that form, refuses a hold that claims to span two boots, and stores the
   hold as null. The analysis bounds that trial by U. The responder test that expected the
   throw was replaced by one that expects the unknown hold, because the throw was the
   defect.
2. **An impossible hold flattered the result.** A trial with L < 0 was flagged but still
   entered the percentiles, pulling the median down. It now falls back to U.
3. **A missing trial record shrank the denominator.** The driver writes every trial before
   sending it, so a gap in the indices means a record was lost. Gaps now count as not
   received.

The treatment of lost sends as infinitely late was already correct. New tests check that
interpolation can never turn a loss into a finite value and that the denominator always
includes every send.

## Tests

Analysis 22 (11 new), emulator E3 receipts 1 new, responder receipts 1 replaced. All are
synthetic and show the arithmetic and the bookkeeping, not real delivery.
