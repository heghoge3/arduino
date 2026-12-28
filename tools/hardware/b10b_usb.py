"""Rebuild the flush B10b base from the B10a print plate, in mm.

Dependencies: manifold3d 4.0, numpy, scipy, trimesh 5.2.6. +Y points to GPS.
"""
import argparse
import hashlib
from pathlib import Path
import re
import zipfile

import manifold3d as m
import numpy as np
from scipy.spatial import cKDTree
import trimesh

B10A = "a2c034cf21231d1fcdeb887ad463540d636a555b2f9acbaf7ad8c22928efc45b"


def box(x0, x1, y0, y1, z0, z1):
    return m.Manifold.cube((x1-x0, y1-y0, z1-z0)).translate((x0, y0, z0))


def retainer_bore(x, depth, radius):
    return m.Manifold.cylinder(depth, radius, quality=176).rotate((0, 90, 0)).translate((x, -18.58, .95))


def flush_wall(shell):
    # The uninterrupted lower right wall is the counterpart of the original
    # left wall. Stop below the lid rebate and outside the battery and PCB tabs.
    region = box(-40, -30.97, -53.63, -8.13, -11.79, 16.12)
    blank = shell.mirror((1, 0, 0)) ^ region
    # Copy both actual through profiles and extend along the insertion axis.
    plug = box(-36.9, -34.7, -48.3, -33.95, -3.1, 11.02)
    openings = (plug - shell).scale((3, 1, 1)).translate((74.6, 0, 0))
    if len(openings.decompose()) != 2:
        raise ValueError("Check USB and LED apertures")
    # Keep the cap's 3.8 mm neck and blind 5.4 x 2.25 pocket. Rebuild the
    # support inside the curved wall with a sloping underside above the PCB.
    profile = [(-33., -6.15), (-31.68, -6.15), (-28.9, -3.25),
               (-28.9, 4.35), (-30., 5.45), (-33., 5.45)]
    boss = m.CrossSection([np.array(profile)]).extrude(9.4).rotate((90, 0, 0)).translate((0, -13.88, 0))
    # Skew the lead-in to follow the local curvature at the cap's opening.
    chamfer = m.Manifold.cylinder(1.33, 3.23, 1.9, quality=176).transform(
        [[0, -.11, 1, -35.13], [0, 1, 0, -18.58], [-1, 0, 0, .95]])
    wall = (blank + boss) - openings - chamfer
    wall = wall - retainer_bore(-34.68, 2.28, 1.9) - retainer_bore(-32.5, 2.25, 2.7)
    return (shell - region) + wall


def weld_seam(body):
    # Join near-coincident seam vertices before rounding coordinates to STL
    # precision. Restrict welding to the patch. Never merge across the shell.
    mesh = body.as_original().simplify(.00002).to_mesh64()
    v = np.array(mesh.vert_properties)
    f = np.array(mesh.tri_verts, dtype=np.int32)
    x, y, z = v.T
    ids = np.flatnonzero((x < -28) & (y > -54) & (y < -7) & (z > -12) & (z < 16.6))
    parent = np.arange(len(v))
    for a, b in sorted(cKDTree(v[ids]).query_pairs(.00010)):
        i, j = parent[ids[a]], parent[ids[b]]
        if i != j:
            parent[parent == j] = i
    f = parent[f]
    f = f[(f[:, 0] != f[:, 1]) & (f[:, 1] != f[:, 2]) & (f[:, 2] != f[:, 0])]
    keep, rev = np.unique(f.reshape(-1), return_inverse=True)
    obj = m.Manifold(m.Mesh64(v[keep], rev.reshape(-1, 3).astype(np.int32)))
    return obj.as_original().remove_degenerates().as_original().simplify(.00002)


def transform(raw):
    if hashlib.sha256(raw).hexdigest() != B10A:
        raise ValueError("Expected the B10a base with the 20.5 mm GPS pocket")
    points = np.array(re.findall(rb'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', raw), float)
    faces = np.array(re.findall(rb'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', raw), np.int32)
    shell = m.Manifold(m.Mesh64(points, faces))
    result = weld_seam(flush_wall(shell))
    if result.status() != m.Error.NoError or result.genus() != shell.genus() or len(result.decompose()) != 1:
        raise ValueError("Invalid wall topology")
    gauges = {
        "PCB": box(-30.226, 30.226, -48.8045, 48.6045, -7.099, -5.5),
        "USB": box(-39, -30, -47.55, -34.61, -2.12, 4.02),
        "LED": m.Manifold.cylinder(9, 1.73, quality=128).rotate((0, 90, 0)).translate((-39, -41.08, 9.15)),
        "cap": retainer_bore(-39, 6.65, 1.88) + retainer_bore(-32.49, 2.23, 2.68),
        "GPS": box(-2.95, 17.05, 46, 58.2, 3.175, 11.175),
    }
    for name, gauge in gauges.items():
        if (result ^ gauge).volume() > .0001:
            raise ValueError(f"Interference at {name}")
    mesh = result.to_mesh64()
    return np.array(mesh.vert_properties), np.array(mesh.tri_verts, dtype=np.int32)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("b10a", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    with zipfile.ZipFile(args.b10a) as archive:
        v, f = transform(archive.read("3D/Objects/object_1.model"))
    part = trimesh.Trimesh((v + [0, 0, 21.5]).astype(np.float32), f, process=False)
    if not part.is_volume or part.body_count != 1 or not part.nondegenerate_faces().all():
        raise ValueError("Invalid STL geometry")
    args.out.mkdir(parents=True, exist_ok=True)
    part.export(args.out / "Polimer-B10b-base.stl")


if __name__ == "__main__":
    main()
