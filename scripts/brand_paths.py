"""SVG path data -> absolute M/L/C/Z with an affine map (scale, flip, translate) applied. Arcs become cubics."""
import math, re

def arc_to_cubics(x1, y1, rx, ry, phi, fa, fs, x2, y2):
    if (x1, y1) == (x2, y2): return []  # SVG: an arc to its own start is skipped.
    if rx == 0 or ry == 0: return [(x1, y1, x2, y2, x2, y2)]
    phi = math.radians(phi); cp, sp = math.cos(phi), math.sin(phi)
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    x1p, y1p = cp*dx + sp*dy, -sp*dx + cp*dy
    rx, ry = abs(rx), abs(ry)
    lam = x1p**2/rx**2 + y1p**2/ry**2
    if lam > 1: rx *= math.sqrt(lam); ry *= math.sqrt(lam)
    num = rx*rx*ry*ry - rx*rx*y1p*y1p - ry*ry*x1p*x1p
    den = rx*rx*y1p*y1p + ry*ry*x1p*x1p
    co = math.sqrt(max(0, num/den)) * (-1 if fa == fs else 1)
    cxp, cyp = co*rx*y1p/ry, -co*ry*x1p/rx
    cx, cy = cp*cxp - sp*cyp + (x1+x2)/2, sp*cxp + cp*cyp + (y1+y2)/2
    def ang(ux, uy, vx, vy):
        a = math.atan2(ux*vy - uy*vx, ux*vx + uy*vy); return a
    t1 = ang(1, 0, (x1p-cxp)/rx, (y1p-cyp)/ry)
    dt = ang((x1p-cxp)/rx, (y1p-cyp)/ry, (-x1p-cxp)/rx, (-y1p-cyp)/ry)
    if not fs and dt > 0: dt -= 2*math.pi
    elif fs and dt < 0: dt += 2*math.pi
    n = max(1, math.ceil(abs(dt) / (math.pi/2))); seg = dt / n
    k = 4/3 * math.tan(seg/4); out = []
    def p(t): 
        x, y = rx*math.cos(t), ry*math.sin(t); return cp*x - sp*y + cx, sp*x + cp*y + cy
    def dp(t):
        x, y = -rx*math.sin(t), ry*math.cos(t); return cp*x - sp*y, sp*x + cp*y
    for i in range(n):
        a, b = t1 + i*seg, t1 + (i+1)*seg
        (ax, ay), (bx, by) = p(a), p(b); (dax, day), (dbx, dby) = dp(a), dp(b)
        out.append((ax + k*dax, ay + k*day, bx - k*dbx, by - k*dby, bx, by))
    return out

NUMBER = re.compile(r'[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?')
SEPARATORS = re.compile(r'[\s,]*')


def absolute(d):
    """Yields ('M',x,y) ('L',x,y) ('C',x1,y1,x2,y2,x,y) ('Z',)."""
    pos = 0; cmd = None; cx = cy = sx = sy = 0; lc = None

    def skip():
        nonlocal pos; pos = SEPARATORS.match(d, pos).end()

    def num():
        nonlocal pos; skip(); m = NUMBER.match(d, pos)
        if not m: raise ValueError(f'number expected at {pos}')
        pos = m.end(); return float(m.group())

    def flag():  # Arc flags are one character each and may run together ("011").
        nonlocal pos; skip()
        if pos >= len(d) or d[pos] not in '01': raise ValueError(f'arc flag expected at {pos}')
        pos += 1; return int(d[pos - 1])

    while True:
        skip()
        if pos >= len(d): return
        if d[pos].isalpha(): cmd = d[pos]; pos += 1
        elif cmd is None or cmd in 'Zz': raise ValueError(f'command expected at {pos}')
        elif cmd in ('M', 'm'): cmd = 'L' if cmd == 'M' else 'l'
        rel = cmd.islower(); C = cmd.upper(); ox, oy = (cx, cy) if rel else (0, 0)
        if C == 'Z': yield ('Z',); cx, cy = sx, sy; lc = None; continue
        if C == 'M': cx, cy = ox + num(), oy + num(); sx, sy = cx, cy; yield ('M', cx, cy); lc = None
        elif C == 'L': cx, cy = ox + num(), oy + num(); yield ('L', cx, cy); lc = None
        elif C == 'H': cx = ox + num(); yield ('L', cx, cy); lc = None
        elif C == 'V': cy = (cy if rel else 0) + num(); yield ('L', cx, cy); lc = None
        elif C == 'C':
            a = [num() for _ in range(6)]
            x1, y1, x2, y2, x, y = ox+a[0], oy+a[1], ox+a[2], oy+a[3], ox+a[4], oy+a[5]
            yield ('C', x1, y1, x2, y2, x, y); lc = (x2, y2); cx, cy = x, y
        elif C == 'S':
            a = [num() for _ in range(4)]
            x1, y1 = (2*cx - lc[0], 2*cy - lc[1]) if lc else (cx, cy)
            x2, y2, x, y = ox+a[0], oy+a[1], ox+a[2], oy+a[3]
            yield ('C', x1, y1, x2, y2, x, y); lc = (x2, y2); cx, cy = x, y
        elif C == 'A':
            rx, ry, phi = num(), num(), num(); fa, fs = flag(), flag(); x, y = ox + num(), oy + num()
            for c in arc_to_cubics(cx, cy, rx, ry, phi, fa, fs, x, y): yield ('C',) + c
            cx, cy = x, y; lc = None
        else: raise ValueError('unsupported command ' + cmd)


def num(v):
    """Three decimals, without trailing zeros or a negative zero."""
    text = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def mapped(d, s, flip_height=None, tx=0.0, ty=0.0):
    """Path data scaled by s, optionally flipped (y -> flip_height - y first), then moved by (tx, ty)."""
    def f(x, y):
        if flip_height is not None: y = flip_height - y
        return f"{num(x*s+tx)} {num(y*s+ty)}"
    out = []
    for seg in absolute(d):
        if seg[0] == 'Z': out.append('Z')
        elif seg[0] in ('M', 'L'): out.append(seg[0] + f(seg[1], seg[2]))
        else: out.append('C' + f(seg[1], seg[2]) + ' ' + f(seg[3], seg[4]) + ' ' + f(seg[5], seg[6]))
    return ''.join(out)

def rounded_rect(x, y, w, h, r):
    return (f"M{x+r} {y}H{x+w-r}A{r} {r} 0 0 1 {x+w} {y+r}V{y+h-r}A{r} {r} 0 0 1 {x+w-r} {y+h}"
            f"H{x+r}A{r} {r} 0 0 1 {x} {y+h-r}V{y+r}A{r} {r} 0 0 1 {x+r} {y}Z")

def circle(cx, cy, r):
    return f"M{cx-r} {cy}A{r} {r} 0 1 1 {cx+r} {cy}A{r} {r} 0 1 1 {cx-r} {cy}Z"
