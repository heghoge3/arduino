"""B10d print projects from the complete B10c + J1 Up two-plate project.
Python 3.12, manifold3d 4.0, numpy, trimesh 5.2.6. +Y towards GPS, mm.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile
from xml.etree import ElementTree as ET

import manifold3d as m
import numpy as np
import trimesh

INPUT = "13c6137007bd19722c01d6912ec08e20075a0afb32bb98ed48e545c51220b7e3"
PREVIEWS = Path(__file__).resolve().parents[2] / "docs/hardware-v2/controls-right"
MODEL = "3D/3dmodel.model"
SETTINGS = "Metadata/model_settings.config"
PROFILE = "Metadata/project_settings.config"
FULL = "Polimer-B10d-83mm-J1-Up-SS22-Full-A1mini-PETG.3mf"
TEST = "Polimer-B10d-83mm-fit-test-A1mini-PETG.3mf"


def box(x0, x1, y0, y1, z0, z1):
    return m.Manifold.cube((x1-x0, y1-y0, z1-z0)).translate((x0, y0, z0))


def rounded(width, height, r):
    block = m.CrossSection.square((width - 2*r, height - 2*r), center=True)
    return block.offset(r, m.JoinType.Round, quality=96)


def across(width, points):
    return m.Manifold.hull_points(np.array([[x, y, z] for x in (-width/2, width/2)
                                            for y, z in points], float))


def base(shell):
    # Keep the PCB studs at Y=40.59, shift the lower stop 2.86 mm to Y=-44.41.
    # Preserve the left battery lead slot and the BME wire exit between the ribs.
    rail = box(-21.27, 21.27, -45.30, -43.05, -19.2, -12.1)
    wing = box(18.55, 21.27, -46.52, -44.16, -19.2, -12.1)
    pocket = rounded(52.04, 5.3, 1.02).extrude(10).translate((0, -41.76, -19.2999992))
    chamfer = across(50, [(-44.77, -12.04), (-44.2, -12.61), (-44.2, -12.04)])
    # Keep 12.8 mm for the BME module between the divider and the vent wall.
    # Stop inside the wall, 1.5 mm from the original vent face. Taper the roof.
    relief = across(17.3, [(-55, -17.5), (-58.10, -16.65), (-58.10, -9.5),
                           (-56.8, -8.05), (-55, -8.05)])
    return (shell + rail + wing + wing.mirror((1, 0, 0))) - pocket - relief - chamfer


def holder(original):
    # Trim only the end towards the battery. Keep the two stepped holes at 25 mm
    # pitch and the lateral lead opening. The case now locates both short edges.
    trim = rounded(33, 15, 1.9).extrude(4).translate((0, -3.05, -.8))
    channel = box(-8.92, 8.92, -8, 6, 1.398, 3.8)
    return (original ^ trim) - channel


def read_mesh(data, index):
    raw = data[f'3D/Objects/object_{index}.model']
    v = np.array(re.findall(rb'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', raw), float)
    f = np.array(re.findall(rb'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', raw), np.int32)
    if index == 3:
        v[:, 2] -= v[:, 2].min()
    return m.Manifold(m.Mesh64(v, f))


def mesh(shape, expected_genus=None, tolerance=.00002):
    clean = shape.as_original().simplify(tolerance)
    if (clean.status() != m.Error.NoError or len(clean.decompose()) != 1
            or (expected_genus is not None and clean.genus() != expected_genus)):
        raise ValueError('Check the topology of the new part')
    raw = clean.to_mesh64()
    v = np.array(raw.vert_properties)
    f = np.array(raw.tri_verts, dtype=np.int32)
    return v, f


def verify(shell, cap):
    # Hole axes (+/-12.5, -52.1). Counterbores face the open shell.
    mounted = cap.rotate((0, 180, 0)).translate((0, -49.25, -9.499))
    sensor = box(-7.8, 7.8, -57.9, -45.5, -16.299, -13.8)
    battery = box(-25.5, 25.5, -43.91, 40.09, -19.299, 22)
    leads = box(6.6, 17.4, -48.82, -46.02, -15.99, -11.03)
    cell = box(-25, 25, -43.41, 39.59, -19.299, -9.299)
    if mounted.min_gap(cell, 2.) < 1.38:
        raise ValueError('Battery too close to the BME retainer')
    tests = {
        'battery 84 x 51, vertical insertion': battery,
        'battery leads': box(-28.5, -22, -43.1, -40.3, -15.89, -10),
        'PCB': box(-30.226, 30.226, -48.8045, 48.6045, -7.099, -5.5),
        'BME module': sensor, 'BME wiring': leads,
        'BME approach': box(-7.8, 7.8, -51, -38.6, -11.97, 22),
        'BME slide': box(-7.8, 7.8, -57.9, -38.6, -11.97, -9.41),
        'BME lower': box(-7.8, 7.8, -57.9, -45.5, -16.29, -9.41),
        'holder slide': box(-16.5, 16.5, -56.8, -37, -12.09, -9.49),
        'GPS': box(-2.95, 17.05, 46, 58.2, 3.175, 11.175),
        'USB': box(-39, -30, -47.55, -34.61, -2.12, 4.02),
    }
    for x in (-12.5, 12.5):
        tool = m.Manifold.cylinder(37, 1.65, quality=80).rotate((-10, 0, 0))
        tests[f'BME tool at {x}'] = tool.translate((x, -52.1, -10.9))
    for label, probe in tests.items():
        if (shell ^ probe).volume() > .0001:
            raise ValueError(f'Case collision with {label}')
    for obj in [shell, battery, sensor, leads, tests['PCB']]:
        if (mounted ^ obj).volume() > .0001:
            raise ValueError('BME retainer collision')


def replace_part(files, cfg, idx, title, v, f):
    path = f'3D/Objects/object_{idx}.model'
    src = files[path]
    check = trimesh.Trimesh(v.astype(np.float32), f, process=False)
    if not check.is_volume or check.body_count != 1 or not check.nondegenerate_faces().all():
        raise ValueError(f'Invalid mesh for {title}')
    vertices = b''.join(b'     <vertex x="%.9g" y="%.9g" z="%.9g"/>\n' % tuple(row) for row in v)
    faces = b''.join(b'     <triangle v1="%d" v2="%d" v3="%d"/>\n' % tuple(row) for row in f)
    files[path] = (src[:src.index(b'<vertices>')] + b'<vertices>\n' + vertices +
                   b'    </vertices>\n    <triangles>\n' + faces + src[src.index(b'</triangles>'):])
    obj = cfg.find(f'object[@id="{2*idx}"]')
    for el in obj.iter():
        if 'face_count' in el.attrib:
            el.set('face_count', str(len(f)))
        if el.get('key') in ('name', 'source_file'):
            el.set('value', title + '.stl')


def save(files, cfg, target, artwork):
    ET.indent(cfg, space='  ')
    files[SETTINGS] = ET.tostring(cfg, encoding='UTF-8', xml_declaration=True)
    for path in ('Metadata/plate_1.png', 'Metadata/plate_1_small.png', 'Metadata/plate_no_light_1.png'):
        side = 128 if 'small' in path else 512
        files[path] = (PREVIEWS / f'b10d-{artwork}-{side}.png').read_bytes()
    with zipfile.ZipFile(target, 'w') as archive:
        for path, data in files.items():
            entry = zipfile.ZipInfo(path, (2026, 12, 28, 0, 0, 0))
            archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
    print(target.name, hashlib.sha256(target.read_bytes()).hexdigest())


def coupon(source, shell, cap, out):
    """Actual upper and lower stops connected by lightweight rails at full scale."""
    lower = box(-30.36, 30.36, -61, -34.97, -22, -7.03)
    upper = box(-30.36, 30.36, 38.6, 50.4, -22, -7.03)
    side = box(23.85, 27.55, -36, 39, -22, -7.03)
    strips = side + side.mirror((1, 0, 0)) + box(-2.2, 2.2, -36, 39, -22, -19)
    v, f = mesh(shell ^ (lower + upper + strips), 6, .00035)
    v -= [0, -4.6, -14.265]
    files = source.copy()
    cfg = ET.fromstring(files[SETTINGS])
    replace_part(files, cfg, 1, 'B10d-fit-test', v, f)
    verify(read_mesh(files, 1).translate((0, -4.6, -14.265)), cap)
    keep = ('2', '6')
    for el in cfg.findall('object'):
        if el.get('id') not in keep:
            cfg.remove(el)
    for el in cfg.find('object').iter():
        if el.get('key') in ('source_offset_z', 'matrix'):
            el.set('value', el.get('value').replace('21.500000050000001', '7.235'))
    cfg.remove(cfg.findall('plate')[1])
    plate = cfg.find('plate')
    plate.find('metadata[@key="plater_name"]').set('value', 'B10d LiPo + BME fit test')
    for inst in plate.findall('model_instance'):
        if inst.find('metadata[@key="object_id"]').get('value') not in keep:
            plate.remove(inst)

    model = files[MODEL].decode()
    for obj in ('4', '8', '10', '12'):
        model = re.sub(f'  <object id="{obj}".*?</object>\\n', '', model, flags=re.S)
        model = re.sub(f'  <item objectid="{obj}".*?/>\\n', '', model)
        del files[f'3D/Objects/object_{int(obj)//2}.model']
    model = model.replace('21.5000001"', '7.235"').replace('90 99 0"', '90 100 0"')
    model = model.replace('45 20 0"', '90 28 0"')
    for field, text in [('Title', 'Polimer B10d LiPo 83 mm + BME fit test'),
                        ('Description', 'Рамка для примерки аккумулятора и BME. Масштаб 100 %. '
                         'Проверять без питания и без нажима. Не использовать как корпус.')]:
        model = re.sub(f'<metadata name="{field}">.*?</metadata>',
                       f'<metadata name="{field}">{text}</metadata>', model)
    files[MODEL] = model.encode()
    rels = '3D/_rels/3dmodel.model.rels'
    files[rels] = b'\n'.join(line for line in files[rels].splitlines()
                             if b'<Relationship ' not in line or b'object_1.' in line or b'object_3.' in line)
    cut = 'Metadata/cut_information.xml'
    root = ET.fromstring(files[cut])
    for el in root.findall('object')[2:]:
        root.remove(el)
    files[cut] = ET.tostring(root, encoding='UTF-8', xml_declaration=True)
    for name in ['plate_2', 'plate_no_light_2', 'plate_2_small']:
        del files[f'Metadata/{name}.png']
    seq = 'Metadata/filament_sequence.json'
    files[seq] = json.dumps({'plate_1': json.loads(files[seq])['plate_1']}).encode()
    process = json.loads(files[PROFILE])
    for key in ['wipe_tower_x', 'wipe_tower_y']:
        process[key] = process[key][:1]
    files[PROFILE] = json.dumps(process, ensure_ascii=False, indent=4).encode()
    save(files, cfg, out / TEST, 'fit')


def project(template, out):
    if hashlib.sha256(template.read_bytes()).hexdigest() != INPUT:
        raise ValueError('Expected the complete B10c two-plate project')
    with zipfile.ZipFile(template) as src:
        files = {path: src.read(path) for path in src.namelist()}
    cfg = ET.fromstring(files[SETTINGS])
    v, f = mesh(base(read_mesh(files, 1)), 14)
    replace_part(files, cfg, 1, 'B10d-base-83mm', v, f)
    v, f = mesh(holder(read_mesh(files, 3)), 2)
    v -= [0, -1.55, 1.29999995]
    replace_part(files, cfg, 3, 'B10d-BME', v, f)
    shell = read_mesh(files, 1)
    cap = read_mesh(files, 3).translate((0, -1.55, 0))
    verify(shell, cap)
    notes = (' Под аккумулятор длиной 83 мм. Карман 85 × 52 мм. '
             'Установить новый держатель B10d-BME, до аккумулятора и платы. '
             'Проверить без питания и без сжатия LiPo.')
    model = files[MODEL].decode().replace('B10c', 'B10d').replace('Б10в', 'Б10г')
    model = re.sub('(<metadata name="Description">.*?)(</metadata>)',
                   lambda mt: mt[1] + notes + mt[2], model)
    files[MODEL] = model.encode()
    cfg.find('plate/metadata[@key="plater_name"]').set('value', 'B10d 83 mm + BME + SS22')
    out.mkdir(exist_ok=True, parents=True)
    save(files, cfg, out / FULL, 'set')
    coupon(files, shell, cap, out)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('input', type=Path)
    parser.add_argument('out', type=Path)
    args = parser.parse_args()
    project(args.input, args.out)
