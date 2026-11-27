"""Generate the Traffic Lights world models from the server's signal-head layout.

Run from the root with Python 3 and Pillow. The generated pack ships in the
plugin and is not generated on the Minecraft server.
"""

import json
import math
import random
from functools import cache
from pathlib import Path

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resource-pack/assets/traffic_lights"
LAYOUT = json.loads((ROOT / "src/main/resources/models/traffic.json").read_text(encoding="utf-8"))
TEXTURES = ASSETS / "textures/item/world"

FACES = ("north", "south", "west", "east", "down", "up")
LED = {
    "red": ((58, 9, 13), (243, 44, 54), (255, 202, 181)),
    "amber": ((61, 30, 5), (255, 169, 24), (255, 238, 176)),
    "green": ((6, 49, 30), (35, 235, 126), (186, 255, 218)),
}


def save_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, separators=(",", ":")) + "\n", encoding="utf-8")


def save_texture(name, image):
    path = TEXTURES / (name + ".png")
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)


def paint_metal(name, color, grain, brush=0):
    rng = random.Random("traffic lights " + name)
    texture = Image.new("RGB", (64, 64))
    pixels = texture.load()
    streaks = [rng.uniform(-brush, brush) for _ in range(64)]
    for y in range(64):
        for x in range(64):
            noise = rng.uniform(-grain, grain) + streaks[x]
            pixels[x, y] = tuple(max(0, min(255, round(channel + noise))) for channel in color)
    save_texture(name, texture)


def case_face():
    image = Image.new("RGB", (128, 128))
    pixels = image.load()
    for y in range(128):
        for x in range(128):
            # A broad highlight follows the molded cover without a painted border.
            light = 7 * math.exp(-((y - 21) / 25) ** 2 - ((x - 43) / 62) ** 2)
            pixels[x, y] = tuple(round(c + light) for c in (40, 46, 52))
    draw = ImageDraw.Draw(image)
    for x, y in ((17, 17), (110, 17), (17, 110), (110, 110)):
        draw.ellipse((x-4, y-4, x+4, y+4), fill=(24, 29, 34))
        draw.ellipse((x-2, y-2, x+2, y+2), fill=(95, 103, 107))
        draw.line((x-1, y+1, x+1, y-1), fill=(47, 55, 61))
    save_texture("module_face", image)


def shape_mask(symbol):
    size = 128
    image = Image.new("L", (size, size))
    draw = ImageDraw.Draw(image)
    arrow = ((21, 53), (70, 53), (70, 39), (103, 64), (70, 89), (70, 75), (21, 75))
    if symbol in ("→", "←", "↑"):
        draw.polygon(arrow, fill=255)
        return image if symbol == "→" else image.rotate(180 if symbol == "←" else 90)
    if symbol == "🚶":
        draw.ellipse((60, 25, 75, 40), fill=255)
        draw.line(((61, 47), (53, 65), (69, 75), (80, 94)), fill=255, width=9, joint="curve")
        draw.line(((56, 64), (49, 81), (36, 96)), fill=255, width=9, joint="curve")
        draw.line(((61, 47), (76, 58), (87, 56)), fill=255, width=7, joint="curve")
        draw.line(((61, 47), (46, 54), (38, 69)), fill=255, width=7, joint="curve")
    elif symbol == "✋":
        draw.rounded_rectangle((49, 50, 84, 93), radius=8, fill=255)
        for x, y in ((50, 35), (59, 28), (68, 32), (77, 40)):
            draw.rounded_rectangle((x, y, x+7, 72), radius=3, fill=255)
        draw.line(((52, 77), (40, 62), (37, 65), (50, 86)), fill=255, width=7, joint="curve")
    elif symbol == "🚲":
        draw.ellipse((24, 59, 52, 87), outline=255, width=4)
        draw.ellipse((76, 59, 104, 87), outline=255, width=4)
        draw.line(((38, 73), (53, 48), (82, 53), (65, 74), (38, 73)), fill=255, width=4)
        draw.line(((90, 73), (79, 44), (87, 42)), fill=255, width=4)
        draw.line(((60, 75), (49, 47), (45, 47), (57, 47)), fill=255, width=4)
    elif symbol == "━":
        draw.rounded_rectangle((29, 56, 99, 72), radius=4, fill=255)
    elif symbol == "┃":
        draw.rounded_rectangle((56, 29, 72, 99), radius=4, fill=255)
    elif symbol == "●":
        draw.ellipse((49, 49, 79, 79), fill=255)
    else:
        draw.ellipse((8, 8, 119, 119), fill=255)
    return image


def optics(name, color=None, symbol=None, rectangular=False):
    size = 128
    image = Image.new("RGBA", (size, size), (18, 21, 26, 0))
    alpha = Image.new("L", image.size)
    edge = ImageDraw.Draw(alpha)
    if rectangular:
        edge.rounded_rectangle((1, 1, 126, 126), radius=14, fill=255)
    else:
        edge.ellipse((1, 1, 126, 126), fill=255)
    bulb = shape_mask(symbol) if color and symbol else None
    lens_mask = alpha.load()
    bulb_mask = bulb.load() if bulb else None
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            opacity = lens_mask[x, y]
            if not opacity:
                continue
            radial = min(1, math.hypot(x - 63.5, y - 63.5) / 63.5)
            sky = 30 * math.exp(-((y - 32 + .19 * (x - 49)) / 11) ** 2 - ((x - 40) / 43) ** 2)
            glass = 16 + (1 - radial) * 13 + sky * (1 - radial * .74)
            rgb = (glass * .78, glass * .94, glass * 1.08)
            if color and (bulb_mask is None or bulb_mask[x, y]):
                _, main, high = LED[color]
                center = math.exp(-((x - 48) / 46) ** 2 - ((y - 41) / 43) ** 2)
                shoulder = .93 + .07 * (1 - radial)
                rgb = tuple(m * shoulder + (h - m) * center * .24 for m, h in zip(main, high))
            pixels[x, y] = tuple(int(max(0, min(255, v))) for v in rgb) + (opacity,)
    save_texture(name, image)


def block_coords(values):
    return [round(8 + 16 * value, 4) for value in values]


def box(x, y, z, w, h, d, texture, *, rotation=None, surfaces=None):
    faces = {name: {"texture": "#" + key, "uv": [0, 0, 16, 16]}
             for name, key in (surfaces or dict.fromkeys(FACES, texture)).items()}
    element = {
        "from": block_coords((x, y, z)),
        "to": block_coords((x+w, y+h, z+d)),
        "faces": faces,
    }
    if rotation:
        element["rotation"] = {"origin": block_coords((x + w/2, y + h/2, z + d/2)), **rotation}
    return element


def publish_item(key, elements):
    textures = {face["texture"][1:] for element in elements for face in element["faces"].values()}
    model = {
        "textures": {name: "traffic_lights:item/world/" + name for name in sorted(textures)},
        "elements": elements,
    }
    save_json(ASSETS / "models/item/world" / (key + ".json"), model)
    save_json(ASSETS / "items/world" / (key + ".json"),
              {"model": {"type": "minecraft:model", "model": "traffic_lights:item/world/" + key}})


def molded_panel(x, y, z, width, height, depth, radius, texture):
    """Extruded rounded rectangle for the rear spine and instrument window."""
    radius = min(radius, width / 2, height / 2)
    half_w, half_h = width / 2, height / 2
    steps = 4
    bottom = [-half_h + radius * i / steps for i in range(steps + 1)]
    edges = [*bottom, *[-edge for edge in reversed(bottom)]]
    slices = []
    for a, b in zip(edges, edges[1:]):
        if b - a < .0001:
            continue
        corner_y = max(0, abs((a + b) / 2) - half_h + radius)
        inset = radius - math.sqrt(max(0, radius**2 - corner_y**2))
        slices.append(box(x - half_w + inset, y + a, z, width - 2 * inset, b - a, depth, texture))
    return slices


def visor_strip(a, b, z, depth, thickness, material):
    width = math.dist(a, b) + .0008
    x, y = (a[0] + b[0]) / 2, (a[1] + b[1]) / 2
    angle = math.degrees(math.atan2(b[1] - a[1], b[0] - a[0]))
    return box(x - width / 2, y - thickness / 2, z, width, thickness, depth,
               material, rotation={"z": angle})


@cache
def housing_face(width, height, radius, texture):
    size = 128
    dimensions = "_".join(str(round(value * 1000)) for value in (width, height, radius))
    name = "housing/" + dimensions + "_" + texture
    # Trace the same rounded perimeter used by the side walls.
    with Image.open(TEXTURES / (texture + ".png")) as source:
        image = source.convert("RGBA").resize((size, size), Image.Resampling.BILINEAR)
    alpha = Image.new("L", (size, size))
    pixels = alpha.load()
    for y in range(size):
        for x in range(size):
            px = abs((x + .5) / size - .5) * width
            py = abs((y + .5) / size - .5) * height
            dx = max(0, px - width / 2 + radius)
            dy = max(0, py - height / 2 + radius)
            pixels[x, y] = 255 if math.hypot(dx, dy) <= radius else 0
    image.putalpha(alpha)
    save_texture(name, image)
    return name


def rounded_housing(x, y, z, width, height, depth, radius, front="module_face"):
    """One rounded shell with a continuously curved side and fitted face covers."""
    half_w, half_h = width / 2, height / 2
    corners = [(half_w - radius, half_h - radius, 0), (-half_w + radius, half_h - radius, 90),
               (-half_w + radius, -half_h + radius, 180), (half_w - radius, -half_h + radius, 270)]
    points = []
    for ox, oy, start in corners:
        for index in range(9):
            angle = math.radians(start + index * 11.25)
            points.append((x + ox + radius * math.cos(angle), y + oy + radius * math.sin(angle)))
    shell = [visor_strip(a, b, z + .0008, depth - .002, .007, "powder")
             for a, b in zip(points, points[1:] + points[:1])]
    # Only the cap faces use alpha so side walls stay opaque at grazing angles.
    face = housing_face(width, height, radius, front)
    back = housing_face(width, height, radius, "powder")
    shell.append(box(x - half_w, y - half_h, z, width, height, depth, face,
                     surfaces={"south": face, "north": back}))
    return shell


def shade_hood(elements, x, y, radius, rectangular):
    """A thin molded scoop that projects furthest above the optic."""
    if rectangular:
        edge = radius + .012
        rounding = .044
        points = [(x + edge, y - radius * .77)]
        for i in range(9):
            angle = math.pi * i / 16
            points.append((x + edge - rounding + rounding * math.cos(angle),
                           y + edge - rounding + rounding * math.sin(angle)))
        for i in range(9):
            angle = math.pi / 2 + math.pi * i / 16
            points.append((x - edge + rounding + rounding * math.cos(angle),
                           y + edge - rounding + rounding * math.sin(angle)))
        points.append((x - edge, y - radius * .77))
        length = .171
    else:
        angle_start, angle_end, segments = -19, 199, 36
        ring = radius + .012
        points = [(x + ring * math.cos(angle), y + ring * math.sin(angle))
                  for angle in (math.radians(angle_start + i * (angle_end - angle_start) / segments)
                                for i in range(segments + 1))]
        length = .224
    for a, b in zip(points, points[1:]):
        lift = max(0, min(1, ((a[1] + b[1]) / 2 - y) / radius))
        depth = .072 + (length - .072) * lift**1.05
        elements.append(visor_strip(a, b, .179, depth, .011, "visor"))


def seat_optic(elements, x, y, radius, rectangular):
    if rectangular:
        half = radius + .006
        for dx in (-half, half - .006):
            elements.append(box(x + dx, y - half, .176, .006, 2 * half, .019, "rubber"))
        for dy in (-half, half - .006):
            elements.append(box(x - half + .006, y + dy, .176, 2 * half - .012, .006, .019, "rubber"))
        return
    for index in range(28):
        a, b = (math.tau * (index + offset) / 28 for offset in (0, 1))
        radius_ring = radius + .002
        points = [(x + radius_ring * math.cos(angle), y + radius_ring * math.sin(angle)) for angle in (a, b)]
        elements.append(visor_strip(*points, .177, .021, .007, "rubber"))


def head_assets(kind, data):
    key = kind.lower()
    lamps = data["lamps"]
    pedestrian = kind in ("PEDESTRIAN", "COUNTDOWN")
    slim = kind == "BICYCLE"
    rectangular = kind in ("COUNTDOWN", "TRANSIT")
    radius = .139 if pedestrian else .124 if slim else .153
    half_w = .316 if kind == "COUNTDOWN" else .178 if slim else .193
    spacing = abs(lamps[0]["y"] - lamps[1]["y"]) if len(lamps) > 1 else .385
    low_y = min(lamp["y"] for lamp in lamps) - spacing*.5
    high_y = max(lamp["y"] for lamp in lamps) + spacing*.5
    height = high_y - low_y
    elements = molded_panel(0, (high_y + low_y) / 2, -.181, 2 * half_w - .047,
                            height - .069, .104, .047, "trim_dark")
    for y in (low_y+.08, high_y-.15):
        # Two mechanical collars preserve mounting at the original survey anchor.
        elements.extend([box(-.070, y, -.368, .140, .076, .201, "steel"),
                         box(-.101, y-.026, -.396, .202, .132, .057, "steel_dark")])
    for lamp in lamps:
        x, y = lamp["x"], lamp["y"]
        module_w = .333 if kind == "COUNTDOWN" else 2 * half_w
        module_h = spacing - .015
        # Individual rounded modules are mounted on one narrow rear spine.
        elements.extend(rounded_housing(x, y, -.124, module_w, module_h, .300, .050 if rectangular else .056))
        seat_optic(elements, x, y, radius, rectangular)
        shade_hood(elements, x, y, radius, rectangular)
        kind_color = key + "_" + lamp["color"]
        off_texture = "optics/off_panel" if rectangular else "optics/off_round"
        on_texture = "optics/" + kind_color
        optics(on_texture, lamp["color"], lamp.get("glyph"), rectangular)
        for state, texture in (("off", off_texture), ("on", on_texture)):
            # Only the south face carries the alpha-cut lens. The housing masks its back.
            lens = box(x-radius, y-radius, .183, 2*radius, 2*radius, .009, texture,
                       surfaces={"south": texture})
            if state == "on":
                lens["shade"] = False
                lens["light_emission"] = 15
            publish_item("lamp/" + kind_color + "_" + state, [lens])
    if kind == "COUNTDOWN":
        elements.extend(rounded_housing(.182, 0, -.095, .260, .646, .288, .045, "trim_dark"))
        elements.extend(molded_panel(.182, 0, .193, .222, .548, .015, .030, "display_window"))
    publish_item("head/" + key, elements)


def cabinet_shell(half_width, y, half_depth, height, radius, skin, faces):
    # Two inset boxes supply the flat walls. Small tangential panels close the
    # corners without extending a square bounding-box corner through the bevel.
    inner_width, inner_depth = half_width - radius, half_depth - radius
    walls = [
        box(-inner_width, y, -half_depth, 2 * inner_width, height, 2 * half_depth, skin,
            surfaces={"south": faces["south"], "north": faces["north"], "up": skin, "down": skin}),
        box(-half_width, y, -inner_depth, 2 * half_width, height, 2 * inner_depth, skin,
            surfaces={"east": faces["east"], "west": faces["west"], "up": skin, "down": skin}),
    ]
    segments = 5
    step = (math.pi / 2) / segments
    chord = 2 * radius * math.tan(step / 2) + .0006
    thickness = .006
    for quadrant, (side_x, side_z) in enumerate(((1, 1), (1, -1), (-1, -1), (-1, 1))):
        for segment in range(segments):
            angle = (quadrant * segments + segment + .5) * step
            x = side_x * inner_width + (radius - thickness / 2) * math.sin(angle)
            z = side_z * inner_depth + (radius - thickness / 2) * math.cos(angle)
            walls.append(box(x - chord / 2, y, z - thickness / 2, chord, height, thickness, skin,
                             rotation={"y": math.degrees(angle)}, surfaces={"south": skin}))
    return walls


def cabinet_asset():
    # The projected surfaces are baked from the supplied electrical street box
    # mesh. The shell follows its envelope in blocks, with +Z at the service door.
    paint_metal("cabinet_enamel", (118, 136, 146), 2, 1)
    paint_metal("cabinet_zinc", (151, 151, 142), 4, 1)
    paint_metal("cabinet_latch", (90, 94, 89), 3, 2)
    elements = cabinet_shell(.265, 0, .201, .181, .011, "cabinet_zinc", {
        "south": "cabinet_plinth_front", "north": "cabinet_plinth_back", "east": "cabinet_plinth_east",
        "west": "cabinet_plinth_west",
    })
    elements += cabinet_shell(.289, .176, .221, 1.075, .014, "cabinet_enamel", {
        "south": "cabinet_enamel", "north": "cabinet_rear", "east": "cabinet_side_east", "west": "cabinet_side_west",
    })
    elements += [
        box(-.276, .183, .220, .552, 1.062, .006, "rubber"),
        box(-.273, .189, .225, .546, 1.054, .009, "cabinet_enamel",
            surfaces={**dict.fromkeys(FACES, "cabinet_enamel"), "south": "cabinet_service"}),
        # A folded lid with a shallow ridge is visible in profile. The cap
        # leaves meet at z=0; their lip projects past the sides and gasket.
        box(-.286, 1.245, -.220, .572, .021, .440, "cabinet_latch"),
        box(-.272, 1.263, -.141, .544, .032, .282, "cabinet_enamel"),
        box(-.306, 1.279, -.257, .612, .023, .259, "cabinet_enamel",
            rotation={"x": -9}, surfaces={**dict.fromkeys(FACES, "cabinet_enamel"), "up": "cabinet_lid_rear"}),
        box(-.306, 1.279, -.002, .612, .023, .259, "cabinet_enamel",
            rotation={"x": 9}, surfaces={**dict.fromkeys(FACES, "cabinet_enamel"), "up": "cabinet_lid_front"}),
        # Sleek stamped latch with a projecting grip, kept within the door profile.
        box(-.225, .675, .233, .051, .071, .014, "cabinet_latch"),
        box(-.207, .619, .246, .018, .108, .016, "cabinet_latch",
            rotation={"x": -5}),
    ]
    publish_item("cabinet", elements)


def zinc_texture():
    """Tile galvanized spangle and a broad reflection around the tube, without face stripes."""
    size, cells = 128, 16
    rng = random.Random("Traffic Lights hot-dip zinc")
    seeds = [[(rng.uniform(.15, .85), rng.uniform(.15, .85), rng.uniform(-7, 7))
              for _ in range(cells)] for _ in range(cells)]
    image = Image.new("RGB", (size, size))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            u, v = x * cells / size, y * cells / size
            closest = min(
                ((u - cx - seeds[cy % cells][cx % cells][0]) ** 2
                 + (v - cy - seeds[cy % cells][cx % cells][1]) ** 2,
                 seeds[cy % cells][cx % cells][2])
                for cy in range(int(v) - 1, int(v) + 2)
                for cx in range(int(u) - 1, int(u) + 2)
            )
            angle = math.tau * x / size
            reflection = 14 * math.cos(angle - .65) + 4 * math.cos(2 * angle - 1.2)
            roll_marks = 2 * math.sin(5 * angle) + 1.4 * math.sin(13 * angle + .6)
            noise = reflection + roll_marks + closest[1] + rng.uniform(-2.5, 2.5)
            pixels[x, y] = tuple(round(value + noise) for value in (165, 172, 175))
    save_texture("mast", image)
    return image


def tapered_zinc_texture(name, zinc, top_ratio, sides):
    """Trim each straight facet to a trapezoid while keeping its reflection continuous."""
    tile_width, height = 32, 256
    image = Image.new("RGBA", (sides * tile_width, height))
    source, target = zinc.load(), image.load()
    for y in range(height):
        ratio = top_ratio + (1 - top_ratio) * (y + .5) / height
        half_width = tile_width * ratio / 2
        source_y = y * zinc.height // height
        for side in range(sides):
            for x in range(tile_width):
                distance = x + .5 - tile_width / 2
                u = min(1, max(0, .5 + distance / (2 * half_width)))
                source_x = min(zinc.width - 1, int((side + u) * zinc.width / sides))
                # Extend edge colors under the alpha to prevent dark fringes in the atlas.
                alpha = round(255 * min(1, max(0, half_width + 1 - abs(distance))))
                target[side * tile_width + x, y] = source[source_x, source_y] + (alpha,)
    save_texture(name, image)


def support_assets(zinc):
    """Galvanized steel shaft, preformed bend and separate mounting hardware."""
    sides = 24
    half_step = math.pi / sides

    def skin(center, width, height, rotation, texture, uv=None):
        x, y, z = center
        # The rendered surface and the rotation pivot use the same plane.
        element = box(x - width / 2, y - height / 2, z - .0005, width, height, .0005, texture,
                      rotation=rotation, surfaces={"south": texture})
        if uv is not None:
            element["rotation"]["origin"] = block_coords(center)
            element["faces"]["south"]["uv"] = uv
            element["shade"] = False
        return element

    def zinc_uv(side, step, steps):
        # Keep one strip of the continuous reflection across every ring of facets.
        return [round(value, 5) for value in (16 * side / sides, 16 * (1 - (step + 1) / steps),
                                              16 * (side + 1) / sides, 16 * (1 - step / steps))]

    def disk(x, y, z, radius, up, texture, segments=12):
        for index in range(segments):
            offset = -radius + (index + .5) * 2 * radius / segments
            half_width = math.sqrt(radius * radius - offset * offset)
            yield box(x - half_width, y - .0004, z + offset - radius / segments,
                      2 * half_width, .0008, 2 * radius / segments,
                      texture, surfaces={"up" if up else "down": texture})

    def ring(x, y, z, radius, height, texture, count=16, seal=False):
        apothem = radius * math.cos(math.pi / count)
        chord = 2 * radius * math.sin(math.pi / count)
        parts = []
        for side in range(count):
            azimuth = side * math.tau / count
            parts.append(skin((x + apothem * math.sin(azimuth), y + height / 2, z + apothem * math.cos(azimuth)),
                              chord + .0002, height, {"y": math.degrees(azimuth)}, texture))
        if seal:
            parts.extend(disk(x, y + height, z, apothem if count == 6 else radius, True, texture, min(12, count)))
        return parts

    def plate(width, bevel, y, height, texture):
        radius = width / 2
        flat = radius - bevel
        vertices = ((-flat, radius), (flat, radius), (radius, flat), (radius, -flat),
                    (flat, -radius), (-flat, -radius), (-radius, -flat), (-radius, flat))
        parts = []
        for (x1, z1), (x2, z2) in zip(vertices, (*vertices[1:], vertices[0])):
            yaw = math.degrees(math.atan2(z1 - z2, x2 - x1))
            edge_width = math.hypot(x2 - x1, z2 - z1)
            # Split the long sides so their pre-rotation X limits fit the item-model box.
            for offset in (.25, .75):
                center = (x1 + (x2 - x1) * offset, y + height / 2, z1 + (z2 - z1) * offset)
                parts.append(skin(center, edge_width / 2, height, {"y": yaw}, texture))
        parts.append(box(-radius, y, -flat, width, height, 2 * flat, texture, surfaces={"up": texture, "down": texture}))
        for side in (-1, 1):
            for segment in range(4):
                inset = (segment + .5) * bevel / 4
                z = side * (flat + inset) - bevel / 8
                parts.append(box(-radius + inset, y, z, width - 2 * inset, height, bevel / 4,
                                 texture, surfaces={"up": texture, "down": texture}))
        return parts

    def tapered_section(texture, top_radius):
        pieces = []
        slope = (top_radius - .5) * math.cos(half_step)
        pitch = math.degrees(math.atan(slope))
        apothem = (.5 + top_radius) / 2 * math.cos(half_step)
        for side in range(sides):
            azimuth = side * math.tau / sides
            rotation = {"x": pitch, "y": math.degrees(azimuth)}
            uv = zinc_uv(side, 0, 1)
            width = math.sin(half_step) + .0002
            length = math.hypot(1, slope) + .0003
            if top_radius < .5:
                # Opaque laps seal the masked facet joints and stay inside the tapered silhouette.
                inner = apothem - .012
                pieces.append(skin((inner * math.sin(azimuth), 0, inner * math.cos(azimuth)),
                                   width, length, rotation, "mast", uv))
            pieces.append(skin((apothem * math.sin(azimuth), 0, apothem * math.cos(azimuth)),
                               width, length, rotation, texture, uv))
        return pieces + list(disk(0, -.5, 0, .5, False, "mast_edge")) + list(disk(0, .5, 0, top_radius, True, "mast_edge"))

    publish_item("mast_section", tapered_section("mast", .5))
    for key, top_ratio in (("mast_taper", .69), ("mast_arm", .60)):
        texture = key + "_skin"
        tapered_zinc_texture(texture, zinc, top_ratio, sides)
        publish_item(key, tapered_section(texture, .5 * top_ratio))

    elbow = []
    steps = 32
    half_segment = math.pi / (4 * steps)
    for step in range(steps):
        t = (step + .5) / steps
        angle = t * math.pi / 2
        pipe_radius = .12 - .025 * t
        for side in range(sides):
            azimuth = side * math.tau / sides
            radial = pipe_radius * math.cos(half_step)
            sweep_radius = 1 - radial * math.sin(azimuth)
            elbow.append(skin((1 - sweep_radius * math.cos(angle), sweep_radius * math.sin(angle),
                               radial * math.cos(azimuth)),
                              2 * pipe_radius * math.sin(half_step) + .0008,
                              2 * sweep_radius * math.tan(half_segment) + .0009,
                              {"y": math.degrees(azimuth), "z": -math.degrees(angle)}, "mast", zinc_uv(side, step, steps)))
    publish_item("mast_elbow", elbow)

    base = plate(1.68, .12, 0, .10, "mast_concrete")
    base += plate(1.51, .13, .10, .08, "mast_edge")
    base += plate(1.49, .13, .18, .048, "mast_hardware")
    base += ring(0, .228, 0, .555, .105, "mast_edge") + ring(0, .333, 0, .520, .105, "mast_hardware", seal=True)
    for x in (-.52, .52):
        for z in (-.52, .52):
            base += ring(x, .228, z, .103, .027, "mast_edge", count=10, seal=True)
            base += ring(x, .255, z, .078, .082, "mast_hardware", count=6, seal=True)
            base += ring(x, .337, z, .039, .033, "mast_edge", count=8, seal=True)
    publish_item("mast_base", base)

    hatch = molded_panel(0, 0, -.048, .48, .86, .064, .15, "mast_edge")
    hatch += molded_panel(0, 0, .016, .411, .782, .026, .115, "mast_hardware")
    for y in (-.289, .289):
        hatch += molded_panel(0, y, .042, .064, .064, .013, .032, "mast_edge")
        hatch.append(box(-.018, y - .0035, .054, .036, .007, .003, "mast_bolts"))
    publish_item("mast_hatch", hatch)

    cap = ring(0, -.038, 0, .518, .079, "mast_edge")
    cap += ring(0, .041, 0, .528, .069, "mast_hardware")
    cap += ring(0, .110, 0, .492, .036, "mast_hardware", seal=True)
    publish_item("mast_cap", cap)

    clamp = ring(0, -.153, 0, .555, .306, "mast_hardware", count=18)
    clamp += ring(0, -.164, 0, .569, .022, "mast_edge", count=18)
    clamp += ring(0, .142, 0, .569, .022, "mast_edge", count=18)
    for x in (-.182, .182):
        clamp += molded_panel(x, 0, .432, .242, .30, .126, .045, "mast_hardware")
        clamp += molded_panel(x, 0, .558, .121, .121, .043, .025, "mast_bolts")
    clamp.append(box(-.012, -.133, .545, .024, .266, .023, "mast_edge"))
    publish_item("mast_clamp", clamp)

    wall = molded_panel(0, 0, 0, .260, .800, .034, .027, "mast_edge")
    wall += molded_panel(0, 0, .034, .242, .776, .011, .022, "mast_hardware")
    for x in (-.080, .080):
        for y in (-.326, .326):
            wall += molded_panel(x, y, .045, .033, .033, .014, .011, "mast_bolts")
    publish_item("wall_bracket", wall)


def catalog_assets():
    """Use the placed models in the inventory and the placement review."""
    world = ASSETS / "models/item/world"
    for icon, keys in (
        ("cabinet", ["cabinet"]),
        ("signal", ["head/vehicle", "lamp/vehicle_red_off", "lamp/vehicle_amber_off", "lamp/vehicle_green_on"]),
    ):
        elements, textures = [], {}
        for key in keys:
            source = json.loads((world / (key + ".json")).read_text(encoding="utf-8"))
            textures.update(source["textures"])
            elements.extend(source["elements"])
        low = [min(element["from"][axis] for element in elements) for axis in range(3)]
        high = [max(element["to"][axis] for element in elements) for axis in range(3)]
        center = [(a + b) / 2 for a, b in zip(low, high)]
        scale = 13 / max(b - a for a, b in zip(low, high))

        def fit(point):
            return [round(8 + (value - c) * scale, 4) for value, c in zip(point, center)]

        for element in elements:
            element["from"] = fit(element["from"])
            element["to"] = fit(element["to"])
            if "rotation" in element:
                element["rotation"]["origin"] = fit(element["rotation"]["origin"])
        save_json(ASSETS / "models/item" / (icon + ".json"), {
            "textures": textures,
            "elements": elements,
            "gui_light": "front",
            "display": {"gui": {"rotation": [15, 143, 0], "scale": [.99, .99, .99]}},
        })


def lod_assets():
    """Simplified 3D assemblies and combined signal states for distant displays."""
    sides = 6
    half_step = math.pi / sides

    def skin(center, width, length, rotation, texture, uv=None):
        x, y, z = center
        surface = box(x - width / 2, y - length / 2, z - .0005, width, length, .0005, texture,
                      rotation=rotation, surfaces={"south": texture})
        surface["rotation"]["origin"] = block_coords(center)
        if uv is not None:
            surface["faces"]["south"]["uv"] = uv
        surface["shade"] = False
        return surface

    for kind, data in LAYOUT["heads"].items():
        key = kind.lower()
        shell = lod_head(kind, data)
        optics_by_lamp = []
        for lamp in data["lamps"]:
            prefix = ASSETS / "models/item/world/lamp" / (key + "_" + lamp["color"])
            optics_by_lamp.append([json.loads(Path(str(prefix) + "_" + state + ".json").read_text(encoding="utf-8"))["elements"]
                                   for state in ("off", "on")])
        for mask in range(1 << len(optics_by_lamp)):
            optics = [element for index, pair in enumerate(optics_by_lamp)
                      for element in pair[(mask >> index) & 1]]
            publish_item("lod/signal/" + key + "_" + str(mask), [*shell, *optics])
            publish_item("lod/distant/signal/" + key + "_" + str(mask), distant_head(kind, data, mask))

    def section(start, end, diameter):
        x1, y1 = start
        x2, y2 = end
        center_x, center_y = (x1 + x2) / 2, (y1 + y2) / 2
        tilt = math.atan2(x1 - x2, y2 - y1)
        radial = diameter * math.cos(half_step) / 2
        for side in range(sides):
            azimuth = side * math.tau / sides
            across = radial * math.sin(azimuth)
            center = (center_x + across * math.cos(tilt), center_y + across * math.sin(tilt), radial * math.cos(azimuth))
            uv = [16 * side / sides, 0, 16 * (side + 1) / sides, 16]
            yield skin(center, diameter * math.sin(half_step) + .001, math.dist(start, end) + .008,
                       {"y": math.degrees(azimuth), "z": math.degrees(tilt)}, "mast", uv)

    def upright(x, height, diameter):
        foot = diameter * .84
        return [
            box(x - foot, 0, -foot, 2 * foot, diameter * .10, 2 * foot, "mast_concrete"),
            *section((x, .10 * diameter), (x, height), diameter * .87),
        ]

    def publish_assembly(name, elements):
        for element in elements:
            for field in ("from", "to"):
                # The display scales this compact model by ten to fit the vanilla cube coordinate limit.
                element[field] = [round(8 + (value - 8) / 10, 5) for value in element[field]]
            if "rotation" in element:
                element["rotation"]["origin"] = [round(8 + (value - 8) / 10, 5) for value in element["rotation"]["origin"]]
        publish_item("lod/" + name, elements)

    publish_assembly("assembly/post", upright(0, 4.95, .192))
    publish_assembly("assembly/portal", [
        *upright(0, 6.19, .34), *upright(8.8, 6.19, .34),
        *section((0, 6), (8.8, 6), .236),
    ])
    bend = 1.28
    bottom = 6 - bend
    mast = upright(0, bottom, .24 * bend / .69)
    curve = [(bend * (1 - math.cos(angle)), bottom + bend * math.sin(angle))
             for angle in (step * math.pi / 12 for step in range(7))]
    for index, (a, b) in enumerate(zip(curve, curve[1:])):
        mast.extend(section(a, b, bend * (.24 - .05 * index / 5)))
    mast.extend(section((bend, 6), (8.8, 6), .155 * bend))
    publish_assembly("assembly/mast", mast)

    shaft_faces = {key: "mast" for key in ("north", "south", "west", "east")}
    base_faces = {key: "mast_concrete" for key in ("north", "south", "west", "east", "up")}

    def slim_upright(x, height, diameter):
        foot = diameter * .84
        return [
            box(x - foot, 0, -foot, 2 * foot, diameter * .10, 2 * foot, "mast_concrete", surfaces=base_faces),
            box(x - diameter / 2, diameter * .10, -diameter / 2, diameter, height - diameter * .10,
                diameter, "mast", surfaces=shaft_faces),
        ]

    def beam_box(start, end, diameter):
        x1, y1 = start
        x2, y2 = end
        length = math.dist(start, end) + .01
        x, y = (x1 + x2) / 2, (y1 + y2) / 2
        tilt = math.degrees(math.atan2(y2 - y1, x2 - x1))
        horizontal_faces = {key: "mast" for key in ("north", "south", "up", "down")}
        return box(x - length / 2, y - diameter / 2, -diameter / 2, length, diameter, diameter,
                   "mast", rotation={"z": tilt}, surfaces=horizontal_faces)

    publish_assembly("distant/assembly/post", slim_upright(0, 4.95, .182))
    publish_assembly("distant/assembly/portal", [
        *slim_upright(0, 6.19, .34), *slim_upright(8.8, 6.19, .34),
        beam_box((0, 6), (8.8, 6), .236),
    ])
    middle = (bend * (1 - math.sqrt(.5)), bottom + bend * math.sqrt(.5))
    publish_assembly("distant/assembly/mast", [
        *slim_upright(0, bottom, .34),
        beam_box((0, bottom), middle, .30),
        beam_box(middle, (bend, 6), .275),
        beam_box((bend, 6), (8.8, 6), .203),
    ])


def distant_head(kind, data, mask):
    key = kind.lower()
    lamps = data["lamps"]
    pedestrian = kind in ("PEDESTRIAN", "COUNTDOWN")
    slim = kind == "BICYCLE"
    rectangular = kind in ("COUNTDOWN", "TRANSIT")
    radius = .139 if pedestrian else .124 if slim else .153
    half_width = .316 if kind == "COUNTDOWN" else .178 if slim else .193
    spacing = abs(lamps[0]["y"] - lamps[1]["y"]) if len(lamps) > 1 else .385
    bottom = min(lamp["y"] for lamp in lamps) - spacing / 2
    top = max(lamp["y"] for lamp in lamps) + spacing / 2
    left = min(lamp["x"] for lamp in lamps) - radius
    right = max(lamp["x"] for lamp in lamps) + radius
    elements = [box(-half_width, bottom, -.175, 2 * half_width, top - bottom, .356, "powder",
                    surfaces={**dict.fromkeys(FACES, "powder"), "south": "module_face"})]

    # Precombine the same colored and dark lens textures on one alpha-cut plane.
    resolution = 192
    height = math.ceil((top - bottom) * resolution)
    width = math.ceil((right - left) * resolution)
    # Use power-of-two atlas entries so this model does not lower Minecraft's mipmap level.
    texture_width = 1 << (width - 1).bit_length()
    texture_height = 1 << (height - 1).bit_length()
    image = Image.new("RGBA", (texture_width, texture_height))
    diameter = round(2 * radius * resolution)
    for index, lamp in enumerate(lamps):
        if mask & 1 << index:
            source_name = key + "_" + lamp["color"]
        else:
            source_name = "off_panel" if rectangular else "off_round"
        with Image.open(TEXTURES / "optics" / (source_name + ".png")) as source:
            graphic = source.convert("RGBA").resize((diameter, diameter), Image.Resampling.BILINEAR)
        x = round((lamp["x"] - radius - left) / (right - left) * width)
        y = round((top - lamp["y"] - radius) / (top - bottom) * height)
        image.alpha_composite(graphic, (x, y))
    texture_name = "lod/distant/" + key + "_" + str(mask)
    save_texture(texture_name, image)
    lens = box(left, bottom, .182, right - left, top - bottom, .009, texture_name, surfaces={"south": texture_name})
    lens["faces"]["south"]["uv"] = [0, 0, 16 * width / texture_width, 16 * height / texture_height]
    lens["shade"] = False
    if mask:
        lens["light_emission"] = 15
    elements.append(lens)
    if kind == "COUNTDOWN":
        elements.append(box(.071, -.274, .193, .222, .548, .015, "display_window",
                            surfaces={"south": "display_window"}))
    return elements


def lod_head(kind, data):
    lamps = data["lamps"]
    pedestrian = kind in ("PEDESTRIAN", "COUNTDOWN")
    slim = kind == "BICYCLE"
    rectangular = kind in ("COUNTDOWN", "TRANSIT")
    radius = .139 if pedestrian else .124 if slim else .153
    half_width = .316 if kind == "COUNTDOWN" else .178 if slim else .193
    spacing = abs(lamps[0]["y"] - lamps[1]["y"]) if len(lamps) > 1 else .385
    bottom = min(lamp["y"] for lamp in lamps) - spacing * .5
    top = max(lamp["y"] for lamp in lamps) + spacing * .5
    spine_width = 2 * half_width - .047
    elements = [
        box(-spine_width / 2, bottom + .0345, -.181, spine_width, top - bottom - .069, .104, "trim_dark"),
        box(-.070, bottom + .08, -.368, .140, .076, .201, "steel"),
        box(-.070, top - .15, -.368, .140, .076, .201, "steel"),
    ]
    for lamp in lamps:
        x, y = lamp["x"], lamp["y"]
        width = .333 if kind == "COUNTDOWN" else 2 * half_width
        height = spacing - .015
        edge = .050 if rectangular else .056
        front = housing_face(width, height, edge, "module_face")
        back = housing_face(width, height, edge, "powder")
        elements.append(box(x - width / 2, y - height / 2, -.124, width, height, .300, front,
                            surfaces={"south": front, "north": back}))
        w, h = width / 2, height / 2
        bevel = edge * .5
        corners = ((-w, -h + bevel), (-w + bevel, -h), (w - bevel, -h), (w, -h + bevel),
                   (w, h - bevel), (w - bevel, h), (-w + bevel, h), (-w, h - bevel))
        for a, b in zip(corners, corners[1:] + corners[:1]):
            strip = visor_strip((x + a[0], y + a[1]), (x + b[0], y + b[1]), -.124, .300, .006, "powder")
            strip["faces"] = {"down": strip["faces"]["down"]}
            elements.append(strip)
        steps = 5
        hood = [(x + (radius + .012) * math.cos(angle), y + (radius + .012) * math.sin(angle))
                for angle in (math.radians(-19 + step * 218 / steps) for step in range(steps + 1))]
        for a, b in zip(hood, hood[1:]):
            lift = max(0, min(1, ((a[1] + b[1]) / 2 - y) / radius))
            depth = .072 + ((.171 if rectangular else .224) - .072) * lift**1.05
            strip = visor_strip(a, b, .179, depth, .011, "visor")
            strip["faces"] = {face: strip["faces"][face] for face in ("up", "down", "south")}
            elements.append(strip)
    if kind == "COUNTDOWN":
        elements += [
            box(.052, -.323, -.095, .260, .646, .288, "trim_dark"),
            box(.071, -.274, .193, .222, .548, .015, "display_window"),
        ]
    return elements


def main():
    for name, base, grain, brush in (
        ("powder", (54, 64, 70), 3, 0),
        ("trim_dark", (66, 77, 83), 3, 0),
        ("visor", (32, 40, 46), 2, 0),
        ("rubber", (37, 46, 50), 2, 0),
        ("steel", (153, 164, 167), 4, 5),
        ("steel_dark", (88, 102, 107), 4, 3),
        ("reflector", (225, 185, 64), 9, 0),
        ("display_window", (27, 36, 39), 2, 0),
        ("mast_concrete", (110, 113, 112), 9, 0),
        ("mast_edge", (110, 123, 128), 6, 4),
        ("mast_hardware", (148, 158, 162), 6, 3),
        ("mast_bolts", (84, 96, 103), 3, 0),
    ):
        paint_metal(name, base, grain, brush)
    case_face()
    optics("optics/off_round")
    optics("optics/off_panel", rectangular=True)
    for kind, layout in LAYOUT["heads"].items():
        head_assets(kind, layout)
    cabinet_asset()
    zinc = zinc_texture()
    support_assets(zinc)
    lod_assets()
    catalog_assets()


if __name__ == "__main__":
    main()
