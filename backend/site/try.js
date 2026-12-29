// "Try it" page. Everything here runs the real thing on what you enter; there is no sample history behind it.
const $ = (q, el = document) => el.querySelector(q), $$ = (q, el = document) => [...el.querySelectorAll(q)];
const el = (tag, props = {}, ...kids) => { const n = Object.assign(document.createElement(tag), props); n.append(...kids); return n; };
const rupees = p => '₹' + (p / 100).toLocaleString('en-IN', { minimumFractionDigits: p % 100 ? 2 : 0, maximumFractionDigits: 2 });
const paise = v => Math.max(0, Math.round((parseFloat(v) || 0) * 100));
const say = (id, text, cls = '') => { const m = $(id); m.textContent = text; m.className = 'note ' + cls; };

// A random key for this tab, so only it can open the bills entered here.
let token; try { token = sessionStorage.getItem('trackr-try'); } catch { /* storage off */ }
if (!token) { token = [...crypto.getRandomValues(new Uint8Array(24))].map(b => b.toString(16).padStart(2, '0')).join(''); try { sessionStorage.setItem('trackr-try', token); } catch { /* storage off */ } }

async function api(path, json, opts = {}) {
  const headers = { 'X-TrackR-Token': token }; if (json) headers['Content-Type'] = 'application/json';
  let r, data; 
  try { r = await fetch(path, { method: json || opts.body ? 'POST' : 'GET', body: json && JSON.stringify(json), ...opts, headers }); data = await r.json().catch(() => null); }
  catch { throw new Error('Couldn’t reach TrackR. Check your connection and try again.'); }
  if (!r.ok) throw new Error(typeof data?.detail === 'string' ? data.detail : 'Please check what you entered.');
  return data;
}

// ---------- tabs ----------
const tabs = $$('.tabs button');
function open(id, focus) {
  tabs.forEach(t => { const on = t.id === 't-' + id; t.setAttribute('aria-selected', on); t.tabIndex = on ? 0 : -1; $('#' + t.getAttribute('aria-controls')).hidden = !on; if (on && focus) t.focus(); });
}
tabs.forEach((t, i) => {
  t.onclick = () => { history.replaceState(null, '', '#' + t.id.slice(2)); open(t.id.slice(2)); scrollTo(0, 0); };
  t.onkeydown = e => { const d = { ArrowRight: 1, ArrowLeft: -1 }[e.key]; if (d) { const n = tabs[(i + d + 3) % 3].id.slice(2); history.replaceState(null, '', '#' + n); open(n, true); } };
});
const fromHash = () => open(['split', 'buy', 'say'].find(x => '#' + x === location.hash) || 'split');
addEventListener('hashchange', fromHash); fromHash(); scrollTo(0, 0);

// ---------- microphone: tap to talk, tap to stop ----------
const canRecord = !!(window.MediaRecorder && navigator.mediaDevices && window.AudioContext && window.OfflineAudioContext);
async function wav(blob) { // 16 kHz mono, the same from every browser
  const ctx = new AudioContext(), src = await ctx.decodeAudioData(await blob.arrayBuffer()); ctx.close();
  const off = new OfflineAudioContext(1, Math.ceil(src.duration * 16000), 16000), node = off.createBufferSource();
  node.buffer = src; node.connect(off.destination); node.start();
  const pcm = (await off.startRendering()).getChannelData(0), v = new DataView(new ArrayBuffer(44 + pcm.length * 2));
  const str = (o, t) => [...t].forEach((c, i) => v.setUint8(o + i, c.charCodeAt(0)));
  str(0, 'RIFF'); v.setUint32(4, 36 + pcm.length * 2, true); str(8, 'WAVEfmt '); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true);
  v.setUint32(24, 16000, true); v.setUint32(28, 32000, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); str(36, 'data'); v.setUint32(40, pcm.length * 2, true);
  pcm.forEach((x, i) => v.setInt16(44 + i * 2, Math.max(-1, Math.min(1, x)) * 32767, true));
  return new Blob([v], { type: 'audio/wav' });
}
function mic(btn, path, tell, extra, done) {
  if (!canRecord) { btn.hidden = true; return; }
  const label = $('span', btn), idle = label.textContent; let rec = null, busy = false;
  btn.onclick = async () => {
    if (rec) return rec.stop();
    if (busy) return; busy = true;
    try {
      let stream; try { stream = await navigator.mediaDevices.getUserMedia({ audio: true }); } catch { throw new Error('TrackR needs the microphone for this. You can type instead.'); }
      const parts = [], r = new MediaRecorder(stream); r.ondataavailable = e => e.data.size && parts.push(e.data);
      const stopped = new Promise(ok => { r.onstop = ok; }); r.start(); rec = r;
      const timer = setTimeout(() => r.state !== 'inactive' && r.stop(), 28000); // Saaras and Dictate take up to 30 s
      btn.classList.add('rec'); label.textContent = 'Stop'; tell('Listening. Tap Stop when you’re done.');
      await stopped; clearTimeout(timer); stream.getTracks().forEach(t => t.stop()); rec = null;
      btn.classList.remove('rec'); btn.disabled = true; label.textContent = 'Working it out'; tell('');
      const form = new FormData(); let audio;
      try { audio = await wav(new Blob(parts)); } catch { throw new Error('That recording was empty. Try again.'); }
      form.append('file', audio, 'speech.wav'); for (const [k, v] of Object.entries(extra())) form.append(k, v);
      done(await api(path, null, { body: form }));
    } catch (e) { tell(e.message, 'bad'); }
    rec = null; busy = false; btn.classList.remove('rec'); btn.disabled = false; label.textContent = idle;
  };
}

// ---------- split a bill ----------
const EXTRAS = { discount: 'Discount', delivery_fee: 'Delivery', other_fees: 'Service, other fees', food_tax: 'GST on food', alcohol_tax: 'Tax on alcohol', tip: 'Tip', grand_total: 'Total paid' };
const KINDS = { veg: 'Veg', nonveg: 'Non-veg', alcohol: 'Alcohol', shared: 'Shared' };
const LANGS = { en: 'English', hinglish: 'Hinglish', hi: 'हिन्दी', kn: 'ಕನ್ನಡ', ta: 'தமிழ்', te: 'తెలుగు', ml: 'മലയാളം', mr: 'मराठी', bn: 'বাংলা', gu: 'ગુજરાતી', pa: 'ਪੰਜਾਬੀ', od: 'ଓଡ଼ିଆ' };
$('#lang').append(...Object.entries(LANGS).map(([k, v]) => new Option(v, k)));
const crew = () => [{ name: 'Me', nonveg: true, drinks: false }, { name: 'Friend 1', nonveg: true, drinks: true }, { name: 'Friend 2', nonveg: false, drinks: false }];
let bill = null, people = crew(), english = '', run = 0, wait = 0, chain = Promise.resolve();

function showBill(b, typed) {
  bill = { typed, id: b.id, merchant: b.merchant || '', bill_date: b.bill_date || null, items: (b.items || []).map(({ name, qty, line_total, label }) => ({ name, qty, line_total, label: label || 'shared' })), doubtful: b.doubtful || [] };
  for (const k in EXTRAS) bill[k] = b[k] || 0;
  if (!bill.items.length) bill.items.push({ name: '', qty: 1, line_total: 0, label: 'veg' });
  people = crew(); $('#lang').value = 'en';
  $('#pick').hidden = true; $('#bill').hidden = false; $('#merchant').value = bill.merchant;
  $('#items-box').open = !!typed || !!(b.check && !b.check.adds_up);
  drawItems(); drawPeople(); typed ? tidy() : split();
}
const parts = () => bill.items.reduce((s, i) => s + i.line_total, 0) - bill.discount + bill.delivery_fee + bill.other_fees + bill.food_tax + bill.alcohol_tax + bill.tip;

function tidy() { // what the bill adds up to, in words
  if (bill.typed) { bill.grand_total = Math.max(0, parts()); $('#x-grand_total').value = bill.grand_total ? bill.grand_total / 100 : ''; }
  const n = bill.items.filter(i => i.name.trim()).length, gap = bill.grand_total - parts();
  $('#items-sum').textContent = `${n} item${n === 1 ? '' : 's'}, ${rupees(bill.grand_total)} in all. Check or change them`;
  say('#bill-msg', !bill.grand_total ? 'Add the items and amounts to see the split.' : Math.abs(gap) > 100 ? `The items and extras are ${rupees(Math.abs(gap))} ${gap > 0 ? 'less' : 'more'} than the total. Check the amounts.` : '', Math.abs(gap) > 100 && bill.grand_total ? 'bad' : '');
}
function changed() { tidy(); bill.dirty = true; later(); }
function later() { run++; clearTimeout(wait); wait = setTimeout(split, 450); } // run++ drops any answer still on its way

function split() {
  const mine = ++run, b = bill, who = people.filter(p => p.name.trim());
  chain = chain.then(async () => {
    if (mine !== run || !b) return;
    const items = b.items.filter(i => i.name.trim());
    if (!b.grand_total || !items.length || !who.length) { english = ''; result(null); return; }
    try {
      if (b.dirty || !b.id) {
        const body = { ...b, merchant: b.merchant || null, items }; b.dirty = false;
        try { b.id = (b.id ? await api(`/api/bills/${b.id}`, body, { method: 'PUT' }) : await api('/api/bills/manual', body)).id; } catch (e) { b.dirty = true; throw e; }
      }
      const r = await api(`/api/bills/${b.id}/split`, { people: who.map(p => ({ ...p, name: p.name.trim() })) });
      if (mine !== run) return;
      result(who, r); english = r.message; tidy(); await message();
    } catch (e) { if (mine === run) { result(null); say('#bill-msg', e.message, 'bad'); } }
  });
}
function result(who, r) {
  $$('.person').forEach((row, i) => { const k = who ? who.indexOf(people[i]) : -1; $('.owes', row).textContent = k < 0 ? '' : rupees(r.shares[k].total); });
  $('.send').hidden = !who;
}
function setMessage(t) { $('#message').textContent = t; $('#wa').href = 'https://wa.me/?text=' + encodeURIComponent(t); }
async function message() {
  const lang = $('#lang').value, src = english; setMessage(src);
  if (lang === 'en' || !src) return;
  $('#lang').disabled = true;
  try { const t = await api('/api/translate', { text: src, lang }); if (src === english) setMessage(t.text); }
  catch (e) { $('#lang').value = 'en'; say('#bill-msg', e.message, 'bad'); }
  $('#lang').disabled = false;
}
$('#lang').onchange = () => { say('#bill-msg', ''); message(); };
$('#copy').onclick = async e => { const b = e.currentTarget; try { await navigator.clipboard.writeText($('#message').textContent); b.textContent = 'Copied'; } catch { b.textContent = 'Select the text to copy'; } setTimeout(() => { b.textContent = 'Copy'; }, 1800); };

function drawPeople() {
  $('#people').replaceChildren(...people.map((p, i) => {
    const chip = (key, text) => { const c = el('button', { type: 'button', className: 'chip', textContent: text }); c.setAttribute('aria-pressed', p[key]);
      c.onclick = () => { p[key] = !p[key]; c.setAttribute('aria-pressed', p[key]); split(); }; return c; };
    const name = el('input', { value: p.name, maxLength: 40, oninput: e => { p.name = e.target.value; later(); } }); name.setAttribute('aria-label', 'Name');
    const x = el('button', { type: 'button', className: 'x', textContent: '✕', onclick: () => { people.splice(i, 1); drawPeople(); split(); } }); x.setAttribute('aria-label', `Remove ${p.name || 'person'}`); x.style.visibility = people.length > 1 ? '' : 'hidden';
    return el('div', { className: 'person' }, name, el('div', { className: 'owes' }), x, el('div', { className: 'chips' }, chip('nonveg', 'Ate non-veg'), chip('drinks', 'Had drinks')));
  }));
}
$('#add-person').onclick = () => { if (people.length >= 30) return; people.push({ name: `Friend ${people.length}`, nonveg: true, drinks: false }); drawPeople(); split(); $$('.person input').at(-1).select(); };
mic($('#mic-people'), '/api/voice/people', (t, c) => { const m = $('#people-msg'); if (t) m.textContent = t; m.style.color = c === 'bad' ? 'var(--bad)' : ''; }, () => ({ current: JSON.stringify(people.filter(p => p.name.trim())) }),
  r => { people = r.people; drawPeople(); split(); $('#people-msg').textContent = `Heard: “${r.heard}”`; });

function drawItems() {
  $('#items').replaceChildren(...bill.items.map((it, i) => {
    const f = (props, label) => { const n = el('input', props); n.setAttribute('aria-label', label); return n; };
    const kind = el('select', { onchange: e => { it.label = e.target.value; changed(); } }, ...Object.entries(KINDS).map(([k, v]) => new Option(v, k, false, k === it.label))); kind.setAttribute('aria-label', 'Type');
    const x = el('button', { type: 'button', className: 'x', textContent: '✕', onclick: () => { bill.items.splice(i, 1); drawItems(); changed(); } }); x.setAttribute('aria-label', `Remove ${it.name || 'item'}`);
    return el('div', { className: 'line' }, f({ value: it.name, placeholder: 'Item', maxLength: 120, oninput: e => { it.name = e.target.value; changed(); } }, 'Item'),
      f({ type: 'number', inputMode: 'decimal', min: 0, step: 'any', placeholder: '₹', value: it.line_total ? it.line_total / 100 : '', oninput: e => { it.line_total = paise(e.target.value); changed(); } }, 'Amount in rupees'), kind, x);
  }));
  $('#extras').replaceChildren(...Object.entries(EXTRAS).map(([k, v]) => { const n = el('input', { id: 'x-' + k, type: 'number', inputMode: 'decimal', min: 0, step: 'any', placeholder: '0', value: bill[k] ? bill[k] / 100 : '', readOnly: k === 'grand_total' && !!bill.typed,
    oninput: e => { bill[k] = paise(e.target.value); changed(); } }); if (bill.doubtful.includes(k)) n.className = 'doubt'; const l = el('label', { htmlFor: n.id, textContent: v }); return el('div', {}, l, n); }));
}
$('#add-item').onclick = () => { bill.items.push({ name: '', qty: 1, line_total: 0, label: 'veg' }); drawItems(); $$('.line')[bill.items.length - 1].firstChild.focus(); };
$('#merchant').oninput = e => { bill.merchant = e.target.value; changed(); };
$('#again').onclick = () => { run++; clearTimeout(wait); bill = null; $('#bill').hidden = true; $('#pick').hidden = false; say('#pick-msg', ''); };
$('#blank').onclick = () => showBill({}, true);

async function read(start) {
  const all = [$('#sample'), $('#blank'), $('#file')]; all.forEach(b => { b.disabled = true; });
  say('#pick-msg', 'Sarvam Document AI is reading the bill. This takes about 10 seconds.', 'busy');
  try {
    let b = await start();
    for (let i = 0; b.status === 'processing' && i < 60; i++) { await new Promise(r => setTimeout(r, 1500)); b = await api(`/api/bills/${b.id}`); }
    if (b.status !== 'ready') throw new Error(b.error || 'This is taking too long. Try again, or type the bill in.');
    say('#pick-msg', ''); showBill(b);
  } catch (e) { say('#pick-msg', e.message, 'bad'); }
  all.forEach(b => { b.disabled = false; });
}
$('#sample').onclick = () => read(() => api('/api/bills/sample', {}));
$('#file').onchange = e => { const f = e.target.files[0]; e.target.value = ''; if (!f) return; const d = new FormData(); d.append('file', f); read(() => api('/api/bills', null, { body: d })); };

// ---------- should I buy this? ----------
$('#buy-form').onsubmit = async e => {
  e.preventDefault(); const btn = $('button', e.target), out = $('#verdict');
  btn.disabled = true; out.replaceChildren(el('p', { className: 'note busy', textContent: 'Weighing it up' }));
  try {
    const r = await api('/api/try/buy', { item: $('#item').value.trim(), price: +$('#price').value, left: +$('#left').value });
    const words = { buy: 'Buy it', wait: 'Wait', skip: 'Skip it' }, keys = Object.keys(words).filter(k => k in r.probabilities);
    out.replaceChildren(el('div', { className: 'banner ' + { buy: 'good', wait: 'warn', skip: 'bad' }[r.verdict] }, el('div', { className: 'big', textContent: words[r.verdict] }), el('p', { textContent: r.why }),
      el('div', { className: 'small', textContent: 'Prism: ' + keys.map(k => `${k} ${Math.round(100 * r.probabilities[k])}%`).join(' · ') })));
  } catch (x) { out.replaceChildren(el('p', { className: 'note bad', textContent: x.message })); }
  btn.disabled = false;
};

// ---------- say what you spent ----------
const log = [];
mic($('#mic-pay'), '/api/voice/payment', (t, c) => say('#say-msg', t, c), () => ({}), r => {
  $('#what').value = r.merchant; $('#amount').value = r.amount ?? '';
  say('#say-msg', `Heard: “${r.heard}”. ` + (r.amount && r.clear && r.merchant ? 'If that’s right, add it.' : r.amount ? 'Check the amount, then add it.' : 'Fill in the amount, then add it.'));
  $(r.merchant ? r.amount ? '#say-form button' : '#amount' : '#what').focus();
});
$('#say-form').onsubmit = async e => {
  e.preventDefault(); const btn = $('button', e.target), what = $('#what').value.trim(), amount = +$('#amount').value; if (!what) return $('#what').focus();
  btn.disabled = true; let category = 'Not labelled'; say('#say-msg', 'Prism is filing it', 'busy');
  try { category = (await api('/api/try/label', { what, amount })).category; say('#say-msg', ''); } catch (x) { say('#say-msg', x.message, 'bad'); }
  log.unshift({ what, amount: paise(amount), category }); e.target.reset(); btn.disabled = false;
  $('#log').replaceChildren(el('div', { className: 'card' }, el('div', { className: 'muted small', textContent: 'You’ve logged' }), el('div', { className: 'hero-num', textContent: rupees(log.reduce((t, l) => t + l.amount, 0)) }),
    el('ul', { className: 'list gap' }, ...log.map(l => el('li', {}, el('div', {}, l.what, el('div', { className: 'sub', textContent: l.category })), el('div', { className: 'amt', textContent: rupees(l.amount) })))),
    el('p', { className: 'small muted', textContent: 'This list stays on this page and goes when you close it. The app keeps yours.' })));
};
