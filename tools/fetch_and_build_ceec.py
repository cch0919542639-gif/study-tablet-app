#!/usr/bin/env python3
"""
從大考中心 (CEEC) 官方網頁下載最新學測 / 分科測驗試題與答案 PDF，
並結合開源 7000 單字表，產出完整離線資料包 app/src/main/assets/curriculum_seed.json。
"""
import json
import re
import ssl
import urllib.parse
import urllib.request
from html.parser import HTMLParser
from pathlib import Path

import fitz  # pymupdf

ROOT = Path(__file__).resolve().parent.parent
DATA_DIR = ROOT / "data_sources"
CEEC_DIR = DATA_DIR / "ceec_pdfs"
SEED_PATH = ROOT / "app" / "src" / "main" / "assets" / "curriculum_seed.json"

SSL_CTX = ssl.create_default_context()

SUBJECT_MAP = [
    ("國綜", "國文"),
    ("國寫", "國文"),
    ("國文", "國文"),
    ("英文", "英文"),
    ("數學A", "數學"),
    ("數學B", "數學"),
    ("數學甲", "數學"),
    ("數學乙", "數學"),
    ("物理", "物理"),
    ("化學", "化學"),
    ("生物", "生物"),
    ("歷史", "歷史"),
    ("地理", "地理"),
    ("公民", "公民"),
    ("自然", "地科"),  # 學測自然科跨地科/物化生，歸入高三複習
    ("社會", "公民"),
]


class CeecLinkParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.items = []
        self._href = None
        self._text = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self._href = dict(attrs).get("href")
            self._text = []

    def handle_data(self, data):
        if self._href is not None:
            self._text.append(data)

    def handle_endtag(self, tag):
        if tag == "a" and self._href is not None:
            t = "".join(self._text).strip()
            if ".pdf" in self._href.lower() and "files/file_pool" in self._href:
                self.items.append((t, self._href))
            self._href = None


def fetch_url(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, context=SSL_CTX, timeout=20) as resp:
        return resp.read()


def detect_subject(filename: str) -> str:
    for kw, subj in SUBJECT_MAP:
        if kw in filename:
            return subj
    return "綜合"


def parse_7000_vocab(existing_vocab: list) -> list:
    vocab_map = {v["word"].lower(): v for v in existing_vocab if v.get("word")}
    csv_path = DATA_DIR / "7000vocs.csv"
    if csv_path.exists():
        raw = csv_path.read_bytes()
        text = raw.decode("cp950", errors="replace")
        for line in text.splitlines():
            line = line.strip()
            if not line or "," not in line:
                continue
            word, rest = line.split(",", 1)
            word = word.strip().lower()
            rest = rest.strip()
            if not word or not rest or not re.match(r"^[a-z\-']+$", word):
                continue
            pos = ""
            meaning = rest
            m = re.match(r"^([a-z]+\.(?:/[a-z]+\.)*)\s*(.+)$", rest)
            if m:
                pos = m.group(1).strip()
                meaning = m.group(2).strip()
            if word in vocab_map:
                # 保留原本較豐富的音標與例句，但若原本無釋義則補上
                if not vocab_map[word].get("meaning_zh"):
                    vocab_map[word]["meaning_zh"] = meaning
                continue
            vocab_map[word] = {
                "word": word,
                "pos": pos,
                "phonetic": "",
                "meaning_zh": meaning,
                "example_en": "",
                "example_zh": "",
            }
    return sorted(vocab_map.values(), key=lambda x: x["word"])


def download_and_extract_ceec() -> tuple:
    CEEC_DIR.mkdir(parents=True, exist_ok=True)
    pages = [
        ("學測", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052424829869345634&page=1"),
        ("學測", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052424829869345634&page=2"),
        ("學測", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052424829869345634&page=3"),
        ("分科測驗", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052427633128416650&page=1"),
        ("分科測驗", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052427633128416650&page=2"),
        ("分科測驗", "https://www.ceec.edu.tw/xmfile?xsmsid=0J052427633128416650&page=3"),
    ]

    exam_groups = {}  # key: (exam_type, decoded_stem_prefix) -> {"q_pdf": path, "a_pdf": path}
    for exam_type, page_url in pages:
        html = fetch_url(page_url).decode("utf-8", errors="replace")
        parser = CeecLinkParser()
        parser.feed(html)

        seen_urls = set()
        for label, href in parser.items:
            full_url = urllib.parse.urljoin("https://www.ceec.edu.tw/", href)
            if full_url in seen_urls:
                continue
            seen_urls.add(full_url)
            decoded_name = urllib.parse.unquote(full_url.split("/")[-1])
            if not any(y in decoded_name for y in ("115", "114", "113", "112", "111")):
                continue
            if "試題" not in label and "答案" not in label:
                continue
            if "語音" in decoded_name or "聽力" in decoded_name:
                continue

            local_path = CEEC_DIR / decoded_name
            if not local_path.exists():
                try:
                    local_path.write_bytes(fetch_url(full_url))
                except Exception as e:
                    print(f"跳過下載失敗 {decoded_name}: {e}")
                    continue

            # 以「年度+考科」分組配對試題與答案
            key_match = re.search(r"(\d{3}(?:學測|分科測驗)[^\d_\-\.]+)", decoded_name)
            group_key = key_match.group(1) if key_match else decoded_name.replace("試題", "").replace("答案", "")
            group_key = re.sub(r"(試題內容|試題|選擇\(填\)題答案|選擇題答案|參考答案|答案|定稿|\.pdf)", "", group_key)
            grp = exam_groups.setdefault((exam_type, group_key), {"title": group_key, "q_pdf": None, "a_pdf": None})
            if "答案" in label or "答案" in decoded_name:
                grp["a_pdf"] = local_path
            elif "試題" in label:
                grp["q_pdf"] = local_path

    lessons = []
    for (exam_type, _), grp in sorted(exam_groups.items()):
        q_pdf = grp["q_pdf"]
        a_pdf = grp["a_pdf"]
        if not q_pdf or not q_pdf.exists():
            continue

        q_text = extract_pdf_text(q_pdf, max_pages=12)
        a_text = extract_pdf_text(a_pdf, max_pages=4) if a_pdf and a_pdf.exists() else "（請參閱大考中心官網參考答案）"
        subj = detect_subject(q_pdf.name)
        if subj == "綜合":
            continue

        lessons.append({
            "subject": subj,
            "grade": "高三",
            "unit": f"CEEC {exam_type}公開試題",
            "title": f"{grp['title']} 正式試題與官方答案",
            "content": q_text[:12000],  # 控制單篇長度確保平板滑動流暢
            "key_points": "【大考中心官方選擇題參考答案】\n" + a_text[:3000],
        })
    return lessons


def extract_pdf_text(pdf_path: Path, max_pages: int = 12) -> str:
    doc = fitz.open(str(pdf_path))
    parts = []
    for i, page in enumerate(doc):
        if i >= max_pages:
            parts.append("\n...（後續頁數已節錄，完整版請見大考中心官方 PDF）")
            break
        parts.append(page.get_text("text").strip())
    doc.close()
    text = "\n\n".join(parts)
    # 清理多餘連續空白行
    return re.sub(r"\n{3,}", "\n\n", text).strip()


def main():
    seed = json.loads(SEED_PATH.read_text(encoding="utf-8"))

    print("1. 整合 7000 單字表...")
    seed["vocab"] = parse_7000_vocab(seed.get("vocab", []))
    print(f"   完成！目前離線字典總字數：{len(seed['vocab'])} 字")

    print("2. 下載並解析大考中心 (CEEC) 最新公開試題與答案...")
    ceec_lessons = download_and_extract_ceec()
    print(f"   成功解析 {len(ceec_lessons)} 份大考中心試題")

    # 合併 lessons（保留原本 108 課綱 30 篇架構 + 加入 CEEC 公開試題）
    lesson_map = {(l["subject"], l["title"]): l for l in seed.get("lessons", [])}
    for l in ceec_lessons:
        lesson_map[(l["subject"], l["title"])] = l
    seed["lessons"] = list(lesson_map.values())

    SEED_PATH.write_text(json.dumps(seed, ensure_ascii=False, indent=2), encoding="utf-8")
    size_mb = SEED_PATH.stat().st_size / (1024 * 1024)
    print(f"3. 已寫入 {SEED_PATH} ({size_mb:.2f} MB)")
    print(f"   總計 -> 教材/試題: {len(seed['lessons'])} 篇 | 單字: {len(seed['vocab'])} 字 | 測驗題: {len(seed['quiz_questions'])} 題")


if __name__ == "__main__":
    main()
