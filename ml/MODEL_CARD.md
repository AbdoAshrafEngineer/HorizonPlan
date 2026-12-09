# HorizonPlan type classifier — model card

## What it does
Reads one planner sentence (Egyptian Arabic, English or mixed; spoken or typed) and says whether it is a
**task**, a **fixed** time or a **lesson**. Everything else (title, times, durations, dates, priority) is read
by the deterministic rule parser; the title is always the sentence exactly as said. The user always checks the
review card before anything is saved.

## Model
`app/src/main/assets/models/type_classifier.bin` (~400 KB): hashed word + character n-grams, multinomial
logistic regression (`ml/type_classifier.py`). The Kotlin twin (`TypeClassifier.kt`) is checked against Python
to 1e-6. Runs offline in well under a millisecond.

## Data and evaluation
`ml/make_dataset.py` (seeded): 3,600 template sentences (Egyptian Arabic, English, code-switching,
speech-recognizer number styles). `ml/data/test_real.jsonl`: 34 hand-written real sentences, never trained on;
the generator refuses to produce them and training asserts no leakage. Per-class precision/recall, confusion
matrix and threshold sweep: `ml/reports/type_classifier.json`. Export fails below 95 % on the real set; the
app's unit tests fail if it drops below 95 % or is ever wrong while "sure".

## Feedback loop
When the user changes the type on a card, the sentence and corrected type are kept on the phone (max 1,000).
Settings → Understanding → *Share corrections* exports them in the training format for the next round.

## History
An on-device LLM (LFM2.5 350M fine-tuned, 34/34 on the real set) was tried and removed at the owner's request
to keep the app small (~85 MB instead of ~430 MB); the classifier alone covers the same decision.
