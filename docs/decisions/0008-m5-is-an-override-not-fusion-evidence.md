# 0008 — M5 is an independent check-in override, not fusion evidence

- **Date:** 12 December 2026
- **Status:** Accepted. `EvidenceGroup.ROUTINE` to be removed when v2 is implemented.
- **Approved by:** Aanya, 12 December 2026 (M5 review item 2)
- **Specified in:** `docs/specs/m5-routine-model-v2.md` §9

## Decision

M5 requests a check-in **through `VerificationGate`** and contributes **no**
log-likelihood ratio to the fusion engine.

- M5 never bypasses the verification gate and never notifies contacts. Part VI.3's
  invariant stands: nothing reaches the circle without a check-in or a cancel window.
- One continuous inactivity episode produces **at most one** check-in. Re-arming requires
  an intervening activity anchor, and an existing deadline is never extended.
- `COVERAGE_UNAVAILABLE` routes to the watchdog, not the incident path.
- `EvidenceGroup.ROUTINE` and its `FusionConfig` entry are removed.

## Why

**The double-count becomes structurally impossible rather than merely avoided.** Routine
inactivity and post-impact immobility both measure "not moving". If M5 also emitted a
`ROUTINE` log-likelihood ratio, a person lying still after a fall would be scored twice
for one physical fact: once through `G_immobility` and once through the routine gap. The
architecture warns about exactly this. Removing the pathway removes the hazard, instead of
leaving it to be tuned away.

**`ROUTINE` was never in the specification.** The architecture's five correlation groups
are `{IMPACT, IMMOBILITY, VOICE, ALARM, RESPONSE}` (Part XVI.4). `ROUTINE` was added
during prototyping with τ = 300 s and κ = 0.30, both invented. Leaving them in the
codebase makes two made-up numbers look authoritative.

**The decay model does not fit a routine gap anyway.** Fusion evidence decays with a time
constant because an impact two hours ago no longer bears on now. An inactivity gap is the
opposite: it *grows* with time and is the quantity being tested, not an observation that
ages. Giving it an exponential decay was a category error.

## Removal impact — audited before deciding

All references checked, as the review required:

| Site | On removal |
|---|---|
| `Evidence.kt:9` enum constant | delete |
| `FusionConfig.kt:31` map entry | delete |
| `FusionConfig.forGroup` uses `getValue`, which throws on a missing key | consistent; removing from only one of enum or map would be a compile error, not a silent fault |
| **`FusionEquivalenceTest.kt:75` uses `EvidenceGroup.values()`** then `groups[random.nextInt(groups.size)]` | **`groups.size` changes 6 → 5, shifting every subsequent draw from the seeded stream.** The 10,000 cases become 10,000 different valid cases. The test still passes, since it compares against an independent reference implementation, but the recorded maximum error `1.4210854715202004E-14` changes and the archived evidence for that figure goes stale |
| persistence | **none exists** — no Room, no `@Entity`, no serialisation, no reliance on `ordinal`. Nothing to migrate, and the v2 store holds observations rather than evidence groups, so none arises later |

**Sequencing:** remove it as part of implementing v2, not before, because v1 and its
characterisation tests are still the live code. On removal, re-run the equivalence suite
and archive the new maximum-error figure with a note that the seed stream changed and why.

## Revisit if

Ablation evidence shows a routine log-likelihood contribution adds something an override
cannot, and the double-count with `G_immobility` can be shown to be controlled.
