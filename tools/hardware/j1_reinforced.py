"""J1 and experimental gasket-free J1-R. Print both face down, without supports.
Input is the original face-up J1 plate. All dimensions in mm, +Y towards GPS.
"""
import argparse
from pathlib import Path
from xml.etree import ElementTree as ET

import numpy as np
import trimesh

from b10d_battery import PREVIEWS, across, box, mesh, rounded
from j1_rapid_petg import (LID_SHA, SETTINGS, SKIN, SUFFIX, read, read_mesh,
                           replace_part, save, update)


def reinforcement():
    # Keep the new rib below the LCD bosses. The crest is 2.4 mm wide.
    beam = across(66.0, [(-4.65, .70), (.95, .70), (.95, .60), (-.65, -1.64),
                         (-3.05, -1.64), (-4.65, .60)])
    # Reinforce the engraved word (-19.5 in lid coordinates). Its 0.6 mm
    # recess leaves 2.6 mm of PETG. Keep clear of the alignment rails.
    beam += across(59.6, [(-22.7, .70), (-16.3, .70), (-16.3, .60),
                          (-17.9, -1.32), (-21.1, -1.32), (-22.7, .60)])
    # Four short pads recessed 0.01 mm from screw seat Z. Stay inside the
    # shell outline. Bambu Studio should end all eight on the same layer.
    for x, y, length in [(35.25, 3.65, 14), (32.25, -25.5, 13)]:
        pad = rounded(2.2, length, .5).extrude(1.11).translate((x, y, .61))
        beam += pad + pad.mirror((1, 0, 0))
    return beam


def build(path, dest):
    files = read(path, LID_SHA)
    source = read_mesh(files, 1)
    extra = reinforcement()
    # 56 x 44.6 LCD envelope, plus 0.5 mm on each edge. Check additions only.
    if (extra ^ box(-28.5, 28.5, 2.8, 48.4, -15, 3.8)).volume() > .0001:
        raise ValueError('Change inside the display envelope')
    for tag, name, lid in [('j', 'J1', source), ('r', 'J1-R', source + extra)]:
        v, f = mesh(lid, source.genus())
        v *= [-1, 1, -1]  # 180 degrees about Y. No mirroring.
        printed = trimesh.Trimesh((v + [90, 90, 3.8]).astype(np.float32), f, process=False)
        if not printed.is_volume or printed.body_count != 1 or not printed.nondegenerate_faces().all():
            raise ValueError('Check the mesh at plate precision')
        data = files.copy()
        cfg = ET.fromstring(data[SETTINGS])
        title = 'Polimer-' + name + '-Down'
        replace_part(data, cfg, 1, title, v, f)
        cfg.find('plate/metadata[@key="plater_name"]').set('value', title + ' - No supports')
        for key in ['plate_1', 'plate_no_light_1', 'plate_1_small']:
            side = 128 if 'small' in key else 512
            data[f'Metadata/{key}.png'] = (PREVIEWS / f'j1-down-{tag}-{side}.png').read_bytes()
        update(data, {**SKIN, 'bottom_shell_layers': '10', 'enable_support': '0',
                      'ironing_type': 'no ironing', 'brim_type': 'no_brim'})
        note = ('Штатная J1 с местом под уплотнитель.' if tag == 'j' else
                'Пробная J1-R без прокладки. Два ребра выступают внутрь на 2,24 и 1,92 мм. '
                'На боковых кромках четыре опоры. Проверить посадку на пустом корпусе '
                'и зазор до проводов перед сборкой.')
        save(data, cfg, dest / (title + SUFFIX), title,
             note + ' Печатать надписью к столу, без поддержек. ELEGOO Rapid PETG 250/245 °C.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('lid', type=Path)
    parser.add_argument('out', type=Path)
    args = parser.parse_args()
    args.out.mkdir(exist_ok=True, parents=True)
    build(args.lid, args.out)
