# ParentCare — jalankan server production-ready
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$venvPython = "C:\Users\farha\Projects\haruu\.venv\Scripts\python.exe"
if (-not (Test-Path $venvPython)) { $venvPython = "python" }

if (-not (Test-Path ".env")) {
    Copy-Item ".env.example" ".env"
    Write-Host "File .env dibuat dari .env.example"
}

# Tes koneksi Supabase jika DATABASE_URL diisi
$dbUrl = (Get-Content .env | Where-Object { $_ -match "^DATABASE_URL=" }) -replace "DATABASE_URL=", ""
if ($dbUrl -and $dbUrl.Trim()) {
    Write-Host "Menggunakan Supabase PostgreSQL..."
} else {
    Write-Host "DATABASE_URL kosong — pakai SQLite lokal (untuk production isi Supabase URL di .env)"
}

& $venvPython -m pip install -q -r requirements.txt
& $venvPython -c "from database import init_db; init_db(); from config import USE_POSTGRES; from discord_notify import enabled; print('DB:', 'supabase' if USE_POSTGRES else 'sqlite', '| Discord:', enabled())"

Write-Host ""
Write-Host "ParentCare berjalan di http://localhost:8790"
Write-Host "Dashboard: http://localhost:8790"
Write-Host ""

& $venvPython -m uvicorn main:app --host 0.0.0.0 --port 8790
