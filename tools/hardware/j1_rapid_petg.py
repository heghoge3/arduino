"""J1 PETG finish trial for a 0.4 mm A1 mini. Lengths in mm.
Python 3.12 with manifold3d 4.0, numpy and trimesh 5.2.6.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
from xml.etree import ElementTree as ET
import zipfile

import manifold3d as m
import numpy as np
import trimesh

from b10d_battery import MODEL, PREVIEWS, PROFILE, SETTINGS, read_mesh, replace_part, rounded

FULL_SHA = '3784e407379c2f743b5f6785280f300a2547afec2bc68fc255cd18a51f8814c3'
LID_SHA = '903ecae6c8301f0ee8e142e5bc50beebb7bd95101006dc9ae33806defe14a808'
SUFFIX = '-A1mini-Rapid-PETG.3mf'
FULL = 'Polimer-B10d-83mm-J1-Up-Full' + SUFFIX
LID = 'Polimer-J1-Up' + SUFFIX
PLAIN = 'Polimer-J1-Up-No-Ironing' + SUFFIX
TEST = 'Polimer-J1-Compare' + SUFFIX

# Keep the calibrated flow multiplier, retraction, bed temperature and maximum
# volumetric speed of the original project. Change only the two nozzle targets.
TEMP = {'nozzle_temperature_initial_layer': ['250'], 'nozzle_temperature': ['245']}
# In Studio 02.09 the ironing angle is relative to infill_direction (45 degrees).
IRON = {'ironing_flow': '14%', 'ironing_spacing': '0.1', 'ironing_speed': '30',
        'ironing_direction': '135', 'ironing_inset': '0.25'}
SKIN = {'top_shell_layers': '10', 'sparse_infill_density': '35%', 'top_surface_speed': ['24']}


def read(path, digest):
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError(f'Unexpected source: {path.name}')
    with zipfile.ZipFile(path) as src:
        return {key: src.read(key) for key in src.namelist()}


def update(files, changes):
    profile = json.loads(files[PROFILE])
    profile.update(TEMP)
    profile.update(changes)
    diff = profile['different_settings_to_system']
    for i, keys in enumerate((changes, TEMP)):
        diff[i] = ';'.join(sorted(set(diff[i].split(';')) | set(keys)))
    files[PROFILE] = json.dumps(profile, ensure_ascii=False, indent=4).encode()


def save(files, cfg, dest, title, description):
    ET.indent(cfg, space='  ')
    files[SETTINGS] = ET.tostring(cfg, encoding='UTF-8', xml_declaration=True)
    model = files[MODEL].decode()
    for key, text in [('Title', title), ('Description', description)]:
        model = re.sub(f'<metadata name="{key}">.*?</metadata>',
                       f'<metadata name="{key}">{text}</metadata>', model)
    files[MODEL] = model.encode()
    with zipfile.ZipFile(dest, 'w') as archive:
        for path, data in files.items():
            entry = zipfile.ZipInfo(path, (2026, 12, 28, 0, 0, 0))
            archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
    print(dest.name, hashlib.sha256(dest.read_bytes()).hexdigest())


def lid_only(original, out, iron):
    files = original.copy()
    update(files, {**IRON, **SKIN, 'ironing_type': 'topmost' if iron else 'no ironing'})
    cfg = ET.fromstring(files[SETTINGS])
    title = 'Polimer J1 Up - Rapid PETG - ' + ('Ironing 14%' if iron else 'No ironing')
    cfg.find('plate/metadata[@key="plater_name"]').set('value', title)
    finish = 'Поперечная утюжка 14 %, шаг 0,10 мм.' if iron else 'Лицевая поверхность без утюжки.'
    save(files, cfg, out / (LID if iron else PLAIN), title,
         'J1 надписью вверх. ELEGOO Rapid PETG 250/245 °C. ' + finish +
         ' Открыть как проект. Сохранить разметку поддержек и ориентацию.')


def full(original, out):
    files = original.copy()
    update(files, IRON)
    cfg = ET.fromstring(files[SETTINGS])
    # Object overrides keep the extra solid layers and denser infill on J1 only.
    lid = cfg.find('object[@id="4"]')
    for key, value in SKIN.items():
        lid.insert(2, ET.Element('metadata', key=key, value=value[0] if isinstance(value, list) else value))
    cfg.findall('plate')[1].find('metadata[@key="plater_name"]').set('value', 'J1 Up - Ironing 14%')
    description = re.search('<metadata name="Description">(.*?)</metadata>', files[MODEL].decode())[1]
    save(files, cfg, out / FULL, 'Polimer B10d + J1 Up - ELEGOO Rapid PETG', description +
         ' ELEGOO Rapid PETG 250/245 °C. На J1 поперечная утюжка 14 %, шаг 0,10 мм.')


def panel(lid, notch):
    # Crop the actual engraved face. A flat 1.8 mm piece isolates the finish,
    # leaving out the supports, internal guides and full-size part deformation.
    crop = rounded(68, 18, 2).extrude(2.2).translate((0, -19.5, 2.0))
    solid = (lid ^ crop).translate((0, 19.5, -2.9))
    if notch:
        solid -= m.Manifold.cylinder(3, 1.8, quality=80).translate((34, 0, -1.5))
    mesh = solid.as_original().simplify(.00002).to_mesh64()
    v, f = np.array(mesh.vert_properties), np.array(mesh.tri_verts, dtype=np.int32)
    check = trimesh.Trimesh(v.astype(np.float32), f, process=False)
    if not check.is_volume or check.body_count != 1 or not check.nondegenerate_faces().all():
        raise ValueError('Check the test panel geometry')
    return v, f


def compare(kit, out):
    files = kit.copy()
    lid = read_mesh(files, 2)
    cfg = ET.fromstring(files[SETTINGS])
    for idx, label in enumerate(['Left - No ironing', 'Right - Notch - Ironing 14%'], 1):
        v, f = panel(lid, idx == 2)
        replace_part(files, cfg, idx, label, v, f)
        obj = cfg.find(f'object[@id="{idx*2}"]')
        for el in obj.findall('metadata[@key="enable_support"]'):
            obj.remove(el)
        obj.find('part/metadata[@key="matrix"]').set('value', '1 0 0 0 0 1 0 0 0 0 1 0.9 0 0 0 1')
        obj.find('part/metadata[@key="source_offset_z"]').set('value', '0.9')

    # Retain exactly the first two resource IDs and place both parts on plate 1.
    model = files[MODEL].decode()
    model = model[:model.index('  <object id="6"')] + model[model.index(' </resources>'):]
    model = model[:model.index('  <item objectid="6"')] + model[model.index(' </build>'):]
    model = model.replace('21.5000001"', '0.9"').replace(' 3.8"', ' 0.9"')
    files[MODEL] = model.replace(' 90 99 0"', ' 52 90 0"').replace(' 306 90 0"', ' 128 90 0"').encode()
    for idx in range(3, 7):
        del files[f'3D/Objects/object_{idx}.model']
    rel = '3D/_rels/3dmodel.model.rels'
    files[rel] = b'\n'.join(line for line in files[rel].splitlines()
                             if b'<Relationship ' not in line or b'object_1.' in line or b'object_2.' in line)
    for obj in cfg.findall('object')[2:]:
        cfg.remove(obj)
    first, second = cfg.findall('plate')
    for inst in first.findall('model_instance')[1:]:
        first.remove(inst)
    first.append(second.find('model_instance'))
    cfg.remove(second)
    first.find('metadata[@key="plater_name"]').set('value', 'J1 - No ironing | Ironing 14%')
    cut = 'Metadata/cut_information.xml'
    root = ET.fromstring(files[cut])
    for el in root.findall('object')[2:]:
        root.remove(el)
    files[cut] = ET.tostring(root, encoding='UTF-8', xml_declaration=True)
    for name in ['plate_2', 'plate_no_light_2', 'plate_2_small']:
        del files[f'Metadata/{name}.png']
    for name in ['plate_1', 'plate_no_light_1', 'plate_1_small']:
        side = 128 if 'small' in name else 512
        files[f'Metadata/{name}.png'] = (PREVIEWS / f'j1-compare-{side}.png').read_bytes()
    seq = 'Metadata/filament_sequence.json'
    files[seq] = json.dumps({'plate_1': json.loads(files[seq])['plate_1']}).encode()
    process = json.loads(files[PROFILE])
    for key in ['wipe_tower_x', 'wipe_tower_y']:
        process[key] = process[key][:1]
    files[PROFILE] = json.dumps(process, ensure_ascii=False, indent=4).encode()
    update(files, {**IRON, **SKIN, 'brim_type': 'no_brim'})
    save(files, cfg, out / TEST, 'Polimer J1 - Rapid PETG - Finish test',
         'Два фрагмента надписи J1, 250/245 °C. Слева без разглаживания, справа с выемкой и '
         'поперечной утюжкой 14 %. На обоих образцах один и тот же верхний слой. '
         'Проба фактуры без поддержек. Оценивать после остывания.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('kit', 'lid', 'out'):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    kit = read(args.kit, FULL_SHA)
    lid = read(args.lid, LID_SHA)
    args.out.mkdir(exist_ok=True, parents=True)
    full(kit, args.out)
    compare(kit, args.out)
    lid_only(lid, args.out, True)
    lid_only(lid, args.out, False)


if __name__ == '__main__':
    main()
