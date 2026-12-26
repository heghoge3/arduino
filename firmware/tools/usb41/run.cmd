@echo off
setlocal
chcp 65001 >nul
set "PYTHONUTF8=1"
set "PYTHONDONTWRITEBYTECODE=1"
set "PY=py -3"
%PY% -c "import sys;sys.exit(sys.version_info < (3,10))" >nul 2>&1
if errorlevel 1 set "PY=python"
%PY% -c "import sys;sys.exit(sys.version_info < (3,10))" >nul 2>&1
if errorlevel 1 (
  echo Установи Python 3.10 или новее с python.org и повтори запуск.
  exit /b 1
)
set "ENV=%LOCALAPPDATA%\Polimer\usb41"
%PY% -c "import esptool,serial,sys; sys.exit(esptool.__version__ != '4.5.1' or serial.VERSION != '3.5')" >nul 2>&1
if not errorlevel 1 goto run
if exist "%ENV%\Scripts\python.exe" goto local
echo Подготовка локального окружения для USB.
%PY% -m venv "%ENV%"
if errorlevel 1 exit /b 1
:local
set PY="%ENV%\Scripts\python.exe"
%PY% -c "import esptool,serial,sys; sys.exit(esptool.__version__ != '4.5.1' or serial.VERSION != '3.5')" >nul 2>&1
if not errorlevel 1 goto run
echo Загружаю esptool 4.5.1 и pyserial 3.5 из PyPI. Нужен интернет.
%PY% -m pip install --disable-pip-version-check esptool==4.5.1 pyserial==3.5
if errorlevel 1 exit /b 1
:run
%PY% -u polimer.py %1
