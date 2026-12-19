"""Export the editable SP01 Blockbench meshes. Run with Python 3.10+ from the checkout."""
from __future__ import annotations

import argparse
import base64
import json
import math
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / "art/models/meka_smart_pistol"
ASSETS = ROOT / "src/main/resources/assets/mekanismarmory"
ITEM = ASSETS / "models/item"
OUT = ITEM / "meka_pistol_parts"
TEXTURE = "mekanismarmory:item/meka_sp01"
PATH = "mekanismarmory:models/item/meka_pistol_parts/"
PALETTE = (ART / "meka_sp01.png").read_bytes()


def read(name):
    project = json.loads((ART / (name + ".bbmodel")).read_bytes())
    assert project["resolution"] == {"width": 128, "height": 128}
    texture, = project["textures"]
    assert base64.b64decode(texture["source"].split(",")[1]) == PALETTE
    for mesh in project["elements"]:
        assert mesh["type"] == "mesh" and not any(mesh["rotation"])
        points = {key: tuple(round((x + o) / 16, 8) for x, o in zip(xyz, mesh["origin"]))
                  for key, xyz in mesh["vertices"].items()}
        for face in mesh["faces"].values():
            keys = face["vertices"]
            assert len(keys) in (3, 4) and face["texture"] == 0
            xyz = tuple(points[k] for k in keys)
            uv = tuple((round(face["uv"][k][0] / 128, 8), round(1 - face["uv"][k][1] / 128, 8)) for k in keys)
            assert all(0 <= val <= 1 for pair in uv for val in pair)
            tile = int(uv[0][0] * 4) + 4 * int((1 - uv[0][1]) * 4)
            yield mesh["name"], xyz, uv, tile


def normal(face):
    a, b, c = face[:3]
    u, v = ([x - y for x, y in zip(p, a)] for p in (b, c))
    cross = [u[i-2] * v[i-1] - v[i-2] * u[i-1] for i in range(3)]
    length = math.hypot(*cross)
    assert length > 1e-10
    return tuple(round(x / length, 7) for x in cross)


def make_obj(part, faces):
    vertices, texture, normals = {}, {}, {}
    polygons = []
    for xyz, uv in faces:
        n = normal(xyz)
        if len(xyz) == 4:
            n2 = normal((xyz[0], xyz[2], xyz[3]))
            assert sum(x * y for x, y in zip(n, n2)) > .9999
        ni = normals.setdefault(n, len(normals) + 1)
        indices = []
        for point, coord in zip(xyz, uv):
            vi = vertices.setdefault(point, len(vertices) + 1)
            ti = texture.setdefault(coord, len(texture) + 1)
            indices.append(f"{vi}/{ti}/{ni}")
        polygons.append("f " + " ".join(indices))
    lines = ["# Meka-SP01 / Blockbench", "mtllib " + PATH + "sp01.mtl", "o " + part]
    for token, values in (("v", vertices), ("vt", texture), ("vn", normals)):
        for v in values:
            lines.append(token + " " + " ".join(str(x or 0) for x in v))
    lines += ["usemtl sp01", *polygons]
    print(part, len(vertices), "vertices", len(polygons), "polygons")
    return chr(10).join(lines)


def serialize(data):
    if isinstance(data, bytes):
        return data
    if isinstance(data, dict):
        data = json.dumps(data, indent=2)
    return (data + chr(10)).encode("utf-8")


def transform(rotation, offset, scale):
    return {"rotation": rotation, "translation": offset, "scale": [scale] * 3}


def displays(gui, ground, fixed, hand, first_person=None):
    return {"gui": gui, "ground": ground, "fixed": fixed,
            **{view + "_" + arm + "hand": pose for view, pose in (("firstperson", first_person or hand), ("thirdperson", hand))
               for arm in ("left", "right")}}


def obj(name):
    return {"loader": "neoforge:obj", "model": PATH + name + ".obj", "mtl_override": PATH + "sp01.mtl",
            "flip_v": True, "automatic_culling": False, "ambientocclusion": False, "gui_light": "front",
            "textures": {"particle": TEXTURE}, "transform": {"translation": [.5, .5, .5]}}


def generated_files():
    result = {}

    def save(path, data):
        if path in result:
            raise ValueError(f"Duplicate generated file {path}")
        result[path] = serialize(data)

    save(ASSETS / "textures/item/meka_sp01.png", PALETTE)
    save(OUT / "sp01.mtl", chr(10).join(["newmtl sp01", "Kd 1 1 1", "Ka 0 0 0", "Ks 0 0 0", "d 1", "map_Kd " + TEXTURE]))
    parts = defaultdict(list)
    for group, xyz, uv, tile in read("meka_sp01"):
        part = "body"
        if group == "display" and tile == 12:
            x = sum(p[0] for p in xyz) / len(xyz) * 16
            part = "signal_" + str(2 + round(x / .46))
        elif group.startswith("signal_"):
            part = group
        elif group == "scanner" and tile in (11, 12, 13, 14):
            part = "glow"
        elif group == "power_cell":
            part = "base"
        parts[part].append((xyz, uv))
    base = []
    for group, xyz, uv, tile in read("meka_sp01_magazine"):
        if group == "power_cell":
            base.append((xyz, uv))
        else:
            parts[group].append((xyz, uv))
    assert base == parts["base"], "The loose and installed magazine must share the identical base"
    for group, xyz, uv, tile in read("meka_p01"):
        parts[group].append((xyz, uv))
    expected = {"body", "base", "cartridge", "glow", "pulse",
                "signal_1", "signal_2", "signal_3", "bar_1", "bar_2", "bar_3", "bar_4"}
    if set(parts) != expected:
        raise ValueError(f"Unexpected mesh set, differing parts {sorted(set(parts) ^ expected)}")
    # This project establishes the layout. Runtime projection uses the actual screen dimensions.
    if not list(read("meka_sp01_projection")):
        raise ValueError("Empty projection layout")
    for name, faces in parts.items():
        save(OUT / (name + ".obj"), make_obj(name, faces))
        if name != "pulse":
            save(OUT / (name + ".json"), obj(name))
    root = {"parent": "builtin/entity", "gui_light": "front", "textures": {"particle": TEXTURE}}
    save(ITEM / "meka_pistol.json", {**root, "display": displays(
        transform([12, 112, -18], [2.2, -.3, 0], .94), transform([0, 90, 90], [0, 2, 0], .60),
        transform([0, 90, 0], [2, 0, 0], .91), transform([0, 0, 0], [0, 2, -2], .62))})
    save(ITEM / "magazine_star.json", {**root, "display": displays(
        transform([10, 110, 0], [0, 0, 0], 2.13), transform([0, 90, 90], [0, 2, 0], 1),
        transform([0, 90, 0], [0, 0, 0], 1.8), transform([0, 75, 0], [0, 1, 0], 1.08))})
    save(ITEM / "round_star_pulse.json", {**obj("pulse"), "display": displays(
        transform([68, -44, 0], [0, 0, 0], 2.82), transform([0, 25, 0], [0, 1, 0], 1.22),
        transform([68, -44, 0], [0, 0, 0], 2.6), transform([28, -52, 0], [0, 0, 0], 1.22),
        first_person=transform([58, 38, 0], [-1.1, 4.5, -.8], 1.18))})
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify committed output without writing files")
    args = parser.parse_args()
    files = generated_files()
    stale = []
    for path, expected in files.items():
        actual = path.read_bytes() if path.is_file() else None
        if actual is not None and path.suffix != ".png":
            actual = actual.replace(b"\r\n", b"\n")
        if actual == expected:
            continue
        if args.check:
            stale.append(path.relative_to(ROOT))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(expected)
    unexpected = {p for p in OUT.glob("*") if p.suffix in {".mtl", ".obj", ".json"}} - files.keys()
    stale.extend(p.relative_to(ROOT) for p in sorted(unexpected))
    if stale:
        raise SystemExit("Stale SP01 resources" + chr(10) + chr(10).join(map(str, stale)))
    print(f"Verified {len(files)} SP01 resources")


if __name__ == "__main__":
    main()
