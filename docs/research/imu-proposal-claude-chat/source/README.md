# SOSwitch IMU specification v2: reference code and fixtures

Status: waiting for independent review and approval. Not for production. No human fall data was used. Synthetic streams are test signals, not recordings of falls.

## Files

| File | What it is |
|---|---|
| `imu_reference_v2.py` | v2 reference pipeline (clauses B2.1 to B2.14). `PARAMS_V2` lists every parameter; all are unvalidated placeholders |
| `make_fixtures_v2.py` | Builds the 38 input streams and the expected outputs. The docstring defines the JSON encoding |
| `fixtures_inputs_v2.json` | Input streams, strict JSON. Replaces the v1 `inputs.json` |
| `expected_v2.json` | v2 outputs for all 38 streams |
| `expected_v1_historical.json` | v1 outputs for the 18 original vectors, kept as a historical record |
| `test_v2.py` | 16 tests with hand-derived expected values, plus fixture replay and a strict-JSON check |
| `analysis_v2.py` | Every derived number in the v2 document; output in `analysis_v2_output.txt` |
| `stress_v1.py` | Reproduces the reviewer's scenarios A to G on the unchanged v1 reference |
| `imu_reference.py`, `make_vectors.py` | v1 files, unchanged, needed by the scripts above |

## Commands

```
python3 make_fixtures_v2.py      # rebuild fixtures and expected outputs
python3 -m unittest test_v2 -v   # 18 tests
python3 analysis_v2.py           # derived results
python3 stress_v1.py             # v1 behaviour on scenarios A to G
```

Needs Python 3.10+, numpy, scipy and scikit-learn (only `analysis_v2.py` uses the last three).

## Encoding

- `{"s": [t_ns, x, y, z]}` is a sample; add `"arrival_ns"` for a sample that arrives late. `{"tick": now_ns}` is a timer call.
- Times are integers in nanoseconds. Accelerations are numbers in m/s².
- An intentionally invalid component is the string `"NaN"`, `"Infinity"` or `"-Infinity"`.
- In expected outputs, an undefined feature is `null`.
