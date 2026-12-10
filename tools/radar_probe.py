# Reads the latest Rain Viewer radar round a point and reports rain strength near it.
import json, urllib.request, io, math
from PIL import Image
UA = {"User-Agent": "RideWeather probe (personal app)"}
get = lambda u: urllib.request.urlopen(urllib.request.Request(u, headers=UA), timeout=20).read()
UB = """63615914 66635a19 69665c1e 6c685d24 6f6b5f29 726e612e 75706234 78736439 7c75653e 7f786744 827b6949 857d6a4e 88806c54 8b826d59 8e856f5e 92887164 9e93756e aa9e7978 b6a97e82 c2b4828c cec08796 d2c48ba0 d6c88faa dacc93b4 ded097be 88ddeeff 6cd1ebff 51c5e8ff 36bae5ff 1baee2ff 00a3e0ff 009ad5ff 0091caff 0088bfff 007fb4ff 0077aaff 0070a3ff 00699cff 006295ff 005b8eff 005588ff 005180ff 004e78ff 004a70ff 004768ff ffee00ff ffe000ff ffd200ff ffc500ff ffb700ff ffaa00ff""".split()
LUT = {tuple(int(h[i:i+2], 16) for i in (0, 2, 4, 6)): -10 + k for k, h in enumerate(UB)}
lat, lon, z = 53.016, -1.732, 7   # Ashbourne
maps = json.loads(get("https://api.rainviewer.com/public/weather-maps.json")); host, past = maps["host"], maps["radar"]["past"]
gx = (lon + 180) / 360 * (1 << z) * 256; r = math.radians(lat); gy = (1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * (1 << z) * 256
out = []
tx, ty = int(gx // 256), int(gy // 256)
for f in past:
    im = Image.open(io.BytesIO(get(f"{host}{f['path']}/256/{z}/{tx}/{ty}/2/0_0.png"))).convert("RGBA")
    n = sum(1 for c in im.getdata() if c[3] > 0)
    out.append(f"{(f['time'] % 86400) // 3600:02d}:{(f['time'] % 3600) // 60:02d} UTC  rainy pixels in the whole tile: {n}")
for f in past[-1:]:
    tx, ty = int(gx // 256), int(gy // 256); px, py = int(gx % 256), int(gy % 256)
    im = Image.open(io.BytesIO(get(f"{host}{f['path']}/256/{z}/{tx}/{ty}/2/0_0.png"))).convert("RGBA")
    def d(x, y):
        if not (0 <= x < 256 and 0 <= y < 256): return None
        c = im.getpixel((x, y)); return None if c[3] == 0 else LUT.get(c, '?')
    out.append(f"frame {f['time']} ({(f['time'] % 86400) // 3600:02d}:{(f['time'] % 3600) // 60:02d} UTC)  you at px ({px},{py})")
    for dy in range(-6, 7):
        out.append("  " + " ".join(("  ." if d(px+dx, py+dy) is None else f"{d(px+dx, py+dy):>3}") for dx in range(-12, 13)))
    vals = [d(px+dx, py+dy) for dx in range(-14, 15) for dy in range(-14, 15)]
    vals = [v for v in vals if isinstance(v, int)]
    out.append(f"  within ~10 km: {len(vals)} rainy px of 841; dBZ min {min(vals) if vals else '-'} max {max(vals) if vals else '-'}")
print("\n".join(out)); open("probe.txt", "w").write("\n".join(out))
