# 0004 — The root `DESIGN.md` is the canonical design source

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya, 12 December 2026

## Problem

`DESIGN.md` existed twice, at the repository root and at `app/DESIGN.md`,
byte-identical. Two copies are two sources of truth. The first edit to either one
would have produced conflicting design instructions with nothing to say which was
current, and DESIGN.md section 8.6 makes that file the source of truth for design
decisions.

The `app/` copy was the committed one (`e34e047`); the root copy was untracked.

## Decision

**The root `DESIGN.md` is canonical.** `app/DESIGN.md` now holds only a short pointer
to it and no design guidance of any kind.

The root was chosen because the design rules govern the whole product — the responder
app and the backend's user-facing text as much as the `:app` module — and because the
architecture's Part XVI.2 repository layout puts `android/app/` as one module among
several. Design rules belong above the modules, not inside one of them.

## Why a pointer and not a deletion

Anyone opening the project in Android Studio lands inside `app/`, and `DESIGN.md` has
been there since `e34e047`. A file that says where the rules went costs one short
paragraph and prevents someone concluding the rules were dropped. The pointer contains
no rules, so it cannot conflict with the canonical file.

## Consequences

- All design edits go to the root `DESIGN.md`, including the pending font decision in
  its section 4.
- CLAUDE.md's instruction to "read the actual current file before touching UI" means
  the root file.
- The pointer must never regain design content.
