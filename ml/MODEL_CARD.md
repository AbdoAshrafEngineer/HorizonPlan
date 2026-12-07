# HorizonPlan voice understanding — model card

## What it does
Reads one planner sentence (Egyptian Arabic, English, or mixed; spoken or typed) and says what it is:
**task** (work to finish), **fixed** time (sleep, work, gym, class…), or **lesson** (of a course), plus the
short name of a fixed time and the course/lesson words. Times, durations, dates and priority are *not* read by
the model: the deterministic rule parser does that, because it is exact and instant.

## Two models, one decision path
1. **Type classifier** (`app/src/main/assets/models/type_classifier.bin`, ~400 KB). Hashed word + character
   n-grams, multinomial logistic regression (`ml/type_classifier.py`); a Kotlin twin (`TypeClassifier.kt`)
   is checked against Python to 1e-6. Answers in well under a millisecond. Trusted alone when confidence ≥ 0.8.
2. **LFM2.5 350M fine-tuned** (`HorizonPlan-understand-350M.litertlm`, built into the APK). Full fine-tune of
   `LiquidAI/LFM2.5-350M` (`ml/finetune.py`), exported with litert-torch (int8 dynamic) and run with
   LiteRT-LM on the phone's CPU. Asked only when the classifier is unsure.

## Data
`ml/make_dataset.py` (seeded, reproducible): 3,600 sentences from templates covering Egyptian Arabic, English
and code-switching, speech-recognizer number styles (5:00 مساء, ٥, five pm), task/course/tech vocabulary
overlap, and "task + time range" sentences. Split 90/10 train/dev.
`ml/data/test_real.jsonl`: 34 real sentences written by hand, **never used for training**; the generator
refuses to produce any sentence that matches one of them (normalized), and training asserts no leakage.

## Evaluation and gates
- Classifier: per-class precision/recall/F1, confusion matrix and threshold sweep in `ml/reports/type_classifier.json`.
  Export fails below 95 % accuracy on the real set; the app's unit tests fail if it drops below 95 % or is ever
  wrong while "sure".
- Fine-tuned model: type accuracy on the real set before export (HF) and again after export on the phone engine
  (LiteRT-LM). Publishing fails below 90 %. Results are attached to the `ai-model` release.

## Safety in the app
- The model never writes the title (kept word for word) and never invents numbers: every time, length, date or
  name it returns must appear in the sentence, otherwise it is dropped.
- Nothing is saved without the user tapping Add on the review card.
- Timeouts and fallbacks: model missing/slow → classifier → rules.
- Fully offline; sentences never leave the phone.

## Feedback loop
When the user changes the type on a card, the sentence and the corrected type are kept on the phone
(`voice_corrections.jsonl`, max 1,000). Settings → Smart understanding → *Share corrections* exports them in the
training format so they can be added to `ml/data` (real data beats templates) for the next training round.

## Limits
- The real test set is small (34); accuracy numbers will move as real corrections are added.
- Dialects beyond Egyptian and Gulf phrasing are only lightly covered.
- Very long sentences with several items are split by the rules first; each part is read separately.

## Licenses
LFM2.5 by Liquid AI under the LFM Open License v1.0 (free below US$10M annual revenue). Training code and data: this repo.
