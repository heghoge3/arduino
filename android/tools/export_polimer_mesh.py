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


def side_inserts():
    """Fill the dust-cover recess around the smaller open socket and back the switch."""
    # The front of the insert is flush with the right side, below the indicator.
    frame = np.array([[.5029, y, z, 1, 0, 0] for y, z in
                      [(.383, -.08), (.606, -.08), (.606, .05), (.383, .05)]], dtype="<f4")
    return np.concatenate((frame[[0, 1, 2, 0, 2, 3]], slider_backing()))


def slider_backing():
    """Dark recessed backing behind the moving switch, inside the existing slot."""
    corners = np.array([[.483, y, z, 1, 0, 0] for y, z in
                        [(-.315, .11), (-.165, .11), (-.165, .189), (-.315, .189)]], dtype="<f4")
    return corners[[0, 1, 2, 0, 2, 3]]


def usb_socket():
    """Open USB-C shell, recessed back and centre tongue in normalized PLM1 coordinates."""
    triangles = []

    def ring(x, half_length, radius):
        angles = np.linspace(-np.pi / 2, np.pi / 2, 17)
        y = half_length - radius + radius * np.cos(angles)
        z = radius * np.sin(angles)
        return np.column_stack((np.full(34, x), .485 + np.r_[y, -y], -.015 + np.r_[z, -z]))

    def join(a, b):
        for i in range(len(a)):
            triangles.extend(((a[i-1], a[i], b[i]), (a[i-1], b[i], b[i-1])))

    def close(edge):
        centre = edge.mean(axis=0)
        for i in range(len(edge)):
            triangles.append((edge[i-1], edge[i], centre))

    outer = ring(.508, .087, .039)
    inner = ring(.508, .078, .030)
    back = ring(.494, .077, .029)
    join(ring(.492, .087, .039), outer)
    join(outer, inner)
    join(inner, back)
    close(back)
    tongue = ring(.503, .056, .008)
    join(ring(.494, .056, .008), tongue)
    close(tongue)
    positions = np.asarray(triangles)
    a, b, c = positions.transpose(1, 0, 2)
    normals = np.cross(b - a, c - a)
    normals /= np.linalg.norm(normals, axis=1)[:, None]
    return np.column_stack((positions.reshape(-1, 3), normals.repeat(3, axis=0))).astype("<f4")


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
            if "base" in names:
                vertices = np.concatenate((vertices, side_inserts()))
            if "usb_cover" in names:
                # The STEP preview includes a closed dust cover above the cutout.
                vertices = np.concatenate((vertices[vertices[:, 1] < 0], usb_socket()))
            out.write(struct.pack("<5fI", *material, len(vertices)))
            out.write(vertices.astype("<f4").tobytes())
    print(f"Exported {len(batches)} materials")


if __name__ == "__main__":
    main()
