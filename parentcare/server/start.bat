@echo off
cd /d "%~dp0"
set PY=C:\Users\farha\Projects\haruu\.venv\Scripts\python.exe
if not exist "%PY%" set PY=python
"%PY%" -m pip install -q -r requirements.txt 2>nul
"%PY%" -c "from database import init_db; init_db(); print('Database OK')"
echo Server: http://localhost:8790
"%PY%" -m uvicorn main:app --host 0.0.0.0 --port 8790
