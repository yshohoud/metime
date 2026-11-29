#!/usr/bin/env python3
"""Builds the iOS app's open-source licence list at build time (T084).

Inputs: the shared core's library definitions (AboutLibraries export, Kotlin libraries) and the
vendored native SDKs in iosApp/Vendor (scripts/fetch-sentry.sh), each with its licence file.
Output: licenses.json in the app bundle, read by AboutView's licence list.

Swift packages linked into the app (Nuke, feature 002) are read from Xcode's package checkouts.

Usage: ios-licenses.py <aboutlibraries.json> <vendor dir> <output.json> [<package checkouts dir>]
"""
import json
import pathlib
import sys

# Native SDKs linked into the app: display name → licence file in the vendor folder.
VENDORED = {"Sentry": "Sentry-LICENSE.md"}

# Swift packages linked into the app: display name → (checkout folder, version in project.yml).
PACKAGES = {"Nuke": ("Nuke", "13.2.3")}

about, vendor, output = (pathlib.Path(a) for a in sys.argv[1:4])
checkouts = pathlib.Path(sys.argv[4]) if len(sys.argv) > 4 else None

entries = []
data = json.loads(about.read_text())
licenses = data.get("licenses", {})
for lib in data.get("libraries", []):
    names = [licenses.get(i, {}).get("name", i) for i in lib.get("licenses", [])]
    texts = [licenses.get(i, {}).get("content") or licenses.get(i, {}).get("url", "") for i in lib.get("licenses", [])]
    entries.append({
        "name": lib.get("name") or lib["uniqueId"],
        "version": lib.get("artifactVersion", ""),
        "license": ", ".join(names) or "See project",
        "text": "\n\n".join(t for t in texts if t) or lib.get("website", ""),
    })

for name, license_file in VENDORED.items():
    path = vendor / license_file
    if not path.exists():
        raise SystemExit(f"No licence file for {name}: run scripts/fetch-sentry.sh")
    version = next((p.name.split("-", 2)[-1] for p in vendor.glob(".sentry-*")), "")
    text = path.read_text()
    entries.append({
        "name": name,
        "version": version,
        "license": "MIT" if "MIT License" in text else "See text",
        "text": text,
    })

for name, (folder, version) in PACKAGES.items():
    path = checkouts / folder / "LICENSE" if checkouts else None
    if path is None or not path.exists():
        raise SystemExit(f"No licence file for {name}: resolve Swift packages first ({path})")
    text = path.read_text()
    entries.append({
        "name": name,
        "version": version,
        "license": "MIT" if "MIT License" in text or "Permission is hereby granted" in text else "See text",
        "text": text,
    })

entries.sort(key=lambda e: e["name"].lower())
output.write_text(json.dumps(entries, indent=1))
print(f"{len(entries)} licences written")
