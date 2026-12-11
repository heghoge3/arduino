#!/usr/bin/env python3
"""Build the Android presentation mesh from the Polimer V2 STEP and CadQuery source."""
import argparse
import gzip
from pathlib import Path
import runpy
import struct

import cadquery as cq
import numpy as np


# Display materials in sRGB, followed by roughness and metallic strength.
MATERIALS = (
    (("base", "lid", "sensor_cap"), (.94, .36, .12, .48, 0)),
    (("lcd_bezel", "m2", "m3", "base_marks", "lid_mark"), (.15, .16, .17, .50, .26)),
    (("lcd_glass",), (.16, .20, .22, .29, .12)),
    (("button_rings",), (.55, .57, .60, .31, .75)),
    (("button_faces",), (.42, .44, .47, .39, .68)),
    (("slider", "usb_cover"), (.11, .13, .15, .52, .03)),
    (("led",), (.54, .71, .12, .38, 0)),
)


def triangles_with_normals(shape):
    points, faces = shape.tessellate(.12, .16)
    vertices = np.asarray([point.toTuple() for point in points], dtype=np.float64)
    indices = np.asarray(faces, dtype=np.intp)
    a, b, c = vertices[indices].transpose(1, 0, 2)
    normals = np.cross(b - a, c - a)
    lengths = np.linalg.norm(normals, axis=1)
    valid = lengths > 1e-10
    indices, normals = indices[valid], normals[valid]
    normals /= lengths[valid, None]
    smooth = np.zeros_like(vertices)
    for corner in range(3):
        np.add.at(smooth, indices[:, corner], normals)
    lengths = np.linalg.norm(smooth, axis=1)
    smooth /= np.maximum(lengths[:, None], 1e-10)
    return vertices[indices].reshape(-1, 3), smooth[indices].reshape(-1, 3)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("step", type=Path)
    parser.add_argument("cadquery_source", type=Path, help="Local, trusted polimer_v2.py")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    assembly = cq.Assembly.importStep(str(args.step))
    shell = {name: assembly.objects[part].obj for name, part in
             (("base", "Base"), ("lid", "Front_lid"), ("sensor_cap", "BME280_bay_cover"))}
    cad = runpy.run_path(str(args.cadquery_source))
    parts = cad["preview_parts"](**shell)
    batches = []
    for names, material in MATERIALS:
        meshes = [triangles_with_normals(parts[name]) for name in names]
        positions, normals = (np.concatenate(arrays) for arrays in zip(*meshes))
        batches.append((material, positions, normals))

    positions = np.concatenate([positions for _, positions, _ in batches])
    center = (positions.min(axis=0) + positions.max(axis=0)) / 2
    radius = np.linalg.norm(positions - center, axis=1).max()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("wb") as file, gzip.GzipFile(filename="", mode="wb", fileobj=file, mtime=0) as out:
        out.write(struct.pack("<4sI", b"PLM1", len(batches)))
        for material, positions, normals in batches:
            vertices = np.concatenate(((positions - center) / radius, normals), axis=1)
            out.write(struct.pack("<5fI", *material, len(vertices)))
            out.write(vertices.astype("<f4").tobytes())
    print(f"{sum(len(p) for _, p, _ in batches) // 3:,} triangles in {len(batches)} materials")


if __name__ == "__main__":
    main()
