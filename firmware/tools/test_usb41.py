"""Offline tests for the narrowly scoped first USB upgrade. No port is opened."""
import hashlib
import io
import struct
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock
from contextlib import redirect_stdout
from usb41 import polimer as p


def fixture(patch_number=29, wiring=3, flags=0):
    head = bytearray(24)
    head[0:2] = b'\xe9\x01'
    head[12], head[23] = 9, 1
    metadata = (b'VBMETA1\0' + bytes([1, wiring, 1, 2])
                + struct.pack('<II4B', 1, 256 + patch_number, 0, 1, patch_number, flags))
    img = head + struct.pack('<II', 0, len(metadata)) + metadata
    img += b'\x00'*(16-len(img)%16)
    return img+hashlib.sha256(img).digest()


class Tests(unittest.TestCase):
    def test_selectors(self):
        flash = bytearray(b'\xff'*p.SIZE)
        flash[0xe000:0xe004] = b'\x01\0\0\0'
        flash[0xe01c:0xe020] = bytes.fromhex('9a984347')
        flash[0xf000:0xf004] = b'\0'*4
        flash[p.APP0:p.APP0+len(fixture())] = fixture()
        with patch.object(p, 'TABLE_SHA', p.digest(flash[0x8000:0x8c00])):
            self.assertEqual(p.check_flash(flash), 3)
            flash[0xe018:0xe01c] = b'\x02\0\0\0'
            self.assertEqual(p.check_flash(flash), 3)
            for address in (0x8000, 0xe000, 0xe018, 0xe01c, 0xf000, p.APP0+32, p.APP1):
                test = flash.copy()
                test[address] ^= 1
                with self.subTest(address=address), self.assertRaises(ValueError):
                    p.check_flash(test)

    def test_other_version_wiring_and_bench(self):
        self.assertEqual(p.image(fixture(29,2),29),2)
        for bad in [fixture(40), fixture(29,1), fixture(29,3,1), fixture(29,3,2),
                    fixture(29)[:-1],fixture(40)+fixture(29)]:
            with self.assertRaises(ValueError):
                p.image(bad,29)

    def test_different_reads_never_backed_up_as_verified(self):
        e=Mock()
        e.read_flash.side_effect=[bytes(p.SIZE),b'wrong']
        with tempfile.TemporaryDirectory() as d, self.assertRaises(ValueError):
            p.backup(e,Path(d))

    def test_filtered_output(self):
        for keep in ('BOARD FW=0.1.41 SDA=8 SCL=9 A=1 B=2',
                     'LCD last=NO_UNIQUE_ADDR ACK_3E=0 ACK_3F=0 power_now=0',
                     'MPU ACK_69=1 WHO_AM_I=0x70 compatible=0 driver=0',
                     'MPU ACK_69=0 WHO_AM_I=UNREADABLE compatible=0 driver=0',
                     'MPU6050 X=0.001 Y=-0.002 Z=1.000 |a|=1.000 g шаги=0',
                     'KEY A=1 B=0','KEY END','KEY BEGIN 15000','I2C 0x69'):
            self.assertTrue(p.safe_line(keep),keep)
            self.assertFalse(p.safe_line(keep+' OTHER'))
        self.assertFalse(p.safe_line('GPS вкл=1 фикс=1 0.001234,0.001234'))

    def test_busy_or_off_is_refused_before_reset(self):
        for msg, fail in [('OFF pending: saving', True),
                          ('t=8 доверие=1 режим=3 запись=1 T=26.0', True),
                          ('t=8 доверие=1 режим=3 запись=0 T=26.0', False)]:
            with patch('serial.Serial') as serial:
                link=serial.return_value.__enter__.return_value
                link.readline.return_value=msg.encode('utf-8')
                if fail:
                    with self.assertRaises(ValueError):
                        p.ensure_idle('COM1')
                else:
                    p.ensure_idle('COM1')

    def test_local_serial_session(self):
        port=Mock()
        port.__enter__=Mock(return_value=port)
        port.__exit__=Mock(return_value=False)
        port.readline.side_effect=[(x+'\r\n').encode('utf-8') for x in (
            'BOARD FW=0.1.41 SDA=8 SCL=9 A=1 B=2',
            'LCD last=NO_UNIQUE_ADDR ACK_3E=0 ACK_3F=0 power_now=0',
            'MPU ACK_69=1 WHO_AM_I=0x70 compatible=0 driver=0',
            'GPS вкл=1 фикс=1 0.001234,0.001234','I2C 0x69','KEY BEGIN 15000',
            'KEY A=0 B=0','KEY A=1 B=0','KEY A=0 B=0','KEY A=0 B=1','KEY A=0 B=0',
            'KEY END','MPU6050: ошибка чтения ускорений')]
        with tempfile.TemporaryDirectory() as d, patch.object(p,'ROOT',Path(d)), \
                patch('serial.Serial',return_value=port), redirect_stdout(io.StringIO()):
            p.check('COM1')
            log=(Path(d)/'Polimer-041.txt').read_text(encoding='utf-8-sig')
            self.assertNotIn('GPS',log)
            self.assertIn('WHO_AM_I=0x70',log)
            self.assertIn('KEY A=0 B=1',log)
            self.assertIn('KEY A=1 B=0',log)
            self.assertIn('ошибка чтения',log)
            self.assertEqual([c.args[0] for c in port.write.call_args_list],
                             [b'diag\n',b'i2c\naccel\nkeytest\n',b'diag\naccel\n'])


if __name__ == '__main__':
    unittest.main()
