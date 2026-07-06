"""Geofence & schedule routes for ParentCare."""

from __future__ import annotations

import json
from typing import Any

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from database import _now, get_db, row_to_dict

router = APIRouter()


class GeofenceBody(BaseModel):
    child_id: int
    name: str = Field(min_length=1, max_length=80)
    latitude: float
    longitude: float
    radius_meters: int = Field(default=200, ge=50, le=5000)
    zone_type: str = "custom"


class ScheduleBody(BaseModel):
    child_id: int
    mode: str = Field(pattern="^(study|sleep)$")
    days: str = "1,2,3,4,5"
    start_time: str = Field(pattern=r"^\d{2}:\d{2}$")
    end_time: str = Field(pattern=r"^\d{2}:\d{2}$")
    whitelist_packages: list[str] = Field(default_factory=list)


class GeofenceEventBody(BaseModel):
    geofence_id: int
    event_type: str = Field(pattern="^(enter|exit)$")
    latitude: float = 0
    longitude: float = 0


def _verify_child(conn, child_id: int, parent_id: int) -> None:
    row = conn.execute(
        "SELECT id FROM children WHERE id = ? AND parent_id = ?",
        (child_id, parent_id),
    ).fetchone()
    if not row:
        raise HTTPException(404, "Profil anak tidak ditemukan")


def register_routes(app, get_parent, get_device, broadcast_parent, discord_notify=None):
    @app.get("/api/parent/geofences")
    def list_geofences(parent: dict = Depends(get_parent)) -> dict[str, Any]:
        with get_db() as conn:
            rows = conn.execute(
                """
                SELECT g.*, c.name AS child_name
                FROM geofences g
                JOIN children c ON c.id = g.child_id
                WHERE c.parent_id = ?
                ORDER BY g.id DESC
                """,
                (parent["id"],),
            ).fetchall()
        return {"geofences": [row_to_dict(r) for r in rows]}

    @app.post("/api/parent/geofences")
    async def create_geofence(body: GeofenceBody, parent: dict = Depends(get_parent)) -> dict[str, Any]:
        with get_db() as conn:
            _verify_child(conn, body.child_id, parent["id"])
            cur = conn.execute(
                """
                INSERT INTO geofences
                (child_id, name, latitude, longitude, radius_meters, zone_type, is_active, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?)
                """,
                (
                    body.child_id,
                    body.name,
                    body.latitude,
                    body.longitude,
                    body.radius_meters,
                    body.zone_type,
                    _now(),
                ),
            )
            gf = row_to_dict(conn.execute("SELECT * FROM geofences WHERE id = ?", (cur.lastrowid,)).fetchone())
        await broadcast_parent(parent["id"], {"type": "geofence_created", "geofence": gf})
        return {"geofence": gf}

    @app.delete("/api/parent/geofences/{geofence_id}")
    def delete_geofence(geofence_id: int, parent: dict = Depends(get_parent)) -> dict[str, str]:
        with get_db() as conn:
            row = conn.execute(
                """
                SELECT g.id FROM geofences g
                JOIN children c ON c.id = g.child_id
                WHERE g.id = ? AND c.parent_id = ?
                """,
                (geofence_id, parent["id"]),
            ).fetchone()
            if not row:
                raise HTTPException(404, "Zona tidak ditemukan")
            conn.execute("DELETE FROM geofences WHERE id = ?", (geofence_id,))
        return {"status": "deleted"}

    @app.get("/api/parent/schedules")
    def list_schedules(parent: dict = Depends(get_parent)) -> dict[str, Any]:
        with get_db() as conn:
            rows = conn.execute(
                """
                SELECT s.*, c.name AS child_name
                FROM schedules s
                JOIN children c ON c.id = s.child_id
                WHERE c.parent_id = ?
                ORDER BY s.id DESC
                """,
                (parent["id"],),
            ).fetchall()
        result = []
        for r in rows:
            d = row_to_dict(r)
            d["whitelist_packages"] = json.loads(d.get("whitelist_packages") or "[]")
            result.append(d)
        return {"schedules": result}

    @app.post("/api/parent/schedules")
    async def create_schedule(body: ScheduleBody, parent: dict = Depends(get_parent)) -> dict[str, Any]:
        with get_db() as conn:
            _verify_child(conn, body.child_id, parent["id"])
            cur = conn.execute(
                """
                INSERT INTO schedules
                (child_id, mode, days, start_time, end_time, whitelist_packages, is_active, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?)
                """,
                (
                    body.child_id,
                    body.mode,
                    body.days,
                    body.start_time,
                    body.end_time,
                    json.dumps(body.whitelist_packages),
                    _now(),
                ),
            )
            sch = row_to_dict(conn.execute("SELECT * FROM schedules WHERE id = ?", (cur.lastrowid,)).fetchone())
        sch["whitelist_packages"] = body.whitelist_packages
        await broadcast_parent(parent["id"], {"type": "schedule_created", "schedule": sch})
        return {"schedule": sch}

    @app.delete("/api/parent/schedules/{schedule_id}")
    def delete_schedule(schedule_id: int, parent: dict = Depends(get_parent)) -> dict[str, str]:
        with get_db() as conn:
            row = conn.execute(
                """
                SELECT s.id FROM schedules s
                JOIN children c ON c.id = s.child_id
                WHERE s.id = ? AND c.parent_id = ?
                """,
                (schedule_id, parent["id"]),
            ).fetchone()
            if not row:
                raise HTTPException(404, "Jadwal tidak ditemukan")
            conn.execute("DELETE FROM schedules WHERE id = ?", (schedule_id,))
        return {"status": "deleted"}

    @app.get("/api/device/rules")
    def device_rules(device: dict = Depends(get_device)) -> dict[str, Any]:
        with get_db() as conn:
            geofences = [
                row_to_dict(r)
                for r in conn.execute(
                    "SELECT * FROM geofences WHERE child_id = ? AND is_active = 1",
                    (device["child_id"],),
                ).fetchall()
            ]
            schedules_raw = conn.execute(
                "SELECT * FROM schedules WHERE child_id = ? AND is_active = 1",
                (device["child_id"],),
            ).fetchall()
        schedules = []
        for r in schedules_raw:
            d = row_to_dict(r)
            d["whitelist_packages"] = json.loads(d.get("whitelist_packages") or "[]")
            schedules.append(d)
        return {"geofences": geofences, "schedules": schedules}

    @app.post("/api/device/geofence-event")
    async def geofence_event(body: GeofenceEventBody, device: dict = Depends(get_device)) -> dict[str, str]:
        with get_db() as conn:
            gf = conn.execute(
                """
                SELECT g.* FROM geofences g
                WHERE g.id = ? AND g.child_id = ?
                """,
                (body.geofence_id, device["child_id"]),
            ).fetchone()
            if not gf:
                raise HTTPException(400, "Geofence tidak valid")
            conn.execute(
                """
                INSERT INTO geofence_events
                (device_id, geofence_id, event_type, latitude, longitude, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (
                    device["id"],
                    body.geofence_id,
                    body.event_type,
                    body.latitude,
                    body.longitude,
                    _now(),
                ),
            )
            action = "masuk" if body.event_type == "enter" else "keluar"
            msg = f"{device['child_name']} {action} zona {gf['name']}"
            conn.execute(
                """
                INSERT INTO alerts (device_id, alert_type, message, latitude, longitude, battery_level, created_at)
                VALUES (?, ?, ?, ?, ?, 0, ?)
                """,
                (device["id"], f"geofence_{body.event_type}", msg, body.latitude, body.longitude, _now()),
            )
        await broadcast_parent(
            device["parent_id"],
            {
                "type": "geofence",
                "event": body.event_type,
                "zone": gf["name"],
                "message": msg,
                "device_label": device["device_label"],
            },
        )
        if discord_notify:
            await discord_notify.notify_geofence(
                device["child_name"], gf["name"], body.event_type
            )
        return {"status": "ok"}
