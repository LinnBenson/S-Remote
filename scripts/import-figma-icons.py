"""Convert checked-in Lucide SVG paths exported by Figma to Android vector drawables."""
from pathlib import Path
import xml.etree.ElementTree as ET

ns = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ns)
def q(name):
    return f"{{{ns}}}{name}"

colors = {"white":"#FFFFFF", "black":"#000000", "none":"#00000000"}

for icon in Path("app/src/main/assets/icons").glob("*.svg"):
    src = ET.parse(icon).getroot()
    x, y, w, h = src.attrib["viewBox"].split()
    assert x == y == "0", icon
    dst = ET.Element("vector", {q("width"):w+"dp",q("height"):h+"dp",q("viewportWidth"):w,q("viewportHeight"):h})
    for path in src.iter("{http://www.w3.org/2000/svg}path"):
        source = path.attrib
        attrs = {q("pathData"):source["d"],q("fillColor"):colors.get(source.get("fill"),source.get("fill","#00000000"))}
        for key,name in [("stroke","strokeColor"),("stroke-width","strokeWidth"),("stroke-linecap","strokeLineCap"),("stroke-linejoin","strokeLineJoin")]:
            if key in source:
                attrs[q(name)] = colors.get(source[key],source[key])
        ET.SubElement(dst,"path",attrs)
    assert len(dst)>0,icon
    ET.ElementTree(dst).write(Path("app/src/main/res/drawable",f"sr_{icon.stem}.xml"),encoding="utf-8")
