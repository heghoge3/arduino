"""Check the real ESP32-S3 linker targets, not only the host mock.

After pio run -e s3_guard, run python3 test_host/guard/check_image.py.
Pass --normal and the path to s3/firmware.elf for the stock control.
"""
import argparse
from collections import Counter
import os
from pathlib import Path
import re
import shutil
import subprocess


def verify(text, normal=False):
    target = 'nvs_flash_init' if normal else '__wrap_nvs_flash_init'
    callers = Counter()
    partition_reads = Counter()
    spi_calls = []
    forwarded = Counter()
    owner = ''
    for line in text.splitlines():
        symbol = re.match(r'^[0-9a-f]+ <(.*)>:$', line)
        if symbol:
            owner = symbol.group(1).split('(')[0]
            continue
        read = re.search(r'\bcall\d+\s+[0-9a-f]+ <((?:__wrap_)?esp_partition_read(?:_raw)?)>', line)
        if read and (owner.startswith('nvs::NVSPartition::') or owner.startswith('__wrap_esp_partition_read')):
            partition_reads[owner, read.group(1)] += 1
        spi = re.search(r'\bcall\d+\s+[0-9a-f]+ <((?:__wrap_)?spiAttach(?:SCK|MISO|MOSI))>', line)
        if spi:
            if owner == 'SPIClass::begin':
                spi_calls.append(spi.group(1))
            elif owner.startswith('__wrap_spiAttach'):
                forwarded[owner, spi.group(1)] += 1
        call = re.search(r'\bcall\d+\s+[0-9a-f]+ <((?:__wrap_)?nvs_flash_init)>', line)
        if call:
            callers[(owner, call.group(1))] += 1
    # Framework versions pinned by this project each have a first call
    # and one conditional retry. Review any change in the linked code.
    expected = Counter({('initArduino', target): 2, ('NimBLEDevice::init', target): 2})
    if not normal:
        expected[('__wrap_nvs_flash_init', 'nvs_flash_init')] = 1
    if callers != expected:
        raise SystemExit(f'NVS call sites changed: {callers}. Expected {expected}')
    # Both raw metadata reads and regular page reads must pass the
    # observer in s3_guard. Each wrapper must still call the driver once.
    expected_reads = Counter()
    for method in ('read', 'read_raw'):
        driver = 'esp_partition_' + method
        observer = '__wrap_' + driver
        expected_reads['nvs::NVSPartition::' + method, driver if normal else observer] = 1
        if not normal:
            expected_reads[observer, driver] = 1
    if partition_reads != expected_reads:
        raise SystemExit(f'NVS partition read sites changed: {partition_reads}. Expected {expected_reads}')
    print(f'PASS: {sum(partition_reads.values())} partition read calls')
    pins = ['spiAttachSCK','spiAttachMISO','spiAttachMOSI']
    wrappers = ['__wrap_' + pin for pin in pins]
    if spi_calls != (pins if normal else wrappers):
        raise SystemExit(f'SPI routing order changed: {spi_calls}')
    if forwarded != (Counter() if normal else Counter(zip(wrappers, pins))):
        raise SystemExit(f'SPI callbacks changed: {forwarded}')
    print(f'PASS: ordered SPI calls {spi_calls}')
    print(f'PASS: {target}, {sum(callers.values())} direct calls')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elf', nargs='?', default='.pio/build/s3_guard/firmware.elf')
    parser.add_argument('--normal', action='store_true')
    parser.add_argument('--objdump')
    args = parser.parse_args()
    tool = 'xtensa-esp32s3-elf-objdump' + ('.exe' if os.name == 'nt' else '')
    home = Path(os.environ.get('PLATFORMIO_CORE_DIR', Path.home() / '.platformio'))
    objdump = (args.objdump or shutil.which(tool) or
               home / 'packages' / 'toolchain-xtensa-esp32s3' / 'bin' / tool)
    disassembly = subprocess.check_output([objdump, '-dC', args.elf], text=True)
    verify(disassembly, args.normal)


if __name__ == '__main__':
    main()
