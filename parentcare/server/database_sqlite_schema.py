SQLITE_SCHEMA = """
CREATE TABLE IF NOT EXISTS parents (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    token TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS children (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    parent_id INTEGER NOT NULL,
    name TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    FOREIGN KEY(parent_id) REFERENCES parents(id)
);

CREATE TABLE IF NOT EXISTS pairing_codes (
    code TEXT PRIMARY KEY,
    parent_id INTEGER NOT NULL,
    child_id INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    used INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY(parent_id) REFERENCES parents(id),
    FOREIGN KEY(child_id) REFERENCES children(id)
);

CREATE TABLE IF NOT EXISTS devices (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    child_id INTEGER NOT NULL,
    device_token TEXT NOT NULL UNIQUE,
    device_label TEXT NOT NULL,
    battery_level INTEGER DEFAULT 0,
    last_seen INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    FOREIGN KEY(child_id) REFERENCES children(id)
);

CREATE TABLE IF NOT EXISTS notifications (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL,
    app_name TEXT, package_name TEXT, title TEXT, body TEXT, big_text TEXT,
    event_type TEXT, risk_level TEXT DEFAULT 'normal', risk_category TEXT,
    created_at INTEGER NOT NULL,
    FOREIGN KEY(device_id) REFERENCES devices(id)
);

CREATE TABLE IF NOT EXISTS locations (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL,
    latitude REAL NOT NULL, longitude REAL NOT NULL,
    accuracy REAL, speed REAL, battery_level INTEGER, created_at INTEGER NOT NULL,
    FOREIGN KEY(device_id) REFERENCES devices(id)
);

CREATE TABLE IF NOT EXISTS alerts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL,
    alert_type TEXT NOT NULL, message TEXT,
    latitude REAL, longitude REAL, battery_level INTEGER, created_at INTEGER NOT NULL,
    FOREIGN KEY(device_id) REFERENCES devices(id)
);

CREATE TABLE IF NOT EXISTS screen_time (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL,
    package_name TEXT NOT NULL, app_name TEXT,
    duration_seconds INTEGER NOT NULL, log_date TEXT NOT NULL, created_at INTEGER NOT NULL,
    FOREIGN KEY(device_id) REFERENCES devices(id)
);

CREATE INDEX IF NOT EXISTS idx_notifications_device ON notifications(device_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_locations_device ON locations(device_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_alerts_device ON alerts(device_id, created_at DESC);

CREATE TABLE IF NOT EXISTS geofences (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    child_id INTEGER NOT NULL, name TEXT NOT NULL,
    latitude REAL NOT NULL, longitude REAL NOT NULL,
    radius_meters INTEGER NOT NULL DEFAULT 200, zone_type TEXT NOT NULL DEFAULT 'custom',
    is_active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL,
    FOREIGN KEY(child_id) REFERENCES children(id)
);

CREATE TABLE IF NOT EXISTS schedules (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    child_id INTEGER NOT NULL, mode TEXT NOT NULL,
    days TEXT NOT NULL DEFAULT '1,2,3,4,5',
    start_time TEXT NOT NULL, end_time TEXT NOT NULL,
    whitelist_packages TEXT NOT NULL DEFAULT '[]',
    is_active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL,
    FOREIGN KEY(child_id) REFERENCES children(id)
);

CREATE TABLE IF NOT EXISTS geofence_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL, geofence_id INTEGER NOT NULL,
    event_type TEXT NOT NULL, latitude REAL, longitude REAL, created_at INTEGER NOT NULL,
    FOREIGN KEY(device_id) REFERENCES devices(id),
    FOREIGN KEY(geofence_id) REFERENCES geofences(id)
);
"""
