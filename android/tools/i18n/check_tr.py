"""列出程式碼中 tr("…") 用到、但 en.tsv 還沒有翻譯的中文字串。
用法（在 android 目錄）：python tools/i18n/check_tr.py"""
import os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "..", "..", "app", "src", "main", "java")
keys = {l.split("\t", 1)[0] for l in open(os.path.join(HERE, "en.tsv"), encoding="utf-8").read().split("\n") if "\t" in l}
pat = re.compile(r'\btr\(\s*"((?:[^"\\]|\\.)*)"')
missing = []
for root, _, files in os.walk(SRC):
    for f in files:
        if not f.endswith(".kt") or f == "En.kt":
            continue
        for k in pat.findall(open(os.path.join(root, f), encoding="utf-8").read()):
            if "${" in k or not re.search(r"[\u4e00-\u9fff]", k):
                continue
            if k not in keys and (f, k) not in missing:
                missing.append((f, k))
for f, k in missing:
    print(f"{f}\t{k}")
print("missing", len(missing))
sys.exit(1 if missing else 0)
