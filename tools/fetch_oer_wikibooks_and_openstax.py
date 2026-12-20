"""Fetch CC BY-SA 4.0 (zh.wikibooks.org) and CC BY 4.0 (OpenStax GitHub) OER lessons
and merge them into curriculum_seed.json with full attribution.
"""

import html
import json
import re
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED_PATH = ROOT / "app" / "src" / "main" / "assets" / "curriculum_seed.json"
OUT_JSON = ROOT / "data_sources" / "oer_wikibooks_openstax.json"

HEADERS = {"User-Agent": "StudyTabletOER/1.0 (+https://github.com/cch0919542639-gif/study-tablet-app)"}


def http_get_text(url: str, timeout: int = 20) -> str:
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", errors="replace")


def http_get_json(url: str, timeout: int = 20) -> dict:
    return json.loads(http_get_text(url, timeout=timeout))


def strip_html(raw: str) -> str:
    text = re.sub(r"<style[^>]*>.*?</style>", " ", raw, flags=re.S | re.I)
    text = re.sub(r"<script[^>]*>.*?</script>", " ", text, flags=re.S | re.I)
    text = re.sub(r"<(br|p|div|li|h[1-6]|tr)[^>]*>", "\n", text, flags=re.I)
    text = re.sub(r"<[^>]+>", "", text)
    text = html.unescape(text)
    lines = [re.sub(r"\s+", " ", ln).strip() for ln in text.splitlines()]
    lines = [ln for ln in lines if ln and not ln.startswith("[編輯]") and ln != "目錄"]
    return "\n".join(lines)


def infer_grade(subject: str, title: str, text: str) -> str:
    blob = f"{title} {text[:400]}"
    if any(k in blob for k in ("微積分", "極限", "量子", "波動", "有機", "電化學", "演化", "生態", "冷戰", "世界史", "20世紀")):
        return "高三"
    if any(k in blob for k in ("電磁", "平衡", "酸鹼", "遺傳", "DNA", "矩陣", "向量", "熱力", "大氣")):
        return "高二"
    return "高一"


def summarize_key_points(text: str, attribution: str) -> str:
    lines = [ln.strip() for ln in text.splitlines() if len(ln.strip()) >= 12]
    bullets = []
    for ln in lines[:4]:
        short = ln[:90] + ("…" if len(ln) > 90 else "")
        bullets.append(f"• {short}")
    bullets.append(f"• {attribution}")
    return "\n".join(bullets)


def fetch_wikibooks_lessons() -> list:
    targets = [
        ("數學", "高中数学", 12),
        ("物理", "高中物理", 12),
        ("化學", "高中化学", 12),
        ("生物", "高中生物", 10),
        ("歷史", "高中历史", 10),
    ]
    lessons = []
    for subject, prefix, limit in targets:
        api_list = (
            "https://zh.wikibooks.org/w/api.php?action=query&list=allpages&apprefix="
            + urllib.parse.quote(prefix)
            + "&aplimit=60&format=json"
        )
        try:
            data = http_get_json(api_list)
        except Exception as e:
            print(f"[Wikibooks] list failed for {prefix}: {e}")
            continue

        pages = [
            p["title"]
            for p in data.get("query", {}).get("allpages", [])
            if "/" in p["title"]
            and not any(skip in p["title"] for skip in ("目录", "格式", "临时", "練習", "习题", "參考"))
        ]
        added = 0
        for page_title in pages:
            if added >= limit:
                break
            parse_url = (
                "https://zh.wikibooks.org/w/api.php?action=parse&page="
                + urllib.parse.quote(page_title)
                + "&prop=text|displaytitle&variant=zh-tw&redirects=1&format=json"
            )
            try:
                parsed = http_get_json(parse_url)
                pobj = parsed.get("parse", {})
                raw_html = pobj.get("text", {}).get("*", "")
                clean = strip_html(raw_html)
                if len(clean) < 280:
                    continue
                display_title = strip_html(pobj.get("displaytitle", page_title)).replace("\n", " ").strip()
                short_title = display_title.split("/")[-1].strip() or page_title.split("/")[-1].strip()
                lesson_title = f"[維基教科書] {short_title}"
                content = clean[:2400] + ("\n\n（內容節錄，完整條目請見中文維基教科書）" if len(clean) > 2400 else "")
                attr = f"授權出處：中文維基教科書《{display_title}》（CC BY-SA 4.0）"
                lessons.append({
                    "subject": subject,
                    "grade": infer_grade(subject, short_title, clean),
                    "unit": "開放教科書・CC BY-SA 4.0",
                    "title": lesson_title,
                    "content": content + "\n\n" + attr,
                    "key_points": summarize_key_points(clean, attr),
                })
                added += 1
            except Exception:
                continue
        print(f"[Wikibooks] {subject} ({prefix}): fetched {added} lessons")
    return lessons


def parse_cnxml_module(xml_text: str) -> tuple:
    try:
        root = ET.fromstring(xml_text)
    except Exception:
        return "", ""
    title = ""
    paras = []
    for elem in root.iter():
        tag = elem.tag.split("}")[-1]
        if tag == "title" and not title:
            t = " ".join("".join(elem.itertext()).split())
            if t:
                title = t
        elif tag == "para":
            p = " ".join("".join(elem.itertext()).split())
            if len(p) >= 40:
                paras.append(p)
    return title, "\n\n".join(paras[:10])


def fetch_openstax_lessons() -> list:
    repos = [
        ("物理", "osbooks-physics", "High School Physics", 8),
        ("化學", "osbooks-chemistry-bundle", "Chemistry 2e", 8),
        ("生物", "osbooks-biology-bundle", "Biology 2e", 8),
        ("地科", "osbooks-astronomy", "Astronomy 2e", 8),
        ("數學", "osbooks-college-algebra-bundle", "College Algebra 2e", 8),
        ("歷史", "osbooks-world-history", "World History", 8),
    ]
    lessons = []
    for subject, repo, book_name, limit in repos:
        tree_url = f"https://api.github.com/repos/openstax/{repo}/git/trees/main?recursive=1"
        try:
            tree = http_get_json(tree_url)
        except Exception as e:
            print(f"[OpenStax] tree failed for {repo}: {e}")
            continue
        mod_paths = [
            item["path"]
            for item in tree.get("tree", [])
            if item.get("type") == "blob"
            and item.get("path", "").startswith("modules/m")
            and item.get("path", "").endswith("/index.cnxml")
        ]
        # Skip intro/preface by sampling evenly across modules
        step = max(1, len(mod_paths) // (limit * 2))
        candidates = mod_paths[2::step]
        added = 0
        for path in candidates:
            if added >= limit:
                break
            raw_url = f"https://raw.githubusercontent.com/openstax/{repo}/main/{path}"
            try:
                xml_text = http_get_text(raw_url)
                title, body = parse_cnxml_module(xml_text)
                if not title or len(body) < 350:
                    continue
                if any(skip in title.lower() for skip in ("preface", "introduction", "review", "key terms", "glossary")):
                    continue
                attr = f"授權出處：OpenStax《{book_name}》(Rice University, CC BY 4.0)"
                trimmed_body = body[:2400] + ("\n\n(Excerpt from OpenStax CC BY 4.0)" if len(body) > 2400 else "")
                lessons.append({
                    "subject": subject,
                    "grade": infer_grade(subject, title, body),
                    "unit": f"OpenStax 雙語讀本・{book_name}",
                    "title": f"[OpenStax] {title}",
                    "content": trimmed_body + "\n\n" + attr,
                    "key_points": summarize_key_points(body, attr),
                })
                added += 1
            except Exception:
                continue
        print(f"[OpenStax] {subject} ({repo}): fetched {added} lessons")
    return lessons


def merge_into_seed(new_lessons: list) -> None:
    if SEED_PATH.exists():
        seed = json.loads(SEED_PATH.read_text(encoding="utf-8"))
    else:
        seed = {"lessons": [], "vocab": [], "math_problems": [], "quiz_questions": []}

    existing = {(x.get("subject", ""), x.get("title", "")): x for x in seed.get("lessons", [])}
    for lsn in new_lessons:
        existing[(lsn["subject"], lsn["title"])] = lsn
    seed["lessons"] = list(existing.values())

    OUT_JSON.parent.mkdir(parents=True, exist_ok=True)
    OUT_JSON.write_text(json.dumps({"lessons": new_lessons}, ensure_ascii=False, indent=2), encoding="utf-8")
    SEED_PATH.write_text(json.dumps(seed, ensure_ascii=False, indent=2), encoding="utf-8")
    print(
        f"離線資料包更新完成 -> 單元: {len(seed['lessons'])} 篇 | "
        f"單字: {len(seed.get('vocab', []))} 字 | "
        f"數學題: {len(seed.get('math_problems', []))} 題 | "
        f"測驗題: {len(seed.get('quiz_questions', []))} 題"
    )


if __name__ == "__main__":
    wiki = fetch_wikibooks_lessons()
    ostax = fetch_openstax_lessons()
    merge_into_seed(wiki + ostax)
