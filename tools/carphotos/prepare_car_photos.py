#!/usr/bin/env python3
"""
WorkshopNet · vehicle photos for the station apps.

Downloads freely licensed photos of the demo vehicles from Wikimedia Commons (candidates listed in
car_photos_manifest.json), removes the background (rembg / U2-Net), detects the wheels, decides whether
the photo shows the front or the rear of the car and which side, and writes for every vehicle:

    photos/<key>/front_l.png  front_r.png  rear_l.png  rear_r.png   (transparent PNG, same height)
    photos/<key>/views.properties                                   (wheel / body geometry per view)
    photos/<key>/credits.txt                                        (author, licence, source)

The missing side of a view is produced by mirroring. The apps read the folder at start-up
(working directory ./photos or ~/WorkshopNet/photos).

Wikimedia requires a contact (e-mail or web site) in the User-Agent of every automated request:
    python3 prepare_car_photos.py --contact you@example.com
Local photos (no download):
    python3 prepare_car_photos.py --local my_front.jpg --key vw_golf_4 [--hint front|rear]
"""
import argparse, io, json, os, re, sys, time, urllib.parse, urllib.request
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
OUT_H = 640          # height of the stored car image (px)
PAD = 0.04           # transparent margin around the car

# ---------------------------------------------------------------- download

def fetch(url, ua, tries=4):
    for k in range(tries):
        try:
            return urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': ua}), timeout=90).read()
        except urllib.error.HTTPError as e:
            if e.code == 429 and k < tries - 1:
                ra = e.headers.get('Retry-After')
                time.sleep(max(int(ra) if ra and ra.isdigit() else 0, 45 * (k + 1))); continue
            raise

def thumb_url(orig, width=960):
    # https://upload.wikimedia.org/wikipedia/commons/a/ab/Name.jpg -> .../thumb/a/ab/Name.jpg/1600px-Name.jpg
    m = re.match(r'(https://upload\.wikimedia\.org/wikipedia/commons)/(\w)/(\w\w)/(.+)$', orig)
    if not m: return orig
    return f'{m.group(1)}/thumb/{m.group(2)}/{m.group(3)}/{m.group(4)}/{width}px-{m.group(4)}'

# ---------------------------------------------------------------- segmentation

_session = None
def cutout(img):
    global _session
    from rembg import remove, new_session
    if _session is None: _session = new_session('u2net')
    rgba = remove(img.convert('RGB'), session=_session, post_process_mask=True)
    return rgba

def largest_component(mask):
    import cv2
    n, lab, stats, _ = cv2.connectedComponentsWithStats(mask.astype(np.uint8), 8)
    if n <= 1: return None, None
    i = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
    areas = sorted(stats[1:, cv2.CC_STAT_AREA], reverse=True)
    second = areas[1] / areas[0] if len(areas) > 1 else 0
    return lab == i, second

# ---------------------------------------------------------------- analysis

def analyse(rgba, hint=None):
    """Return (cropped RGBA image, geometry dict) or (None, reason)."""
    import cv2
    a = np.array(rgba)
    alpha = a[:, :, 3]
    comp, second = largest_component(alpha > 128)
    if comp is None: return None, 'no object'
    if second > 0.6: return None, 'more than one vehicle'
    H, W = comp.shape
    ys, xs = np.nonzero(comp)
    x0, x1, y0, y1 = xs.min(), xs.max(), ys.min(), ys.max()
    if x0 <= 2 or x1 >= W - 3: return None, 'vehicle cut at the image edge'
    if y0 <= 2: return None, 'roof cut'
    bw, bh = x1 - x0 + 1, y1 - y0 + 1
    if bw * bh < 0.12 * W * H: return None, 'vehicle too small'
    if not (1.0 < bw / bh < 4.2): return None, 'unusual aspect'
    # clean alpha: only the vehicle
    a[:, :, 3] = np.where(comp, alpha, 0)
    # the corner nearest to the camera is the lowest point of the silhouette (perspective)
    cols = np.arange(x0, x1 + 1)
    bottom = np.array([np.nonzero(comp[:, x])[0].max() if comp[:, x].any() else y0 for x in cols])
    xl = cols[int(np.argmax(bottom))]
    d = 1 if xl > (x0 + x1) / 2 else -1        # +1: near end on the right
    # licence plate (bright, low-saturation, flat rectangle) marks the face nearest to the camera
    hsv = cv2.cvtColor(a[:, :, :3], cv2.COLOR_RGB2HSV)
    pl = ((hsv[:, :, 2] > 170) & (hsv[:, :, 1] < 60) & comp).astype(np.uint8)
    pl[:int(y0 + 0.35 * bh)] = 0
    pl = cv2.morphologyEx(pl, cv2.MORPH_CLOSE, np.ones((5, 9), np.uint8))
    cnts, _ = cv2.findContours(pl, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    plates = []
    for c in cnts:
        (cx, cy), (w, h), ang = cv2.minAreaRect(c)
        if w < h: w, h = h, w
        if h < 0.03 * bh or w > 0.45 * bw: continue
        if 2.2 < w / h < 6.0 and cv2.contourArea(c) > 0.75 * w * h:
            plates.append((w * h, cx))
    if plates:
        px = max(plates)[1]
        d = 1 if px > (x0 + x1) / 2 else -1
    # wheel positions from the 3/4-view template (can be corrected in the app: Shift + drag)
    def at(u): return x1 - u * bw if d > 0 else x0 + u * bw
    near = (at(0.30), y0 + 0.80 * bh, 0.20 * bh)
    far = (at(0.87), y0 + 0.66 * bh, 0.15 * bh)
    # front or rear?
    face = hint
    if face is None:
        hsv = cv2.cvtColor(a[:, :, :3], cv2.COLOR_RGB2HSV)
        red = ((hsv[:, :, 0] < 8) | (hsv[:, :, 0] > 170)) & (hsv[:, :, 1] > 120) & (hsv[:, :, 2] > 90) & comp
        body_red = red.sum() / comp.sum()
        if body_red > 0.08: return None, 'red vehicle: front/rear unknown (use --hint)'
        xe = x1 if d > 0 else x0
        zone = np.zeros_like(comp)
        lo, hi = sorted((xe, int(near[0])))
        zone[int(y0 + 0.15 * bh):int(y0 + 0.75 * bh), lo:hi + 1] = True
        r_near = (red & zone).sum() / max(1, (comp & zone).sum())
        face = 'rear' if r_near > 0.006 else 'front'
    # visible side: front view with the face on the left -> left side visible
    face_left = (d < 0) if face == 'front' else (d > 0)
    side = ('L' if face_left else 'R') if face == 'front' else ('R' if face_left else 'L')
    # crop + pad + scale
    m = int(PAD * bh)
    cx0, cy0, cx1, cy1 = max(0, x0 - m), max(0, y0 - m), min(W, x1 + m + 1), min(H, y1 + m + 1)
    crop = Image.fromarray(a).crop((cx0, cy0, cx1, cy1))
    s = OUT_H / crop.height
    crop = crop.resize((max(1, round(crop.width * s)), OUT_H), Image.LANCZOS)
    def nx(x): return round((x - cx0) * s / crop.width, 4)
    def ny(y): return round((y - cy0) * s / crop.height, 4)
    def nr(r): return round(r * s / crop.height, 4)
    geo = dict(face=face, side=side, x0=nx(x0), x1=nx(x1), y0=ny(y0), y1=ny(y1),
               nx=nx(near[0]), ny=ny(near[1]), nr=nr(near[2]), fx=nx(far[0]), fy=ny(far[1]), fr=nr(far[2]),
               aspect=round(crop.width / crop.height, 4))
    return crop, geo

def mirror(img, g):
    m = dict(g)
    for k in ('x0', 'x1'): pass
    m['x0'], m['x1'] = round(1 - g['x1'], 4), round(1 - g['x0'], 4)
    m['nx'], m['fx'] = round(1 - g['nx'], 4), round(1 - g['fx'], 4)
    m['side'] = 'R' if g['side'] == 'L' else 'L'
    m['mirrored'] = True
    return img.transpose(Image.FLIP_LEFT_RIGHT), m

# ---------------------------------------------------------------- output

NEAR_LEFT = {'front_l': True, 'front_r': False, 'rear_l': False, 'rear_r': True}

def refine_wheels(img, view, g):
    """Wheel centres from the dark tyre pixels standing on the silhouette bottom (near end known from the view name)."""
    import cv2
    a = np.array(img.convert('RGBA')); H, W = a.shape[:2]
    m = a[:, :, 3] > 128
    if not m.any(): return g
    ys, xs = np.nonzero(m); x0, x1, y0, y1 = xs.min(), xs.max(), ys.min(), ys.max(); bw, bh = x1 - x0 + 1, y1 - y0 + 1
    hsv = cv2.cvtColor(a[:, :, :3], cv2.COLOR_RGB2HSV)
    dark = m & (hsv[:, :, 2] < 80) & (hsv[:, :, 1] < 100)
    dark[:int(y0 + 0.55 * bh)] = False
    cnt = dark.sum(0).astype(float)
    k = max(3, int(0.03 * bw)); cnt = np.convolve(cnt, np.ones(k) / k, 'same')
    bottom = np.array([np.nonzero(m[:, x])[0].max() if m[:, x].any() else y0 for x in range(W)])
    nl = NEAR_LEFT[view]
    def at(u): return int(x0 + u * bw) if nl else int(x1 - u * bw)
    res = []
    for ua, ub, dflt, rdef in ((0.18, 0.58, 0.40, 0.20), (0.72, 0.98, 0.88, 0.16)):
        lo, hi = sorted((at(ua), at(ub)))
        seg = cnt[lo:hi + 1]
        x = lo + int(np.argmax(seg)) if seg.size and seg.max() > 0.10 * bh else at(dflt)
        yb = float(bottom[max(0, x - 2):x + 3].max())
        col = np.nonzero(dark[:, x])[0]
        r = min(max(0.5 * (yb - col.min()), 0.11 * bh), 0.27 * bh) if col.size else rdef * bh
        res.append((x, yb - r, r))
    (nx, ny, nr), (fx, fy, fr) = res
    if fr > nr * 1.05: fr = nr * 0.9; fy = bottom[max(0, int(fx) - 2):int(fx) + 3].max() - fr
    g = dict(g)
    g.update(nx=round(nx / W, 4), ny=round(ny / H, 4), nr=round(nr / H, 4), fx=round(fx / W, 4), fy=round(fy / H, 4), fr=round(fr / H, 4))
    return g

def save_vehicle(key, views, credits, outdir):
    d = os.path.join(outdir, key)
    os.makedirs(d, exist_ok=True)
    lines = [f'# vehicle photo geometry for {key} (normalised to the image)']
    for name, (img, g) in views.items():
        g = refine_wheels(img, name, g)
        img.save(os.path.join(d, name + '.png'))
        for k, v in g.items(): lines.append(f'{name}.{k}={v}')
    open(os.path.join(d, 'views.properties'), 'w').write('\n'.join(lines) + '\n')
    open(os.path.join(d, 'credits.txt'), 'w').write('\n'.join(credits) + '\n')

def complete(views):
    """Fill the four corner views by mirroring."""
    for face in ('front', 'rear'):
        l, r = face + '_l', face + '_r'
        if l in views and r not in views: views[r] = mirror(*views[l])
        if r in views and l not in views: views[l] = mirror(*views[r])
    return views

API = 'https://commons.wikimedia.org/w/api.php?'
FRONT = re.compile(r'Frontansicht|front|vorne|Vorderansicht|avant', re.I)
REAR = re.compile(r'Heckansicht|rear|\bheck\b|hinten|arri[eè]re|back', re.I)
BAD = re.compile(r'interior|innen|cockpit|engine|motor\b|dashboard|logo|badge|emblem|felge|seat|kofferraum|race|crash|unfall|wrack|polizei|police|taxi|tuning|stretch|detail|lamp|light|grill|night|nacht|convoy|parade|button|screen|cluster|selector|cargo|control|instrument|steering|infotainment|display|key\\b|boot|trunk|mirror|wheel|rim|tyre|tire|exhaust|headlamp|taillamp', re.I)
GOOD = re.compile(r'M 93|Frontansicht|Heckansicht|\(\d{4}-\d\d-\d\d\)|1X7A|Kevauto|IMG_', re.I)

def candidates(cats, ua, n=300):
    files = []
    for cat in cats:
        cont = {}
        while len(files) < n:
            q = dict(action='query', format='json', generator='categorymembers', gcmtitle='Category:' + cat, gcmtype='file', gcmlimit=50,
                     prop='imageinfo', iiprop='url|size|mime|extmetadata', iiurlwidth=960, **cont)
            r = json.loads(fetch(API + urllib.parse.urlencode(q), ua))
            for p in (r.get('query', {}).get('pages', {}) or {}).values():
                ii = p['imageinfo'][0]; m = ii.get('extmetadata', {})
                files.append(dict(title=p['title'], url=ii['url'], thumb=ii.get('thumburl'), page=ii['descriptionurl'], w=ii['width'], h=ii['height'], mime=ii['mime'],
                                  lic=m.get('LicenseShortName', {}).get('value', ''), artist=re.sub('<[^>]+>', '', m.get('Artist', {}).get('value', '')).strip()[:80]))
            if 'continue' not in r: break
            cont = {'gcmcontinue': r['continue']['gcmcontinue']}
            time.sleep(2.0)
        if files: break
    ok = [f for f in files if f['mime'] == 'image/jpeg' and f['w'] >= 1600 and f['w'] > 1.2 * f['h'] and not BAD.search(f['title'])
          and re.search(r'CC|Public domain|PD|GFDL', f['lic'])]
    ok.sort(key=lambda f: (0 if FRONT.search(f['title']) or REAR.search(f['title']) else 1, 0 if GOOD.search(f['title']) else 1, -min(f['w'], 4000)))
    return ok

def process_vehicle(key, cands, ua, outdir, max_try=10):
    views, credits = {}, []
    for c in cands[:max_try + 4]:
        if 'front_l' in views and 'rear_l' in views or ('front_l' in views or 'front_r' in views) and ('rear_l' in views or 'rear_r' in views): break
        title = c['title']
        hint = 'front' if re.search(r'Frontansicht|front|vorne|Vorderansicht', title, re.I) else 'rear' if re.search(r'Heckansicht|rear|\bheck\b|hinten|back', title, re.I) else None
        time.sleep(6.0)
        try:
            raw = fetch(thumb_url(c['url'].split('?')[0]), ua)
            img = Image.open(io.BytesIO(raw)); img.load()
        except Exception as e:
            print(f'   ✗ {title[5:60]} download: {e}'); continue
        crop, geo = analyse(cutout(img), hint)
        if crop is None:
            print(f'   ✗ {title[5:60]} — {geo}'); continue
        name = geo['face'] + '_' + geo['side'].lower()
        if name in views or (geo['face'] + '_' + ('r' if geo['side'] == 'L' else 'l')) in views:
            continue
        geo['source'] = c['page'].split('?')[0]
        views[name] = (crop, geo)
        credits.append(f"{name}: \"{title[5:]}\" by {c.get('artist') or 'unknown'}, {c.get('lic')}, Wikimedia Commons, {c['page']}")
        print(f'   ✓ {title[5:60]} → {name}')
        time.sleep(1.5)
    if not views: print(f'   no usable photo for {key}'); return False
    save_vehicle(key, complete(views), credits, outdir)
    return True

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--contact', help='your e-mail or web site (Wikimedia User-Agent policy)')
    ap.add_argument('--out', default=os.path.join(os.path.dirname(HERE), '..', 'photos'))
    ap.add_argument('--only', nargs='*')
    ap.add_argument('--local', nargs='*')
    ap.add_argument('--key')
    ap.add_argument('--hint')
    ap.add_argument('--side', help='L or R: side of the vehicle that is visible (front photo: front on the left = L; rear photo: rear on the right = L)')
    a = ap.parse_args()
    out = os.path.abspath(a.out)
    if a.local:
        views, credits = {}, []
        for f in a.local:
            crop, geo = analyse(cutout(Image.open(f)), a.hint)
            if crop is not None and a.side and a.side.upper() != geo['side']:
                for k in ('nx', 'fx'): geo[k] = round(geo['x0'] + geo['x1'] - geo[k], 4)
                geo['side'] = a.side.upper()
            print(f, '→', geo if crop is None else geo['face'] + '_' + geo['side'].lower())
            if crop is not None:
                views[geo['face'] + '_' + geo['side'].lower()] = (crop, geo)
                credits.append(f'{os.path.basename(f)}: own photo')
        if views: save_vehicle(a.key or 'local', complete(views), credits, out)
        review(out)
        return
    if not a.contact:
        sys.exit('Wikimedia needs a contact in the User-Agent: --contact you@example.com')
    ua = f'WorkshopNetCarPhotos/1.0 ({a.contact})'
    man = json.load(open(os.path.join(HERE, 'car_photos_manifest.json')))
    ok = 0
    for key, cands in man.items():
        if a.only and key not in a.only: continue
        if os.path.exists(os.path.join(out, key, 'views.properties')):
            print(f'{key}: already done'); ok += 1; continue
        print(key)
        try:
            ok += process_vehicle(key, candidates(cands['categories'], ua), ua, out)
        except Exception as e:
            print(f'   {key}: {e}')
    print(f'done: {ok}/{len(man)} vehicles → {out}')
    review(out)

def review(out):
    """Contact sheet photos/_review.jpg: every vehicle, front-left and rear-left view."""
    from PIL import ImageDraw
    keys = sorted(k for k in os.listdir(out) if os.path.isfile(os.path.join(out, k, 'views.properties')))
    if not keys: return
    cw, ch = 420, 190
    sheet = Image.new('RGB', (2 * cw, ch * len(keys)), (220, 222, 228))
    dr = ImageDraw.Draw(sheet)
    for i, k in enumerate(keys):
        for j, v in enumerate(('front_l', 'rear_l')):
            p = os.path.join(out, k, v + '.png')
            if not os.path.exists(p): continue
            im = Image.open(p).convert('RGBA'); im.thumbnail((cw - 10, ch - 26))
            sheet.paste(im, (j * cw + 5, i * ch + 22), im)
            dr.text((j * cw + 6, i * ch + 4), f'{k} · {v}', fill=(10, 15, 42))
    sheet.save(os.path.join(out, '_review.jpg'), quality=85)
    print('review sheet:', os.path.join(out, '_review.jpg'))

if __name__ == '__main__':
    main()
