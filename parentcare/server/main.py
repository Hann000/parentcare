"""ParentCare API server."""

from __future__ import annotations

import json
import secrets
import time
from pathlib import Path
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, EmailStr, Field

from database import (
    _now,
    get_db,
    hash_password,
    init_db,
    row_to_dict,
    verify_password,
)
from risk import analyze_text
from geofence_routes import register_routes as register_geofence_routes
from discord_notify import (
    notify_alert,
    notify_geofence,
    notify_location as discord_location,
    notify_notification as discord_notification,
    notify_unlock,
    enabled as discord_enabled,
)
from config import USE_POSTGRES

import discord_notify

# Throttle lokasi ke Discord (menit per device)
_location_discord_last: dict[int, int] = {}
LOCATION_DISCORD_INTERVAL = 300

STATIC_DIR = Path(__file__).resolve().parent / "static"

app = FastAPI(title="ParentCare API", version="1.0.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

parent_ws_clients: dict[str, list[WebSocket]] = {}


# ── Schemas ──────────────────────────────────────────────────────────

class RegisterBody(BaseModel):
    name: str = Field(min_length=2, max_length=80)
    email: EmailStr
    password: str = Field(min_length=6, max_length=128)


class LoginBody(BaseModel):
    email: EmailStr
    password: str


class CreateChildBody(BaseModel):
    name: str = Field(min_length=1, max_length=80)


class PairConfirmBody(BaseModel):
    code: str = Field(min_length=6, max_length=8)
    device_label: str = Field(min_length=1, max_length=80)


class NotificationBody(BaseModel):
    app_name: str = ""
    package_name: str = ""
    title: str = ""
    body: str = ""
    big_text: str = ""
    event_type: str = "posted"


class LocationBody(BaseModel):
    latitude: float
    longitude: float
    accuracy: float = 0
    speed: float = 0
    battery_level: int = 0


class AlertBody(BaseModel):
    alert_type: str
    message: str = ""
    latitude: float | None = None
    longitude: float | None = None
    battery_level: int = 0


class ScreenTimeEntry(BaseModel):
    package_name: str
    app_name: str = ""
    duration_seconds: int


class ScreenTimeBody(BaseModel):
    log_date: str
    entries: list[ScreenTimeEntry]


class HeartbeatBody(BaseModel):
    battery_level: int = 0


# ── Auth helpers ─────────────────────────────────────────────────────

def get_parent(authorization: str | None = Header(default=None)) -> dict[str, Any]:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(401, "Token orang tua diperlukan")
    token = authorization.removeprefix("Bearer ").strip()
    with get_db() as conn:
        row = conn.execute("SELECT * FROM parents WHERE token = ?", (token,)).fetchone()
    parent = row_to_dict(row)
    if not parent:
        raise HTTPException(401, "Token tidak valid")
    return parent


def get_device(x_device_token: str | None = Header(default=None)) -> dict[str, Any]:
    if not x_device_token:
        raise HTTPException(401, "Device token diperlukan")
    with get_db() as conn:
        row = conn.execute(
            """
            SELECT d.*, c.name AS child_name, c.parent_id
            FROM devices d
            JOIN children c ON c.id = d.child_id
            WHERE d.device_token = ?
            """,
            (x_device_token,),
        ).fetchone()
    device = row_to_dict(row)
    if not device:
        raise HTTPException(401, "Device token tidak valid")
    return device


async def broadcast_parent(parent_id: int, payload: dict[str, Any]) -> None:
    with get_db() as conn:
        row = conn.execute("SELECT token FROM parents WHERE id = ?", (parent_id,)).fetchone()
    if not row:
        return
    token = row["token"]
    dead: list[WebSocket] = []
    for ws in parent_ws_clients.get(token, []):
        try:
            await ws.send_json(payload)
        except Exception:
            dead.append(ws)
    for ws in dead:
        parent_ws_clients[token].remove(ws)


# ── Startup ──────────────────────────────────────────────────────────

@app.on_event("startup")
def on_startup() -> None:
    init_db()
    register_geofence_routes(app, get_parent, get_device, broadcast_parent, discord_notify)


# ── Auth routes ──────────────────────────────────────────────────────

@app.post("/api/auth/register")
def register(body: RegisterBody) -> dict[str, Any]:
    token = secrets.token_urlsafe(32)
    with get_db() as conn:
        try:
            conn.execute(
                "INSERT INTO parents (name, email, password_hash, token, created_at) VALUES (?, ?, ?, ?, ?)",
                (body.name, body.email.lower(), hash_password(body.password), token, _now()),
            )
        except Exception as exc:
            if "UNIQUE" in str(exc):
                raise HTTPException(400, "Email sudah terdaftar") from exc
            raise
        parent = row_to_dict(
            conn.execute("SELECT id, name, email, token FROM parents WHERE token = ?", (token,)).fetchone()
        )
    return {"parent": parent}


@app.post("/api/auth/login")
def login(body: LoginBody) -> dict[str, Any]:
    with get_db() as conn:
        row = conn.execute("SELECT * FROM parents WHERE email = ?", (body.email.lower(),)).fetchone()
    parent = row_to_dict(row)
    if not parent or not verify_password(body.password, parent["password_hash"]):
        raise HTTPException(401, "Email atau password salah")
    return {
        "parent": {
            "id": parent["id"],
            "name": parent["name"],
            "email": parent["email"],
            "token": parent["token"],
        }
    }


# ── Parent routes ──────────────────────────────────────────────────────

@app.get("/api/parent/children")
def list_children(parent: dict = Depends(get_parent)) -> dict[str, Any]:
    with get_db() as conn:
        children = [
            row_to_dict(r)
            for r in conn.execute(
                "SELECT * FROM children WHERE parent_id = ? ORDER BY id",
                (parent["id"],),
            ).fetchall()
        ]
        for child in children:
            devices = [
                row_to_dict(d)
                for d in conn.execute(
                    "SELECT * FROM devices WHERE child_id = ?",
                    (child["id"],),
                ).fetchall()
            ]
            child["devices"] = devices
    return {"children": children}


@app.post("/api/parent/children")
def create_child(body: CreateChildBody, parent: dict = Depends(get_parent)) -> dict[str, Any]:
    with get_db() as conn:
        cur = conn.execute(
            "INSERT INTO children (parent_id, name, created_at) VALUES (?, ?, ?)",
            (parent["id"], body.name, _now()),
        )
        child_id = cur.lastrowid
        code = secrets.token_hex(3).upper()[:6]
        expires = _now() + 3600
        conn.execute(
            "INSERT INTO pairing_codes (code, parent_id, child_id, expires_at) VALUES (?, ?, ?, ?)",
            (code, parent["id"], child_id, expires),
        )
        child = row_to_dict(conn.execute("SELECT * FROM children WHERE id = ?", (child_id,)).fetchone())
    return {"child": child, "pairing_code": code, "expires_in_seconds": 3600}


@app.post("/api/parent/pairing/new/{child_id}")
def new_pairing_code(child_id: int, parent: dict = Depends(get_parent)) -> dict[str, Any]:
    with get_db() as conn:
        child = conn.execute(
            "SELECT * FROM children WHERE id = ? AND parent_id = ?",
            (child_id, parent["id"]),
        ).fetchone()
        if not child:
            raise HTTPException(404, "Profil anak tidak ditemukan")
        code = secrets.token_hex(3).upper()[:6]
        expires = _now() + 3600
        conn.execute(
            "INSERT INTO pairing_codes (code, parent_id, child_id, expires_at) VALUES (?, ?, ?, ?)",
            (code, parent["id"], child_id, expires),
        )
    return {"pairing_code": code, "expires_in_seconds": 3600}


@app.get("/api/parent/dashboard")
def dashboard(parent: dict = Depends(get_parent)) -> dict[str, Any]:
    with get_db() as conn:
        devices = conn.execute(
            """
            SELECT d.*, c.name AS child_name
            FROM devices d
            JOIN children c ON c.id = d.child_id
            WHERE c.parent_id = ?
            """,
            (parent["id"],),
        ).fetchall()
        device_ids = [d["id"] for d in devices]

        notifications: list[dict] = []
        locations: list[dict] = []
        alerts: list[dict] = []
        screen_time: list[dict] = []
        geofences: list[dict] = []
        schedules: list[dict] = []

        if device_ids:
            placeholders = ",".join("?" * len(device_ids))
            notifications = [
                row_to_dict(r)
                for r in conn.execute(
                    f"""
                    SELECT n.*, d.device_label, c.name AS child_name
                    FROM notifications n
                    JOIN devices d ON d.id = n.device_id
                    JOIN children c ON c.id = d.child_id
                    WHERE n.device_id IN ({placeholders})
                    ORDER BY n.created_at DESC LIMIT 50
                    """,
                    device_ids,
                ).fetchall()
            ]
            locations = [
                row_to_dict(r)
                for r in conn.execute(
                    f"""
                    SELECT l.*, d.device_label, c.name AS child_name
                    FROM locations l
                    JOIN devices d ON d.id = l.device_id
                    JOIN children c ON c.id = d.child_id
                    WHERE l.device_id IN ({placeholders})
                    ORDER BY l.created_at DESC LIMIT 30
                    """,
                    device_ids,
                ).fetchall()
            ]
            alerts = [
                row_to_dict(r)
                for r in conn.execute(
                    f"""
                    SELECT a.*, d.device_label, c.name AS child_name
                    FROM alerts a
                    JOIN devices d ON d.id = a.device_id
                    JOIN children c ON c.id = d.child_id
                    WHERE a.device_id IN ({placeholders})
                    ORDER BY a.created_at DESC LIMIT 30
                    """,
                    device_ids,
                ).fetchall()
            ]
            screen_time = [
                row_to_dict(r)
                for r in conn.execute(
                    f"""
                    SELECT s.*, d.device_label, c.name AS child_name
                    FROM screen_time s
                    JOIN devices d ON d.id = s.device_id
                    JOIN children c ON c.id = d.child_id
                    WHERE s.device_id IN ({placeholders})
                    ORDER BY s.duration_seconds DESC LIMIT 20
                    """,
                    device_ids,
                ).fetchall()
            ]

        geofences = [
            row_to_dict(r)
            for r in conn.execute(
                """
                SELECT g.*, c.name AS child_name
                FROM geofences g
                JOIN children c ON c.id = g.child_id
                WHERE c.parent_id = ?
                """,
                (parent["id"],),
            ).fetchall()
        ]
        schedules_raw = conn.execute(
            """
            SELECT s.*, c.name AS child_name
            FROM schedules s
            JOIN children c ON c.id = s.child_id
            WHERE c.parent_id = ?
            """,
            (parent["id"],),
        ).fetchall()

        for r in schedules_raw:
            d = row_to_dict(r)
            d["whitelist_packages"] = json.loads(d.get("whitelist_packages") or "[]")
            schedules.append(d)

    return {
        "devices": [row_to_dict(d) for d in devices],
        "notifications": notifications,
        "locations": locations,
        "alerts": alerts,
        "screen_time": screen_time,
        "geofences": geofences,
        "schedules": schedules,
    }


# ── Pairing (child) ──────────────────────────────────────────────────

@app.post("/api/pair/confirm")
def pair_confirm(body: PairConfirmBody) -> dict[str, Any]:
    with get_db() as conn:
        row = conn.execute(
            "SELECT * FROM pairing_codes WHERE code = ? AND used = 0",
            (body.code.upper(),),
        ).fetchone()
        if not row:
            raise HTTPException(400, "Kode pairing tidak valid")
        if row["expires_at"] < _now():
            raise HTTPException(400, "Kode pairing sudah kedaluwarsa")
        device_token = secrets.token_urlsafe(32)
        cur = conn.execute(
            """
            INSERT INTO devices (child_id, device_token, device_label, battery_level, last_seen, created_at)
            VALUES (?, ?, ?, 0, ?, ?)
            """,
            (row["child_id"], device_token, body.device_label, _now(), _now()),
        )
        conn.execute("UPDATE pairing_codes SET used = 1 WHERE code = ?", (body.code.upper(),))
        child = row_to_dict(conn.execute("SELECT * FROM children WHERE id = ?", (row["child_id"],)).fetchone())
    return {
        "device_token": device_token,
        "child_name": child["name"] if child else "",
        "message": "Perangkat berhasil dipasangkan",
    }


# ── Device ingest ────────────────────────────────────────────────────

@app.post("/api/device/heartbeat")
async def device_heartbeat(body: HeartbeatBody, device: dict = Depends(get_device)) -> dict[str, str]:
    with get_db() as conn:
        conn.execute(
            "UPDATE devices SET battery_level = ?, last_seen = ? WHERE id = ?",
            (body.battery_level, _now(), device["id"]),
        )
    await broadcast_parent(
        device["parent_id"],
        {"type": "heartbeat", "device_id": device["id"], "battery": body.battery_level},
    )
    return {"status": "ok"}


@app.post("/api/device/notification")
async def device_notification(body: NotificationBody, device: dict = Depends(get_device)) -> dict[str, str]:
    risk = analyze_text(body.title, body.body, body.big_text)
    with get_db() as conn:
        conn.execute(
            """
            INSERT INTO notifications
            (device_id, app_name, package_name, title, body, big_text, event_type, risk_level, risk_category, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                device["id"],
                body.app_name,
                body.package_name,
                body.title,
                body.body,
                body.big_text,
                body.event_type,
                risk.level,
                risk.category,
                _now(),
            ),
        )
    payload = {
        "type": "notification",
        "device_label": device["device_label"],
        "child_name": device["child_name"],
        "app_name": body.app_name,
        "title": body.title,
        "body": body.body,
        "risk_level": risk.level,
        "risk_category": risk.category,
    }
    await broadcast_parent(device["parent_id"], payload)
    await discord_notification(
        device["child_name"],
        device["device_label"],
        body.app_name,
        body.title,
        body.body,
        risk.level,
        risk.category,
    )
    return {"status": "ok", "risk_level": risk.level}


@app.post("/api/device/location")
async def device_location(body: LocationBody, device: dict = Depends(get_device)) -> dict[str, str]:
    with get_db() as conn:
        conn.execute(
            """
            INSERT INTO locations
            (device_id, latitude, longitude, accuracy, speed, battery_level, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (
                device["id"],
                body.latitude,
                body.longitude,
                body.accuracy,
                body.speed,
                body.battery_level,
                _now(),
            ),
        )
        conn.execute(
            "UPDATE devices SET battery_level = ?, last_seen = ? WHERE id = ?",
            (body.battery_level, _now(), device["id"]),
        )
    await broadcast_parent(
        device["parent_id"],
        {
            "type": "location",
            "device_label": device["device_label"],
            "latitude": body.latitude,
            "longitude": body.longitude,
            "battery": body.battery_level,
        },
    )
    now = _now()
    last = _location_discord_last.get(device["id"], 0)
    if now - last >= LOCATION_DISCORD_INTERVAL:
        _location_discord_last[device["id"]] = now
        await discord_location(
            device["child_name"],
            device["device_label"],
            body.latitude,
            body.longitude,
            body.battery_level,
            body.accuracy,
        )
    return {"status": "ok"}


@app.post("/api/device/alert")
async def device_alert(body: AlertBody, device: dict = Depends(get_device)) -> dict[str, str]:
    with get_db() as conn:
        conn.execute(
            """
            INSERT INTO alerts
            (device_id, alert_type, message, latitude, longitude, battery_level, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (
                device["id"],
                body.alert_type,
                body.message,
                body.latitude,
                body.longitude,
                body.battery_level,
                _now(),
            ),
        )
    await broadcast_parent(
        device["parent_id"],
        {
            "type": "alert",
            "alert_type": body.alert_type,
            "message": body.message,
            "device_label": device["device_label"],
        },
    )
    if body.alert_type == "unlock_request":
        await notify_unlock(device["child_name"], body.message)
    else:
        await notify_alert(
            device["child_name"],
            device["device_label"],
            body.alert_type,
            body.message,
        )
    return {"status": "ok"}


@app.post("/api/device/screen-time")
async def device_screen_time(body: ScreenTimeBody, device: dict = Depends(get_device)) -> dict[str, str]:
    with get_db() as conn:
        conn.execute(
            "DELETE FROM screen_time WHERE device_id = ? AND log_date = ?",
            (device["id"], body.log_date),
        )
        for entry in body.entries:
            conn.execute(
                """
                INSERT INTO screen_time
                (device_id, package_name, app_name, duration_seconds, log_date, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (
                    device["id"],
                    entry.package_name,
                    entry.app_name,
                    entry.duration_seconds,
                    body.log_date,
                    _now(),
                ),
            )
    await broadcast_parent(device["parent_id"], {"type": "screen_time", "log_date": body.log_date})
    return {"status": "ok"}


# ── WebSocket realtime ─────────────────────────────────────────────────

@app.websocket("/ws/parent")
async def ws_parent(websocket: WebSocket, token: str) -> None:
    with get_db() as conn:
        row = conn.execute("SELECT id FROM parents WHERE token = ?", (token,)).fetchone()
    if not row:
        await websocket.close(code=4001)
        return
    await websocket.accept()
    parent_ws_clients.setdefault(token, []).append(websocket)
    try:
        while True:
            await websocket.receive_text()
    except WebSocketDisconnect:
        parent_ws_clients[token].remove(websocket)


# ── Health ───────────────────────────────────────────────────────────

@app.get("/api/health")
def health() -> dict[str, Any]:
    return {
        "status": "ok",
        "database": "postgresql" if USE_POSTGRES else "sqlite",
        "discord_webhook": discord_enabled(),
    }


# ── Static parent dashboard ────────────────────────────────────────────

@app.get("/")
def index() -> FileResponse:
    return FileResponse(STATIC_DIR / "index.html")


if STATIC_DIR.exists():
    app.mount("/static", StaticFiles(directory=STATIC_DIR), name="static")
