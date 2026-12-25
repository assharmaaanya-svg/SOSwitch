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
