"""PostgreSQL backend untuk Supabase / hosting cloud."""

from __future__ import annotations

import hashlib
import re
import secrets
import time
from contextlib import contextmanager
from typing import Any, Generator

import psycopg
from psycopg.rows import dict_row

from config import DATABASE_URL
from database_sqlite_schema import SQLITE_SCHEMA

PG_SCHEMA = (
    SQLITE_SCHEMA.replace("INTEGER PRIMARY KEY AUTOINCREMENT", "SERIAL PRIMARY KEY")
    .replace("AUTOINCREMENT", "")
    .replace("REAL NOT NULL", "DOUBLE PRECISION NOT NULL")
    .replace("REAL,", "DOUBLE PRECISION,")
    .replace("latitude REAL", "latitude DOUBLE PRECISION")
    .replace("longitude REAL", "longitude DOUBLE PRECISION")
)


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


class PgCursor:
    def __init__(self, cur: psycopg.Cursor, lastrowid: int | None = None) -> None:
        self._cur = cur
        self._lastrowid = lastrowid

    def fetchone(self) -> dict | None:
        return self._cur.fetchone()

    def fetchall(self) -> list[dict]:
        return self._cur.fetchall()

    @property
    def lastrowid(self) -> int | None:
        return self._lastrowid


class PgConnection:
    def __init__(self, conn: psycopg.Connection) -> None:
        self._conn = conn

    def execute(self, sql: str, params: tuple | list = ()) -> PgCursor:
        sql_pg = sql.replace("?", "%s")
        lastrowid = None
        if re.match(r"^\s*INSERT\s", sql_pg, re.I) and "RETURNING" not in sql_pg.upper():
            sql_pg = sql_pg.rstrip().rstrip(";") + " RETURNING id"
            cur = self._conn.execute(sql_pg, params)
            row = cur.fetchone()
            lastrowid = row["id"] if row else None
            return PgCursor(cur, lastrowid)
        cur = self._conn.execute(sql_pg, params)
        return PgCursor(cur, lastrowid)

    def commit(self) -> None:
        self._conn.commit()

    def close(self) -> None:
        self._conn.close()

    def executescript(self, script: str) -> None:
        self._conn.execute(script)
        self._conn.commit()


@contextmanager
def get_db() -> Generator[PgConnection, None, None]:
    conn = psycopg.connect(DATABASE_URL, row_factory=dict_row)
    wrapper = PgConnection(conn)
    try:
        yield wrapper
        wrapper.commit()
    finally:
        wrapper.close()


def init_db() -> None:
    with get_db() as conn:
        conn.executescript(PG_SCHEMA)


def row_to_dict(row: dict | None) -> dict[str, Any] | None:
    return row
