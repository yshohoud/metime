# Sample pictures

`p01.jpg` … `p24.jpg` (640 × 360) are the debug sample library's pictures (feature 002, T004,
research.md R12). Debug builds bundle them and load them through `metime-sample://<name>` addresses,
so the sample library never touches the network. Release builds never include them (the release checks, extended in T024, fail if they do).

**Origin**: original artwork painted by `scripts/generate-sample-pictures.py` (landscapes, seas,
cities, abstract shapes and waves, each with its own colours). No third-party images, so there is
nothing to attribute and nothing to list on the licences screen. Released by the MeTime project
under CC0 1.0.

Regenerate (only if the script changes):

```bash
python3 -m venv .venv && .venv/bin/pip install pillow==11.3.0
.venv/bin/python scripts/generate-sample-pictures.py
```
