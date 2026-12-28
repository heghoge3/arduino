"""J1-R in two bonded parts, both joint faces on the textured bed.
Use the original J1 Up mesh and the two-object J1 comparison plate as inputs.
Lengths in millimetres. Python 3.12, manifold3d 4.0, numpy, trimesh 5.2.6.
"""
import argparse
from pathlib import Path
import re
from xml.etree import ElementTree as ET

import numpy as np
import trimesh

from b10d_battery import PREVIEWS, box, mesh, read_mesh, replace_part
from j1_rapid_petg import IRON, LID_SHA, MODEL, SETTINGS, SKIN, SUFFIX, read, save, update
from j1_reinforced import reinforcement

TEMPLATE_SHA = '4c60cf77a510d9243df66b9c2ec0f1e4be6e1bcd6d7825e13b44c72f9598a2b7'
FACE = 2.2  # rear ledge of LCD opening in the original lid coordinate system
BOND = .1
# A first layer of 0.20 and 0.10 thereafter gives 1.60 / 5.90 at the top planes.
PROCESS = {**IRON, **SKIN, 'initial_layer_print_height': '0.2', 'layer_height': '0.1',
           'enable_support': '0', 'ironing_type': 'no ironing', 'bottom_shell_layers': '10',
           'brim_type': 'no_brim', 'elefant_foot_compensation': '0.1'}


def parts(lid, test):
    if test:
        # Keep the actual joint over the writing and at one LCD mounting boss.
        window = box(17.5, 39, -13.1, 21.6, -4, 4)
        word = box(-27.2, 39, -26.4, -12.1, -4, 4)
        lid = lid ^ (word + window)
    base = lid.trim_by_plane((0, 0, -1), -(FACE - BOND))
    # Clear the almost coplanar triangles at the original 2.20 mm ledge.
    front = lid.trim_by_plane((0, 0, 1), FACE + .00001)
    return base.rotate((0, 180, 0)), front


def build(template, lid, out, test):
    data = template.copy()
    cfg = ET.fromstring(data[SETTINGS])
    model = data[MODEL].decode()
    stem = 'Polimer-J1-R-Split' + ('-Test' if test else '')
    tag = 'test' if test else 'full'
    for i, part in enumerate(parts(lid, test)):
        x = (54, 126)[i] if test else (48, 132)[i]
        half = (2.95, .8)[i]
        v, f = mesh(part, ((1, 0) if test else (9, 5))[i])
        # Snap the joint planes back to nominal after the epsilon cut and
        # simplification. Both contact faces must lie exactly on the plate.
        joint_z = BOND - FACE if i == 0 else FACE
        v[abs(v[:, 2] - joint_z) < .00002, 2] = joint_z
        v[abs(v[:, 2] - 3.8) < .00001, 2] = 3.8
        v -= (v.max(0) + v.min(0)) / 2
        placed = (v + [x, 90, half]).astype(np.float32)
        check = trimesh.Trimesh(placed, f, process=False)
        if (not check.is_volume or check.body_count != 1 or not check.nondegenerate_faces().all()
                or len(np.unique(placed, axis=0)) != len(v)
                or abs(check.bounds[0, 2]) > .00002 or check.bounds[0, 0] < 5
                or check.bounds[1, 0] > 175):
            raise ValueError('Check the split at build-plate precision')
        label = stem + ('-Base' if i == 0 else '-Front')
        replace_part(data, cfg, i + 1, label, v, f)
        obj = cfg.findall('object')[i]
        ironing = obj.find('metadata[@key="ironing_type"]')
        if (i == 1) != (ironing is not None and ironing.get('value') == 'topmost'):
            raise ValueError('Only the right-hand front should be ironed')
        obj.find('part/metadata[@key="matrix"]').set('value', f'1 0 0 0 0 1 0 0 0 0 1 {half} 0 0 0 1')
        obj.find('part/metadata[@key="source_offset_z"]').set('value', str(half))
        model, count = re.subn(rf'(<component p:path="/3D/Objects/object_{i+1}.model"[^>]+ )0.9"',
                               lambda m: m[1] + str(half) + '"', model)
        if count != 1:
            raise ValueError('Missing component')
        model = model.replace(f' {(52, 128)[i]} 90 0"', f' {x} 90 0"')
    data[MODEL] = model.encode()
    for key in ['plate_1', 'plate_no_light_1', 'plate_1_small']:
        side = 128 if 'small' in key else 512
        data[f'Metadata/{key}.png'] = (PREVIEWS / f'j1-split-{tag}-{side}.png').read_bytes()
    cfg.find('plate/metadata[@key="plater_name"]').set('value', stem + ' - Base + Front')
    update(data, PROCESS)
    note = ('Проба стыка, надписи и угла окна.' if test else 'Пробная крышка J1-R без прокладки.')
    save(data, cfg, out / (stem + SUFFIX), stem,
         note + ' Слева основание стойками вверх, справа фасад надписью вверх. '
         'Обе плоскости склейки на столе. Печатать без поддержек. ELEGOO Rapid PETG 250/245 °C. '
         'После остывания совместить фактурные стороны, проверить посадку без клея и сборку '
         'на пустом корпусе. Под клей предусмотрено 0,10 мм. Беречь отверстия и окно.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('lid', 'template', 'out'):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    args.out.mkdir(exist_ok=True, parents=True)
    source = read_mesh(read(args.lid, LID_SHA), 1) + reinforcement()
    template = read(args.template, TEMPLATE_SHA)
    for test in (False, True):
        build(template, source, args.out, test)


if __name__ == '__main__':
    main()
