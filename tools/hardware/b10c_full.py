"""Pack the B10c and face-up J1 projects for Bambu Studio, A1 mini 0.4 PETG."""
import argparse
import copy
import hashlib
import json
from pathlib import Path
import re
from xml.etree import ElementTree as ET
import zipfile

BASE_SHA = '51e53dae2abc30cb840837552166bf3b1dd6b96efb672f8ad0f8b0ea5abb608c'
LID_SHA = '903ecae6c8301f0ee8e142e5bc50beebb7bd95101006dc9ae33806defe14a808'
PREVIEWS = Path(__file__).resolve().parents[2] / 'docs/hardware-v2/controls-right'
NAME = 'Polimer-B10c-J1-Up-SS22-Full-A1mini-PETG.3mf'
# A1 mini 180 mm bed, adjacent plate pitch 216 mm. Preserve all rotations.
POSITIONS = {2: (90, 99), 4: (216 + 90, 90), 6: (45, 20), 8: (87, 20),
             10: (115, 20), 12: (135, 20)}
PLATES = [('B10c + BME + SS22', (2, 6, 8, 10, 12)), ('J1 Face Up', (4,))]


def read(path, digest):
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError(f'Unexpected source project: {path}')
    with zipfile.ZipFile(path) as src:
        return {key: src.read(key) for key in src.namelist()}


def build(base, lid):
    files = base.copy()
    # Replace the mesh in slot 2, retaining the original resource and component IDs.
    slot = '3D/Objects/object_2.model'
    mesh = lid['3D/Objects/object_1.model']
    files[slot] = files[slot].split(b'<mesh>')[0] + b'<mesh>' + mesh.split(b'<mesh>')[1]
    core = '3D/3dmodel.model'
    model = files[core].decode().replace('B10c + J1 +', 'B10c + J1 Up +')
    model = model.replace('Крышка J1, держатель BME.', 'На первом столе корпус и мелкие детали. '
                          'На втором только J1 надписью вверх, с поддержками и разглаживанием.')

    def place(match):
        x, y = POSITIONS[int(match[2])]
        transform = match[3].split()[:9] + [str(x), str(y), '0']
        return match[1] + ' '.join(transform) + '"'

    model, count = re.subn(r'(<item objectid="([0-9]+)" [^>]+transform=")([^"]+)"', place, model)
    if count != len(POSITIONS):
        raise ValueError('Missing build items')
    files[core] = model.encode()

    config = 'Metadata/model_settings.config'
    root = ET.fromstring(base[config])
    old = root.find('object[@id="4"]')
    new = ET.fromstring(lid[config]).find('object')
    new.attrib = old.attrib
    new.find('part').attrib = old.find('part').attrib
    root.remove(old)
    root.insert(1, new)
    # Share the PETG parameters. Only J1 should receive supports and ironing.
    settings = 'Metadata/project_settings.config'
    process = json.loads(lid[settings])
    for key, default in [('enable_support', '0'), ('ironing_type', 'no ironing')]:
        new.insert(2, ET.Element('metadata', key=key, value=process[key]))
        process[key] = default
    for axis in ['wipe_tower_x', 'wipe_tower_y']:
        process[axis] *= len(PLATES)
    files[settings] = json.dumps(process, ensure_ascii=False, indent=4).encode()
    original = root.find('plate')
    root.remove(original)
    for n, (name, ids) in enumerate(PLATES, 1):
        plate = copy.deepcopy(original)
        for node in plate.findall('metadata'):
            key = node.get('key')
            if key == 'plater_id':
                node.set('value', str(n))
            elif key == 'plater_name':
                node.set('value', name)
            elif key.startswith('thumbnail'):
                node.set('value', node.get('value').replace('_1.png', f'_{n}.png'))
        for oid in ids:
            instance = ET.SubElement(plate, 'model_instance')
            for key, value in [('object_id', oid), ('instance_id', 0), ('identify_id', 10 + oid)]:
                ET.SubElement(instance, 'metadata', key=key, value=str(value))
        root.insert(len(POSITIONS) + n - 1, plate)
    ET.indent(root, space='  ')
    files[config] = ET.tostring(root, encoding='UTF-8', xml_declaration=True)
    sequence = 'Metadata/filament_sequence.json'
    item = json.loads(base[sequence])['plate_1']
    files[sequence] = json.dumps({'plate_1': item, 'plate_2': item}).encode()
    for path in base:
        if path.endswith('.png'):
            side = 128 if 'small' in path else 512
            files[path] = (PREVIEWS / f'b10c-set-{side}.png').read_bytes()
            files[path.replace('_1', '_2')] = lid[path]
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('base', 'lid', 'out'):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    files = build(read(args.base, BASE_SHA), read(args.lid, LID_SHA))
    args.out.mkdir(parents=True, exist_ok=True)
    dest = args.out / NAME
    with zipfile.ZipFile(dest, 'w') as archive:
        for path, data in files.items():
            entry = zipfile.ZipInfo(path, (2026, 12, 28, 0, 0, 0))
            archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
    print(dest, hashlib.sha256(dest.read_bytes()).hexdigest())


if __name__ == '__main__':
    main()
