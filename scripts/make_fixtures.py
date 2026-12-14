#!/usr/bin/env python3
"""Builds SYNTHETIC lab reports and a HealthOS_Import ZIP for development, tests and demos.

Nothing here is real health data. Patient names are invented and the labs are fictional.
Usage: python3 scripts/make_fixtures.py <output-dir>
Needs: reportlab, python-bidi (for drawing Hebrew in visual order).
"""
import json
import os
import sys
import zipfile

from bidi.algorithm import get_display
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
pdfmetrics.registerFont(TTFont("DejaVu", FONT))

REPORTS = [
    {
        "id": "pt-2025-03", "file": "originals/laboratorio-exemplo-2025-03-10.pdf", "language": "pt",
        "lab": "Laboratório Exemplo (sintético)", "collected": "2025-03-10", "issued": "2025-03-12", "accession": "SYN-0001",
        "rows": [
            ("Glicose", "92", "=", "92", "mg/dL", "70–99"),
            ("Colesterol Total", "5,2", "=", "5.2", "mmol/L", "< 5,2"),
            ("Colesterol LDL", "3,1", "=", "3.1", "mmol/L", "< 3,0"),
            ("Colesterol HDL", "1,4", "=", "1.4", "mmol/L", "> 1,0"),
            ("Triglicéridos", "1,1", "=", "1.1", "mmol/L", "< 1,7"),
            ("25-Hidroxivitamina D", "58", "=", "58", "nmol/L", "75–250"),
            ("Ferritina", "85", "=", "85", "ng/mL", "30–400"),
            ("Creatinina", "0,95", "=", "0.95", "mg/dL", "0,70–1,20"),
        ],
    },
    {
        "id": "en-2025-09", "file": "originals/example-lab-2025-09-18.pdf", "language": "en",
        "lab": "Example Diagnostics (synthetic)", "collected": "2025-09-18", "issued": "2025-09-19", "accession": "SYN-0002",
        "rows": [
            ("Glucose", "96", "=", "96", "mg/dL", "70-99"),
            ("Total cholesterol", "205", "=", "205", "mg/dL", "<200"),
            ("LDL cholesterol", "128", "=", "128", "mg/dL", "<100"),
            ("HDL cholesterol", "52", "=", "52", "mg/dL", ">40"),
            ("Triglycerides", "110", "=", "110", "mg/dL", "<150"),
            ("Vitamin D 25-hydroxy", "31", "=", "31", "ng/mL", "30-100"),
            # Deliberate extraction slip for the review flow: the row says 5.4, the extractor wrote 54.
            ("HbA1c", "5.4", "=", "54", "%", "4.0-5.6"),
            ("Ferritin", "<5", "<", "5", "ng/mL", "30-400"),
        ],
    },
    {
        "id": "he-2026-02", "file": "originals/maabada-dugma-2026-02-20.pdf", "language": "he",
        "lab": "מעבדה לדוגמה (סינתטי)", "collected": "2026-02-20", "issued": "2026-02-22", "accession": "SYN-0003",
        "rows": [
            ("גלוקוז", "94", "=", "94", "mg/dL", "70-100"),
            ("כולסטרול LDL", "118", "=", "118", "mg/dL", "<100"),
            ("כולסטרול HDL", "55", "=", "55", "mg/dL", ">40"),
            ("ויטמין D", "34", "=", "34", "ng/mL", "30-100"),
            ("המוגלובין מסוכרר", "5.5", "=", "5.5", "%", "4.0-5.6"),
        ],
    },
]


def draw_report(path, r):
    he = r["language"] == "he"
    c = canvas.Canvas(path, pagesize=A4)
    w, h = A4
    c.setFont("DejaVu", 15)

    def text(x, y, s, size=10, right=False):
        c.setFont("DejaVu", size)
        s = get_display(s) if he else s
        (c.drawRightString if right else c.drawString)(x, y, s)

    rx = w - 50
    text(rx if he else 50, h - 60, r["lab"], 15, right=he)
    text(rx if he else 50, h - 82, ("מטופל: ישראל ישראלי (דמה)" if he else "Patient: Alex Example (fictional)"), 10, right=he)
    text(rx if he else 50, h - 98, ("תאריך לקיחה: " if he else "Collected: ") + r["collected"] + ("   הופק: " if he else "   Issued: ") + r["issued"], 10, right=he)
    text(rx if he else 50, h - 114, ("מספר דגימה: " if he else "Accession: ") + r["accession"], 10, right=he)
    text(50, 40, "SYNTHETIC TEST DOCUMENT · NOT A REAL REPORT", 8)
    y = h - 160
    for name, raw, *_rest, unit, ref in r["rows"]:
        if he:
            text(rx, y, name, 11, right=True)
            c.setFont("DejaVu", 11)
            c.drawString(250, y, f"{raw}  {unit}")
            c.drawString(60, y, ref)
        else:
            text(50, y, name, 11)
            c.setFont("DejaVu", 11)
            c.drawString(270, y, raw)
            c.drawString(340, y, unit)
            c.drawString(430, y, ref)
        y -= 24
    c.showPage()
    c.save()


def row_line(name, raw, unit, ref):
    return f"{name} {raw} {unit} {ref}"


def main(out):
    os.makedirs(os.path.join(out, "originals"), exist_ok=True)
    docs = []
    for r in REPORTS:
        draw_report(os.path.join(out, r["file"]), r)
        docs.append({
            "id": r["id"], "path": r["file"], "language": r["language"], "collectedOn": r["collected"], "datePrecision": "day",
            "issuedOn": r["issued"], "labName": r["lab"], "accession": r["accession"],
            "results": [{
                "page": 1, "rawRow": row_line(n, raw, u, ref), "rawName": n, "rawValue": raw, "qualifier": q,
                "decimalValue": dec, "unit": u, "referenceText": ref, "specimen": None, "method": None,
            } for (n, raw, q, dec, u, ref) in r["rows"]],
        })
    manifest = {"schemaVersion": 1, "documents": docs}
    with open(os.path.join(out, "HealthOS_Import.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    zpath = os.path.join(out, "HealthOS_Import_synthetic.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(os.path.join(out, "HealthOS_Import.json"), "HealthOS_Import.json")
        for r in REPORTS:
            z.write(os.path.join(out, r["file"]), r["file"])
    print(zpath)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "fixtures/synthetic")
