#!/usr/bin/env python3
"""Converts design/illustrations/*.svg into Android vector drawables and iOS asset-catalog vectors (T064),
and design/icons/*.svg (24 x 24 source and kind glyphs, feature 002 T003) the same way, and design/brands
(the brands' own logos, full colour, untinted).

Illustrations and glyphs use only <path fill="#000" fill-opacity="..." [fill-rule="evenodd"] d="..."> (200 x 200 and
24 x 24 viewBoxes), so the conversion is direct; both apps tint them from the active palette and opacity gives the
depth. Brand logos keep their own solid or linear-gradient fills and are never tinted. Outputs whose source is gone
are removed. Any <path> not in the supported form stops the conversion.
Run from the repository root: python3 scripts/convert-illustrations.py
"""
import json
import pathlib
import re
import shutil

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "design" / "illustrations"
ICONS = ROOT / "design" / "icons"
DRAWABLE = ROOT / "androidApp" / "src" / "main" / "res" / "drawable"
ASSETS = ROOT / "iosApp" / "MeTime" / "Resources" / "Assets.xcassets"
PATH = re.compile(r'<path fill="#000" fill-opacity="([0-9.]+)"( fill-rule="evenodd")? d="([^"]+)"/>')


def all_paths(svg: pathlib.Path, pattern: re.Pattern) -> list:
    """Every <path> in the file, each in the supported form, or the conversion stops."""
    text = svg.read_text()
    found = pattern.findall(text)
    if not found or len(found) != text.count("<path"):
        raise SystemExit(f"{svg.name}: a path isn't in the supported form")
    return found

DRAWABLE.mkdir(parents=True, exist_ok=True)
for svg in sorted(SRC.glob("*.svg")):
    paths = all_paths(svg, PATH)
    vector = ['<?xml version="1.0" encoding="utf-8"?>',
              f"<!-- Generated from design/illustrations/{svg.name} by scripts/convert-illustrations.py. Don't edit. -->",
              '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
              '    android:width="200dp" android:height="200dp"',
              '    android:viewportWidth="200" android:viewportHeight="200"',
              '    android:autoMirrored="false">']
    for opacity, evenodd, data in paths:
        rule = ' android:fillType="evenOdd"' if evenodd else ""
        vector.append(f'    <path android:fillColor="#FF000000" android:fillAlpha="{opacity}"{rule} android:pathData="{data}" />')
    vector.append("</vector>\n")
    (DRAWABLE / f"illustration_{svg.stem}.xml").write_text("\n".join(vector))

    imageset = ASSETS / f"Illustration-{svg.stem}.imageset"
    imageset.mkdir(exist_ok=True)
    shutil.copy(svg, imageset / svg.name)
    (imageset / "Contents.json").write_text(json.dumps({
        "images": [{"filename": svg.name, "idiom": "universal"}],
        "info": {"author": "xcode", "version": 1},
        "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"},
    }, indent=2) + "\n")
    print(f"converted {svg.name}")


# Source and kind glyphs (feature 002, research.md R7): 24 x 24, tinted by the card's colours.
for svg in sorted(ICONS.glob("*.svg")):
    paths = all_paths(svg, PATH)
    name = svg.stem.replace("-", "_")
    vector = ['<?xml version="1.0" encoding="utf-8"?>',
              f"<!-- Generated from design/icons/{svg.name} by scripts/convert-illustrations.py. Don't edit. -->",
              '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
              '    android:width="24dp" android:height="24dp"',
              '    android:viewportWidth="24" android:viewportHeight="24"',
              '    android:autoMirrored="false">']
    for opacity, evenodd, data in paths:
        rule = ' android:fillType="evenOdd"' if evenodd else ""
        vector.append(f'    <path android:fillColor="#FF000000" android:fillAlpha="{opacity}"{rule} android:pathData="{data}" />')
    vector.append("</vector>\n")
    (DRAWABLE / f"icon_source_{name}.xml").write_text("\n".join(vector))

    imageset = ASSETS / f"Source-{svg.stem}.imageset"
    imageset.mkdir(exist_ok=True)
    shutil.copy(svg, imageset / svg.name)
    (imageset / "Contents.json").write_text(json.dumps({
        "images": [{"filename": svg.name, "idiom": "universal"}],
        "info": {"author": "xcode", "version": 1},
        "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"},
    }, indent=2) + "\n")
    print(f"converted icon {svg.name}")


# Brand logos (design/brands, built by scripts/build-brand-icons.py): 24 x 24, shown in the brands' own colours,
# never tinted. SVGs hold solid or linear-gradient fills; a PNG (Instagram's gradient glyph) is copied as is.
BRANDS = ROOT / "design" / "brands"
BRAND_PATH = re.compile(r'<path fill="(#[0-9A-F]{6}|url\(#(\w+)\))"( fill-rule="evenodd")? d="([^"]+)"/>')
GRADIENT = re.compile(r'<linearGradient id="(\w+)" gradientUnits="userSpaceOnUse" '
                      r'x1="([-0-9.]+)" y1="([-0-9.]+)" x2="([-0-9.]+)" y2="([-0-9.]+)">(.*?)</linearGradient>')
STOP = re.compile(r'<stop offset="([0-9.]+)" stop-color="(#[0-9A-F]{6})"/>')
NODPI = DRAWABLE.parent / "drawable-nodpi"


def brand_imageset(name: str, source: pathlib.Path) -> None:
    imageset = ASSETS / f"Source-{name}.imageset"
    imageset.mkdir(exist_ok=True)
    shutil.copy(source, imageset / source.name)
    properties = {"template-rendering-intent": "original"}
    if source.suffix == ".svg":
        properties["preserves-vector-representation"] = True
    (imageset / "Contents.json").write_text(json.dumps({
        "images": [{"filename": source.name, "idiom": "universal"}],
        "info": {"author": "xcode", "version": 1},
        "properties": properties,
    }, indent=2) + "\n")


for source in sorted(BRANDS.glob("*.png")):
    NODPI.mkdir(exist_ok=True)
    shutil.copy(source, NODPI / f"icon_source_{source.stem.replace('-', '_')}.png")
    brand_imageset(source.stem, source)
    print(f"copied brand {source.name}")

for svg in sorted(BRANDS.glob("*.svg")):
    text = svg.read_text()
    paths = all_paths(svg, BRAND_PATH)
    gradients = {g[0]: g for g in GRADIENT.findall(text)}
    vector = ['<?xml version="1.0" encoding="utf-8"?>',
              f"<!-- Generated from design/brands/{svg.name} by scripts/convert-illustrations.py. Don't edit. -->",
              '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
              '    xmlns:aapt="http://schemas.android.com/aapt"',
              '    android:width="24dp" android:height="24dp"',
              '    android:viewportWidth="24" android:viewportHeight="24"',
              '    android:autoMirrored="false">']
    for fill, gradient, evenodd, data in paths:
        rule = ' android:fillType="evenOdd"' if evenodd else ""
        if not gradient:
            vector.append(f'    <path android:fillColor="#FF{fill[1:]}"{rule} android:pathData="{data}" />')
            continue
        _, x1, y1, x2, y2, stops = gradients[gradient]
        vector += [f'    <path{rule} android:pathData="{data}">',
                   '        <aapt:attr name="android:fillColor">',
                   f'            <gradient android:type="linear" android:startX="{x1}" android:startY="{y1}"'
                   f' android:endX="{x2}" android:endY="{y2}">']
        vector += [f'                <item android:offset="{o}" android:color="#FF{c[1:]}" />'
                   for o, c in STOP.findall(stops)]
        vector += ["            </gradient>", "        </aapt:attr>", "    </path>"]
    vector.append("</vector>\n")
    (DRAWABLE / f"icon_source_{svg.stem.replace('-', '_')}.xml").write_text("\n".join(vector))
    brand_imageset(svg.stem, svg)
    print(f"converted brand {svg.name}")


# Outputs whose source was renamed or removed.
def stems(folder: pathlib.Path, pattern: str) -> set[str]:
    return {f.stem for f in folder.glob(pattern)}


illustrations = stems(SRC, "*.svg")
sources = stems(ICONS, "*.svg") | stems(BRANDS, "*.svg") | stems(BRANDS, "*.png")
for output in sorted(DRAWABLE.glob("illustration_*.xml")):
    if output.stem.removeprefix("illustration_") not in {s.replace("-", "_") for s in illustrations}:
        output.unlink(); print(f"removed {output.name}")
for folder in (DRAWABLE, NODPI):
    for output in sorted(folder.glob("icon_source_*")):
        if output.stem.removeprefix("icon_source_") not in {s.replace("-", "_") for s in sources}:
            output.unlink(); print(f"removed {output.name}")
for prefix, names in (("Illustration-", illustrations), ("Source-", sources)):
    for imageset in sorted(ASSETS.glob(f"{prefix}*.imageset")):
        name = imageset.name.removeprefix(prefix).removesuffix(".imageset")
        if name not in names:
            shutil.rmtree(imageset); print(f"removed {imageset.name}")
        else:
            # A source that moved between design/icons and design/brands leaves its old file behind.
            wanted = {f["filename"] for f in json.loads((imageset / "Contents.json").read_text())["images"]}
            for extra in imageset.iterdir():
                if extra.name != "Contents.json" and extra.name not in wanted:
                    extra.unlink(); print(f"removed {imageset.name}/{extra.name}")
