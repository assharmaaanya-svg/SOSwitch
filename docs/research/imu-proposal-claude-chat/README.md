# Claude Chat's IMU proposal, preserved as received

These files are Claude Chat's IMU mathematics research report and its reference code, kept
exactly as Aanya supplied them on 25 December 2026. They are a research proposal under
revision, not an approved specification, and nothing in the app implements them. The
engineering baseline is a separate document, `docs/specs/imu-features-v1.md`, with the code
of commit `249e5c4`; despite the shared "v1" in the names the two are unrelated documents.
How they differ is in `docs/specs/imu-proposal-reconciliation.md`.

Do not edit anything here. A revised proposal goes in a new folder beside this one.

The PDF holds specification v1 (pages 1 to 53) and the v2 revision (pages 54 to 80). The
`source` folder is the content of `soswitch-imu-v2.zip` without its cache folder. Everything
in it is synthetic; none of it is a recording of a person.

## Checking the reference on this laptop

The tests read their fixtures from the working directory, so they are run from a scratch
folder holding copies of the three JSON files, with the source folder on the import path:

```bash
mkdir -p /tmp/imu-check && cp docs/research/imu-proposal-claude-chat/source/*.json /tmp/imu-check/
(cd /tmp/imu-check && python3 -I -c "import sys,unittest; sys.path.insert(0,'$OLDPWD/docs/research/imu-proposal-claude-chat/source'); unittest.main(module='test_v2', argv=['x','-v'])")
```

On 25 December 2026 all 18 tests passed with Python 3.13.7. Run from the source folder
itself, two of them fail only because they cannot find the fixture files. `analysis_v2.py`
needs numpy, scipy and scikit-learn, which are not installed, so it was not run.

## SHA-256 of the files as received

The zip itself was `073a3a734ca158c09384586e2c47716925d04494911d0431feb3a9afc0346571`. A copy
of it and of the PDF is in `~/Desktop/SOSwitch-Evidence/2026-12-25-imu-proposal-comparison/`.

```text
5b5ddadec631ca77d14153f3fb2da9f659264b0450600d5852dcde6ebdb7c1b6  imu-research-report-v1-v2.pdf
6fef69918190fc269ff6a58d356f66562d821e4cfe11ed9d83d27aba3410dda2  source/README.md
4b06447825f581130715151cea7ac19b172d1fb2270155a137f00fda99a6f555  source/analysis_v2.py
31f9bfb311a3503da53d153a9924cf875f0fd4a8a0b1c951160279ddb572381a  source/analysis_v2_output.txt
1004dd1fe510aac555960a31f7c22565263a5230dcc01728153454f84179d0b4  source/expected_v1_historical.json
f50b3d30081d0d28eff499ec3442a00d84777d38ec83d1defd3a792a19531952  source/expected_v2.json
e88e48f153fbbd1431732793274320cc395a2df1d4c556336a9f4737be4c81f5  source/fixtures_inputs_v2.json
de7000e68a4440a7c0d44c694765cf0b5a910e308681b3aa014f152eb5db9099  source/imu_reference.py
0ee3c78edb1e9659c9d9f0ae4c2f3b7aeaa99e011c233cea7b4416090ce6dff9  source/imu_reference_v2.py
53119765f76a76568005370851110b242cc135f5affca5b14359e34a14542e4a  source/make_fixtures_v2.py
1a25e8521c8cd4498454c42b61ffa1051e0a954a18da8f8dce02e6140e4214cd  source/make_vectors.py
8e34448e5a16a0073e015c03c59ae67631606846412b7526993a1f156bdfc5db  source/stress_v1.py
7d34cacbc34134ffe9c647f303e89d19cca6449203ee53c4ae69db5fd8a25d7f  source/test_v2.py
```
