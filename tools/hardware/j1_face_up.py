"""Make a face-up J1 plate and fit test from the owner's original B10c project.

Requires Python 3.12, manifold3d 4.0, numpy, trimesh 5.2.6. No printer connection.
The original plate has a separate process profile, so never overwrite it.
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

SOURCE_SHA256 = "51e53dae2abc30cb840837552166bf3b1dd6b96efb672f8ad0f8b0ea5abb608c"
PREVIEWS = Path(__file__).resolve().parents[2] / "docs/hardware-v2/controls-right"
PROCESS = {
    "enable_support": "1", "support_type": "normal(auto)", "support_style": "snug",
    "support_on_build_plate_only": "1", "support_threshold_angle": "30",
    "support_remove_small_overhang": "1", "support_top_z_distance": "0.26",
    "support_bottom_z_distance": "0.24", "independent_support_layer_height": "1",
    "support_object_xy_distance": "0.5", "support_object_first_layer_gap": "0.3",
    "support_interface_top_layers": "3", "support_interface_spacing": "0.4",
    "support_base_pattern_spacing": "2.5", "support_interface_speed": ["40"],
    "support_speed": ["75"], "brim_type": "outer_only", "brim_width": "2.5",
    "brim_object_gap": "0.16", "ironing_type": "topmost", "ironing_flow": "9%",
    "ironing_spacing": "0.15", "ironing_speed": "25", "ironing_inset": "0.25",
    "top_surface_speed": ["28"], "top_shell_layers": "7", "top_surface_pattern": "monotonicline",
}


def lid_mesh(raw, sample):
    v = np.array(re.findall(rb'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', raw), float)
    f = np.array(re.findall(rb'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', raw), np.int32)
    lid = m.Manifold(m.Mesh64(v, f))
    if sample:
        # Keep the full lettering, one LCD boss, a screen corner and one edge guide.
        lid = lid.rotate((0, 180, 0)).translate((0, 0, 3.8))

        def box(x0, x1, y0, y1):
            return m.Manifold.cube((x1-x0, y1-y0, 8.25)).translate((x0, y0, -.25))

        crop = box(-27.2, 27.8, -26.4, -12.1) + box(17.5, 39, -13.1, 27.6)
        mesh = (lid ^ crop).as_original().simplify(.00001).to_mesh64()
        v = np.array(mesh.vert_properties)
        v -= (v.max(0) + v.min(0)) / 2
    else:
        # Collapse near-coincident triangles at the LCD relief before STL rounding.
        # Rotate by 180 degrees about Y. Both X and Z change sign, preserving handedness.
        mesh = lid.as_original().simplify(.00002).to_mesh64()
        v = np.array(mesh.vert_properties) * [-1, 1, -1]
    f = np.array(mesh.tri_verts, dtype=np.int32)
    check = trimesh.Trimesh((v + [90, 90, 3.8]).astype(np.float32), f, process=False)
    if not check.is_volume or check.body_count != 1 or not check.nondegenerate_faces().all():
        raise ValueError("Invalid J1 geometry")
    return v, f


def markup(v, f, sample):
    # Bambu Studio support painting, state 8 blocks auto supports inside blind bores.
    pos = v + ([4.8, .6, 3.8] if sample else [0., 0., 3.8])
    blocked = np.zeros(len(f), bool)
    for cx in (-25.5, 25.5):
        for cy in (5.3, 45.9):
            inside = np.linalg.norm(pos[:, :2] - [cx, cy], axis=1) < 1.28
            blocked |= inside[f].all(1)
    if blocked.sum() != (1815 if sample else 7260):
        raise ValueError("Check support painting before changing the source or mesh library")
    coords = b''.join(b'     <vertex x="%.9g" y="%.9g" z="%.9g"/>\n' % tuple(row) for row in v)
    faces = b''.join(b'     <triangle v1="%d" v2="%d" v3="%d"%s/>\n' %
                     (*row, b' paint_supports="8"' if flag else b'') for row, flag in zip(f, blocked))
    return b'<vertices>\n' + coords + b'    </vertices>\n    <triangles>\n' + faces + b'    </triangles>'


def write(files, output, sample):
    # Use only the first slot in the pinned project template. Replace its mesh and
    # every name, offset, reference and preview associated with the previous plate.
    files = files.copy()
    tag = "sample" if sample else "lid"
    stem = "Polimer-J1-Up" + ("-test" if sample else "")
    title = "Polimer J1 Face Up" + (" Test" if sample else "")
    note = ("Пробник крышки J1. " if sample else "Крышка J1. ") + (
        "Печатать надписью вверх, как на столе. Открыть как проект, сохранить поддержки. "
        "PETG, сопло 0,4 мм, слой 0,16 мм. После остывания снимать поддержки частями от краёв. "
        "Беречь стойки и окно.")
    v, f = lid_mesh(files["3D/Objects/object_2.model"], sample)
    settings = "Metadata/project_settings.config"
    profile = json.loads(files[settings])
    profile.update(PROCESS)
    diff = profile["different_settings_to_system"]
    diff[0] = ";".join(sorted(set(diff[0].split(";")) | set(PROCESS)))
    files[settings] = json.dumps(profile, ensure_ascii=False, indent=4).encode()
    for i in range(2, 7):
        del files[f"3D/Objects/object_{i}.model"]
    rels = "3D/_rels/3dmodel.model.rels"
    files[rels] = b'\n'.join(line for line in files[rels].splitlines()
                             if b'<Relationship ' not in line or b'object_1.model' in line)
    core = "3D/3dmodel.model"
    meta = files[core].decode()
    for key, value in [("Title", title + " - A1 mini - PETG"), ("Description", note)]:
        meta = re.sub('(<metadata name="' + key + '">).*?(</metadata>)', lambda x: x[1] + value + x[2], meta)
    meta = meta[:meta.index('  <object id="4"')] + meta[meta.index(' </resources>'):]
    meta = '\n'.join(line for line in meta.splitlines() if '<item ' not in line or 'objectid="2"' in line)
    files[core] = meta.replace('49.5 81 0', '90 90 0').replace('21.5000001"', '3.8"').encode()
    for name in ["Metadata/cut_information.xml", "Metadata/model_settings.config"]:
        root = ET.fromstring(files[name])
        for obj in root.findall('object')[1:]:
            root.remove(obj)
        if name.endswith(".config"):
            for el in root.find('object').iter():
                if 'face_count' in el.attrib:
                    el.set('face_count', str(len(f)))
                if el.get('key') in ('name', 'source_file'):
                    el.set('value', stem + '.stl')
                if el.get('key') in ('source_offset_z', 'matrix'):
                    el.set('value', el.get('value').replace('21.500000050000001', '3.8'))
            root.find('plate/metadata[@key="plater_name"]').set('value', title + ' - PETG 0.16')
            ET.indent(root, space='  ')
        files[name] = ET.tostring(root, encoding="UTF-8", xml_declaration=True)
    name = "3D/Objects/object_1.model"
    original = files[name]
    files[name] = original[:original.index(b'<vertices>')] + markup(v, f, sample) + original[original.index(b'</triangles>')+12:]
    dest = output / (stem + "-A1mini-PETG.3mf")
    with zipfile.ZipFile(dest, 'w', compression=zipfile.ZIP_DEFLATED) as z:
        for path, data in files.items():
            if path.endswith('.png'):
                side = 128 if 'small' in path else 512
                data = (PREVIEWS / f"j1-{tag}-{side}.png").read_bytes()
            z.writestr(zipfile.ZipInfo(path, (2026, 12, 28, 0, 0, 0)), data, compress_type=zipfile.ZIP_DEFLATED)
    print(dest, hashlib.sha256(dest.read_bytes()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("b10c", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if hashlib.sha256(args.b10c.read_bytes()).hexdigest() != SOURCE_SHA256:
        parser.error("Expected the original Polimer-B10c-J1-SS22-A1mini-PETG.3mf template")
    args.output.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.b10c) as z:
        files = {path: z.read(path) for path in z.namelist()}
    for sample in (True, False):
        write(files, args.output, sample)


if __name__ == "__main__":
    main()
