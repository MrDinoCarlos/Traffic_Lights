"""Build installation and signal-head previews from the packed world geometry.

Run this after generate_world_pack.py when any of the source meshes change.
Catalog previews fit a 56 × 56 Paper dialog item body. Palette variants reuse
the fitted geometry with a separate transform for the 16 × 16 inventory slot.
"""

import json
import math
from copy import deepcopy
from functools import cache
from itertools import product
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resource-pack/assets/traffic_lights"
WORLD_MODELS = ASSETS / "models/item/world"
WORLD_LAYOUT = ROOT / "src/main/resources/models/traffic.json"
PREVIEW_MODELS = ASSETS / "models/item/preview"
PREVIEW_ITEMS = ASSETS / "items/preview"
PALETTE_MODELS = ASSETS / "models/item/palette"
PALETTE_ITEMS = ASSETS / "items/palette"
FACES = ("north", "south", "west", "east", "down", "up")
WIDGET_SIZE = 56
CAMERAS = (30, 120, 210, 300)
CAMERA_PITCH = 16
HEAD_CAMERAS = (0, 65, 180, 295)
HEAD_PITCH = 8
GUI_SCALE = 4
PALETTE_FIT = 13


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, separators=(",", ":")) + "\n", encoding="utf-8")


@cache
def source_model(key):
    return read_json(WORLD_MODELS / (key + ".json"))


def block_units(point):
    return [round(8 + 16 * value, 5) for value in point]


def rotate_x(point, angle):
    x, y, z = point
    sine, cosine = math.sin(angle), math.cos(angle)
    return x, y * cosine - z * sine, y * sine + z * cosine


def rotate_y(point, angle):
    x, y, z = point
    sine, cosine = math.sin(angle), math.cos(angle)
    return x * cosine + z * sine, y, -x * sine + z * cosine


def rotate_z(point, angle):
    x, y, z = point
    sine, cosine = math.sin(angle), math.cos(angle)
    return x * cosine - y * sine, x * sine + y * cosine, z


def cuboid_rotation(rotation):
    return tuple(math.radians(rotation.get(axis, 0)) for axis in "xyz")


def rotate_cuboid(point, angles):
    x, y, z = angles
    # CuboidRotation.EulerXYZRotation stores the angles as XYZ and builds a ZYX matrix.
    return rotate_z(rotate_y(rotate_x(point, x), y), z)


def dot(a, b):
    return sum(x * y for x, y in zip(a, b))


def angles_from_axes(x, y):
    z = (x[1] * y[2] - x[2] * y[1], x[2] * y[0] - x[0] * y[2], x[0] * y[1] - x[1] * y[0])
    planar = math.hypot(x[0], x[1])
    if planar < 1e-8:
        angles = (0, math.atan2(-x[2], planar), math.atan2(-y[0], y[1]))
    else:
        angles = (math.atan2(y[2], z[2]), math.atan2(-x[2], planar), math.atan2(x[1], x[0]))
    return dict(zip("xyz", (round(math.degrees(angle), 7) for angle in angles)))


def place(source, position, yaw=0, size=1, stretch=None, roll=0, pitch=0):
    """Bake the ItemDisplay transform into a catalog cuboid."""
    element = deepcopy(source)
    rotation = element.get("rotation", {})
    original_pivot = rotation.get("origin", (8, 8, 8))
    scales = (size, stretch if stretch is not None else size, size)
    outer = cuboid_rotation({"x": pitch, "y": yaw, "z": roll})
    inner = cuboid_rotation(rotation)

    def transform(vector):
        return rotate_cuboid(tuple(factor * value for factor, value in zip(scales, vector)), outer)

    pivot = transform(tuple((value - 8) / 16 for value in original_pivot))
    moved_pivot = block_units(tuple(value + local for value, local in zip(position, pivot)))
    axes = [transform(rotate_cuboid(axis, inner)) for axis in ((1, 0, 0), (0, 1, 0), (0, 0, 1))]
    lengths = [math.hypot(*axis) for axis in axes]
    for bound in ("from", "to"):
        element[bound] = [round(new + factor * (value - old), 5)
                          for value, old, new, factor in zip(element[bound], original_pivot, moved_pivot, lengths)]
    if rotation or yaw or roll or pitch:
        x = tuple(value / lengths[0] for value in axes[0])
        projection = dot(axes[1], x)
        y = tuple(value - projection * unit for value, unit in zip(axes[1], x))
        y = tuple(value / math.hypot(*y) for value in y)
        element["rotation"] = {"origin": moved_pivot, **angles_from_axes(x, y)}
    return element


def box(x, y, z, width, height, depth, material, *, rotation=None, faces=FACES):
    element = {
        "from": block_units((x, y, z)),
        "to": block_units((x + width, y + height, z + depth)),
        "faces": {face: {"texture": "#" + material, "uv": [0, 0, 16, 16]} for face in faces},
    }
    if rotation:
        origin = block_units((x + width / 2, y + height / 2, z + depth / 2))
        element["rotation"] = {"origin": origin, **rotation}
    return element


def component(key, position, yaw=0, size=1, stretch=None, roll=0, pitch=0):
    return [place(element, position, yaw, size, stretch, roll, pitch) for element in source_model(key)["elements"]]


def tube(start, end, diameter, key="mast_section"):
    dx, dy, dz = (hi - lo for lo, hi in zip(start, end))
    length = math.hypot(dx, dy, dz)
    if length <= 0:
        return []
    middle = tuple((lo + hi) / 2 for lo, hi in zip(start, end))
    roll = math.degrees(math.atan2(-dx, dy))
    pitch = math.degrees(math.atan2(dz, math.hypot(dx, dy)))
    return component(key, middle, size=diameter, stretch=length, roll=roll, pitch=pitch)


def shaft_diameter(diameter, height, y):
    bottom = .24 * diameter
    fraction = max(0, min(1, (y - bottom) / (height - bottom)))
    return diameter * (1 - .31 * fraction)


def mast(x, height, diameter, capped=True):
    hatch_y = min(.72, height * .44)
    hatch_z = shaft_diameter(diameter, height, hatch_y) / 2
    result = component("mast_base", (x, 0, 0), size=diameter)
    result += tube((x, .24 * diameter, 0), (x, height, 0), diameter, "mast_taper")
    result += component("mast_hatch", (x, hatch_y, hatch_z), size=diameter)
    if capped:
        result += component("mast_cap", (x, height, 0), size=diameter * .69)
    return result


def head(kind, position, yaw=0):
    colors = tuple(lamp["color"] for lamp in layouts()["heads"][kind.upper()]["lamps"])
    illuminated = "green" if "green" in colors else "amber"
    assembled = component("head/" + kind, position, yaw)
    for color in colors:
        state = "on" if color == illuminated else "off"
        assembled += component(f"lamp/{kind}_{color}_{state}", position, yaw)
    return assembled


@cache
def layouts():
    return read_json(WORLD_LAYOUT)


def countdown_example():
    x, y, z = layouts()["heads"]["COUNTDOWN"]["counter"]
    # A sample 12 within the countdown window makes the digital head recognizable.
    segments = (
        (-.052, -.071, .013, .142),
        (.003, .059, .082, .013), (.072, .001, .013, .071),
        (.003, -.0065, .082, .013), (.003, -.071, .013, .071), (.003, -.071, .082, .013),
    )
    return [
        {**box(x + dx, y + dy, z, width, height, .001, "reflector", faces=("south",)),
         "shade": False, "light_emission": 15}
        for dx, dy, width, height in segments
    ]


def bracket_heights(kind):
    lamps = layouts()["heads"][kind.upper()]["lamps"]
    spacing = abs(lamps[0]["y"] - lamps[1]["y"]) if len(lamps) > 1 else .385
    return (min(lamp["y"] for lamp in lamps) - spacing / 2 + .118,
            max(lamp["y"] for lamp in lamps) + spacing / 2 - .112)


def post_head(kind, position, height, diameter, yaw=0):
    result = head(kind, position, yaw)
    for mounting_y in bracket_heights(kind):
        y = position[1] + mounting_y
        result += component("mast_clamp", (0, y, 0), size=shaft_diameter(diameter, height, y))
    return result


def pedestrian_button(yaw=0):
    materials = {"housing": "powder", "trim": "trim_dark", "metal": "steel", "label": "reflector"}
    return [place(box(*part[:6], materials[part[6]]), (0, 0, 0), yaw)
            for part in layouts()["button"]]


def overhead(gantry, include_heads=True):
    height, span = 6, 9.3
    if gantry:
        shaft_height, shaft_width = height + .19, .34
        band_width = shaft_diameter(shaft_width, shaft_height, height)
        model = mast(0, shaft_height, shaft_width) + mast(span, shaft_height, shaft_width)
        model += tube((0, height, 0), (span, height, 0), .236)
        model += component("mast_clamp", (0, height, 0), size=band_width)
        model += component("mast_clamp", (span, height, 0), size=band_width)
    else:
        elbow = min(1.28, span * .42, height * .34)
        beam_width = .19 * elbow
        model = mast(0, height - elbow, .24 * elbow / .69, capped=False)
        model += component("mast_elbow", (0, height - elbow, 0), size=elbow)
        model += tube((elbow, height, 0), (span, height, 0), beam_width, "mast_arm")
        model += component("mast_cap", (span, height, 0), size=beam_width * .60, roll=-90)
    if not include_heads:
        return model
    for x in (3.18, 6.48):
        clamp_width = .236 if gantry else beam_width * (1 - .4 * (x - elbow) / (span - elbow))
        head_position = (x, height - .66, .31)
        lower_y, upper_y = bracket_heights("vehicle")
        lower_boss = (x, head_position[1] + lower_y, head_position[2] - .374)
        upper_boss = (x, head_position[1] + upper_y, head_position[2] - .374)
        model += component("mast_clamp", (x, height, 0), size=clamp_width, roll=-90)
        model += tube((x, height, 0), upper_boss, .067)
        model += tube(upper_boss, lower_boss, .052)
        model += head("vehicle", head_position)
    return model


def catalog():
    road_height, crossing_height, post_width = 4.95, 3.25, .192
    road = mast(0, road_height, post_width) + post_head("vehicle", (0, 3.93, .38), road_height, post_width)
    wall = component("wall_bracket", (0, 3, -.43), stretch=1.25) + head("vehicle", (0, 3, .38))
    for height in bracket_heights("vehicle"):
        wall += tube((0, 3 + max(-.44, min(height, .44)), -.397), (0, 3 + height, .38 - .374), .060)
    return {
        "street": road,
        "corner": road + post_head("pedestrian", (.38, 2.57, 0), road_height, post_width, 90) + pedestrian_button(90),
        "crosswalk": mast(0, crossing_height, post_width)
        + post_head("countdown", (0, 2.57, .38), crossing_height, post_width) + pedestrian_button(),
        "mast": overhead(False),
        "gantry": overhead(True),
        "wall": wall,
        "cabinet": component("cabinet", (0, 0, 0)),
    }


def cuboid_corners(element):
    rotation = element.get("rotation", {})
    origin = rotation.get("origin", (8, 8, 8))
    angles = cuboid_rotation(rotation)
    for point in product(*zip(element["from"], element["to"])):
        rotated = rotate_cuboid(tuple(value - center for value, center in zip(point, origin)), angles)
        yield tuple(value + center for value, center in zip(rotated, origin))


def fit_elements(elements, cameras, pitch):
    """Fit the actual rotated geometry and keep its projected center fixed in the selection screen."""
    corners = [point for element in elements for point in cuboid_corners(element)]
    middle = tuple((min(values) + max(values)) / 2 for values in zip(*corners))
    offsets = []
    widest = 0
    for azimuth in cameras:
        # ItemTransform.gui uses an XYZ matrix, applied Y then X for these camera angles.
        view = [rotate_x(rotate_y(tuple(value - center for value, center in zip(point, middle)),
                                  math.radians(azimuth)), math.radians(pitch)) for point in corners]
        x, y, _ = zip(*view)
        widest = max(widest, max(x) - min(x), max(y) - min(y))
        offsets.append(((min(x) + max(x)) / 2, (min(y) + max(y)) / 2))
    scale = (WIDGET_SIZE - 6) / GUI_SCALE / widest

    def fit(point):
        return [round(8 + (value - center) * scale, 5) for value, center in zip(point, middle)]

    fitted = []
    for source in elements:
        element = deepcopy(source)
        element["from"] = fit(element["from"])
        element["to"] = fit(element["to"])
        if "rotation" in element:
            element["rotation"]["origin"] = fit(element["rotation"]["origin"])
        fitted.append(element)
    return fitted, [(x * scale * GUI_SCALE, y * scale * GUI_SCALE) for x, y in offsets]


def publish_palette(name, preview, elements, azimuth, pitch):
    projected = [rotate_x(rotate_y(tuple(value - 8 for value in corner), math.radians(azimuth)),
                          math.radians(pitch))
                 for element in elements for corner in cuboid_corners(element)]
    x, y, _ = zip(*projected)
    scale = round(PALETTE_FIT / max(max(x) - min(x), max(y) - min(y)), 5)
    center_x = (min(x) + max(x)) / 2
    center_y = (min(y) + max(y)) / 2
    write_json(PALETTE_MODELS / (name + ".json"), {
        "parent": "traffic_lights:item/preview/" + preview,
        "display": {"gui": {
            "rotation": [pitch, azimuth, 0],
            "translation": [round(-center_x * scale, 5), round(-center_y * scale, 5), 0],
            "scale": [scale] * 3,
        }},
    })
    write_json(PALETTE_ITEMS / (name + ".json"), {
        "model": {"type": "minecraft:model", "model": "traffic_lights:item/palette/" + name},
    })


def publish_preview(name, model, cameras, pitch):
    center_offset = (WIDGET_SIZE - 16) / 2
    textures = {face["texture"][1:] for element in model for face in element["faces"].values()}
    texture_ids = {key: "traffic_lights:item/world/" + key for key in sorted(textures)}
    fitted, offsets = fit_elements(model, cameras, pitch)
    write_json(PREVIEW_MODELS / (name + ".json"), {
        "textures": {**texture_ids, "particle": texture_ids[next(iter(texture_ids))]},
        "elements": fitted,
        "gui_light": "front",
    })
    for index, (azimuth, (offset_x, offset_y)) in enumerate(zip(cameras, offsets)):
        key = f"{name}_{index}"
        write_json(PREVIEW_MODELS / (key + ".json"), {
            "parent": "traffic_lights:item/preview/" + name,
            "display": {"gui": {
                "rotation": [pitch, azimuth, 0],
                "translation": [round(center_offset - offset_x, 5), round(-center_offset - offset_y, 5), 0],
                "scale": [GUI_SCALE] * 3,
            }},
        })
        write_json(PREVIEW_ITEMS / (key + ".json"), {
            "model": {"type": "minecraft:model", "model": "traffic_lights:item/preview/" + key},
            "oversized_in_gui": True,
        })
    publish_palette(name, name + "_0", fitted, cameras[0], pitch)


def publish_held_supports():
    supports = {
        "post": mast(0, 4.95, .192),
        "mast": overhead(False, include_heads=False),
        "portal": overhead(True, include_heads=False),
        "wall": component("wall_bracket", (0, 0, 0), stretch=1.25),
    }
    for support, model in supports.items():
        key = "support/" + support
        fitted, _ = fit_elements(model, CAMERAS, CAMERA_PITCH)
        textures = {face["texture"][1:] for element in model for face in element["faces"].values()}
        texture_ids = {name: "traffic_lights:item/world/" + name for name in sorted(textures)}
        write_json(PREVIEW_MODELS / (key + ".json"), {
            "textures": {**texture_ids, "particle": texture_ids[next(iter(texture_ids))]},
            "elements": fitted,
            "gui_light": "front",
            "display": {
                "gui": {"rotation": [16, 30, 0]},
                "firstperson_righthand": {"rotation": [8, 25, -8], "translation": [0, 1, 0], "scale": [.9] * 3},
                "thirdperson_righthand": {"rotation": [4, 20, -5], "scale": [.65] * 3},
            },
        })
        write_json(PREVIEW_ITEMS / (key + ".json"), {
            "model": {"type": "minecraft:model", "model": "traffic_lights:item/preview/" + key},
        })
        publish_palette(key, key, fitted, CAMERAS[0], CAMERA_PITCH)


def main():
    publish_held_supports()
    for name, model in catalog().items():
        publish_preview(name, model, CAMERAS, CAMERA_PITCH)
    for kind in layouts()["heads"]:
        model = head(kind.lower(), (0, 0, 0))
        if kind == "COUNTDOWN":
            model += countdown_example()
        publish_preview("head/" + kind.lower(), model, HEAD_CAMERAS, HEAD_PITCH)


if __name__ == "__main__":
    main()
