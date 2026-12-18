#!/usr/bin/env python3
"""
108 課綱單元、CEEC 歷屆試題與 7000 單字表批次匯入工具（純 Python 標準庫）。
將外部 CSV / JSON 合併寫入 app/src/main/assets/curriculum_seed.json，
重跑 build_and_install.ps1 即可將完整資料離線封裝進平板 APK。
"""
import argparse
import csv
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED_PATH = ROOT / "app" / "src" / "main" / "assets" / "curriculum_seed.json"
VALID_OPTS = {"A", "B", "C", "D"}


def load_seed() -> dict:
    if not SEED_PATH.exists():
        return {"meta": {}, "lessons": [], "vocab": [], "math_problems": [], "quiz_questions": []}
    return json.loads(SEED_PATH.read_text(encoding="utf-8"))


def save_seed(data: dict) -> None:
    SEED_PATH.parent.mkdir(parents=True, exist_ok=True)
    SEED_PATH.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")


def import_vocab_csv(csv_path: Path, data: dict) -> int:
    existing = {v["word"].lower(): v for v in data.get("vocab", []) if v.get("word")}
    added = 0
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            word = (row.get("word") or "").strip().lower()
            meaning = (row.get("meaning_zh") or row.get("meaning") or "").strip()
            if not word or not meaning:
                continue
            level = (row.get("level") or "").strip()
            if level and f"Lv.{level}" not in meaning:
                meaning = f"{meaning} (CEEC Lv.{level})"
            existing[word] = {
                "word": word,
                "pos": (row.get("pos") or "").strip(),
                "phonetic": (row.get("phonetic") or "").strip(),
                "meaning_zh": meaning,
                "example_en": (row.get("example_en") or "").strip(),
                "example_zh": (row.get("example_zh") or "").strip(),
            }
            added += 1
    data["vocab"] = sorted(existing.values(), key=lambda x: x["word"])
    return added


def import_quiz_csv(csv_path: Path, data: dict) -> int:
    existing = {q["question"]: q for q in data.get("quiz_questions", []) if q.get("question")}
    added = 0
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            q_text = (row.get("question") or "").strip()
            ans = (row.get("correct_opt") or "").strip().upper()
            if not q_text or ans not in VALID_OPTS:
                continue
            existing[q_text] = {
                "subject": (row.get("subject") or "綜合").strip(),
                "grade": (row.get("grade") or "高三").strip(),
                "question": q_text,
                "opt_a": (row.get("opt_a") or "").strip(),
                "opt_b": (row.get("opt_b") or "").strip(),
                "opt_c": (row.get("opt_c") or "").strip(),
                "opt_d": (row.get("opt_d") or "").strip(),
                "correct_opt": ans,
                "explanation": (row.get("explanation") or "").strip(),
            }
            added += 1
    data["quiz_questions"] = list(existing.values())
    return added


def import_lessons_csv(csv_path: Path, data: dict) -> int:
    existing = {(l["subject"], l["title"]): l for l in data.get("lessons", []) if l.get("title")}
    added = 0
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            subj = (row.get("subject") or "").strip()
            title = (row.get("title") or "").strip()
            if not subj or not title:
                continue
            existing[(subj, title)] = {
                "subject": subj,
                "grade": (row.get("grade") or "高一").strip(),
                "unit": (row.get("unit") or "108課綱").strip(),
                "title": title,
                "content": (row.get("content") or "").strip(),
                "key_points": (row.get("key_points") or "").strip(),
            }
            added += 1
    data["lessons"] = list(existing.values())
    return added


def import_math_json(json_path: Path, data: dict) -> int:
    existing = {m["question"]: m for m in data.get("math_problems", []) if m.get("question")}
    raw = json.loads(json_path.read_text(encoding="utf-8-sig"))
    items = raw.get("math_problems", raw) if isinstance(raw, dict) else raw
    added = 0
    for o in items:
        q = (o.get("question") or "").strip()
        if not q:
            continue
        existing[q] = {
            "topic": (o.get("topic") or "綜合練習").strip(),
            "question": q,
            "hint1": (o.get("hint1") or "").strip(),
            "hint2": (o.get("hint2") or "").strip(),
            "solution": (o.get("solution") or "").strip(),
            "answer": (o.get("answer") or "").strip(),
        }
        added += 1
    data["math_problems"] = list(existing.values())
    return added


def main() -> None:
    parser = argparse.ArgumentParser(description="匯入 108 課綱、CEEC 試題與 7000 單字至平板離線資料包")
    parser.add_argument("--vocab-csv", type=Path, help="7000 單字 CSV (欄位: word,pos,phonetic,meaning_zh,level,example_en,example_zh)")
    parser.add_argument("--quiz-csv", type=Path, help="CEEC 試題 CSV (欄位: subject,grade,question,opt_a,opt_b,opt_c,opt_d,correct_opt,explanation)")
    parser.add_argument("--lessons-csv", type=Path, help="108 課綱單元 CSV (欄位: subject,grade,unit,title,content,key_points)")
    parser.add_argument("--math-json", type=Path, help="數學分步解題 JSON (欄位: topic,question,hint1,hint2,solution,answer)")
    parser.add_argument("--stats", action="store_true", help="顯示目前 curriculum_seed.json 資料統計")
    args = parser.parse_args()

    data = load_seed()
    changed = False

    if args.vocab_csv:
        print(f"已匯入單字筆數: {import_vocab_csv(args.vocab_csv, data)}")
        changed = True
    if args.quiz_csv:
        print(f"已匯入試題筆數: {import_quiz_csv(args.quiz_csv, data)}")
        changed = True
    if args.lessons_csv:
        print(f"已匯入單元筆數: {import_lessons_csv(args.lessons_csv, data)}")
        changed = True
    if args.math_json:
        print(f"已匯入數學分步題數: {import_math_json(args.math_json, data)}")
        changed = True

    if changed:
        save_seed(data)
        print(f"已更新離線資料包: {SEED_PATH}")

    if args.stats or not changed:
        print(
            f"目前離線資料包統計 -> 單元: {len(data.get('lessons', []))} 篇 | "
            f"單字: {len(data.get('vocab', []))} 字 | "
            f"數學題: {len(data.get('math_problems', []))} 題 | "
            f"測驗題: {len(data.get('quiz_questions', []))} 題"
        )


if __name__ == "__main__":
    main()
