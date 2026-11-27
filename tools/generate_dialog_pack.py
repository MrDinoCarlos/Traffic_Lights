from functools import lru_cache
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


ASSETS = Path(__file__).resolve().parents[1] / 'src/main/resource-pack/assets/traffic_lights'
TEXTURES = ASSETS / 'textures/gui/dialog'
SCALE = 4
WIDTH = 138
HEIGHT = 18
INK = '#f1f7f5'
MUTED = '#b6c9c8'
MINT = '#8ee5cf'
AMBER = '#efd39c'
CARDS = (
    ('Connected signals', 'Semáforos vinculados', 'link', MINT),
    ('Connect a signal', 'Vincular semáforo', 'add', MINT),
    ('Phase program', 'Programa de fases', 'program', MINT),
    ('Operating modes', 'Modos de operación', 'mode', AMBER),
    ('Crossing requests', 'Solicitudes de paso', 'walk', MINT),
    ('Close', 'Cerrar', 'close', MUTED),
    ('Previous', 'Anterior', 'previous', MUTED),
    ('Next', 'Siguiente', 'next', MUTED),
    ('Use this design', 'Usar este diseño', 'accept', MINT),
    ('Back', 'Volver', 'previous', MUTED),
    ('Cancel', 'Cancelar', 'close', MUTED),
    ('Rotate view', 'Girar vista', 'rotate', MINT),
    ('Fallback settings', 'Ajustes de emergencia', 'mode', AMBER),
    ('Preview in world', 'Vista 3D en el mundo', 'view', MINT),
    ('Mount and dimensions', 'Soporte y medidas', 'mount', MINT),
    ('Signal heads', 'Cabezales', 'head', MINT),
    ('Place in Minecraft', 'Colocar en Minecraft', 'accept', MINT),
    ('Save signal', 'Guardar semáforo', 'save', MINT),
    ('Save phase', 'Guardar fase', 'save', MINT),
    ('Signal states', 'Estados de señal', 'head', MINT),
    ('Order and trigger', 'Orden y activación', 'program', MINT),
    ('Return to 3D preview', 'Volver a la vista 3D', 'view', MINT),
    ('Change type', 'Cambiar tipo', 'mode', MINT),
    ('Position and rotation', 'Posición y giro', 'axes', MINT),
    ('Set up junction', 'Configurar cruce', 'axes', MINT),
    ('Apply routes', 'Aplicar vías', 'accept', MINT),
    ('Use this head', 'Usar este cabezal', 'accept', MINT),
    ('Browse by use', 'Buscar por uso', 'program', MINT),
    ('Road signals', 'Semáforos de vía', 'head', MINT),
    ('Directional arrows', 'Flechas de dirección', 'directions', MINT),
    ('Pedestrian crossings', 'Pasos de peatones', 'walk', MINT),
    ('Cycles and transit', 'Bicis y transporte', 'transit', MINT),
    ('Warning', 'Señal de aviso', 'beacon', AMBER),
    ('Move in world', 'Mover en el mundo', 'axes', MINT),
)


@lru_cache(maxsize=None)
def font(size=37):
    for name in ('seguisb.ttf', 'DejaVuSans-Bold.ttf'):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    raise OSError('Install Segoe UI or DejaVu Sans to regenerate the dialog artwork.')


def points(coordinates):
    return tuple(round(value * SCALE) for value in coordinates)


def stroke(draw, coordinates, color, width=1):
    draw.line(points(coordinates), fill=color, width=round(width * SCALE), joint='curve')


def icon(draw, name, x, y, color):
    def line(*coordinates):
        translated = [value + (x if index % 2 == 0 else y) for index, value in enumerate(coordinates)]
        stroke(draw, translated, color, 1.2)

    def ring(x0, y0, x1, y1, start=0, end=360):
        draw.arc(points((x + x0, y + y0, x + x1, y + y1)), start=start, end=end, fill=color, width=5)

    if name == 'link':
        ring(0, 4, 6, 10, 10, 260)
        ring(4, 0, 10, 6, 190, 440)
        line(3, 7, 7, 3)
    elif name == 'add':
        ring(0, 0, 10, 10)
        line(2.8, 5, 7.2, 5)
        line(5, 2.8, 5, 7.2)
    elif name == 'program':
        for index, length in enumerate((9, 6, 8)):
            line(0.5, 2 + 3 * index, length, 2 + 3 * index)
    elif name == 'mode':
        for index, handle in enumerate((3, 7, 4.5)):
            row = 2 + index * 3
            line(0, row, 10, row)
            line(handle, row - 0.8, handle, row + 0.8)
    elif name == 'walk':
        ring(4.5, 0, 6, 1.5)
        line(5.8, 3, 5, 6.5, 3, 9.5)
        line(5, 6.5, 7, 7.5, 8, 9.5)
        line(2, 5.5, 5.5, 3.5, 8, 5)
    elif name == 'close':
        line(2, 2, 8, 8)
        line(2, 8, 8, 2)
    elif name == 'previous':
        line(6.5, 1.5, 3, 5, 6.5, 8.5)
    elif name == 'next':
        line(3.5, 1.5, 7, 5, 3.5, 8.5)
    elif name == 'accept':
        line(1, 5.5, 4, 8, 9, 2)
    elif name == 'rotate':
        ring(1, 1, 9, 9, 0, 300)
        line(8, 1, 8.8, 4, 5.8, 3.8)
    elif name == 'view':
        ring(0, 1, 10, 9, 188, 352)
        ring(0, 1, 10, 9, 8, 172)
        ring(3.5, 3.5, 6.5, 6.5)
    elif name == 'mount':
        line(1, 10, 1, 2, 9, 2)
        line(7, 2, 7, 6, 9, 6, 9, 2)
        line(0, 10, 3, 10)
    elif name == 'head':
        draw.rounded_rectangle(points((x + 2.1, y + .5, x + 7.9, y + 10)), radius=4,
                               outline=color, width=4)
        for offset in (2.8, 5.3, 7.8):
            line(4.5, offset, 5.5, offset)
    elif name == 'save':
        line(0.8, 6, 0.8, 9, 9.2, 9, 9.2, 6)
        line(5, 0, 5, 6)
        line(2.8, 4.2, 5, 6.4, 7.2, 4.2)
    elif name == 'axes':
        line(2, 2, 2, 8, 8.5, 8)
        line(9, 2, 5, 6)
        line(6.7, 2, 9, 2, 9, 4.3)
    elif name == 'directions':
        line(5, 9.5, 5, 2)
        line(3, 4, 5, 2, 7, 4)
        line(1.4, 5.2, 5, 8, 8.6, 5.2)
        line(1.4, 7.5, 1.4, 5.2, 3.7, 5.2)
        line(6.3, 5.2, 8.6, 5.2, 8.6, 7.5)
    elif name == 'transit':
        draw.rounded_rectangle(points((x + 1.2, y + .8, x + 8.8, y + 8.3)), radius=5, outline=color, width=4)
        line(1.5, 5, 8.5, 5)
        line(2.6, 8.2, 2.2, 9.6)
        line(7.4, 8.2, 7.8, 9.6)
    elif name == 'beacon':
        ring(2.1, 2.1, 7.9, 7.9)
        line(5, .1, 5, .8)
        line(5, 9.2, 5, 9.9)
        line(.1, 5, .8, 5)
        line(9.2, 5, 9.9, 5)


def tile(caption, symbol, accent):
    image = Image.new('RGBA', (WIDTH * SCALE, HEIGHT * SCALE), '#122329')
    draw = ImageDraw.Draw(image)
    primary = symbol in ('save', 'accept')
    draw.rounded_rectangle(points((0.25, 0.25, WIDTH - 0.5, HEIGHT - 0.5)), radius=2.5 * SCALE,
                           fill='#244940' if primary else '#1f353d', outline='#78b1a0' if primary else '#4b6971', width=3)
    draw.rounded_rectangle(points((3.5, 2, 17.5, 16)), radius=2.5 * SCALE, fill='#112129')
    icon(draw, symbol, 5.5, 4, accent)
    if draw.textlength(caption, font=font()) > (WIDTH - 38) * SCALE:
        raise ValueError(f'Caption exceeds its button width: {caption}')
    draw.text(points((22, 8.9)), caption, fill=INK if accent != MUTED else MUTED, font=font(), anchor='lm')
    if symbol not in ('previous', 'next', 'close'):
        stroke(draw, (WIDTH - 11, 6.5, WIDTH - 8.5, 9, WIDTH - 11, 11.5), accent, 0.8)
    return image.resize((WIDTH * 2, HEIGHT * 2), Image.Resampling.LANCZOS)


def mark():
    image = Image.new('RGBA', (23 * SCALE, 14 * SCALE))
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle(points((0, 0.5, 22, 13.5)), radius=3 * SCALE, fill='#1c353d', outline='#547b7c', width=3)
    for x, color in ((5.5, '#ee9490'), (11, AMBER), (16.5, MINT)):
        draw.ellipse(points((x - 1.7, 5.3, x + 1.7, 8.7)), fill=color)
    return image.resize((46, 28), Image.Resampling.LANCZOS)


def divider():
    image = Image.new('RGBA', (284, 10))
    draw = ImageDraw.Draw(image)
    draw.line((0, 5, 283, 5), fill='#55767e', width=2)
    draw.line((92, 5, 191, 5), fill='#81cbbb', width=2)
    return image


def meter():
    image = Image.new('RGBA', (28, 12))
    draw = ImageDraw.Draw(image)
    draw.rectangle((0, 3, 13, 8), fill=MINT)
    draw.rectangle((14, 3, 27, 8), fill='#35515a')
    return image


def generate_dialog_notice():
    # Minecraft shares these sprites across dialogs. Leave the notice action visible and usable.
    directory = ASSETS.parent / 'minecraft/textures/gui/sprites/dialog'
    directory.mkdir(parents=True, exist_ok=True)
    states = (
        ('', '#20363e', '#69868c', INK),
        ('_disabled', '#263238', '#4c6065', '#98a9aa'),
        ('_highlighted', '#244940', MINT, INK),
    )
    for suffix, background, border, ink in states:
        image = Image.new('RGBA', (20 * SCALE, 20 * SCALE))
        draw = ImageDraw.Draw(image)
        draw.ellipse(points((3.5, 3.5, 16.5, 16.5)), fill=background, outline=border, width=SCALE)
        draw.ellipse(points((9.25, 6.2, 10.75, 7.7)), fill=ink)
        draw.rounded_rectangle(points((9.25, 8.9, 10.75, 13.5)), radius=SCALE, fill=ink)
        image.resize((40, 40), Image.Resampling.LANCZOS).save(directory / f'warning_button{suffix}.png', optimize=True)


def generate():
    TEXTURES.mkdir(parents=True, exist_ok=True)
    rows = []
    sheet = Image.new('RGBA', (WIDTH * 2, HEIGHT * 4 * len(CARDS)))
    for row, (english, spanish, symbol, accent) in enumerate(CARDS):
        for language, caption in enumerate((english, spanish)):
            index = row * 2 + language
            sheet.paste(tile(caption, symbol, accent), (0, HEIGHT * 2 * index))
            rows.append(chr(0xe400 + index) + chr(0xe380 + index))
    sheet.save(TEXTURES / 'actions.png', optimize=True)
    mark().save(TEXTURES / 'mark.png', optimize=True)
    divider().save(TEXTURES / 'divider.png', optimize=True)
    meter().save(TEXTURES / 'meter.png', optimize=True)
    font_spec = {'providers': [
        {'type': 'space', 'advances': {'\ue340': -1}},
        {'type': 'bitmap', 'file': 'traffic_lights:gui/dialog/actions.png', 'ascent': 12, 'height': HEIGHT, 'chars': rows},
        {'type': 'bitmap', 'file': 'traffic_lights:gui/dialog/mark.png', 'ascent': 9, 'height': 14, 'chars': ['\ue341']},
        {'type': 'bitmap', 'file': 'traffic_lights:gui/dialog/divider.png', 'ascent': 5, 'height': 5, 'chars': ['\ue342']},
        {'type': 'bitmap', 'file': 'traffic_lights:gui/dialog/meter.png', 'ascent': 4, 'height': 6, 'chars': ['\ue343\ue344']},
    ]}
    (ASSETS / 'font/dialog.json').write_text(json.dumps(font_spec, indent=2) + '\n', encoding='utf-8')


def design_control_tiles():
    outline = '#0c171d'
    edge = '#77929a'
    surface = '#273e47'
    active = '#8fe7d1'

    def tile():
        image = Image.new('RGBA', (12 * SCALE, 10 * SCALE))
        return image, ImageDraw.Draw(image)

    def keycap(width, label=None):
        image, draw = tile()
        draw.rounded_rectangle(points((0, .25, width, 9.75)), radius=round(2 * SCALE), fill=outline)
        draw.rounded_rectangle(points((.65, .65, width - .65, 8.55)), radius=round(1.5 * SCALE),
                               fill=surface, outline=edge, width=round(.55 * SCALE))
        if label is not None:
            draw.text(points((width / 2, 4.55)), label, font=font(round(7.8 * SCALE)),
                      fill=INK, anchor='mm')
        else:
            arrow = (width / 2, 1.8, width / 2 + 2.6, 4.55, width / 2 + 1.35, 4.55,
                     width / 2 + 1.35, 7, width / 2 - 1.35, 7, width / 2 - 1.35, 4.55,
                     width / 2 - 2.6, 4.55)
            draw.polygon(points(arrow), fill=INK)
        return image

    def mouse(control):
        image, draw = tile()
        draw.rounded_rectangle(points((.3, 0, 9.9, 9.8)), radius=round(4 * SCALE), fill=outline)
        draw.rounded_rectangle(points((.9, .55, 9.25, 9.1)), radius=round(3.45 * SCALE),
                               fill=surface, outline=edge, width=round(.55 * SCALE))
        draw.line(points((1.2, 4.55, 8.95, 4.55)), fill=outline, width=round(.58 * SCALE))
        draw.line(points((5.08, .8, 5.08, 4.55)), fill=outline, width=round(.58 * SCALE))
        if control == 'wheel':
            draw.rounded_rectangle(points((4.22, 1.12, 5.93, 4.25)), radius=round(.75 * SCALE),
                                   fill=active, outline=INK, width=round(.36 * SCALE))
        else:
            button = (1.77, 1.32, 4.43, 3.98) if control == 'left' else (5.72, 1.32, 8.38, 3.98)
            draw.rounded_rectangle(points(button), radius=round(.9 * SCALE), fill=active)
        return image

    return keycap(10.2, 'F'), keycap(11.6), mouse('left'), mouse('right'), mouse('wheel'), keycap(10.2, 'Q')


def generate_design_panels():
    width, height = 120, 72
    # Minecraft packs each glyph into a 256 × 256 font atlas, so store the
    # 4× drawing at 2× resolution while keeping 120 × 72 logical units.
    atlas_scale = 2
    f, shift, left, right, wheel, q = design_control_tiles()
    placement = (right, left, wheel, f, None, q)
    removal = (right, left, wheel, q)
    variants = (
        (placement, ('Colocar', 'Catálogo', 'Elegir pieza', 'Girar', 'Giro fino', 'Tirar pieza')),
        (placement, ('Colocar', 'Catálogo', 'Elegir pieza', 'Girar', 'Brazo de lado', 'Tirar pieza')),
        (placement, ('Place', 'Catalog', 'Select piece', 'Rotate', 'Fine rotation', 'Discard')),
        (placement, ('Place', 'Catalog', 'Select piece', 'Rotate', 'Switch side', 'Discard')),
        (removal, ('Quitar cabezal', 'Catálogo', 'Elegir pieza', 'Tirar pieza')),
        (removal, ('Remove head', 'Catalog', 'Select piece', 'Discard')),
    )
    sheet = Image.new('RGBA', (width * atlas_scale * len(variants), height * atlas_scale))
    labels = font(round(10 * SCALE))
    shadow = (8, 17, 22, 225)
    for index, (controls, captions) in enumerate(variants):
        panel = Image.new('RGBA', (width * SCALE, height * SCALE))
        draw = ImageDraw.Draw(panel)
        top_margin = (height - len(controls) * 11 + 1) // 2
        for row, (keys, caption) in enumerate(zip(controls, captions)):
            top = top_margin + row * 11
            if keys is None:
                panel.alpha_composite(shift, points((8, top)))
                center = (23.5, top + 4.65)
                stroke(draw, (center[0] - 2, center[1], center[0] + 2, center[1]), shadow, 2)
                stroke(draw, (center[0], center[1] - 2, center[0], center[1] + 2), shadow, 2)
                stroke(draw, (center[0] - 2, center[1], center[0] + 2, center[1]), INK, .8)
                stroke(draw, (center[0], center[1] - 2, center[0], center[1] + 2), INK, .8)
                panel.alpha_composite(f, points((28, top)))
            else:
                panel.alpha_composite(keys, points((16, top)))
            draw.text(points((43, top + 4.9)), caption, font=labels, fill=INK, anchor='lm',
                      stroke_width=round(.82 * SCALE), stroke_fill=shadow)
        normalized = panel.resize((width * atlas_scale, height * atlas_scale), Image.Resampling.LANCZOS)
        sheet.paste(normalized, (width * atlas_scale * index, 0))
    sheet.save(TEXTURES / 'design_panel.png', optimize=True)
    font_spec = {'providers': [
        {'type': 'bitmap', 'file': 'traffic_lights:gui/dialog/design_panel.png',
         'ascent': height, 'height': height,
         'chars': [''.join(chr(0xe110 + index) for index in range(len(variants)))]},
    ]}
    (ASSETS / 'font/design_panel.json').write_text(json.dumps(font_spec, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    generate()
    generate_dialog_notice()
    generate_design_panels()
