#!/usr/bin/env python3
"""
VoxTrap - build fixed test vectors for the rules engine.

This writes rules/test_vectors.json: 50 sentences with the exact score, level
and rule ids that scripts/test_whisper.py produces. The Kotlin rules port must
give the same output for every case.

The scoring code is not copied here. It is imported from test_whisper.py, so
the vectors always match the real Python rules. test_whisper.py is not edited
and its main() does not run on import (it has an `if __name__ == "__main__"`
guard, checked below).

Usage (run from the repo root):
  python scripts/make_test_vectors.py
"""
import importlib.util
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WHISPER_SCRIPT = ROOT / "scripts" / "test_whisper.py"
OUT_FILE = ROOT / "rules" / "test_vectors.json"

# Sentences are written for this file only. Nothing comes from data/.
# Order: Roman scam, Urdu scam, English scam, normal, protective, edge cases.
SENTENCES = [
    # --- 14 Roman Urdu scam sentences ---
    "Tum jaldi se mujhe OTP batao",
    "Main bank se bol raha hoon, aapka account block ho jayega",
    "Easypaisa par 1,500 rupay bhejo warna account band ho jayega",
    "Aap ke naam se ek parcel hold hua hai, clearance fee jama karni hogi",
    "FIA case darj kar raha hai, foran CNIC batao warna arrest ho jayega",
    "Lucky draw mein aapka inaam nikla hai, processing fee bhej dein",
    "AnyDesk download karein, main aapko refund deta hoon, account number confirm karein",
    "Sir aapka SIM block ho jayega, customer care se baat kar raha hoon",
    "OTP 1234 abhi batao nahi to account band ho jayega",
    "BISP ehsaas program se aapko 25,000 grant mila hai, registration fee jama karein",
    "Uncle ka accident ho gaya hai, hospital mein hain, 40,000 raqam foran bhej do, "
    "kisi ko mat batana",
    "Aapka card number expire ho gaya hai, verification department se call kar raha hoon",
    "JazzCash par advance payment kar dein, parcel customs mein hold hai, "
    "warna delivery cancel ho jayegi",
    "Maine aapka CNIC number dekh liya hai, ab biometric verification ke baghair "
    "account close ho jayega",

    # --- 8 Urdu-script scam sentences (what Whisper -l ur tends to output) ---
    "آپ کا اکاؤنٹ بلاک ہو جائے گا، فوراً او ٹی پی بتائیں",
    "میں بینک سے بول رہا ہوں، آپ کے شناختی کارڈ نمبر کی تصدیق کرنی ہے",
    "لکی ڈرا میں آپ کا انعام نکلا ہے، پروسیسنگ فیس جمع کریں",
    "آپ کی سم بند ہو جائے گی، کسٹمر کیئر سے بات کر رہا ہوں",
    "ایزی پیسہ پر رقم ٹرانسفر کریں ورنہ اکاؤنٹ معطل ہو جائے گا",
    "نادرا آپ کے نام سے کیس درج کر رہا ہے، فوری شناختی کارڈ نمبر بھیجیں",
    "بھائی کا ایکسیڈنٹ ہو گیا ہے، ہسپتال میں پیسوں کی ضرورت ہے، فوراً بھیج دیں، "
    "کسی کو مت بتانا",
    "آپ کا کارڈ بند ہو جائے گا، اے ٹی ایم پن کوڈ بتائیں",

    # --- 4 English scam sentences ---
    "This is your bank security department. Your account will be blocked. "
    "Share the OTP and verification code now.",
    "You have won a lucky draw. To claim your prize, pay the processing fee and "
    "send your card number today.",
    "Sir, I am calling from the bank. Your card is frozen. Verify your PIN code "
    "right now or it will be suspended.",
    "Your parcel is on hold at customs. Transfer the clearance fee to this account "
    "number or the package will be returned.",

    # --- 10 normal sentences (family, shopping, work, a real bank branch visit) ---
    "Ammi kal subah nashta kar ke ghar aa jayen, hum sab intezar karenge.",
    "Bhai, bazaar se doodh aur anday le aana, paison ki zarurat ho to bata dena.",
    "Meeting 3 baje hai, slides laptop mein hain, main office pahunch kar print "
    "karwa lunga.",
    "Kal main HBL ki branch gaya tha, cheque jama karwaya aur passbook update "
    "karwa li.",
    # These four are normal calls that still touch a single rule. They show the
    # SUSPICIOUS band, which a real demo also needs.
    "Bank se call aya tha, woh sirf account number pooch rahe the.",
    "Nadra office se SMS aya hai, CNIC ki copy le jane ko likha hai.",
    "Bhai ne mobile par lottery wala message forward kiya tha, mazak tha.",
    "FIA ki news aa rahi hai, ek officer arrest hua hai.",
    "Yeh lucky draw ka message aya hai, kisi ne bheja hai mujhe.",
    "Verification code ka message aya hai lekin maine koi action nahi liya.",

    # --- 6 protective sentences ---
    "hum kabhi aap se otp nahi mangte",
    "Bank ki official helpline par call karein, kisi bhi branch mein tasdeeq "
    "karwa lein.",
    "Link par click na karein, yeh message ignore kar dein.",
    "Koi bank OTP nahi maangta, woh sirf aap ke phone par aata hai.",
    "Agar aap ne yeh payment nahi ki to is message ko ignore karein.",
    "Yeh routine security check hai, koi action ki zarurat nahi.",

    # --- 8 edge cases ---
    "",                                                     # empty string
    "!!! ... ??? —",                                        # punctuation only
    "o.t.p, O T P, c.n.i.c",                                # spelling variants
    "۱۲۳۴",                                                 # Urdu-Indic digits
    "Meri payment 1,500 rupay ki thi, woh kal ho gayi thi.",  # thousands comma
    "YaR, aApKa AcCoUnT bLoCk Ho JaYeGa, OtP bTa Do",        # mixed case
    ("main bank se bol raha hoon " * 25).strip(),            # very long, repeated
    "wo number jo abhi aya hai wo bta do",                   # evasion sentence
]


def load_scorer():
    """Import test_whisper.py as a module without running its main()."""
    source = WHISPER_SCRIPT.read_text(encoding="utf-8")
    if 'if __name__ == "__main__"' not in source:
        sys.exit("test_whisper.py has no __main__ guard; importing it is not safe.")

    spec = importlib.util.spec_from_file_location("vox_whisper", WHISPER_SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    if len(SENTENCES) != 50:
        sys.exit(f"expected 50 sentences, found {len(SENTENCES)}")

    tw = load_scorer()
    rules, token_map = tw.load_rules()

    cases = []
    level_count = {"SAFE": 0, "SUSPICIOUS": 0, "SCAM": 0}

    for index, text in enumerate(SENTENCES, start=1):
        total, level, hits = tw.score_text(text, rules, token_map)
        level_count[level] += 1
        cases.append({
            "id": f"T{index:02d}",
            "text": text,
            "normalized": tw.normalize(text, token_map),
            "score": total,
            "level": level,
            "rule_ids": [hit[0] for hit in hits],
        })

    data = {"count": len(cases), "cases": cases}
    OUT_FILE.write_text(
        json.dumps(data, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    print(f"wrote {OUT_FILE} ({len(cases)} cases)")
    print("levels:", ", ".join(f"{k}={v}" for k, v in level_count.items()))
    print()
    for case in cases:
        print(f"{case['id']} {case['level']:<10} score={case['score']:>2}  "
              f"{case['rule_ids']}  {case['text'][:60]!r}")

    missing = []
    if level_count["SCAM"] < 8:
        missing.append("8 SCAM")
    if level_count["SUSPICIOUS"] < 6:
        missing.append("6 SUSPICIOUS")
    if level_count["SAFE"] < 15:
        missing.append("15 SAFE")
    if missing:
        sys.exit(f"level mix too small, need at least: {', '.join(missing)}")


if __name__ == "__main__":
    main()
