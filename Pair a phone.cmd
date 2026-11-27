@echo off
setlocal
where uv >nul 2>&1
if errorlevel 1 (
    echo Install uv to run the Work Everywhere pairing script:
    echo   winget install --id astral-sh.uv -e
    pause
    exit /b 1
)
uv run --script "%~dp0tools\pair_laptop.py" %*
if errorlevel 1 (
    pause
    exit /b 1
)
