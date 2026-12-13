# VoxTrap — My Part (Usman Azhar, Reg. 2024653) — Context & Roadmap

> Give this whole file to any new AI chat so it instantly understands what I'm doing and where I'm at. This is based on the official detailed PRD: "VoxTrap — Detailed Product Requirements Document" (CY321 – Secure Software Design, Dr. Zubair Ahmad), with one scope change noted below. Update the Progress Log at the bottom as I go.

## ⚠️ Scope Change (Important — Deviates from Original PRD)
The original PRD said the classifier should cover **English, Urdu, and Roman Urdu**. **We've decided to narrow this to Roman Urdu only.** Reasoning: most real scam calls in Pakistan actually happen in Roman Urdu (Urdu spoken but transcribed in Latin script), not pure English or pure Urdu script. Example of what we're targeting:

> Scammer says (spoken Urdu) → transcribed as Roman Urdu: **"Tum jaldi se mujhe OTP batao."**

We are **not** building detection for pure English phrasing or pure Urdu script phrasing. This should be flagged in the final report as a documented scope decision (deviation from the original 3-language plan), since Part 2 (Fatima's speech-to-text) and the demo script should also align with this — the demo's scripted scam line should be Roman Urdu, not English.

## What VoxTrap Is (whole project, for context)
VoxTrap is an Android app that listens to phone calls in real time, converts speech to text, and detects OTP or payment scam calls (fake Easypaisa/JazzCash agents etc.). Everything runs **on-device** — zero network transmission, minimal permissions, zero data retention. If a call looks like a scam, the app warns the user or auto-rejects it.

## Team & Parts
| Name | Reg. No. | Part Owned |
|---|---|---|
| Warda Gul | 2024663 | Part 1 — Access Control (Call Interception) |
| Fatima Ali | 2024173 | Part 2 — No Leaks (Audio Capture & Speech-to-Text) |
| **Usman Azhar** | **2024653** | **Part 3 — Smart Detection (Scam Classifier)** ← me |
| Muhammad Abdullah | 2024321 | Part 4 — Self-Defense (Runtime Security & Rooted Testing) |

**Rotation plan:** every 2 weeks, everyone rotates through all 4 parts for shared understanding, but ownership/final accountability for each part stays fixed. I'm always the accountable owner of Part 3's final deliverable.

Rotation schedule:
- Weeks 1–2: I work on **Part 3** (my own part)
- Weeks 3–4: I work on **Part 2** (Fatima's part)
- Weeks 5–6: I work on **Part 1** (Warda's part)
- Weeks 7–8: I work on **Part 4** (Abdullah's part)
- Final weeks: everyone converges — integration, testing, demo prep, report writing
- Handoff rule: 15-minute handoff at the end of each cycle — what's done, what's broken, what's next

## My Job (Part 3), In One Line
Turn Roman Urdu transcript text (coming from Fatima's Part 2 speech-to-text pipeline) into a scam/not-scam decision, and make it hard to evade.

```
Part 2 (Fatima: audio → Roman Urdu text) → ME / PART 3 (text → risk score) → Part 1 (Warda: score → warn/reject via respondToCall())
```

## My Deliverable
Working keyword/rule-based classifier for **Roman Urdu**, evasion-tested, with documented accuracy numbers.

## Step-by-Step Roadmap (my own Part 3 cycle — Days 1–16+)

### Step 1 — Research phase (Days 1–3)
- Collect real-world examples of OTP/payment scam phrasing **in Roman Urdu** (news reports, bank/PTA awareness campaigns, personal knowledge)
- Identify categories: OTP-request phrases, urgency phrases, impersonation phrases (claiming to be bank/telecom staff), payment-approval requests
- Focus only on Roman Urdu — no need to research English or pure-Urdu-script patterns

### Step 2 — Build the dataset (Days 4–7)
- Write/collect at least 40–60 example sentences **in Roman Urdu**: half "scam-like," half "normal call"
  - Mix in innocent calls that mention banks/payments etc., so the classifier isn't just detecting the word "paisa" or "bank"
- Organize as a simple CSV or JSON:
  ```json
  { "text": "Tum jaldi se mujhe OTP batao", "label": "scam" }
  { "text": "Aapka parcel kal deliver ho jayega", "label": "normal" }
  ```
  (no `language` field needed anymore since everything is Roman Urdu)
- Split roughly 70/30 — 70% for building rules, 30% held out for testing later

### Step 3 — Build rule-based detector v1 (Days 8–12)
- Define keyword/phrase lists per category, **in Roman Urdu**, including common spelling variants (e.g. "OTP", "otp bata dein", "code batao", "turant", "abhi", "jaldi")
- Build simple scoring logic, e.g.:
  - +2 points per OTP-request phrase
  - +1 point per urgency phrase (jaldi, turant, abhi)
  - +2 points per impersonation phrase (bank/telecom staff claims)
- Set a threshold (e.g. score ≥ 3 = high risk) — tune this against the test set
- Output a simple boolean/risk-score that Part 1 (Warda) can consume in `respondToCall()`

### Step 4 — Adversarial testing (Days 13–16) — "make it hard to evade"
- Try to beat my own detector:
  - Misspell "OTP" as "O.T.P" or different casing
  - Vary Roman Urdu spelling (e.g. "jaldi" vs "jldi" vs "jaldy")
  - Rephrase without trigger words ("wo number jo abhi aya hai wo bta do")
- Log every successful evasion, patch the rule set to catch it
- Repeat until evasions become meaningfully harder to find
- Document what I tried — including ones that still get through — for the report's limitations section

### Step 5 (Stretch, optional, only if time allows) — v2 trained classifier
- Try a small Naive Bayes or lightweight TF-Lite text classifier trained on my Roman Urdu dataset
- Compare accuracy against v1 rule-based system
- Only replace v1 if it's clearly better — otherwise keep the simpler rule-based system as primary (easier to explain and defend in the report/demo)

### Step 6 — Evaluate and document (ongoing)
- Run the held-out 30% test set through the final detector
- Record: accuracy, false-positive rate, false-negative rate
- Keep this as the results table for the report
- **Explicitly note the Roman-Urdu-only scope decision in the report's scope/limitations section**

## Known Problem I'm Responsible For
| Problem | Cause | Solution |
|---|---|---|
| No public Roman Urdu scam dataset exists | Doesn't exist anywhere | Build my own labeled dataset |
| Scammers may evade keyword rules | Simple rules are easy to dodge | Built-in adversarial testing (Step 4) |

## My Role in the Demo
- Present accuracy/false-positive numbers from my test set
- The live demo flow: a scripted **Roman Urdu** scam line (e.g. "Tum jaldi se mujhe OTP batao") is read during a simulated call → app detects it in real time → my classifier's score is what triggers the warning/auto-reject shown in the demo

## Suggested First Actions (starting point)
1. Collect/write 10–15 real-sounding Roman Urdu scam phrase examples (Days 1–3 research)
2. Expand to a full 40–60 line dataset, labeled and split 70/30 (Days 4–7)
3. Build the keyword lists + scoring logic prototype in Python (Days 8–12)
4. Attack my own classifier and patch it (Days 13–16)
5. Write up accuracy numbers for the report, noting the scope change to Roman Urdu only

## Progress Log
*(update this section as work happens — new AI sessions will read this to know what's done)*

- [ ] Step 1 — Research done (Roman Urdu scam categories + real examples collected)
- [ ] Step 2 — Dataset built (40–60 Roman Urdu lines, labeled, 70/30 split)
- [ ] Step 3 — Rule-based classifier v1 built (keyword lists + scoring + threshold)
- [ ] Step 4 — Adversarial testing done, rules patched
- [ ] Step 5 — v2 ML classifier (optional stretch)
- [ ] Step 6 — Final accuracy numbers recorded for report

**Current status as of last update:** Scope narrowed to Roman Urdu only (dropped English and pure Urdu). Nothing built yet. Next action: start Step 1 — collect real Roman Urdu scam phrase examples.
