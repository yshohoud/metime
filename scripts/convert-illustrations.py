#!/usr/bin/env python3
"""Converts design/illustrations/*.svg into Android vector drawables and iOS asset-catalog vectors (T064),
and design/icons/*.svg (24 x 24 source and kind glyphs, feature 002 T003) the same way.

The sources use only <path fill-opacity="..." [fill-rule="evenodd"] d="..."> on a 200 x 200 viewBox, so the conversion is
direct. Both apps tint the result from the active palette; opacity gives the depth.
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

DRAWABLE.mkdir(parents=True, exist_ok=True)
for svg in sorted(SRC.glob("*.svg")):
    text = svg.read_text()
    paths = PATH.findall(text)
    if not paths:
        raise SystemExit(f"{svg.name}: no paths in the supported form")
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
    paths = PATH.findall(svg.read_text())
    if not paths:
        raise SystemExit(f"{svg.name}: no paths in the supported form")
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
