#!/usr/bin/env python3
"""Build the Android presentation mesh from the B8b/J1 print plate and K1 assembly.

Usage: export_polimer_mesh.py Polimer-B8b-J1-A1mini-PETG.3mf Polimer-K1.step model.plm
The print coordinates are not assembly coordinates. Use the base centre as the
origin, +Y towards GPS, +Z towards the LCD, and 74 mm per PLM1 unit.
"""
import argparse
import gzip
import hashlib
import re
import struct
import zipfile
from pathlib import Path

import cadquery as cq
import numpy as np
from vtkmodules.util.numpy_support import numpy_to_vtk, numpy_to_vtkIdTypeArray, vtk_to_numpy
from vtkmodules.vtkCommonCore import vtkPoints
from vtkmodules.vtkCommonDataModel import vtkCellArray, vtkPolyData
from vtkmodules.vtkFiltersCore import vtkPolyDataNormals, vtkQuadricDecimation

# Indexed batches. In PolimerRenderer, 2 is the LCD and 5 is the moving slide.
SHELL, INK, LCD, RINGS, FACES, SLIDE, LED, STEEL, DARK = range(9)
MATERIALS = (
    (.94, .36, .12, .48, 0), (.15, .16, .17, .50, .26),
    (.16, .20, .22, .29, .12), (.55, .57, .60, .31, .75),
    (.42, .44, .47, .39, .68), (.94, .36, .12, .52, 0),
    (.54, .71, .12, .38, 0), (.47, .50, .56, .42, .61),
    (.065, .085, .11, .65, .02),
)


def simplify(vertices, faces, limit):
    mesh = vtkPolyData()
    points = vtkPoints()
    points.SetData(numpy_to_vtk(vertices, deep=True))
    mesh.SetPoints(points)
    cells = vtkCellArray()
    indices = np.ascontiguousarray(faces.reshape(-1), dtype=np.int64)
    cells.SetData(3, numpy_to_vtkIdTypeArray(indices, deep=True))
    mesh.SetPolys(cells)
    if len(faces) > limit:
        reducer = vtkQuadricDecimation()
        reducer.SetTargetReduction(1 - limit / len(faces))
        reducer.SetInputData(mesh)
        reducer.Update()
        mesh = reducer.GetOutput()
    normals = vtkPolyDataNormals()
    normals.SetInputData(mesh)
    normals.SetFeatureAngle(42)
    normals.Update()
    surface = normals.GetOutput()
    positions = vtk_to_numpy(surface.GetPoints().GetData())
    directions = vtk_to_numpy(surface.GetPointData().GetNormals())
    ids = vtk_to_numpy(surface.GetPolys().GetConnectivityArray())
    return np.column_stack((positions / 74, directions))[ids].astype("<f4")


def plate_mesh(plate, number):
    # The source is pinned below. Only read geometry, never slicer settings or G-code.
    raw = plate.read(f"3D/Objects/object_{number}.model")
    vertices = re.findall(rb'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', raw)
    triangles = re.findall(rb'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', raw)
    return np.asarray(vertices, float), np.asarray(triangles, np.int64)


def right_hand_base(triangles):
    """Split only the B8b base, below the side openings and above the switch.

    Work on the presentation triangles after decimation. At this cross-section
    both sides match within 0.003 mm. Never use these triangles for slicing.
    """
    cut = -22.355 / 74.
    result = []
    for tri in triangles.reshape(-1, 3, 6).astype(np.float64):
        if np.max(tri[:, 1]) < cut:
            result.append(tri)
            continue
        if np.min(tri[:, 1]) > cut:
            result.append(tri[[0, 2, 1]] * [-1, 1, 1, -1, 1, 1])
            continue
        for upper in (False, True):
            polygon = []
            for a, b in zip(tri, tri[[1, 2, 0]]):
                if (a[1] > cut) == upper:
                    polygon.append(a)
                if (a[1] > cut) != (b[1] > cut):
                    v = a + (b - a) * ((cut - a[1]) / (b[1] - a[1]))
                    v[1] = cut
                    polygon.append(v)
            for i in range(2, len(polygon)):
                face = np.array([polygon[0], polygon[i-1], polygon[i]])
                if upper:
                    face = face[[0, 2, 1]] * [-1, 1, 1, -1, 1, 1]
                result.append(face)
    return np.asarray(result, dtype="<f4").reshape(-1, 6)


def build(plate, clip):
    batches = [[] for _ in MATERIALS]

    def part(material, shape, limit=4000):
        points, triangles = shape.tessellate(.09, .22)
        batches[material].append(simplify(np.array([p.toTuple() for p in points]), np.asarray(triangles), limit))

    def disc(material, pos, direction, radius, height, bevel):
        cylinder = cq.Solid.makeCylinder(radius, height, pos, direction)
        part(material, cq.Workplane(obj=cylinder).edges("%Circle").fillet(bevel).val(), 550)

    base, faces = plate_mesh(plate, 1)
    batches[SHELL].append(right_hand_base(simplify(base, faces, 32500)))
    lid, faces = plate_mesh(plate, 2)
    # J1 is printed face down. Align the four lid screws at X=±23.5, Y=-2.6±53.5.
    lid = lid * [-1, 1, -1] + [0, -2.6, 17.7]
    inset = np.all(np.isclose(lid[faces, 2], 20.9), axis=1)
    batches[SHELL].append(simplify(lid, faces[~inset], 7500))
    batches[INK].append(simplify(lid, faces[inset], 1500))

    # Ribbed 6.2 slide on the lower end. Its 3.2 mm travel is animated in model.vert.
    slide, faces = plate_mesh(plate, 5)
    slide = slide[:, [1, 0, 2]] * [-1, 1, 1] + [0, -56.62, 8.1]
    # Preserve the shallow grooves and the plate behind the raised grip.
    batches[SLIDE].append(simplify(slide, faces, len(faces)))

    # STEP contains the clip and fasteners in closed position. B8b sockets are
    # at Y=47.8, compared to Y=51.8 on B3. Seat the stand on Z=-21.5.
    for name in ("stand", "jaw", "axle", "nut", "spring", "bolt0", "bolt1", "insert0", "insert1"):
        shape = clip.objects["K1-" + name].toCompound().translate((0, -4, -21.5))
        material = SHELL if name in ("stand", "jaw") else STEEL
        part(material, shape, 2500 if material == SHELL else 850)

    # Non-printed hardware for the presentation only. The glass sits behind
    # the 50.4 x 26.6 opening. Only the outer surfaces are visible.
    def box(material, pos, size, radius, axis):
        shape = cq.Workplane("XY").box(*size).edges("|" + axis).fillet(radius)
        part(material, shape.val().translate(pos))

    # The empty display model has no electronics to occlude light through
    # the four vents. Put a shadow surface behind the 2.4 mm wall.
    box(DARK, (0, -57.0, -15.6), (16.4, .3, 6.0), .12, "Y")
    box(DARK, (0, 25.75, 18.6), (54, 29, 1.2), .9, "Z")
    box(LCD, (0, 25.75, 19.35), (49, 25, .3), .7, "Z")
    for x in (-23.5, 23.5):
        for y in (-56.1, 50.9):
            disc(INK, (x, y, 20.35), (0, 0, 1), 2.19, 1.05, .26)
    for x in (-9.5, 9.5):
        disc(STEEL, (x, -57.52, 8.1), (0, -1, 0), 2.13, 1.84, .25)
    for y in (35.65, 15.9):
        disc(RINGS, (-36.6, y, 3.7), (-1, 0, 0), 9, 2.4, .44)
        disc(FACES, (-38.9, y, 3.7), (-1, 0, 0), 5.85, .72, .24)
    box(DARK, (35.1, 38.38, .95), (3.15, 13.95, 7.77), 1.5, "X")
    box(STEEL, (36.65, 38.38, .95), (.6, 10.1, 4.2), 1.97, "X")
    box(DARK, (36.91, 38.38, .95), (.2, 9.2, 3.38), 1.58, "X")
    box(INK, (37.01, 38.38, .95), (.18, 6.5, .82), .37, "X")
    disc(LED, (36.5, 38.38, 9.15), (1, 0, 0), 1.68, 1.04, .4)
    disc(DARK, (35.4, 15.88, .95), (1, 0, 0), 1.87, .7, .19)
    # Move complete side assemblies, including the tongue inside USB-C.
    # Leave LCD, case lettering, switch, ventilation baffle and K1 untouched.
    for parts in batches:
        for i, mesh in enumerate(parts):
            if np.min(np.abs(mesh[:, 0])) * 74 > 32 and np.min(mesh[:, 1]) > 0:
                mirrored = mesh.reshape(-1, 3, 6)[:, [0, 2, 1]].reshape(-1, 6).copy()
                mirrored[:, (0, 3)] *= -1
                parts[i] = mirrored
    return batches


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("plate", type=Path)
    parser.add_argument("clip", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    digest = hashlib.sha256(args.plate.read_bytes()).hexdigest()
    if digest != "3d1e44ccd666e65c6cac3c805c1003c504c9576105617d39f73787aaee64a346":
        parser.error("Expected the B8b/J1 3MF plate. Recheck part order and anchors before using another revision.")
    with zipfile.ZipFile(args.plate) as plate:
        batches = build(plate, cq.Assembly.importStep(str(args.clip)))
    with args.output.open("wb") as file, gzip.GzipFile(filename="", mode="wb", fileobj=file, mtime=0) as out:
        out.write(struct.pack("<4sI", b"PLM1", len(batches)))
        for material, parts in zip(MATERIALS, batches):
            vertices = np.concatenate(parts)
            assert len(vertices) % 3 == 0 and np.isfinite(vertices).all()
            out.write(struct.pack("<5fI", *material, len(vertices)))
            out.write(vertices.tobytes())


if __name__ == "__main__":
    main()
