"""由 en.tsv（中文<TAB>英文）產生 app/.../i18n/En.kt。
用法（在 android 目錄）：python tools/i18n/gen_en.py
TSV 規則：值內不可有雙引號；換行寫 \\n；錢字號寫 \\$。動態訊息的 Regex 在 patterns.kt.txt。"""
import os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "app", "src", "main", "java", "com", "lifeadmin", "app", "i18n", "En.kt")
PART = 150

rows, seen, problems = [], set(), []
for n, line in enumerate(open(os.path.join(HERE, "en.tsv"), encoding="utf-8").read().split("\n"), 1):
    if not line.strip():
        continue
    if "\t" not in line:
        problems.append(f"line {n}: no TAB")
        continue
    k, v = line.split("\t", 1)
    if '"' in k or '"' in v:
        problems.append(f"line {n}: contains double quote")
    if re.search(r'(?<!\\)\$', k + v):
        problems.append(f"line {n}: bare $ (write \\$)")
    if sorted(re.findall(r"\{\d\}", k)) != sorted(re.findall(r"\{\d\}", v)):
        problems.append(f"line {n}: placeholder mismatch")
    # 編輯器常會吃掉行尾空白：中文結尾有空白就補回相同空白；中文以「：」結尾時英文冒號後補一個空白
    trail = k[len(k.rstrip(" ")):]
    if trail:
        v = v.rstrip(" ") + trail
    elif k.endswith("：") and v.endswith(":"):
        v += " "
    if k in seen:
        continue  # 重複：保留第一筆
    seen.add(k)
    rows.append((k, v))
if problems:
    print("\n".join(problems))
    sys.exit(1)

parts = [rows[i:i + PART] for i in range(0, len(rows), PART)]
out = ["package com.lifeadmin.app.i18n", "", "// 自動產生：中文 → 英文對照（android/tools/i18n/gen_en.py，請改 en.tsv 後重新產生）", "",
       "internal object En {", f"    val map: Map<String, String> = HashMap<String, String>({len(rows) * 2}).apply {{"]
out += [f"        part{i}(this)" for i in range(len(parts))]
out += ["    }", ""]
for i, p in enumerate(parts):
    out.append(f"    private fun part{i}(m: HashMap<String, String>) {{")
    out += [f'        m["{k}"] = "{v}"' for k, v in p]
    out += ["    }", ""]
out.append(open(os.path.join(HERE, "patterns.kt.txt"), encoding="utf-8").read().rstrip())
open(OUT, "w", encoding="utf-8", newline="").write("\n".join(out) + "\n")
print(f"entries {len(rows)} -> {os.path.normpath(OUT)}")
