"""Database layer — SQLite lokal atau PostgreSQL (Supabase) via DATABASE_URL."""

from __future__ import annotations

from config import USE_POSTGRES

if USE_POSTGRES:
    from pg_backend import (  # noqa: F401
        _now,
        get_db,
        hash_password,
        init_db,
        row_to_dict,
        verify_password,
    )
else:
    import hashlib
    import secrets
    import sqlite3
    import time
    from contextlib import contextmanager
    from pathlib import Path
    from typing import Any, Generator

    DB_PATH = Path(__file__).resolve().parent / "data" / "parentcare.db"

    def _now() -> int:
        return int(time.time())

    def hash_password(password: str) -> str:
        salt = secrets.token_hex(16)
        digest = hashlib.pbkdf2_hmac("sha256", password.encode(), salt.encode(), 120_000)
        return f"{salt}${digest.hex()}"

    def verify_password(password: str, stored: str) -> bool:
        try:
            salt, digest = stored.split("$", 1)
        except ValueError:
            return False
        check = hashlib.pbkdf2_hmac("sha256", password.encode(), salt.encode(), 120_000)
        return secrets.compare_digest(check.hex(), digest)

    @contextmanager
    def get_db() -> Generator[sqlite3.Connection, None, None]:
        DB_PATH.parent.mkdir(parents=True, exist_ok=True)
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        try:
            yield conn
            conn.commit()
        finally:
            conn.close()

    def init_db() -> None:
        from database_sqlite_schema import SQLITE_SCHEMA

        with get_db() as conn:
            conn.executescript(SQLITE_SCHEMA)

    def row_to_dict(row: sqlite3.Row | None) -> dict[str, Any] | None:
        if row is None:
            return None
        return {k: row[k] for k in row.keys()}
