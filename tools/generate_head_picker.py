"""Bake small, textured signal-head thumbnails for the in-game head picker."""

import math
from functools import cache

from PIL import Image

from generate_dialog_preview import ASSETS, PREVIEW_MODELS, cuboid_corners, read_json, rotate_x, rotate_y, write_json


HEADS = (
    "vehicle", "arrow_left", "arrow_right", "arrow_straight", "pedestrian",
    "countdown", "bicycle", "transit", "two_aspect", "beacon",
)
HEIGHT = 18
GLYPH_PIXELS = HEIGHT * 2
RENDER_PIXELS = GLYPH_PIXELS * 2
FACE_CORNERS = {
    "south": (3, 7, 1), "north": (6, 2, 4),
    "west": (2, 3, 0), "east": (7, 6, 5),
    "up": (2, 6, 3), "down": (1, 5, 0),
}
FACE_LIGHT = {"south": 1.17, "north": .85, "west": .91, "east": .76, "up": 1.28, "down": .69}


@cache
def swatch(key):
    path = (ASSETS / "textures" / key.split(":", 1)[1]).with_suffix(".png")
    with Image.open(path) as image:
        return image.convert("RGBA")


def camera(point):
    return rotate_x(rotate_y(point, math.radians(-15)), math.radians(8))


def project_model(model):
    grouped = [[camera(point) for point in cuboid_corners(element)] for element in model["elements"]]
    projected = [point for points in grouped for point in points]
    xs, ys, _ = zip(*projected)
    size = (RENDER_PIXELS - 11) / max(max(xs) - min(xs), max(ys) - min(ys))
    mid_x = (min(xs) + max(xs)) / 2
    mid_y = (min(ys) + max(ys)) / 2
    middle = RENDER_PIXELS / 2
    return [[((x - mid_x) * size + middle, (mid_y - y) * size + middle, z) for x, y, z in points]
            for points in grouped]


def draw_face(image, depth, corners, texture, uv, light):
    start, right, down = corners
    xx, xy, xz = (right[i] - start[i] for i in range(3))
    yx, yy, yz = (down[i] - start[i] for i in range(3))
    area = xx * yy - xy * yx
    if area <= 1e-5:
        return
    bottom_right = tuple(right[i] + down[i] - start[i] for i in range(3))
    xs, ys, _ = zip(start, right, down, bottom_right)
    low_x = max(0, math.floor(min(xs)))
    high_x = min(RENDER_PIXELS, math.ceil(max(xs)))
    low_y = max(0, math.floor(min(ys)))
    high_y = min(RENDER_PIXELS, math.ceil(max(ys)))
    u0, v0, u1, v1 = uv
    sample = texture.load()
    pixels = image.load()
    for y in range(low_y, high_y):
        py = y + .5 - start[1]
        for x in range(low_x, high_x):
            px = x + .5 - start[0]
            u = (px * yy - py * yx) / area
            v = (py * xx - px * xy) / area
            if not (0 <= u <= 1 and 0 <= v <= 1):
                continue
            z = start[2] + u * xz + v * yz
            index = y * RENDER_PIXELS + x
            if z < depth[index]:
                continue
            sx = min(texture.width - 1, max(0, int((u0 + u * (u1 - u0)) * texture.width / 16)))
            sy = min(texture.height - 1, max(0, int((v0 + v * (v1 - v0)) * texture.height / 16)))
            r, g, b, a = sample[sx, sy]
            if a < 48:
                continue
            r, g, b = (min(255, round(channel * light)) for channel in (r, g, b))
            pixels[x, y] = (r, g, b, a)
            depth[index] = z


def thumbnail(kind):
    model = read_json(PREVIEW_MODELS / "head" / (kind + ".json"))
    image = Image.new("RGBA", (RENDER_PIXELS, RENDER_PIXELS))
    depth = [-math.inf] * (RENDER_PIXELS * RENDER_PIXELS)
    for element, corners in zip(model["elements"], project_model(model)):
        for facing, face in element["faces"].items():
            light = 1 if element.get("light_emission") else FACE_LIGHT[facing]
            texture = swatch(model["textures"][face["texture"].removeprefix("#")])
            draw_face(image, depth, [corners[i] for i in FACE_CORNERS[facing]], texture, face["uv"], light)
    return image.resize((GLYPH_PIXELS, GLYPH_PIXELS), Image.Resampling.LANCZOS)


def main():
    sheet = Image.new("RGBA", (GLYPH_PIXELS * len(HEADS), GLYPH_PIXELS))
    for index, kind in enumerate(HEADS):
        sheet.paste(thumbnail(kind), (index * GLYPH_PIXELS, 0))
    sheet.save(ASSETS / "textures/gui/dialog/head_picker.png", optimize=True)
    write_json(ASSETS / "font/head_picker.json", {"providers": [{
        "type": "bitmap",
        "file": "traffic_lights:gui/dialog/head_picker.png",
        "ascent": 12,
        "height": HEIGHT,
        "chars": ["".join(chr(0xe120 + index) for index in range(len(HEADS)))],
    }]})


if __name__ == "__main__":
    main()
