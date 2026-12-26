"""Local Windows field update for an initial Polimer V2 0.1.29 USB install only."""
from pathlib import Path
from types import SimpleNamespace
import hashlib
import io
import os
import re
import struct
import sys
import time

ROOT = Path(__file__).resolve().parent
SIZE, APP0, APP1 = 0x400000, 0x10000, 0x190000
TABLE_SHA = 'fc22d7750c62b98ebc4a74afc5ae33c47829e8691ad47b67a3b8705b29f9b941'
HASH = 'bf32df1c0c2bf79ffe3278eb0498a8b6918b817ac162986dee345e0c923f2522'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def image(data, patch):
    """Bound metadata lookup to the actual ESP-IDF image, excluding old slot tails."""
    require(len(data) >= 24 and data[0] == 0xE9 and data[12:14] == b'\x09\0'
            and 0 < data[1] <= 16 and data[23] == 1, 'Неизвестный образ ESP32-S3.')
    pos = 24
    for _ in range(data[1]):
        require(pos + 8 <= len(data), 'Повреждён сегмент прошивки.')
        pos += 8 + struct.unpack_from('<I', data, pos + 4)[0]
    end = (pos + 16) & ~15
    require(end + 32 <= len(data) and hashlib.sha256(data[:end]).digest() == data[end:end+32],
            'Не совпала контрольная сумма образа ESP32.')
    records = re.findall(rb'VBMETA1\x00\x01([\x02\x03])\x01\x02\x01\x00\x00\x00(.{8})',
                         data[:end], flags=re.S)
    require(len(records) == 1 and records[0][1] == struct.pack('<I4B', 256+patch, 0, 1, patch, 0),
            f'Не подтверждена штатная версия ПОЛИМЕРА V2 0.1.{patch} с ползунком.')
    return records[0][0][0]


def check_flash(data):
    require(len(data) == SIZE, 'Неполное чтение памяти.')
    require(digest(data[0x8000:0x8c00]) == TABLE_SHA, 'Другая таблица разделов.')
    # Only the initial slot-0 selector from boot_app0.bin, optionally marked VALID.
    # Refuse reused OTA slots, pending trials and alternative boot selections.
    first, second = data[0xe000:0xe020], data[0xf000:0xf020]
    require(first[:24] == b'\x01\0\0\0'+b'\xff'*20
            and first[24:28] in (b'\xff'*4, b'\x02\0\0\0')
            and first[28:] == bytes.fromhex('9a984347')
            and second in (b'\xff'*32, b'\0'*4+b'\xff'*28)
            and data[APP1:APP1+32] == b'\xff'*32,
            'Обнаружена другая схема загрузки или второй образ. Нужна отдельная проверка.')
    return image(data[APP0:APP1], 29)


def backup(esp, folder):
    print('Читаю 4 МБ памяти дважды. Не отключай кабель.')
    data = esp.read_flash(0, SIZE)
    require(len(data) == SIZE and data == esp.read_flash(0, SIZE),
            'Два чтения памяти не совпали. Запись отменена.')
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / ('before-041-' + time.strftime('%Y%m%d-%H%M%S') + '.bin')
    with path.open('xb') as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())
    require(path.read_bytes() == data, 'Не удалось проверить копию на диске.')
    with path.with_suffix('.sha256').open('x', encoding='ascii') as f:
        f.write(digest(data)+'\n')
    print('Приватная копия сохранена. Не отправляй её в чат.', path)
    return data


def write_app(esp, data):
    from esptool.cmds import write_flash
    # Supply the checked bytes on this very connection. Keep loader, table,
    # NVS, otadata, secondary slot, filesystem and coredump untouched.
    file = io.BytesIO(data)
    file.name = 'polimer-041.bin'
    args = SimpleNamespace(chip='esp32s3', addr_filename=[(APP0, file)], compress=True,
                           no_stub=False, force=False, encrypt=False, encrypt_files=None,
                           flash_size='4MB', flash_freq='keep', flash_mode='keep',
                           erase_all=False, verify=False)
    write_flash(esp, args)


def ensure_idle(port):
    """Check the running console before resetting. Never persist raw replies."""
    import serial
    with serial.Serial(port, 115200, timeout=0.25, write_timeout=1) as link:
        link.reset_input_buffer()
        deadline = time.monotonic()+25
        retry = 0
        while time.monotonic() < deadline:
            if time.monotonic() >= retry:
                link.write(b'st\n')
                retry = time.monotonic()+4
            line = link.readline().decode('utf-8', errors='replace').strip()
            require(not line.startswith(('OFF pending:', 'OFF failed:')), 'Переведи ползунок в положение ВКЛ.')
            found = re.match(r'^t=\d+ доверие=\d+ режим=\d+ запись=([01]) ', line)
            if found:
                require(found[1] == '0', 'Идёт запись. Сначала сохрани данные и заверши поход.')
                return
        raise ValueError('Нет ответа на st. Проверь порт, питание, кабель и положение ВКЛ.')


def update(port):
    from esptool.targets.esp32s3 import ESP32S3ROM
    from esptool.cmds import DETECTED_FLASH_SIZES
    app = (ROOT / 'polimer-041.bin').read_bytes()
    require(len(app) <= APP1-APP0 and digest(app) == HASH and image(app, 41) == 3,
            'Файл 0.1.41 повреждён. Распакуй исходный комплект заново.')
    print('ПОЛИМЕР V2 · только после начальной USB-установки 0.1.29.')
    print('Ползунок ВКЛ. Питание только от USB самой ESP32. Отключи АКБ и зарядку TP4056.')
    print('Заверши поход и выгрузку. Закрой приложение на телефоне и монитор порта.')
    print('После подтверждения прибор перезапустится. Память будет проверена до записи.')
    require(input('Если всё готово, нажми Enter. Для отмены введи 0. ').strip() == '', 'Отмена.')
    ensure_idle(port)
    esp = ESP32S3ROM(port, baud=115200)
    connected = False
    writing = False
    try:
        esp.connect()
        connected = True
        require(not esp.secure_download_mode, 'Неподдерживаемый режим загрузки.')
        sec = esp.get_security_info()
        require(sec['chip_id'] == 9 and sec['flags'] == 0 and sec['flash_crypt_cnt'] == 0,
                'Не подтверждена конфигурация ESP32-S3 из USB-комплекта.')
        esp = esp.run_stub()
        require(esp.IS_STUB and DETECTED_FLASH_SIZES.get(esp.flash_id() >> 16) == '4MB',
                'Требуется ESP32-S3 с 4 МБ flash.')
        esp.flash_set_parameters(SIZE)
        old = backup(esp, Path(os.environ['LOCALAPPDATA']) / 'Polimer' / 'Backups')
        revision = check_flash(old)
        print(f'Подтверждено 0.1.29, ревизия {revision}. Новая версия 0.1.41, ревизия 3.')
        if revision == 2:
            print('Старая программа управляет только подсветкой. Для старого монтажа обновление не подходит.')
        print('Только для платы с ключом AO3401 на всём питании дисплея (Q1, GPIO14).')
        print('Замена программы в app0. Не выключай питание до завершения записи и проверки.')
        require(input('Для установки введи 41 и нажми Enter. Иначе Enter для отмены. ').strip() == '41',
                'Отмена. Прошивка не изменена.')
        writing = True
        write_app(esp, app)
        require(esp.read_flash(APP0, len(app)) == app, 'Повторное чтение программы не совпало.')
        writing = False
        print('Образ 0.1.41 записан и проверен. Жду запуска.')
    finally:
        try:
            if connected and not writing:
                esp.hard_reset()
            elif writing:
                print('Запись не подтверждена. Сохрани копию и текст ошибки. Не стирай память.')
        finally:
            esp._port.close()


def pick_port():
    from serial.tools.list_ports import comports
    ports = [p for p in comports() if re.fullmatch(r'COM[0-9]+', p.device, re.I)]
    require(ports, 'В Windows нет COM-портов. Проверь кабель передачи данных и подключение ESP32.')
    candidates = [p for p in ports if p.vid == 0x303A and p.pid == 0x1001]
    if len(candidates) == 1:
        port = candidates[0].device
        print('USB ESP32 найден на', port)
        return port
    for p in ports:
        print(p.device, p.description)
    choice = input('Укажи номер COM-порта ESP32 и нажми Enter. ').strip().upper()
    if choice.isdigit():
        choice = 'COM'+choice
    require(choice in [p.device.upper() for p in ports], 'Порт не выбран.')
    return choice


def safe_line(line):
    # No raw console logs, coordinates, MACs, serial numbers or paths in the report.
    return bool(re.fullmatch(
        r'BOARD FW=0\.1\.41 SDA=8 SCL=9 A=1 B=2|'
        r'LCD last=[A-Z_]+ ACK_3E=[01] ACK_3F=[01] power_now=[01]|'
        r'MPU ACK_69=[01] WHO_AM_I=(?:0x[0-9A-F]{2}|UNREADABLE) compatible=[01] driver=[01]|'
        r'MPU6050 X=[-0-9.]+ Y=[-0-9.]+ Z=[-0-9.]+ \|a\|=[-0-9.]+ g шаги=\d+|'
        r'I2C 0x[0-9A-F]{2}|KEY (?:BEGIN 15000|END|A=[01] B=[01])', line))


def check(port):
    import serial
    report = ROOT / 'Polimer-041.txt'
    started = time.monotonic()
    lines = []

    def receive(stream):
        raw = stream.readline().decode('utf-8', errors='replace').strip()
        if raw.startswith(('OFF pending:', 'OFF failed:')):
            raise ValueError('Проверь выключатель ВКЛ и повтори TEST.cmd.')
        if raw.startswith('MPU6050: ошибка чтения'):
            raw = 'MPU6050: ошибка чтения ускорений'
        elif not safe_line(raw):
            return ''
        print(raw)
        lines.append(f'+{time.monotonic()-started:.2f}  {raw}')
        return raw

    deadline = started + 30
    try:
        while time.monotonic() < deadline:
            try:
                link = serial.Serial(port, 115200, timeout=0.25, write_timeout=1)
                break
            except serial.SerialException:
                time.sleep(0.5)
        else:
            raise ValueError('Порт занят или изменился. Закрой другие программы и запусти TEST.cmd.')
        with link:
            next_try = 0
            while time.monotonic() < deadline:
                if time.monotonic() > next_try:
                    link.write(b'diag\n')
                    next_try = time.monotonic()+3
                if receive(link).startswith('BOARD FW=0.1.41 '):
                    break
            else:
                raise ValueError('Запуск 0.1.41 не подтверждён. Повтори TEST.cmd без записи.')
            link.write(b'i2c\naccel\nkeytest\n')
            deadline = time.monotonic()+35
            begun = False
            while time.monotonic() < deadline:
                line = receive(link)
                if line == 'KEY BEGIN 15000':
                    begun = True
                    print('СЕЙЧАС по очереди нажми и отпусти A и B. Каждую держи около секунды.')
                    print('Есть 15 секунд. 1 означает нажатие, 0 означает отпускание.')
                if begun and line == 'KEY END':
                    break
            else:
                raise ValueError('Опрос завершился не полностью. Запусти TEST.cmd для повтора.')
            link.write(b'diag\naccel\n')
            deadline = time.monotonic()+5
            while time.monotonic() < deadline:
                if receive(link).startswith('MPU6050'):
                    break
    finally:
        if lines:
            report.write_text('\n'.join(lines)+'\n', encoding='utf-8-sig')
            print('Для чата нужен только', report)


if __name__ == '__main__':
    try:
        port = pick_port()
        if sys.argv[1:] == ['--update']:
            update(port)
            time.sleep(3)
        elif sys.argv[1:] != ['--test']:
            raise ValueError('Запускай START.cmd или TEST.cmd.')
        check(port)
    except (Exception, KeyboardInterrupt) as error:
        print('\nОстановлено.', error)
        sys.exit(1)
