"""Prints the filled paths of one PDF content stream as SVG path elements in page coordinates.

Usage: brand_pdf_paths.py file.pdf|file.ai object-number   (used by scripts/build-brand-icons.py)
Handles solid RGB, grey and CMYK fills, q/Q/cm and the path operators; anything else that paints
(strokes, patterns, shadings, XObjects) stops it, so a logo never loses a shape silently.
"""
import re
import sys
import zlib

PAINTS_UNSUPPORTED = {"S", "s", "B", "B*", "b", "b*", "sh", "Do"}


def content(data: bytes, number: str) -> bytes:
    found = re.search(rb"(?<!\d)" + number.encode() + rb" 0 obj\s*<<(.*?)>>\s*stream\r?\n", data, re.S)
    if not found:
        raise SystemExit(f"object {number} not found (or inside an object stream)")
    start = found.end()
    raw = data[start:data.find(b"endstream", start)]
    return zlib.decompress(raw) if b"/FlateDecode" in found.group(1) else raw


def multiply(a, b):
    return [a[0] * b[0] + a[1] * b[2], a[0] * b[1] + a[1] * b[3], a[2] * b[0] + a[3] * b[2],
            a[2] * b[1] + a[3] * b[3], a[4] * b[0] + a[5] * b[2] + b[4], a[4] * b[1] + a[5] * b[3] + b[5]]


def colour(r, g, b) -> str:
    return "#%02X%02X%02X" % tuple(round(max(0.0, min(1.0, v)) * 255) for v in (r, g, b))


def paths(stream: bytes) -> list[str]:
    tokens = re.findall(rb"/[^\s/\[\]<>()]+|\[|\]|[-+]?\d*\.?\d+|[A-Za-z'\"*]+", stream)
    ctm, fill, stack, numbers, d, out = [1, 0, 0, 1, 0, 0], "#000000", [], [], [], []
    current = start = (0.0, 0.0)

    def pt(x, y):
        return f"{ctm[0] * x + ctm[2] * y + ctm[4]:.3f} {ctm[1] * x + ctm[3] * y + ctm[5]:.3f}"

    for token in tokens:
        if re.fullmatch(rb"[-+]?\d*\.?\d+", token):
            numbers.append(float(token))
            continue
        op, n, numbers = token.decode(errors="replace"), numbers, []
        if op == "q":
            stack.append((ctm[:], fill))
        elif op == "Q":
            ctm, fill = stack.pop()
        elif op == "cm":
            ctm = multiply(n, ctm)
        elif op == "m":
            current = start = (n[0], n[1])
            d.append("M" + pt(*current))
        elif op == "l":
            current = (n[0], n[1])
            d.append("L" + pt(*current))
        elif op == "c":
            d.append("C" + pt(n[0], n[1]) + " " + pt(n[2], n[3]) + " " + pt(n[4], n[5]))
            current = (n[4], n[5])
        elif op == "v":  # First control point is the current point.
            d.append("C" + pt(*current) + " " + pt(n[0], n[1]) + " " + pt(n[2], n[3]))
            current = (n[2], n[3])
        elif op == "y":  # Second control point is the end point.
            d.append("C" + pt(n[0], n[1]) + " " + pt(n[2], n[3]) + " " + pt(n[2], n[3]))
            current = (n[2], n[3])
        elif op == "h":
            d.append("Z")
            current = start
        elif op == "re":
            x, y, w, h = n
            d.append("M" + pt(x, y) + "L" + pt(x + w, y) + "L" + pt(x + w, y + h) + "L" + pt(x, y + h) + "Z")
            current = start = (x, y)
        elif op in ("rg", "scn", "sc") and len(n) == 3:
            fill = colour(*n)
        elif op in ("g", "scn", "sc") and len(n) == 1 and op == "g":
            fill = colour(n[0], n[0], n[0])
        elif op in ("k", "scn", "sc") and len(n) == 4:
            c, m, y, k = n
            fill = colour((1 - c) * (1 - k), (1 - m) * (1 - k), (1 - y) * (1 - k))
        elif op in ("scn", "sc"):
            raise SystemExit(f"unsupported fill colour ({len(n)} components)")
        elif op in ("f", "F", "f*"):
            rule = ' fill-rule="evenodd"' if op == "f*" else ""
            out.append(f'<path fill="{fill}"{rule} d="{"".join(d)}"/>')
            d = []
        elif op == "n":
            d = []
        elif op in PAINTS_UNSUPPORTED:
            raise SystemExit(f"unsupported painting operator {op}")
    return out


if __name__ == "__main__":
    print("\n".join(paths(content(open(sys.argv[1], "rb").read(), sys.argv[2]))))
