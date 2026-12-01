#!/usr/bin/env python3
"""Generate Dzeck logo Android vector drawables from the reference repo logo.svg.

The SVG (1920x1920) holds one giant path inside a group with
transform translate(0,1920) scale(0.1,-0.1), i.e. path coords live in a
0..19200 space that the group maps to the 0..1920 viewport with a Y flip.

Outputs:
  res/drawable/dzeck_logo.xml            in-app tintable mark (viewport 1920)
  res/drawable/ic_launcher_foreground.xml adaptive icon foreground (viewport 108)
"""
import re
import sys

SVG_PATH = "/home/z/my-project/reference-repo/logo.svg"
RES = "/home/z/my-project/dzeck-android/app/src/main/res"

svg = open(SVG_PATH, encoding="utf-8").read()
match = re.search(r'<path\s+d="(.*?)"\s*/>', svg, re.DOTALL)
if not match:
    sys.exit("path data not found in logo.svg")
d = re.sub(r"\s+", " ", match.group(1)).strip()
if not d.endswith("z"):
    sys.exit("unexpected path data end: %r" % d[-30:])
print(f"path data: {len(d)} chars, ok")

def drawable(viewport, group, fill, note):
    return f'''<!-- {note} -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{viewport}dp"
    android:height="{viewport}dp"
    android:viewportWidth="{viewport}"
    android:viewportHeight="{viewport}">
    <group
        android:translateX="{group[0]}"
        android:translateY="{group[1]}"
        android:scaleX="{group[2]}"
        android:scaleY="{group[3]}">
        <path
            android:fillColor="{fill}"
            android:fillType="nonZero"
            android:pathData="{d}" />
    </group>
</vector>
'''

# 1) In-app mark: same mapping as the SVG group itself.
#    path (0..19200) -> viewport (0..1920), Y flipped.
in_app = drawable(
    viewport=1920,
    group=("0.0", "1920.0", "0.1", "-0.1"),
    fill="#1A1A1A",
    note="Dzeck logo mark (tintable): official logo.svg path, 1920 viewport, "
         "same transform as the SVG group. Tint via Compose for light/dark.")
open(f"{RES}/drawable/dzeck_logo.xml", "w", encoding="utf-8").write(in_app)
print("wrote drawable/dzeck_logo.xml")

# 2) Launcher foreground: 108 viewport. The 1920 design box maps to an 84dp
#    box centered at (54,54): scale 0.78 about the center.
#    x' = 0.00043875*x + 11.88 ; y' = -0.00043875*y + 96.12
fg = drawable(
    viewport=108,
    group=("11.88", "96.12", "0.00043875", "-0.00043875"),
    fill="#1A1A1A",
    note="Dzeck launcher foreground: official logo.svg path. Design box "
         "(1920) mapped to 84dp centered in the 108 viewport (scale 0.78), "
         "so the lockup sits safely inside the adaptive-icon mask.")
open(f"{RES}/drawable/ic_launcher_foreground.xml", "w", encoding="utf-8").write(fg)
print("wrote drawable/ic_launcher_foreground.xml")
