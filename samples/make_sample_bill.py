"""Writes samples/sample_bill.pdf (dated 20 Dec 2026). Run: python samples/make_sample_bill.py"""
import sys
from datetime import date
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "backend"))
from app.samplebill import build  # noqa: E402

if __name__ == "__main__":
    p = Path(__file__).with_name("sample_bill.pdf")
    p.write_bytes(build(date(2026, 12, 20)))
    print("wrote", p)
