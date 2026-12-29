// TrackR launch page. One phone and one set of 384 coins stay on screen for the whole page; scrolling rearranges them.
// The coin counts are real: they come from the demo month (₹38,484) and the sample bill (₹2,845) in the app.
import * as THREE from 'three';

const N = 384, COIN_H = .17;             // coin thickness, in coin radii
const GOLD = '#F0B23C', MINT = '#4FD8A0', NIGHT = '#04110C';
const BILL = [['Paneer Tikka', '320'], ['Chicken Ghee Roast', '420'], ['Dal Makhani', '280'], ['Butter Naan x 4', '240'], ['Mutton Biryani', '450'], ['Fresh Lime Soda x 2', '180'],
  ['Kingfisher Pint x 3', '750'], ['Discount', '-190'], ['Service charge', '60'], ['GST', '85'], ['VAT on liquor', '150'], ['Tip', '100'], ['Total', '₹2,845']]; // same as backend/app/samplebill.py
const $ = (q, el = document) => el.querySelector(q), $$ = (q, el = document) => [...el.querySelectorAll(q)];
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)), ease = t => t * t * (3 - 2 * t);
const damp = (a, b, rate, dt) => a + (b - a) * (1 - Math.exp(-rate * dt));
const sections = $$('main > section');

// ---------- page controls (these work without 3D too) ----------

const ui = { paused: calm, screen: 'shop', touched: new Set() };

function setPaused(p) {
  ui.paused = p;
  document.body.classList.toggle('flowing', !p);
}
setPaused(ui.paused);

const pick = f => $$('.feature', f.parentElement).forEach(x => {
  x.classList.toggle('on', x === f);
  $('h2 button', x).setAttribute('aria-pressed', x === f);
});
$$('.feature').forEach(f => {
  const h = $('h2', f), b = document.createElement('button');
  b.type = 'button'; b.append(...h.childNodes); h.append(b);
  f.onclick = e => { if (e.target.closest('a')) return; ui.touched.add(sections.indexOf(f.closest('section'))); pick(f); };
});
$$('.feature:first-child').forEach(pick);

$('#waitlist').onsubmit = async e => {
  e.preventDefault();
  const form = e.target, input = $('#email'), msg = $('#msg'), btn = $('button', form), email = input.value.trim();
  const say = (text, cls) => { msg.textContent = text; msg.className = cls; input.setAttribute('aria-invalid', cls === 'bad'); };
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) { say('Enter a full email address, like you@gmail.com.', 'bad'); return input.focus(); }
  btn.disabled = true;
  try {
    const r = await fetch('/api/waitlist', { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email, website: form.website.value }) });
    if (r.ok) { say('You’re on the list. We’ll email you when TrackR is ready.', 'good'); $('.row', form).hidden = true; $('.row', form).style.display = 'none'; $('label', form).style.display = 'none'; }
    else say(r.status === 429 ? 'Too many tries from here. Wait a few minutes, then try again.'
      : r.status === 503 ? 'Sign-ups aren’t open yet. Star the GitHub repo to follow along.'
      : 'That address wasn’t accepted. Check it and try again.', 'bad');
  } catch { say('Couldn’t reach TrackR. Check your connection and try again.', 'bad'); }
  btn.disabled = false;
};

// ---------- 3D ----------

const canvas = $('#stage');
let renderer;
try { renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: 'high-performance' }); }
catch {
  document.body.classList.add('no3d'); setPaused(true);
  ['late', 'home', 'nudge', 'split', 'map', 'chat', 'start'].forEach((n, i) => {
    const im = new Image(); im.src = `/site/screens/${n}.webp`; im.alt = 'TrackR on a phone'; im.className = 'still'; im.loading = 'lazy'; sections[i].append(im);
  });
}
if (renderer) start().catch(e => { console.error(e); });

async function start() {
  const mobile = () => innerWidth <= 820;
  await Promise.race([Promise.all(['₹', 'हिन्दी', 'ಕನ್ನಡ', 'தமிழ்', 'తెలుగు', 'മലയാളം', 'বাংলা', 'ગુજરાતી', 'ਪੰਜਾਬੀ', 'ଓଡ଼ିଆ']
    .map(t => document.fonts.load('700 100px Anek', t))), new Promise(r => setTimeout(r, 2500))]);

  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.05;
  const scene = new THREE.Scene(), camera = new THREE.PerspectiveCamera(32, 1, .1, 60), stage = new THREE.Group();
  scene.add(stage);
  scene.environment = studio();
  const key = new THREE.DirectionalLight('#FFF1D6', 2.2); key.position.set(3, 6, 6); scene.add(key);

  // A dark studio with a few soft lights, so the metal has something to reflect.
  function studio() {
    const s = new THREE.Scene(); s.background = new THREE.Color('#0A1F17');
    const lamp = (color, power, x, y, z, w, h) => {
      const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshBasicMaterial({ color: new THREE.Color(color).multiplyScalar(power), side: THREE.DoubleSide }));
      m.position.set(x, y, z); m.lookAt(0, 0, 0); s.add(m);
    };
    lamp('#FFFFFF', 9, 0, 9, 3, 9, 4); lamp('#FFE3B0', 7, 8, 3, 6, 3, 7); lamp('#7FF0C2', 5, -9, 2, 3, 3, 8); lamp('#FFFFFF', 3, 0, 1, 11, 7, 2);
    const pm = new THREE.PMREMGenerator(renderer), t = pm.fromScene(s, .03).texture; pm.dispose(); return t;
  }

  const draw = (w, h, f) => { const c = document.createElement('canvas'); c.width = w; c.height = h; f(c.getContext('2d'), w, h); return c; };
  const texture = (c, srgb = true) => { const t = new THREE.CanvasTexture(c); if (srgb) t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8; return t; };

  // ----- coins -----

  function coinGeometry(seg) {
    const h = COIN_H / 2, p = [[0, h * .72], [.8, h * .72], [.84, h], [.95, h], [1, h * .7], [1, .001]];
    const g = new THREE.LatheGeometry([...p, ...p.map(([x, y]) => [x, -y]).reverse()].map(a => new THREE.Vector2(...a)).reverse(), seg);
    const pos = g.attributes.position, uv = g.attributes.uv;
    for (let i = 0; i < pos.count; i++) { // print the face flat across the coin, readable from both sides
      const x = pos.getX(i) * (pos.getY(i) < 0 ? -1 : 1);
      uv.setXY(i, (x + 1) / 2, (1 - pos.getZ(i)) / 2);
    }
    return g;
  }
  const face = (text, size, fg, bg) => draw(256, 256, (c, w) => {
    c.fillStyle = bg; c.fillRect(0, 0, w, w); c.fillStyle = fg; c.textAlign = 'center'; c.textBaseline = 'alphabetic';
    c.font = `800 ${size}px Anek`; const fit = Math.min(1, 178 / c.measureText(text).width); c.font = `800 ${size * fit}px Anek`;
    const m = c.measureText(text); c.fillText(text, w / 2, w / 2 + (m.actualBoundingBoxAscent - m.actualBoundingBoxDescent) / 2);
  });
  const coinMat = (text, size, extra = {}) => new THREE.MeshStandardMaterial({ metalness: .82, roughness: .3, map: texture(face(text, size, '#8a8a8a', '#ffffff')),
    bumpMap: texture(face(text, size, '#ffffff', '#555555'), false), bumpScale: 1.4, ...extra });
  const coins = new THREE.InstancedMesh(coinGeometry(mobile() ? 20 : 30), coinMat('₹', 170), N);
  coins.frustumCulled = false; stage.add(coins);

  // Ten bigger coins, one for each language.
  const words = ['हिन्दी', 'ಕನ್ನಡ', 'தமிழ்', 'తెలుగు', 'മലയാളം', 'मराठी', 'বাংলা', 'ગુજરાતી', 'ਪੰਜਾਬੀ', 'ଓଡ଼ିଆ'];
  const big = words.map((w, i) => {
    const m = new THREE.Mesh(coinGeometry(48), coinMat(w, 110, { color: i % 2 ? MINT : GOLD, map: texture(face(w, 110, '#10291f', '#ffffff')) }));
    m.rotation.x = Math.PI / 2; stage.add(m); return m;
  });

  // ----- phone -----

  const W = 1.94, H = 4.12, R = .25, D = .17;
  const rounded = (w, h, r) => { const s = new THREE.Shape(), x = -w / 2, y = -h / 2;
    s.moveTo(x + r, y); s.lineTo(x + w - r, y); s.absarc(x + w - r, y + r, r, -Math.PI / 2, 0); s.lineTo(x + w, y + h - r); s.absarc(x + w - r, y + h - r, r, 0, Math.PI / 2);
    s.lineTo(x + r, y + h); s.absarc(x + r, y + h - r, r, Math.PI / 2, Math.PI); s.lineTo(x, y + r); s.absarc(x + r, y + r, r, Math.PI, Math.PI * 1.5); return s; };
  const phone = new THREE.Group(); stage.add(phone);
  const metal = new THREE.MeshStandardMaterial({ color: '#33463E', metalness: .9, roughness: .28 }), dark = new THREE.MeshStandardMaterial({ color: '#050807', metalness: .3, roughness: .15 });
  const bodyG = new THREE.ExtrudeGeometry(rounded(W - .06, H - .06, R - .03), { depth: D - .06, bevelSize: .03, bevelThickness: .03, bevelSegments: 5, curveSegments: 14 });
  bodyG.translate(0, 0, -(D - .06) / 2);
  phone.add(new THREE.Mesh(bodyG, metal));
  const add = (g, m, x, y, z) => { const o = new THREE.Mesh(g, m); o.position.set(x, y, z); phone.add(o); return o; };
  add(new THREE.ShapeGeometry(rounded(W - .05, H - .05, R - .025), 14), dark, 0, 0, D / 2 + .001);
  const sg = new THREE.ShapeGeometry(rounded(W - .13, H - .13, R - .06), 14);
  { const p = sg.attributes.position; for (let i = 0; i < p.count; i++) sg.attributes.uv.setXY(i, p.getX(i) / (W - .13) + .5, p.getY(i) / (H - .13) + .5); }
  const screen = add(sg, new THREE.MeshBasicMaterial({ color: '#fff', toneMapped: false }), 0, 0, D / 2 + .003);
  add(new THREE.CircleGeometry(.042, 24), dark, 0, H / 2 - .165, D / 2 + .005);
  add(new THREE.BoxGeometry(.03, .5, .07), metal, W / 2 + .005, .75, 0); add(new THREE.BoxGeometry(.03, .27, .07), metal, W / 2 + .005, .2, 0);
  { // back: a matte panel with a pause mark, and cameras
    const back = add(new THREE.ShapeGeometry(rounded(W - .06, H - .06, R - .03), 14), new THREE.MeshStandardMaterial({ color: '#0E4A35', metalness: .35, roughness: .45 }), 0, 0, -D / 2 - .001); back.rotation.y = Math.PI;
    for (const x of [-.17, .17]) add(new THREE.BoxGeometry(.17, .62, .02), new THREE.MeshStandardMaterial({ color: MINT, metalness: .6, roughness: .3 }), x, -.1, -D / 2 - .01);
    for (const y of [1.6, 1.18]) { const c = add(new THREE.CylinderGeometry(.17, .18, .07, 32), metal, .6, y, -D / 2 - .03); c.rotation.x = Math.PI / 2; const l = add(new THREE.CircleGeometry(.12, 32), dark, .6, y, -D / 2 - .067); l.rotation.y = Math.PI; }
  }

  const loader = new THREE.TextureLoader(), screens = {};
  const getScreen = n => screens[n] ??= loader.loadAsync(`/site/screens/${n}.webp`).then(t => { t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = renderer.capabilities.getMaxAnisotropy(); renderer.initTexture(t); return t; });
  screen.material.map = await getScreen('shop').catch(() => null);
  const rest = () => ['late', 'home', 'labels', 'nudge', 'buy', 'bill', 'split', 'map', 'chat', 'start'].forEach(n => getScreen(n).catch(() => { delete screens[n]; }));
  (window.requestIdleCallback || setTimeout)(rest, { timeout: 1500 });

  // ----- props: the tray the stacks stand on, the map on it, and the receipt -----

  const FLOOR = -2.12;
  const trayG = new THREE.ExtrudeGeometry(rounded(3, 2.3, .22), { depth: .05, bevelSize: .03, bevelThickness: .03, bevelSegments: 3, curveSegments: 10 }); trayG.rotateX(-Math.PI / 2);
  const tray = new THREE.Mesh(trayG, new THREE.MeshStandardMaterial({ color: '#0D3B2A', metalness: .3, roughness: .5 })); stage.add(tray);
  const mapG = new THREE.ShapeGeometry(rounded(2.96, 2.26, .2), 10); { const p = mapG.attributes.position; for (let i = 0; i < p.count; i++) mapG.attributes.uv.setXY(i, p.getX(i) / 2.96 + .5, p.getY(i) / 2.26 + .5); } mapG.rotateX(-Math.PI / 2);
  const map = new THREE.Mesh(mapG, new THREE.MeshBasicMaterial({ transparent: true, map: texture(draw(1024, 782, (c, w, h) => {
    c.fillStyle = '#0F4631'; c.fillRect(0, 0, w, h);
    c.fillStyle = '#17604A'; c.beginPath(); c.ellipse(300, 560, 120, 70, .4, 0, 7); c.ellipse(800, 180, 90, 60, -.3, 0, 7); c.fill();
    c.strokeStyle = '#2C7D5F'; c.lineWidth = 5;
    for (let i = -6; i < 16; i++) { c.beginPath(); c.moveTo(i * 92, -10); c.lineTo(i * 92 + 190, h + 10); c.moveTo(-10, i * 84); c.lineTo(w + 10, i * 84 - 130); c.stroke(); }
    c.strokeStyle = '#63C79D'; c.lineWidth = 15; c.beginPath(); c.moveTo(-10, 640); c.bezierCurveTo(330, 560, 480, 420, 560, -10); c.moveTo(-10, 210); c.bezierCurveTo(400, 260, 700, 420, w + 10, 690); c.stroke();
  })) })); stage.add(map);

  const RW = 1.35, RH = 2.35;
  const paperG = new THREE.PlaneGeometry(RW, RH, 1, 40); { const p = paperG.attributes.position; for (let i = 0; i < p.count; i++) { const v = p.getY(i) / RH; p.setZ(i, Math.sin(v * 5) * .07 + (v < -.3 ? (v + .3) ** 2 * 5 : 0)); } paperG.computeVertexNormals(); }
  const receipt = new THREE.Mesh(paperG, new THREE.MeshStandardMaterial({ side: THREE.DoubleSide, roughness: .9, transparent: true, alphaTest: .4, envMapIntensity: .7, map: texture(draw(540, 940, (c, w, h) => {
    c.fillStyle = '#FBF8EE'; c.beginPath(); c.moveTo(0, 0); c.lineTo(w, 0); c.lineTo(w, h - 22); for (let i = 0; i <= 18; i++) c.lineTo(w - (i + .5) * 30, h - (i % 2 ? 22 : 0)); c.lineTo(0, h - 22); c.fill();
    c.fillStyle = '#1B2621'; c.textAlign = 'center'; c.font = '800 44px Anek'; c.fillText('Copper Lantern', w / 2, 84); c.font = '500 28px Anek'; c.fillText('Kitchen & Bar, Indiranagar', w / 2, 122);
    c.fillRect(34, 150, w - 68, 3);
    BILL.forEach(([n, a], i) => { const y = 200 + i * 48, last = i === BILL.length - 1; if (last) c.fillRect(34, y - 26, w - 68, 3); c.font = last ? '800 44px Anek' : '500 30px Anek';
      c.textAlign = 'left'; c.fillText(n, 34, y + (last ? 24 : 0)); c.textAlign = 'right'; c.fillText(a, w - 34, y + (last ? 24 : 0)); });
  })) })); stage.add(receipt);

  // ----- where every coin goes in every section -----

  const rand = (() => { let s = 7; return () => (s = (s * 16807) % 2147483647) / 2147483647; })();
  const FLAT = new THREE.Quaternion(), FRONT = new THREE.Quaternion().setFromEuler(new THREE.Euler(Math.PI / 2, 0, 0)), UP = new THREE.Vector3(0, 1, 0);
  const shape = () => ({ p: new Float32Array(N * 3), q: new Float32Array(N * 4), s: new Float32Array(N), c: new Float32Array(N * 3), labels: [], n: 0 });
  const tmpC = new THREE.Color(), tmpQ = new THREE.Quaternion();
  const put = (f, x, y, z, q, s, color) => { const i = f.n++; if (i >= N) return; f.p.set([x, y, z], i * 3); f.q.set([q.x, q.y, q.z, q.w], i * 4); f.s[i] = s; tmpC.set(color).toArray(f.c, i * 3); };
  const fill = f => { while (f.n < N) put(f, .6, FLOOR, -.4, FLAT, 0, GOLD); return f; };
  const stack = (f, x, z, count, r, color, label, value) => {
    const h = COIN_H * r;
    for (let k = 0; k < count; k++) put(f, x + (rand() - .5) * r * .12, FLOOR + .1 + h * (k + .5), z + (rand() - .5) * r * .12, tmpQ.setFromAxisAngle(UP, rand() * 6.3), r, color);
    if (label) f.labels.push([label, value, x, FLOOR + .1 + h * count, z]);
  };

  // 0: coins drain away from behind the phone in three spiral arms; positions depend on time, see hero()
  const ARMS = 3, DRAIN = 51, IN = .75, OUT = 2.85;
  const f0 = shape(); for (let i = 0; i < N; i++) put(f0, 0, 0, 0, FLAT, i < DRAIN ? 1 : 0, GOLD);

  // 1: the month by category, 1 coin = ₹100
  const f1 = shape();
  [['Groceries', 8723, '#F4722B', -.15, -.45], ['Food delivery', 8638, '#2F86EA', .6, -.45], ['Dining out', 6720, '#12B892', 1.35, -.45], ['Transport', 4132, '#F07FB0', 2.1, -.45],
    ['Shopping', 3741, '#F2A60D', .2, .5], ['Health', 2808, '#EF4B4B', .9, .5], ['Bills', 2458, '#22A03A', 1.6, .5], ['The rest', 1264, '#A9B5AF', 2.25, .5]]
    .forEach(([n, v, c, x, z]) => stack(f1, x + .08, z, Math.round(v / 100), .2, c, n, '₹' + v.toLocaleString('en-IN')));
  fill(f1).scale = '1 coin = ₹100';

  // 2: a pause sign, two bars of 192 coins
  const f2 = shape();
  for (let b = 0; b < 2; b++) for (let l = 0; l < 2; l++) for (let r = 0; r < 24; r++) for (let c = 0; c < 4; c++) put(f2, .95 + b * 1.12 + (c - 1.5) * .185, (r - 11.5) * .176, -.15 - l * .09, FRONT, .088, MINT);

  // 3: who pays what, 1 coin = ₹10
  const f3 = shape(), people = [['Me', 801.05, 2, MINT, .22, .55], ['Friend 1, with drinks', 1692.52, 4, '#F2A60D', 1.12, .3], ['Friend 2, veg', 351.43, 1, '#B9E36B', 2.0, .6]];
  people.forEach(([n, v, cols, color, x, z]) => { const total = Math.round(v / 10); for (let k = 0; k < cols; k++) stack(f3, x + (cols > 1 ? (k % 2 - .5) * .41 : 0), z + (cols > 2 ? (k >> 1) * -.42 : 0), Math.floor(total / cols) + (k < total % cols), .19, color, k ? '' : n, '₹' + v.toLocaleString('en-IN', { minimumFractionDigits: 2 }));
    if (cols > 1) f3.labels.at(-1)[2] = x; });
  fill(f3).scale = '1 coin = ₹10';

  // 4: places on the map, 1 coin = ₹50
  const f4 = shape();
  [['Fresh Basket', 3529, 1.95, -.35], ['Copper Lantern', 2845, 1.05, -.72], ['Wellness Pharmacy', 2808, 1.35, .55], ['Sri Sagar Darshini', 1956, .55, .6], ['Brew Theory Cafe', 1919, .1, -.4], ['Indian Oil', 1765, 2.2, .45]]
    .forEach(([n, v, x, z], i) => stack(f4, x, z, Math.round(v / 50), .15, i % 2 ? MINT : GOLD, n, '₹' + v.toLocaleString('en-IN')));
  stack(f4, .85, .85, 16, .15, GOLD);
  fill(f4).scale = '1 coin = ₹50';

  // 5: a halo that carries the ten language coins
  const f5 = shape(), halo = (a, k = 1) => [Math.cos(a) * 2.02 * k, Math.sin(a) * 2.42 * k];
  for (let i = 0; i < N; i++) { const a = i / N * Math.PI * 2, r = i % 3 - 1; const [x, y] = halo(a, 1 + r * .035); put(f5, x, y, -.35 + r * .03, FRONT, .052, i % 3 === 1 ? MINT : GOLD); }

  // 6: the coins you kept, as a rupee sign
  const f6 = shape();
  { const c = draw(300, 300, (c, w) => { c.font = '800 300px Anek'; c.textAlign = 'center'; c.fillText('₹', w / 2, 255); }).getContext('2d').getImageData(0, 0, 300, 300).data;
    let step = 14, pts = [];
    for (; step > 3; step -= .25) { pts = []; for (let r = 0, y = step / 2; y < 300; y += step * .87, r++) for (let x = r % 2 ? step : step / 2; x < 300; x += step) if (c[((y | 0) * 300 + (x | 0)) * 4 + 3] > 128) pts.push([x, y]); if (pts.length > N * .72) break; }
    const ys = pts.map(p => p[1]), top = Math.min(...ys), k = 3.75 / (Math.max(...ys) - top || 1), mx = pts.reduce((s, p) => s + p[0], 0) / (pts.length || 1);
    pts.slice(0, N).forEach(([x, y]) => put(f6, (x - mx) * k - 1.0, 1.87 - (y - top) * k, .35, FRONT, step * k * .49, GOLD)); fill(f6); }

  const forms = [f0, f1, f2, f3, f4, f5, f6];
  //            x     y    z    rx   ry   rz  size
  const poses = [[.35, 0, 0, 0, -.42, .05, 1], [-1.5, 0, .1, 0, .3, 0, 1], [-.85, 0, .3, 0, .26, 0, 1], [-1.45, 0, .2, 0, .3, 0, 1], [-1.4, 0, .1, 0, .3, 0, 1], [0, 0, 0, 0, 0, 0, .76], [1.5, -.1, -.4, 0, -.5, .04, .82]];
  const sides = sections.map(s => s.classList.contains('left') ? -1 : 1);

  const labels = forms.map((f, n) => { const mk = (a, b) => { const d = document.createElement('div'), t = document.createElement('span'); t.textContent = a; d.append(t); if (n === 4 && b) d.className = 'place'; if (b) { const v = document.createElement('b'); v.textContent = b; d.append(v); } $('#labels').append(d); return d; };
    const out = f.labels.map(l => ({ el: mk(l[0], l[1]), p: new THREE.Vector3(l[2], l[3] + .06, l[4]) }));
    if (f.scale) out.push({ el: mk(f.scale), p: new THREE.Vector3(1.12, FLOOR - .02, 1.35), under: true }); return out; });

  // ----- input: drag to spin, cursor parts the coins -----

  const mouse = new THREE.Vector2(9, 9), drag = { on: false, x: 0, yaw: 0, v: 0, free: 0 };
  let dirty = 2;
  addEventListener('pointermove', e => { if (e.pointerType === 'mouse' || drag.on) mouse.set(e.clientX / innerWidth * 2 - 1, 1 - e.clientY / innerHeight * 2);
    if (drag.on) { const dx = (e.clientX - drag.x) * .009; drag.x = e.clientX; drag.yaw += dx; drag.v = dx * 60; } dirty = 2; });
  canvas.addEventListener('pointerdown', e => { drag.on = true; drag.x = e.clientX; drag.v = 0; canvas.classList.add('held'); try { canvas.setPointerCapture(e.pointerId); } catch {} });
  for (const t of ['pointerup', 'pointercancel']) addEventListener(t, e => { if (drag.on) { drag.on = false; drag.free = 0; canvas.classList.remove('held'); } if (e.pointerType !== 'mouse') mouse.set(9, 9); dirty = 2; });
  document.addEventListener('pointerleave', () => { mouse.set(9, 9); dirty = 2; });

  // ----- size -----

  let vw = 0, vh = 0, reach = 0, lift = 0, fitS = 1, tops = [];
  function resize() {
    const w = canvas.clientWidth, h = canvas.clientHeight; if (!w || !h) return;
    tops = sections.map(s => s.offsetTop);
    if (w === vw && h === vh) return;
    vw = w; vh = h; dirty = 2;
    const m = mobile();
    renderer.setPixelRatio(Math.min(devicePixelRatio, m ? 1.75 : 2)); renderer.setSize(w, h, false);
    camera.aspect = w / h; camera.updateProjectionMatrix();
    const dist = m ? 15 : 11, high = 2 * dist * Math.tan(16 * Math.PI / 180), wide = high * camera.aspect;
    camera.position.set(0, m ? 1.6 : 1.1, dist); camera.lookAt(0, 0, 0);
    reach = m ? 0 : wide * .222; lift = m ? high * .205 : -.05;
    fitS = m ? Math.min(wide / 5.5, high * .42 / 5.4) : Math.min(1, wide / 2 / 5.7);
  }
  new ResizeObserver(resize).observe(document.body); addEventListener('resize', resize); resize();

  // ----- frame -----

  const off = new Float32Array(N * 3), jitter = Float32Array.from({ length: N }, () => rand()), bend = Float32Array.from({ length: N * 2 }, () => rand() - .5);
  const E = new THREE.Euler(), M = new THREE.Matrix4(), P = new THREE.Vector3(), Q = new THREE.Quaternion(), Q2 = new THREE.Quaternion(), S = new THREE.Vector3(), C = new THREE.Color(), C2 = new THREE.Color();
  const ray = new THREE.Raycaster(), inv = new THREE.Matrix4(), ro = new THREE.Vector3(), rd = new THREE.Vector3(), V = new THREE.Vector3();
  let s = null, clock = 1.7, speed = ui.paused ? 0 : 1, flip = 0, flipTo = 0, want = 'shop', last = performance.now(), here = -1, since = 0;

  function target() {
    const y = scrollY; let i = 0; while (i < tops.length - 1 && y >= tops[i + 1] - 2) i++;
    return i >= tops.length - 1 ? i : i + ease(clamp(1 - (tops[i + 1] - y) / (vh * .92)));
  }
  // On a phone the text sits under the 3D. Long sections carry the 3D up with them, and text fades before it crosses the 3D.
  const over = [canvas, $('#labels'), $('.scrim')], copies = sections.map(x => $('.copy', x));
  let slid = 0, faded = false;
  function phoneLayout() {
    const m = mobile(); if (!m && !faded) return; faded = m;
    let slide = 0;
    sections.forEach((x, i) => {
      const past = scrollY - tops[i], extra = Math.max(0, x.offsetHeight - vh), carried = clamp(past, 0, extra);
      if (past >= 0 && past < x.offsetHeight) slide = carried * (1 - ease(clamp((past - extra) / (vh * .5))));
      const o = m ? clamp(1.15 - (past - carried) / (vh * .3)) : 1; copies[i].style.opacity = o < 1 ? o.toFixed(2) : '';
    });
    if (!m) slide = 0;
    if (slide !== slid) { slid = slide; over.forEach(e => { e.style.transform = slide ? `translateY(${-slide.toFixed(1)}px)` : ''; }); }
  }
  function hero(i, p, q) {
    const arm = i % ARMS, u = ((i - arm) / DRAIN + clock * .055) % 1, d = Math.sqrt(IN * IN + (OUT * OUT - IN * IN) * u);
    const turn = arm / ARMS * Math.PI * 2 - (d - IN) * 2.1 + .5;
    p.set(.2 + Math.cos(turn) * d, Math.sin(turn) * d, -.55 - (OUT - d) * .25);
    // Faces stay towards the viewer, each leaning a little further along the arm.
    q.setFromEuler(E.set(Math.PI / 2 + Math.sin(turn) * .16 + .1, Math.cos(turn) * .1, -Math.cos(turn) * .2));
    return (.055 + d * .053) * Math.min(1, u * 9, (1 - u) * 9);
  }

  function frame(now) {
    requestAnimationFrame(frame);
    const dt = Math.min(.05, (now - last) / 1000); last = now;
    if (document.hidden || !vw) return;
    phoneLayout();
    const to = target(), first = s === null; if (first) s = to;
    const before = s; s = calm ? to : damp(s, to, 7, dt); if (Math.abs(s - to) < .0004) s = to;
    if (s !== before) dirty = 2;

    // Which section are we in, and what should the phone show?
    const at = Math.round(s);
    if (at !== here) { here = at; since = 0; } else if (Math.abs(s - at) < .02) since += dt;
    if (!calm && !ui.touched.has(here)) {
      if (here === 0 && !ui.paused && since > 3.2) { ui.touched.add(0); setPaused(true); }
      const next = $$('.feature', sections[here])[1]; if (next && since > 5) { ui.touched.add(here); pick(next); }
    }
    const show = here === 0 ? (ui.paused ? 'late' : 'shop') : $('.feature.on', sections[here])?.dataset.screen ?? (here === sections.length - 1 ? 'start' : 'home');
    if (show !== want) { want = show; flipTo += Math.PI * 2; getScreen(show).then(t => { t.ready = true; dirty = 2; }).catch(() => { delete screens[show]; }); }
    flip = calm ? flipTo : damp(flip, flipTo, 5.5, dt); if (flipTo - flip < .002) flip = flipTo; else dirty = 2;
    if (want !== ui.screen && flipTo - flip < Math.PI) { const n = want; ui.screen = n; getScreen(n).then(t => { if (ui.screen === n) { screen.material.map = t; screen.material.needsUpdate = true; dirty = 2; } }).catch(() => {}); }

    speed = damp(speed, ui.paused ? 0 : 1, 5, dt); if (speed < .004) speed = 0;
    if (speed && s < 1) { clock += dt * speed; dirty = 2; }

    if (!drag.on) { drag.free += dt; drag.yaw += drag.v * dt; drag.v = damp(drag.v, 0, 2.2, dt);
      if (drag.free > 1.4) { const home = Math.round(drag.yaw / (Math.PI * 2)) * Math.PI * 2; drag.yaw = damp(drag.yaw, home, 3, dt); if (Math.abs(drag.yaw - home) < .001) { drag.yaw = 0; drag.v = 0; } }
      if (drag.yaw || Math.abs(drag.v) > .001) dirty = 2; }
    if (dirty <= 0) return; dirty--;

    const a = Math.min(Math.floor(s), forms.length - 1), b = Math.min(a + 1, forms.length - 1), k = s - a;
    const mix = (g, t = k) => g(a) + (g(b) - g(a)) * t, near = i => clamp(1 - Math.abs(s - i) * 1.9);
    stage.position.set(mix(i => sides[i], ease(k)) * reach, lift, 0); stage.scale.setScalar(fitS); stage.rotation.y = drag.yaw;
    const pose = j => mix(i => poses[i][j], ease(k));
    phone.position.set(pose(0), pose(1), pose(2)); phone.rotation.set(pose(3), pose(4) + flip, pose(5)); phone.scale.setScalar(pose(6));
    stage.updateMatrixWorld(true);

    const t = Math.max(near(1), near(3), near(4)); tray.visible = t > .01; tray.position.set(1.12, FLOOR + .02 - (1 - t) * .6, .05); tray.scale.setScalar(.6 + .4 * t);
    map.visible = near(4) > .01; map.position.set(1.12, tray.position.y + .083, .05); map.scale.copy(tray.scale); map.material.opacity = near(4);
    const rc = ease(near(3)); receipt.visible = rc > .01; receipt.position.set(-1.45 + 2.45 * rc, .3 + .55 * rc, -.3 - .5 * rc); receipt.rotation.set(-.06, -.22 * rc, .05 * rc); receipt.scale.setScalar(.5 + .5 * rc);
    big.forEach((m, i) => { const v = ease(clamp(near(5) * 1.6 - i * .06)), [x, y] = halo(Math.PI / 2 - i / 10 * Math.PI * 2); m.visible = v > .01; m.position.set(x, y, -.25 + (1 - v) * 1.2); m.scale.setScalar(.46 * v || .001); m.rotation.set(Math.PI / 2, 0, (1 - v) * 5); });

    ray.setFromCamera(mouse, camera); inv.copy(stage.matrixWorld).invert(); ro.copy(ray.ray.origin).applyMatrix4(inv); rd.copy(ray.ray.direction).transformDirection(inv);
    const A = forms[a], B = forms[b], pushing = mouse.x < 5 && !drag.on && !calm; let moving = false;
    for (let i = 0; i < N; i++) {
      const j = jitter[i] * .38, u = ease(clamp((k - j) / .62));
      let sA = A.s[i], sB = B.s[i];
      P.fromArray(A.p, i * 3); Q.fromArray(A.q, i * 4);
      if (a === 0) sA *= hero(i, P, Q);
      V.fromArray(B.p, i * 3); Q2.fromArray(B.q, i * 4);
      if (b === 0) sB *= hero(i, V, Q2);
      P.lerp(V, u); Q.slerp(Q2, u);
      const arc = Math.sin(Math.PI * u); if (arc > .001) { P.x += arc * bend[i * 2] * 1.6; P.y += arc * (.5 + bend[i * 2 + 1]); P.z += arc * (.5 + jitter[i] * 1.2); }
      // Coins near the cursor step aside, then settle back.
      let px = 0, py = 0, pz = 0;
      if (pushing) { V.copy(P).sub(ro); const along = V.dot(rd); V.addScaledVector(rd, -along); const d = V.length(); if (d < .62 && d > 1e-4) { const f = (1 - d / .62) ** 2 * .42 / d; px = V.x * f; py = V.y * f; pz = V.z * f + .12 * (1 - d / .62); } }
      const o = i * 3, r = 1 - Math.exp(-9 * dt);
      off[o] += (px - off[o]) * r; off[o + 1] += (py - off[o + 1]) * r; off[o + 2] += (pz - off[o + 2]) * r;
      if (Math.abs(px - off[o]) + Math.abs(py - off[o + 1]) + Math.abs(pz - off[o + 2]) > .002) moving = true;
      P.x += off[o]; P.y += off[o + 1]; P.z += off[o + 2];
      const sc = sA + (sB - sA) * u; S.setScalar(sc || 1e-5); coins.setMatrixAt(i, M.compose(P, Q, S));
      coins.setColorAt(i, C.fromArray(A.c, o).lerp(C2.fromArray(B.c, o), u));
    }
    if (moving) dirty = 2;
    coins.instanceMatrix.needsUpdate = true; coins.instanceColor.needsUpdate = true;

    labels.forEach((ls, i) => ls.forEach(l => { const on = Math.abs(s - i) < .04 && Math.abs(drag.yaw) < .5; l.el.classList.toggle('on', on);
      if (on) { V.copy(l.p); stage.localToWorld(V).project(camera); l.el.style.transform = `translate(${((V.x + 1) / 2 * vw).toFixed(1)}px, ${((1 - V.y) / 2 * vh).toFixed(1)}px) translate(-50%, ${l.under ? '0' : '-100%'})`; } }));
    renderer.render(scene, camera);
  }
  requestAnimationFrame(frame);
}
