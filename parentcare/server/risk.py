"""Deteksi kata kunci berisiko pada notifikasi (modul Notification Safety)."""

from __future__ import annotations

import re
from dataclasses import dataclass

RISK_PATTERNS: dict[str, list[str]] = {
    "bullying": ["bodoh", "goblok", "memalukan", "bully", "ledekan", "hina"],
    "violence": ["bunuh", "pukul", "sakitkan", "ancam", "bakar"],
    "stranger_meet": ["ketemu", "jumpa", "bertemu", "alamat rumah", "kirim lokasi", "dm aku"],
    "sexual": ["telanjang", "bugil", "seks", "nude", "onlyfans"],
    "gambling": ["judi", "slot", "togel", "betting", "casino"],
    "loan": ["pinjol", "pinjaman online", "bayar sekarang", "hutang"],
    "drugs": ["narkoba", "ganja", "sabu", "ekstasi"],
    "profanity": ["anjing", "bangsat", "kontol", "memek", "bajingan"],
}


@dataclass
class RiskResult:
    level: str  # normal | medium | high
    category: str | None = None


def analyze_text(*parts: str | None) -> RiskResult:
    text = " ".join(p for p in parts if p).lower()
    if not text.strip():
        return RiskResult("normal")

    for category, keywords in RISK_PATTERNS.items():
        for kw in keywords:
            if re.search(rf"\b{re.escape(kw)}\b", text) or kw in text:
                level = "high" if category in {"sexual", "drugs", "stranger_meet", "violence"} else "medium"
                return RiskResult(level, category)

    return RiskResult("normal")
