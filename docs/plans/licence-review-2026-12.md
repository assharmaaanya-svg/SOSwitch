# Licence review for audio and fall data, first pass

Done on 25 December 2026 by reading official pages through an automated fetch. This is not
legal advice, and anything marked unverified must not be relied on until it has been read
directly.

| Resource | What the official page says | State |
|---|---|---|
| YAMNet code, `tensorflow/models` research/audioset/yamnet | covered by the repository's Apache License 2.0 | verified |
| YAMNet weights (`yamnet.h5`) | no separate licence on the page; assuming the repository licence covers them is an inference | unverified |
| YAMNet TFLite model on Kaggle (formerly TF Hub) | the page could not be read by an automated fetch | unverified; read it in a browser before downloading |
| AudioSet data | CC BY 4.0; ontology CC BY-SA 4.0 | verified |
| SisFall dataset | the project page timed out; the paper (Sensors 2017, 17(1), 198) is CC BY 4.0, which is not the dataset's licence | unverified |
| MobiFall and MobiAct | by request, non-commercial research and education only, signed usage agreement, citation required | verified |
| UP-Fall | citation requested (Martínez-Villaseñor et al., Sensors 2019); no licence stated, which does not mean public domain | unclear |
| FallAllD | not checked | not started |

YAMNet front end, from its README: 16 kHz mono, 25 ms periodic Hann window, 10 ms hop, 64
mel bands over 125 to 7500 Hz, 0.96 s patches of 96 by 64 with 50% overlap, 521 classes. This
matches Part IV.2 of the architecture. The waveform scaling the model expects is not stated in
the README and has to be read from its `features.py` before any audio code is written.

Next steps, for Aanya: open the Kaggle YAMNet page and the SisFall page in a browser and
record their terms; decide whether to request MobiAct access, which needs a signed agreement
and therefore her decision; contact the UP-Fall authors if it is wanted.

## Second pass, 25 December 2026: YAMNet

Read in the built in browser on 25 December 2026, from the official pages.

| Item | What the page says | Status |
|---|---|---|
| YAMNet TensorFlow 2 model, Kaggle `google/yamnet/TensorFlow2/yamnet/1` | Licence: Apache 2.0, shown on the variation's own panel | verified, matching what ChatGPT reported |
| YAMNet LiteRT model, Kaggle variation `classification-tflite`, version 1, file `1.tflite` of 4.13 MB | Licence: Apache 2.0, shown on the variation's own panel | verified |
| `params.py`, `features.py`, `inference.py`, `README.md` in tensorflow/models | Apache License 2.0 header in each file | verified |
| `mel_ops.py` in tensorflow/tensorflow | Apache License 2.0 header | verified |

Two facts from the LiteRT page change how YAMNet can be used. That model is not the TensorFlow 2
network converted: it was quantised, which "required retraining the model with Relu6
non-linearities instead of Relu", so its scores will differ from the full model's. And its
signature takes one fixed window of 15600 samples (0.975 s, mono, 16 kHz, in [-1, 1]) and
returns only the (1, 521) scores, with no 1024 value embedding. M2 can use it as published.
M3 and M4 need the embedding, so for them the LiteRT file is not enough.

Converting the Apache 2.0 TensorFlow 2 model is a practical way to get an on device model with
the embedding, because `features.py` already has a `tflite_compatible` path that replaces the
STFT with matrix multiplications for exactly this purpose. It needs TensorFlow on the laptop
(several hundred MB, a download Aanya has to approve), the converted file would be a derived
work under Apache 2.0 and must keep the licence notice, and it must then be checked against
the full model's own outputs on the same waveforms before anything is trained on it. Nothing
was downloaded or converted.

What is built instead, with no model needed: `sensing/audio/YamnetFraming.kt` cuts 16 kHz mono
audio into exactly the windows the LiteRT model takes, starting every 7680 samples, which is
the full model's own 0.48 s patch hop, so the two models see the same patches.
`LogMelFrontEnd.kt` reproduces the features both models compute internally, checked against an
independent direct DFT reference (`eval/audio/yamnet_frontend_reference.py`) to 1e-9.

Inference speed has not been measured, because no model has run. The README gives 69.2 million
multiplies per 0.96 s patch for the full model; at one patch every 0.48 s that is about 144
million a second if run continuously, which is why Part IV puts an energy gate in front of it.

Still open: SisFall redistribution terms, MobiAct's agreement, and whether AudioSet's CC BY 4.0
labels carry any condition for a model trained on YAMNet embeddings of our own recordings.
