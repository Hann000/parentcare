"""Konfigurasi ParentCare dari environment variables."""

from __future__ import annotations

import os
from pathlib import Path

from dotenv import load_dotenv

load_dotenv(Path(__file__).resolve().parent / ".env")

DATABASE_URL: str = os.getenv("DATABASE_URL", "").strip()

# Supabase wajib SSL
if DATABASE_URL and "supabase.co" in DATABASE_URL and "sslmode" not in DATABASE_URL:
    sep = "&" if "?" in DATABASE_URL else "?"
    DATABASE_URL = f"{DATABASE_URL}{sep}sslmode=require"
DISCORD_WEBHOOK_URL: str = os.getenv("DISCORD_WEBHOOK_URL", "").strip()
HOST: str = os.getenv("HOST", "0.0.0.0")
PORT: int = int(os.getenv("PORT", "8790"))

USE_POSTGRES: bool = DATABASE_URL.startswith(("postgresql://", "postgres://"))
