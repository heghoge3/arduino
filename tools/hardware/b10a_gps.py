"""Reproduce B10a base and cut a print test from the owner's original B10 3MF.

Use manifold3d 4.0, numpy and trimesh 5.2.6. Coordinates are mm, +Y toward GPS.
"""
import argparse
import hashlib
from pathlib import Path
import re
import zipfile

import manifold3d as m
import numpy as np
import trimesh

B10_MESH = "b7870aca989ca18b0c4d68980713595bb25786f6a798d8feb4e5b667ca63c542"


def transform(raw):
    if hashlib.sha256(raw).hexdigest() != B10_MESH:
        raise ValueError("Expected the B10 base before the antenna modification")
    points = np.array(re.findall(rb'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', raw), float)
    faces = np.array(re.findall(rb'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', raw), np.int32)
    x, y, z = points.T
    pocket = ((z >= 2.9999) & (z <= 11.3501) & (y >= 51.9999) & (y <= 58.4001) &
              (x >= -3.0001) & (x <= 20.3001))
    # Preserve the fillets. Move more on the right, where the wall is thicker.
    new = points.copy()
    new[pocket & (x < -2.40), 0] -= 0.20
    new[pocket & (x > 15.4) & (x < 16.01), 0] += 1.30
    # Give the coax more room to turn. The mouth and adjacent J1 boss stay put.
    wire = pocket & (x > 15.4) & (y > 53.4) & (y < 54.41)
    new[wire, 1] += 1.40
    if np.count_nonzero((new != points).any(axis=1)) != 272:
        raise ValueError("Unexpected topology")
    return new, faces


def export(path, points, faces, center_xy=False):
    center = (points.max(axis=0) + points.min(axis=0)) / 2
    if not center_xy:
        center[:2] = 0
    center[2] = points[:, 2].min()
    mesh = trimesh.Trimesh(points - center, faces, process=False)
    if not mesh.is_volume or mesh.body_count != 1 or not mesh.nondegenerate_faces().all():
        raise ValueError("Invalid solid")
    mesh.export(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("b10", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    with zipfile.ZipFile(args.b10) as archive:
        points, faces = transform(archive.read("3D/Objects/object_1.model"))
    base = m.Manifold(m.Mesh64(points, faces))
    # The sample starts exactly 132 layers above the base at 0.16 mm.
    clip = m.Manifold.cube((36, 12.2, 14.78)).translate((-7.5, 49.8, -0.38))
    sample = base ^ clip
    # Sweep through the open side, allowing for the fillets in the back corners.
    gauge = m.Manifold.cube((20, 12.2, 8)).translate((-2.95, 46, 3.175))
    for obj in (base, sample):
        if obj.status() != m.Error.NoError or obj.is_empty() or (obj ^ gauge).volume() > 0.0001:
            raise ValueError("Check geometry and GPS insertion")
    args.out.mkdir(parents=True, exist_ok=True)
    export(args.out / "Polimer-B10a-base.stl", points, faces)
    part = sample.to_mesh64()
    export(args.out / "Polimer-B10a-GPS-test.stl", np.asarray(part.vert_properties), np.asarray(part.tri_verts), center_xy=True)


if __name__ == "__main__":
    main()
