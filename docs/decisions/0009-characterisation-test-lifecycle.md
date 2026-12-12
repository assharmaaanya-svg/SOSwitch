# 0009 — Characterisation tests are replaced by regression tests, never left failing

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya, 12 December 2026 (M5 review item 8)

## Context

`RoutineModelCharacterisationTest` is split in two. Part A pins arithmetic expected to
survive the M5 redesign. Part B pins six v1 defects and is marked "expected to fail once
v2 lands", because that failure is the signal the redesign took effect.

That is a useful transitional contract and a bad permanent state. A suite containing
tests known to fail trains everyone to ignore red builds.

## Decision

When v2 is implemented, in the same commit:

- v1's characterisation tests and their results **stay in Git history**. Commit `2e47fa3`
  is the record of v1's measured behaviour and is never rewritten or force-pushed.
- **Part A is carried over** and must keep passing.
- **Part B is replaced by v2 regression tests** — one new test per defect, asserting the
  corrected behaviour, so the fix is pinned as positively as the defect was. The commit
  message and a decision record state which Part B test each new test replaces, and why.
- **No intentionally failing test remains in the active suite.** Part B's expected-failure
  status ends in the commit that lands v2.

## Prohibited, explicitly

- Silently disabling a test, or parking a failure with `@Ignore`.
- Weakening an assertion to obtain a green build.
- Deleting a Part B test without a replacement that asserts the corrected behaviour.
- Rewriting history to remove the record of v1's behaviour.

A failing build is a finding. Read the first error, fix the root cause, retest.

## Why this matters here specifically

The six Part B defects are all in the direction of a safety system being **less**
sensitive or **more** confident than its data supports: a single episode passing as a
full history, a missing anchor reading as recent activity, three different unavailable-data
conditions collapsing into one. A weakened assertion in this area would not look like a
broken test. It would look like a working safety net.
