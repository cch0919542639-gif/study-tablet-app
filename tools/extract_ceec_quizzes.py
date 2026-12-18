#!/usr/bin/env python3
"""
從已下載的大考中心 (CEEC) 114 / 115 學年度試題與答案 PDF 中，
自動萃取 4 選 1 單選題與官方標準答案，加入 curriculum_seed.json 的 quiz_questions。
"""
import json
import re
from pathlib import Path

import fitz  # pymupdf

ROOT = Path(__file__).resolve().parent.parent
CEEC_DIR = ROOT / "data_sources" / "ceec_pdfs"
SEED_PATH = ROOT / "app" / "src" / "main" / "assets" / "curriculum_seed.json"

SUBJECT_MAP = [
    ("國綜", "國文"), ("國語文", "國文"),
    ("英文", "英文"),
    ("數學A", "數學"), ("數學B", "數學"), ("數學甲", "數學"), ("數學乙", "數學"),
    ("物理", "物理"), ("化學", "化學"), ("生物", "生物"),
    ("歷史", "歷史"), ("地理", "地理"), ("公民", "公民"),
    ("自然", "地科"), ("社會", "公民"),
]


def detect_subject(name: str) -> str:
    for kw, subj in SUBJECT_MAP:
        if kw in name:
            return subj
    return "綜合"


def parse_answers(ans_pdf: Path) -> dict:
    doc = fitz.open(str(ans_pdf))
    text = "\n".join(page.get_text("text") for page in doc)
    doc.close()
    answers = {}
    tokens = [t.strip() for t in text.splitlines() if t.strip()]
    num_to_alpha = {"1": "A", "2": "B", "3": "C", "4": "D"}
    for i in range(len(tokens) - 1):
        if re.fullmatch(r"\d{1,2}", tokens[i]):
            nxt = tokens[i + 1]
            if re.fullmatch(r"[ABCD]", nxt):
                answers[int(tokens[i])] = nxt
            elif nxt in num_to_alpha:
                answers[int(tokens[i])] = num_to_alpha[nxt]
    return answers


def clean_ceec_page_artifacts(text: str) -> str:
    lines = []
    for line in text.splitlines():
        s = line.strip()
        if re.fullmatch(r"第\s*\d+\s*頁", s):
            continue
        if re.fullmatch(r"共\s*\d+\s*頁", s):
            continue
        if re.fullmatch(r"\d{3}年(?:學測|分科)", s):
            continue
        if re.fullmatch(r"[^\n]{2,12}考科", s):
            continue
        if re.fullmatch(r"-\s*\d+\s*-", s):
            continue
        if "請記得在答題卷簽名欄位" in s:
            continue
        lines.append(line)
    return "\n".join(lines)


def extract_four_options(body: str):
    for tags, fifth in [(("(A)", "(B)", "(C)", "(D)"), "(E)"), (("(1)", "(2)", "(3)", "(4)"), "(5)")]:
        i1 = body.find(tags[0])
        if i1 < 0:
            continue
        i2 = body.find(tags[1], i1 + 3)
        i3 = body.find(tags[2], i2 + 3) if i2 >= 0 else -1
        i4 = body.find(tags[3], i3 + 3) if i3 >= 0 else -1
        if i2 < 0 or i3 < 0 or i4 < 0:
            continue
        tail = body[i4 + 3:]
        if fifth in tail[:120]:
            continue
        end_m = re.search(r"\n\s*(?:\d{1,2}\.|第[貳參肆]|二、|三、|四、|五、)", tail)
        opt_d_raw = tail[:end_m.start()] if end_m else tail
        return (
            re.sub(r"\s+", " ", body[:i1].strip()),
            re.sub(r"\s+", " ", body[i1 + 3:i2].strip()),
            re.sub(r"\s+", " ", body[i2 + 3:i3].strip()),
            re.sub(r"\s+", " ", body[i3 + 3:i4].strip()),
            re.sub(r"\s+", " ", opt_d_raw.strip()),
        )
    return None


def extract_questions_from_pdf(q_pdf: Path, answers: dict, exam_label: str, subject: str) -> list:
    doc = fitz.open(str(q_pdf))
    pages = [page.get_text("text") for page in doc]
    doc.close()

    full_text = "\n".join(pages[1:] if len(pages) > 1 else pages)
    full_text = clean_ceec_page_artifacts(full_text)

    blocks = re.split(r"(?m)^(?=\d{1,2}\.\s)", full_text)
    results = []
    for blk in blocks:
        m_num = re.match(r"^(\d{1,2})\.\s*(.+)", blk, re.S)
        if not m_num:
            continue
        q_num = int(m_num.group(1))
        if q_num not in answers:
            continue
        body = m_num.group(2).strip()

        # 以 O(N) 字串定位取代多段正則，避免回溯卡頓
        opts = extract_four_options(body)
        if not opts:
            continue
        q_stem, opt_a, opt_b, opt_c, opt_d = opts

        if len(q_stem) < 12 or len(q_stem) > 650:
            continue
        if any(len(o) == 0 or len(o) > 220 for o in (opt_a, opt_b, opt_c, opt_d)):
            continue
        if any(kw in q_stem for kw in ["如圖", "下圖", "左圖", "右圖", "圖1", "圖2", "上文", "甲文", "乙文", "這篇文章"]):
            continue

        results.append({
            "subject": subject,
            "grade": "高三",
            "question": f"【{exam_label} 第{q_num}題】{q_stem}",
            "opt_a": opt_a,
            "opt_b": opt_b,
            "opt_c": opt_c,
            "opt_d": opt_d,
            "correct_opt": answers[q_num],
            "explanation": f"來源：大考中心 {exam_label} 官方公布答案為 {answers[q_num]}。",
        })
    return results


def main():
    seed = json.loads(SEED_PATH.read_text(encoding="utf-8"))
    pdfs = sorted(CEEC_DIR.glob("*.pdf"))

    pairs = {}
    for p in pdfs:
        m = re.search(r"(\d{3}(?:學測|分科測驗))", p.name)
        key = m.group(1) if m else p.stem[:10]
        subj = detect_subject(p.name)
        if subj == "綜合":
            continue
        entry = pairs.setdefault((key, subj), {"q": None, "a": None, "label": ""})
        if "答案" in p.name:
            entry["a"] = p
        elif "試題" in p.name or "試卷" in p.name:
            entry["q"] = p
            entry["label"] = re.sub(r"(^[\d\-]+|試題|試卷|考科|定稿|\.pdf)", "", p.name)

    existing_q = {q["question"]: q for q in seed.get("quiz_questions", [])}
    added = 0
    for (_, subj), entry in sorted(pairs.items()):
        if not entry["q"] or not entry["a"]:
            continue
        ans_map = parse_answers(entry["a"])
        qs = extract_questions_from_pdf(entry["q"], ans_map, entry["label"], subj)
        for q in qs:
            if q["question"] not in existing_q:
                added += 1
            existing_q[q["question"]] = q

    seed["quiz_questions"] = list(existing_q.values())
    SEED_PATH.write_text(json.dumps(seed, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"新增萃取 CEEC 單選題: {added} 題，目前測驗總題數: {len(seed['quiz_questions'])} 題")
    by_subj = {}
    for q in seed["quiz_questions"]:
        by_subj[q["subject"]] = by_subj.get(q["subject"], 0) + 1
    print("各科測驗題數分布:", by_subj)


if __name__ == "__main__":
    main()
