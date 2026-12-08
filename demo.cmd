@echo off
rem Marshal demo launcher for Windows: runs demo.ps1 (see the comments there).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0demo.ps1" %*
