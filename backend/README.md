# SOSwitch backend

Firebase backend for the incident loop (architecture Part XII): Cloud Functions (2nd
gen, TypeScript), Firestore with security rules, FCM, and the E3 delivery-test harness.
Decisions and their reasons: `docs/decisions/0012-backend-foundation.md`.

**Nothing here is deployed.** Everything below runs locally against the Firebase
emulators with synthetic data under the project ID `demo-soswitch`, which the Firebase
tools refuse to connect to a real project.

## Layout

```
backend/
  firebase.json, .firebaserc   emulator and deploy configuration (demo project)
  firestore.rules              read-only, role-scoped rules; clients write nothing
  firestore.indexes.json
  scripts/env.sh               puts Node 22 and JDK 21+ on PATH for one shell
  functions/
    src/index.ts               function entry points (thin wrappers)
    src/services/              all logic and all authorisation checks
    src/{validate,signed,transport,scheduler,notify,authz}.ts
    test/unit/                 no emulator
    test/emu/                  Firestore + Auth emulators: rules and services
    test/e2e/                  Functions emulator: callables and the fan-out trigger
    tools/e3-driver.ts         E3 trial driver (real runs need approval)
  e3/analyse_e3.py             E3 analysis, standard library only, with its tests
```

## Run the tests

Needs Node 22 and Java 21 or newer (Android Studio's bundled JDK works; `env.sh`
finds it).

```bash
. backend/scripts/env.sh
```

```bash
cd backend/functions && npm ci && npm test
```

```bash
python3 -I backend/e3/test_analyse_e3.py
```

`npm test` runs unit, emulator and end-to-end suites in that order. The emulators start
and stop by themselves; the first run downloads the emulator JARs. Expected on
15 December 2026, after decisions 0013 to 0017: unit 13, emulator 71, end to end 2, E3 analysis 22, all passing (after the failure mode audit; 67 before it). (The first measurement that day was unit 13, emulator 53, end to end 2.)

## What the tests do not show

They show the backend's logic and access control behave as specified on synthetic
data. They do not show that a push reaches a phone, how fast, or what Doze does to it:
in the emulator the transport is log-only and records every message as **not**
accepted. That is what E3 is for (`docs/experiments/e3-protocol.md`).
