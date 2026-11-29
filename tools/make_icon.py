import os
import struct
import zlib

SS = 4  # supersample factor

ACCENT = (0xFF, 0x6A, 0x3D)
WHITE = (0xFF, 0xFF, 0xFF)
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "res")

SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def rounded_square_alpha(x, y, size, radius):
    """单位坐标下的圆角方形，返回 0/1。"""
    cx = cy = size / 2.0
    hw = size / 2.0
    dx = abs(x - cx) - (hw - radius)
    dy = abs(y - cy) - (hw - radius)
    if dx <= 0 and dy <= 0:
        return 1
    dx = max(dx, 0.0)
    dy = max(dy, 0.0)
    return 1 if dx * dx + dy * dy <= radius * radius else 0


def inside_round_rect(x, y, x0, y0, x1, y1, r):
    if x < x0 or x > x1 or y < y0 or y > y1:
        return False
    dx = max(x0 + r - x, 0.0, x - (x1 - r))
    dy = max(y0 + r - y, 0.0, y - (y1 - r))
    return dx * dx + dy * dy <= r * r


def inside_circle(x, y, cx, cy, r):
    dx = x - cx
    dy = y - cy
    return dx * dx + dy * dy <= r * r


def render(size):
    n = size * SS
    px = [[(0, 0, 0, 0) for _ in range(n)] for _ in range(n)]
    radius = n * 0.22
    for y in range(n):
        for x in range(n):
            fx, fy = x + 0.5, y + 0.5
            if not rounded_square_alpha(fx, fy, n, radius):
                continue
            color = ACCENT
            # 白色遥控器机身（竖向圆角矩形）
            if inside_round_rect(fx, fy, n * 0.335, n * 0.185, n * 0.665, n * 0.815, n * 0.115):
                color = WHITE
                # 顶部圆形 OK 键
                if inside_circle(fx, fy, n * 0.5, n * 0.345, n * 0.072):
                    color = ACCENT
                # 中部方向键横条
                if inside_round_rect(fx, fy, n * 0.415, n * 0.515, n * 0.585, n * 0.575, n * 0.030):
                    color = ACCENT
                # 底部小圆点
                if inside_circle(fx, fy, n * 0.5, n * 0.700, n * 0.043):
                    color = ACCENT
            px[y][x] = (color[0], color[1], color[2], 255)
    # 下采样（盒式平均）
    out = []
    for oy in range(size):
        row = []
        for ox in range(size):
            r = g = b = a = 0
            for sy in range(SS):
                for sx in range(SS):
                    p = px[oy * SS + sy][ox * SS + sx]
                    r += p[0] * p[3]
                    g += p[1] * p[3]
                    b += p[2] * p[3]
                    a += p[3]
            if a == 0:
                row.append((0, 0, 0, 0))
            else:
                row.append((r // a, g // a, b // a, a // (SS * SS)))
        out.append(row)
    return out


def write_png(path, pixels):
    h = len(pixels)
    w = len(pixels[0])
    raw = bytearray()
    for row in pixels:
        raw.append(0)
        for (r, g, b, a) in row:
            raw += bytes((r, g, b, a))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    png += chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


for folder, size in SIZES.items():
    d = os.path.join(OUT, folder)
    os.makedirs(d, exist_ok=True)
    write_png(os.path.join(d, "ic_launcher.png"), render(size))
    print("wrote", folder, size)
