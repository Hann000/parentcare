"""Kirim notifikasi orang tua ke Discord webhook (server-side)."""

from __future__ import annotations

import logging
from datetime import datetime, timezone
from typing import Any

import httpx

from config import DISCORD_WEBHOOK_URL

log = logging.getLogger(__name__)


def enabled() -> bool:
    return bool(
        DISCORD_WEBHOOK_URL
        and DISCORD_WEBHOOK_URL.startswith("https://discord.com/api/webhooks/")
    )


async def send_discord(
    title: str,
    description: str = "",
    *,
    content: str | None = None,
    color: int = 0x5865F2,
    fields: list[dict[str, Any]] | None = None,
) -> None:
    if not enabled():
        return

    embed: dict[str, Any] = {
        "title": title[:256],
        "description": description[:4000] if description else None,
        "color": color,
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "footer": {"text": "ParentCare"},
    }
    if fields:
        embed["fields"] = [
            {
                "name": str(f.get("name", ""))[:256],
                "value": str(f.get("value", "—"))[:1024],
                "inline": bool(f.get("inline", False)),
            }
            for f in fields[:25]
        ]

    payload: dict[str, Any] = {"embeds": [embed]}
    if content:
        payload["content"] = content[:2000]

    try:
        async with httpx.AsyncClient(timeout=15) as client:
            resp = await client.post(DISCORD_WEBHOOK_URL, json=payload)
            resp.raise_for_status()
    except Exception as exc:
        log.warning("Discord webhook gagal: %s", exc)


async def notify_notification(
    child_name: str,
    device_label: str,
    app_name: str,
    title: str,
    body: str,
    risk_level: str = "normal",
    risk_category: str | None = None,
) -> None:
    color = 0xED4245 if risk_level == "high" else (0xFEE75C if risk_level == "medium" else 0x5865F2)
    risk_txt = f" ⚠️ {risk_category}" if risk_category else ""
    await send_discord(
        title=f"📩 {app_name}{risk_txt}",
        description=f"**{title}**\n{body}" if body else title,
        color=color,
        fields=[
            {"name": "Anak", "value": child_name, "inline": True},
            {"name": "Perangkat", "value": device_label, "inline": True},
        ],
    )


async def notify_location(
    child_name: str,
    device_label: str,
    latitude: float,
    longitude: float,
    battery: int,
    accuracy: float = 0,
) -> None:
    maps = f"https://maps.google.com/?q={latitude},{longitude}"
    await send_discord(
        title="📍 Lokasi GPS",
        description=f"[Buka di Google Maps]({maps})",
        color=0xEB459E,
        fields=[
            {"name": "Anak", "value": child_name, "inline": True},
            {"name": "Perangkat", "value": device_label, "inline": True},
            {"name": "Baterai", "value": f"{battery}%", "inline": True},
            {"name": "Akurasi", "value": f"{int(accuracy)} m", "inline": True},
        ],
    )


async def notify_alert(
    child_name: str,
    device_label: str,
    alert_type: str,
    message: str,
) -> None:
    is_sos = "sos" in alert_type.lower()
    await send_discord(
        title="🆘 SOS Darurat" if is_sos else f"🔔 {alert_type}",
        description=message,
        content="🆘 **SOS — butuh perhatian segera!**" if is_sos else None,
        color=0xED4245 if is_sos else 0xFEE75C,
        fields=[
            {"name": "Anak", "value": child_name, "inline": True},
            {"name": "Perangkat", "value": device_label, "inline": True},
        ],
    )


async def notify_geofence(child_name: str, zone_name: str, event: str) -> None:
    action = "masuk" if event == "enter" else "keluar"
    await send_discord(
        title="📍 Geofence Alert",
        description=f"**{child_name}** {action} zona **{zone_name}**",
        color=0xFEE75C,
        content=f"📍 {child_name} {action} zona {zone_name}",
    )


async def notify_unlock(child_name: str, message: str) -> None:
    await send_discord(
        title="🔐 Permintaan Buka Aplikasi",
        description=message,
        color=0xFEE75C,
        content=f"🔐 **{message}**",
    )
