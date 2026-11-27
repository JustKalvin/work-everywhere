@echo off
setlocal
python -B "%~dp0skills\move-session-to-laptop\scripts\receive_phone.py" %*
if errorlevel 1 pause
