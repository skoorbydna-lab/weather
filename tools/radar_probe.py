# Downloads the latest Rain Viewer radar tile over Derbyshire and reports the colours in it.
import json, urllib.request, collections, io, math, sys
from PIL import Image
UA = {"User-Agent": "RideWeather probe (personal app)"}
def get(u):
    return urllib.request.urlopen(urllib.request.Request(u, headers=UA), timeout=20).read()
maps = json.loads(get("https://api.rainviewer.com/public/weather-maps.json"))
host, past = maps["host"], maps["radar"]["past"]
nc = maps["radar"].get("nowcast") or []
out = [f"nowcast frames {len(nc)}: " + ", ".join(str(f.get('time')) + ' ' + f.get('path','') for f in nc[:6]),
       f"past times: " + ", ".join(str(f['time']) for f in past),
       f"host {host}", f"frames {len(past)} latest {past[-1]['time']} path {past[-1]['path']}", f"keys {list(maps['radar'].keys())}"]
lat, lon, z = 53.08, -1.58, 7
gx = (lon + 180) / 360 * (1 << z) * 256
r = math.radians(lat); gy = (1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * (1 << z) * 256
tx, ty, px, py = int(gx // 256), int(gy // 256), int(gx % 256), int(gy % 256)
for opts in ["2/0_0", "2/1_0"]:
    url = f"{host}{past[-1]['path']}/256/{z}/{tx}/{ty}/{opts}.png"
    raw = get(url)
    im = Image.open(io.BytesIO(raw))
    out.append(f"\n{opts}: url {url}\n  mode {im.mode} size {im.size} info {dict((k, str(v)[:60]) for k, v in im.info.items())}")
    rgba = im.convert("RGBA")
    c = collections.Counter(rgba.getdata())
    out.append(f"  distinct colours {len(c)}; top 40:")
    for col, n in c.most_common(40):
        out.append("   #%02x%02x%02x%02x  %d" % (col + (n,)))
    out.append(f"  pixel at you ({px},{py}): #%02x%02x%02x%02x" % rgba.getpixel((px, py)))
    if im.mode == "P":
        pal = im.getpalette()[:48]; out.append(f"  palette start {pal}")
print("\n".join(out))
open("probe.txt", "w").write("\n".join(out))
