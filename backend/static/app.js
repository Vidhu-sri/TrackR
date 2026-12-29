/* TrackR dashboard. Plain JS, no build step. All maths comes from code behind /api: the Android app's LocalApi
   (through the JS bridge, on the phone) or the Python backend for the web demo. */
"use strict";

const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
const Android = window.TrackRAndroid || null; // bridge exposed by the Android WebView
const fmt0 = new Intl.NumberFormat("en-IN", { maximumFractionDigits: 0 });
const fmt2 = new Intl.NumberFormat("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const sign = (p) => (p < 0 ? "−" : "");
const R = (paise) => sign(paise) + "₹" + fmt0.format(Math.abs(Math.round(paise / 100)));            // dashboards: whole rupees
const Rp = (paise) => sign(paise) + "₹" + (paise % 100 ? fmt2 : fmt0).format(Math.abs(paise) / 100); // splits & bills: exact paise
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const visits = (n) => `${n} visit${n === 1 ? "" : "s"}`;
const when = (ms) => new Date(ms).toLocaleString("en-IN", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" });

const CAT_COLOR = {
  food_delivery: "var(--s1)", groceries: "var(--s2)", dining_out: "var(--s3)", shopping: "var(--s4)",
  transport: "var(--s5)", bills: "var(--s6)", entertainment: "var(--s7)", health: "var(--s8)",
  transfers: "var(--s-gray2)", other: "var(--s-gray)",
};
const SLOTS = ["var(--s1)", "var(--s2)", "var(--s3)", "var(--s4)", "var(--s5)", "var(--s6)"];
let NAMES = {}; // category display names, from the server

// ---------- token & API ----------
const hashParams = new URLSearchParams(location.hash.slice(1));
const hashToken = hashParams.get("token");
if (hashParams.get("bill")) sessionStorage.setItem("trackr_bill", hashParams.get("bill")); // shared from the phone
if (hashToken) { localStorage.setItem("trackr_token", hashToken); history.replaceState(null, "", location.pathname); }
let token = localStorage.getItem("trackr_token");

// On the phone there is no server: calls go through the bridge to LocalApi, which answers by id.
const pending = {};
let callSeq = 0;
window.__trackrReply = (id, status, body) => {
  const p = pending[id]; if (!p) return; delete pending[id];
  let data = null; try { data = JSON.parse(body); } catch (_) { /* empty */ }
  p({ ok: status < 400, status, data });
};
function bridgeCall(method, path, body) {
  return new Promise((resolve) => { const id = "c" + (++callSeq); pending[id] = resolve; Android.api(id, method, path, body || ""); });
}

async function api(path, opts = {}) {
  if (Android && Android.api) {
    const method = opts.method || (opts.json !== undefined || opts.body ? "POST" : "GET");
    const r = await bridgeCall(method, path, opts.json !== undefined ? JSON.stringify(opts.json) : "");
    if (!r.ok) {
      const err = new Error((r.data && r.data.detail) || "Something went wrong."); err.sarvam = r.data && r.data.sarvam_failed; err.status = r.status; throw err;
    }
    return r.data;
  }
  const headers = { "X-TrackR-Token": token || "" };
  if (opts.json !== undefined) { headers["Content-Type"] = "application/json"; opts.body = JSON.stringify(opts.json); }
  const res = await fetch(path, { method: opts.method || (opts.body ? "POST" : "GET"), headers, body: opts.body });
  let data = null;
  try { data = await res.json(); } catch (_) { /* empty */ }
  if (!res.ok) {
    const msg = (data && (typeof data.detail === "string" ? data.detail : "Please check what you entered.")) || "Something went wrong.";
    const err = new Error(msg); err.sarvam = data && data.sarvam_failed; err.status = res.status; throw err;
  }
  return data;
}

function toast(msg, ms = 3500) {
  const t = $("#toast"); t.textContent = msg; t.hidden = false;
  clearTimeout(toast._t); toast._t = setTimeout(() => (t.hidden = true), ms);
}

// ---------- languages and voice ----------
const LANGS = { en: "English", hinglish: "Hinglish", hi: "हिन्दी Hindi", kn: "ಕನ್ನಡ Kannada", ta: "தமிழ் Tamil", te: "తెలుగు Telugu",
  ml: "മലയാളം Malayalam", mr: "मराठी Marathi", bn: "বাংলা Bengali", gu: "ગુજરાતી Gujarati", pa: "ਪੰਜਾਬੀ Punjabi", od: "ଓଡ଼ିଆ Odia" };
const langOptions = (sel) => Object.entries(LANGS).map(([k, v]) => `<option value="${k}" ${k === sel ? "selected" : ""}>${v}</option>`).join("");
let LANG = "en"; // the saved language, from the dashboard
const CAN_RECORD = !!(window.MediaRecorder && navigator.mediaDevices && window.AudioContext && window.OfflineAudioContext);
const MAX_REC_S = 28; // Saaras and Dictate take up to 30 s

/** Records until stop() or 28 s, then gives a 16 kHz mono WAV: the same format from every browser. */
async function record() {
  const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  const rec = new MediaRecorder(stream), chunks = [];
  rec.ondataavailable = (e) => e.data.size && chunks.push(e.data);
  const done = new Promise((ok, fail) => {
    rec.onstop = async () => {
      stream.getTracks().forEach((t) => t.stop());
      try { ok(await toWav(new Blob(chunks))); } catch (_) { fail(new Error("That recording was empty. Try again.")); }
    };
  });
  rec.start();
  const timer = setTimeout(() => rec.state !== "inactive" && rec.stop(), MAX_REC_S * 1000);
  return { done, stop: () => { clearTimeout(timer); if (rec.state !== "inactive") rec.stop(); } };
}
async function toWav(blob) {
  const ctx = new AudioContext();
  const src = await ctx.decodeAudioData(await blob.arrayBuffer()); ctx.close();
  const off = new OfflineAudioContext(1, Math.ceil(src.duration * 16000), 16000);
  const node = off.createBufferSource(); node.buffer = src; node.connect(off.destination); node.start();
  const pcm = (await off.startRendering()).getChannelData(0);
  const v = new DataView(new ArrayBuffer(44 + pcm.length * 2));
  const str = (o, t) => [...t].forEach((c, i) => v.setUint8(o + i, c.charCodeAt(0)));
  str(0, "RIFF"); v.setUint32(4, 36 + pcm.length * 2, true); str(8, "WAVEfmt "); v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, 16000, true); v.setUint32(28, 32000, true);
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); str(36, "data"); v.setUint32(40, pcm.length * 2, true);
  pcm.forEach((x, i) => v.setInt16(44 + i * 2, Math.max(-1, Math.min(1, x)) * 32767, true));
  return new Blob([v], { type: "audio/wav" });
}

/** Sends a recording: as a file to the web server, as base64 through the bridge on the phone. */
async function sendAudio(path, wav, extra) {
  if (Android) {
    const url = await new Promise((ok, fail) => { const f = new FileReader(); f.onload = () => ok(f.result); f.onerror = fail; f.readAsDataURL(wav); });
    return api(path, { json: { ...extra, audio_b64: url.split(",")[1] } });
  }
  const fd = new FormData(); fd.append("file", wav, "speech.wav");
  Object.entries(extra).forEach(([k, v]) => fd.append(k, v));
  return api(path, { method: "POST", body: fd });
}

/** Tap to talk, tap again to stop. `onResult` gets the server's reply. */
function bindMic(btn, path, onResult, extra = () => ({})) {
  if (!btn) return;
  const idle = btn.innerHTML; let rec = null, busy = false;
  btn.onclick = async () => {
    if (rec) return rec.stop();
    if (busy) return;
    busy = true;
    try { rec = await record(); }
    catch (_) { busy = false; return toast("TrackR needs the microphone for this. You can type instead."); }
    btn.classList.add("rec"); btn.textContent = "■ Stop";
    try {
      const wav = await rec.done;
      rec = null; btn.classList.remove("rec"); btn.disabled = true; btn.innerHTML = `<span class="spin"></span>`;
      await onResult(await sendAudio(path, wav, extra()));
    } catch (e) { toast(e.message, 5000); }
    finally { rec = null; busy = false; btn.classList.remove("rec"); btn.disabled = false; btn.innerHTML = idle; }
  };
}

let player = null;
async function speak(text, lang, btn) {
  if (player) { player.pause(); player = null; }
  if (btn) btn.disabled = true;
  try {
    const r = await api("/api/speak", { json: { text, lang: lang || LANG } });
    player = new Audio(`data:${r.type};base64,${r.audio_b64}`); await player.play();
  } catch (e) { toast(e.name === "NotAllowedError" ? "Tap Listen to hear it" : e.message); }
  finally { if (btn) btn.disabled = false; }
}

// ---------- routing ----------
let tab = "home";
const views = { home: viewHome, bills: viewBills, chat: viewChat, map: viewMap, more: viewMore };
$$("#tabs button").forEach((b) => b.addEventListener("click", () => go(b.dataset.tab)));
function go(t) {
  tab = t;
  $$("#tabs button").forEach((b) => b.classList.toggle("on", b.dataset.tab === t));
  window.scrollTo(0, 0);
  views[t]().catch((e) => { $("#view").innerHTML = `<div class="card"><p>${esc(e.message)}</p></div>`; });
}

function start() {
  if (!token) return landing();
  $("#tabs").hidden = false;
  go(sessionStorage.getItem("trackr_bill") ? "bills" : "home");
}

function landing() {
  $("#tabs").hidden = true;
  $("#view").innerHTML = `
    <section class="landing">
      <h1 class="hero-num">A money coach that speaks up <em>before</em> you spend.</h1>
      <p class="muted">TrackR reads UPI payment SMS, understands your bills, and shows a short, funny nudge when you open Zomato, Swiggy or Blinkit.</p>
      <button id="demo" class="primary block" style="margin:22px 0 10px;font-size:19px;min-height:58px">Try the demo</button>
      <p class="small muted">Opens realistic sample data. No login. Your demo copy is private to this browser.</p>
      <div class="card">
        <h2>How it works</h2>
        <ol class="small" style="padding-left:20px;color:var(--ink-2)">
          <li><b>It logs your UPI payments</b> from bank SMS, on your phone.</li>
          <li><b>It speaks up before you spend:</b> open Zomato, Swiggy, Blinkit or Google Pay and a short, funny card shows what you've spent this week.</li>
          <li><b>It helps with the rest:</b> splits restaurant bills fairly, answers questions in your language${CAN_RECORD ? " (by voice too)" : ""} and maps where your money goes.</li></ol>
      </div>
      <a class="btn block" style="text-align:center;text-decoration:none;display:block" href="https://github.com/Vidhu-sri/TrackR/releases/latest/download/TrackR.apk">Download the Android app</a>
    </section>`;
  $("#demo").onclick = async (e) => {
    e.target.disabled = true; e.target.innerHTML = `<span class="spin"></span> Setting up demo…`;
    try { const r = await api("/api/demo", { method: "POST" }); token = r.token; localStorage.setItem("trackr_token", token); start(); }
    catch (err) { toast(err.message); e.target.disabled = false; e.target.textContent = "Try the demo"; }
  };
}

// ---------- HOME ----------
async function viewHome() {
  const d = await api("/api/dashboard");
  NAMES = d.category_names; LANG = d.settings.lang;
  $("#demo-pill").hidden = !d.settings.is_demo;
  const s = d.status;
  const pct = s.pct ?? 0;
  const cls = pct >= 100 ? "bad" : pct >= 80 ? "warn" : "";
  const pace = s.target ? Math.min(100, (100 * (s.days_in_month - s.days_left + 1)) / s.days_in_month) : 0;
  const alerts = d.alerts.map((l) => l >= 100
    ? `<div class="banner bad">You've crossed 100% of this month's target.</div>`
    : `<div class="banner warn">You've used 80% of this month's target.</div>`).join("");
  if (Android && d.new_alerts.length) Android.notifyAlert(d.new_alerts[d.new_alerts.length - 1]);

  const keyBanner = setupCard(d);
  const empty = d.on_phone && !d.settings.is_demo && d.count === 0
    ? `<section class="card"><h2>No payments yet this month</h2><p class="muted small">TrackR adds UPI payments from your bank SMS as they arrive. Want to look around first?</p>
        <button id="try-demo" class="block">Try with demo data</button></section>` : "";
  $("#view").innerHTML = `
    ${alerts}${keyBanner}${empty}
    <section class="card">
      <div class="muted small">You've spent in ${esc(d.month)}</div>
      <div class="hero-num">${R(s.spent)}</div>
      ${s.target ? `
        <div class="muted">of your ${R(s.target)} monthly target</div>
        ${statusChip(s, pct)}
        <div class="bar ${cls}" role="img" aria-label="${pct}% of target used"><i style="width:${Math.min(100, pct)}%"></i>
          <span class="pace" style="left:${pace}%" title="Where you'd be at an even pace"></span></div>
        <div class="row between small muted"><span>${pct}% used</span><span>${s.days_left} days left</span></div>
        <div class="key"><span><i class="${cls}"></i>spent so far</span><span><i class="pace"></i>where an even pace would be today</span></div>
        <div class="grid2" style="margin-top:12px">
          <div class="stat"><div class="k">You can spend per day</div><div class="v">${R(s.safe_per_day)}</div></div>
          <div class="stat"><div class="k">Left till Sunday</div><div class="v">${R(s.left_till_sunday)}</div></div>
        </div>
        <p class="small ${s.forecast_over ? "" : "muted"}" style="margin-top:12px">
          If you keep going like this, the month ends at <b>${R(s.forecast)}</b>${s.forecast_over ? ` — about ${R(s.forecast_over)} over target at this pace.` : " — on track."}</p>`
      : targetSuggest(d)}
    </section>
    ${d.needs_review.length ? `<section class="card"><h2>Quick question</h2><p class="help">TrackR wasn't sure about these payments. One tap each, and it remembers the shop next time.</p><div id="review"></div></section>` : ""}
    ${CAN_RECORD ? `<section class="card">
      <h2>Paid in cash? Just say it</h2>
      <p class="small muted">Cash never sends an SMS. Say "forty rupees for chai" in any language.</p>
      <button id="cash-mic" class="block" style="margin-top:10px">🎤 Say a cash payment</button>
      <div id="cash-out"></div>
    </section>` : ""}
    <section class="card">
      <h2>See the nudge</h2>
      <p class="help">When you open one of these apps, TrackR pops up a short card first, with what you've spent this week. Tap one to preview it.</p>
      <div class="chips" style="margin-top:10px">
        <button class="chip" data-app="zomato">Zomato</button><button class="chip" data-app="swiggy">Swiggy</button>
        <button class="chip" data-app="blinkit">Blinkit</button><button class="chip" data-app="zomato" data-hour="0">Zomato at 12:40 am</button>
        <button class="chip" data-app="gpay">Google Pay</button>
      </div>
    </section>
    <section class="card">
      <h2>Should I buy this?</h2>
      <p class="help">Type something you want. TrackR checks the price against what's left this month and says buy, wait or skip.</p>
      <div class="row"><input id="buy-item" placeholder="Item, e.g. headphones" maxlength="120">
        <input id="buy-price" type="number" inputmode="decimal" placeholder="₹ price" style="max-width:120px" min="1"></div>
      <button id="buy-go" class="block" style="margin-top:10px">Ask TrackR</button>
      <div id="buy-out"></div>
    </section>
    <section class="card">
      <h2>Where your money went</h2>
      <p class="help">This month, by category. Biggest first.</p>
      ${d.categories.slice(0, 7).map((c) => {
        const max = d.categories[0].amount || 1;
        return `<div class="hbar"><span>${esc(NAMES[c.category] || c.category)}</span>
          <span class="track"><i style="width:${(100 * c.amount) / max}%;background:${CAT_COLOR[c.category] || "var(--s-gray)"}"></i></span>
          <span class="amt">${R(c.amount)}</span></div>`; }).join("") || `<p class="muted">No payments yet this month.</p>`}
      ${d.category_targets.map((c) => `
        <h3>${esc(NAMES[c.category])} target</h3>
        <div class="bar ${c.pct >= 100 ? "bad" : c.pct >= 80 ? "warn" : ""}"><i style="width:${Math.min(100, c.pct)}%"></i></div>
        <div class="row between small muted"><span>${R(c.spent)} of ${R(c.target)}</span><span>${R(c.left_till_sunday)} left till Sunday</span></div>`).join("")}
    </section>
    <section class="card">
      <div class="grid2">
        <div class="stat"><div class="k">Impulse spending</div><div class="v">${R(d.impulse.amount)}</div><div class="small muted">${d.impulse.count} unplanned-looking payments</div></div>
        <div class="stat"><div class="k">Saved by "Not today"</div><div class="v">${R(d.saved.amount)}</div><div class="small muted">you closed the app ${d.saved.count} times</div></div>
      </div>
      <h3>Where you pay most often</h3>
      <ul class="list">${d.top_merchants.map((m) => `<li><span>${esc(m.merchant)}<div class="sub">${m.count} payments</div></span><span class="amt">${R(m.amount)}</span></li>`).join("")}</ul>
    </section>`;

  if (!s.target) bindTargetSuggest(d);
  if (d.needs_review.length) renderReview(d.needs_review);
  $$("[data-app]").forEach((b) => (b.onclick = () => previewNudge(b.dataset.app, b.dataset.hour)));
  $("#buy-go").onclick = buy;
  bindMic($("#cash-mic"), "/api/voice/payment", confirmCash);
  bindSetup();
  if ($("#try-demo")) $("#try-demo").onclick = startDemo;
}

/** Saves a typed or spoken payment and says what really happened. TrackR skips a second payment with the same amount and
    name within 2 minutes (it's usually a double tap), so ask before saving a real repeat. Returns true if saved. */
async function savePayment(p) {
  const send = (repeat) => api("/api/payments", { json: { source: "manual", payments: [{ ...p, paid_ms: Date.now(), repeat }] } });
  let r = await send(false);
  if (!r.added) {
    if (!confirm(`You already saved ${Rp(p.amount_paise)} for ${p.merchant} a moment ago. Save this as a second payment?`)) {
      toast("Not saved again. The first one is still there."); return false;
    }
    r = await send(true);
  }
  if (!r.added) throw new Error("That payment wasn't saved. Please try again.");
  toast(`${Rp(p.amount_paise)} for ${p.merchant} saved`); return true;
}

/** Speech can be misheard, so this is a draft: nothing is saved until the user has checked it. */
function confirmCash(p) {
  const ask = p.amount === null ? "I couldn't be sure of the amount. Please type it."
    : p.clear ? "Check the amount before you save." : `You said more than one number. Is ₹${fmt0.format(p.amount)} the full amount?`;
  $("#cash-out").innerHTML = `<p class="small muted" style="margin-top:10px">Heard: ${esc(p.heard)}</p>
    <p class="small" id="c-ask"><b>${esc(ask)}</b></p>
    <div class="grid2"><div><label for="c-to">Paid for</label><input id="c-to" maxlength="120" value="${esc(p.merchant)}"></div>
      <div><label for="c-amt">Amount (₹)</label><input id="c-amt" type="number" inputmode="decimal" min="1" value="${p.amount ?? ""}" class="${p.clear ? "" : "doubt"}" aria-describedby="c-ask"></div></div>
    <button id="c-save" class="primary block" style="margin-top:10px">Save payment</button>`;
  $("#c-save").onclick = async (e) => {
    const merchant = $("#c-to").value.trim(), amount = Math.round(parseFloat($("#c-amt").value) * 100);
    if (!merchant || !(amount > 0)) return toast("Check what it was for and the amount");
    const btn = e.target; btn.disabled = true;
    try { await savePayment({ amount_paise: amount, merchant, is_online: false }); go("home"); }
    catch (err) { toast(err.message); btn.disabled = false; }
  };
}

function statusChip(s, pct) {
  if (pct >= 100) return `<div class="status bad">● Over your target</div>`;
  if (s.forecast_over) return `<div class="status warn">▲ Spending fast: on pace to go ${R(s.forecast_over)} over</div>`;
  if (pct >= 80) return `<div class="status warn">✓ On track, but close to your target</div>`;
  return `<div class="status good">✓ On track</div>`;
}

// Three steps on a fresh phone: permissions, key, target. Hidden once done (or dismissed).
function phonePerms() {
  try { return JSON.parse(Android && Android.permissions ? Android.permissions() : "{}"); } catch (_) { return {}; }
}
function setupCard(d) {
  if (!d.on_phone || d.settings.is_demo || localStorage.getItem("trackr_setup_hidden")) return "";
  const p = phonePerms();
  const need = ["sms", "usage", "overlay", "notifications"];
  const on = need.filter((k) => p[k]).length;
  const steps = [
    { done: on === need.length, title: "Allow TrackR on this phone", why: `So it can log UPI payments from SMS and show the nudge over food and UPI apps. ${on} of ${need.length} switches on.`, btn: "Turn them on", id: "su-perm" },
    { done: !!d.sarvam_key_set, title: "Add your Sarvam key (optional)", why: "Unlocks smart labels, witty nudges, bill reading, chat and voice. Everything else works without it.", btn: "Add my key", id: "su-key" },
    { done: !!d.status.target, title: "Set a monthly target", why: "TrackR then works out how much you can spend each day.", btn: "Set it below", id: "su-tgt" },
  ];
  const done = steps.filter((x) => x.done).length;
  if (done === steps.length) return "";
  return `<section class="card setup"><div class="row between"><h2 style="margin:0">Get started</h2><span class="small muted">${done} of 3 done</span></div>
    <ol>${steps.map((x, i) => `<li class="${x.done ? "done" : ""}"><span class="n">${x.done ? "✓" : i + 1}</span><div><b>${x.title}</b>
      <div class="small muted">${x.why}</div>${x.done ? "" : `<button id="${x.id}">${x.btn}</button>`}</div></li>`).join("")}</ol>
    <button id="su-hide" class="ghost" style="margin-top:4px">Hide this</button></section>`;
}
function bindSetup() {
  if ($("#su-perm")) $("#su-perm").onclick = () => Android.openPermissions();
  if ($("#su-key")) $("#su-key").onclick = () => go("more");
  if ($("#su-tgt")) $("#su-tgt").onclick = () => { const t = $("#tgt") || $("#use-sugg"); if (t) { t.scrollIntoView({ behavior: "smooth", block: "center" }); t.focus(); } };
  if ($("#su-hide")) $("#su-hide").onclick = () => { localStorage.setItem("trackr_setup_hidden", "1"); go("home"); };
}
// The phone calls this when TrackR comes back to the front (e.g. after turning a permission on).
window.__trackrResume = () => { if (token && (tab === "home" || tab === "more")) go(tab); };

function targetSuggest(d) {
  return `<div class="banner good" style="margin-top:12px">Set how much you want to spend this month. TrackR then tells you what you can spend each day.</div>
    ${d.suggested_target ? `<p>Based on your last months, a target of <b>${R(d.suggested_target)}</b> looks realistic. You decide.</p>
      <button id="use-sugg" class="primary block">Use ${R(d.suggested_target)}</button>` : ""}
    <label for="tgt">Or type your own (₹ per month)</label>
    <div class="row"><input id="tgt" type="number" inputmode="numeric" min="0"><button id="tgt-save">Save</button></div>`;
}
function bindTargetSuggest(d) {
  const save = async (v) => { await api("/api/target", { method: "PUT", json: { monthly: v, categories: {} } }); toast("Target saved"); go("home"); };
  if ($("#use-sugg")) $("#use-sugg").onclick = () => save(d.suggested_target / 100);
  $("#tgt-save").onclick = () => { const v = parseFloat($("#tgt").value); if (v > 0) save(v); };
}

function renderReview(items) {
  const cats = Object.keys(NAMES);
  $("#review").innerHTML = items.slice(0, 3).map((p) => `
    <div class="review" data-id="${p.id}" style="margin-bottom:14px">
      <p><b>${R(p.amount)}</b> to <b>${esc(p.merchant)}</b> <span class="small muted">· ${when(p.paid_ms)}</span><br>
      <span class="small muted">What was this? I'll remember for next time.</span></p>
      <div class="chips">${["groceries", "dining_out", "transfers", "shopping"].map((c) => `<button class="chip" data-cat="${c}">${esc(NAMES[c])}</button>`).join("")}
        <select class="chip" style="width:auto"><option value="">Other…</option>${cats.map((c) => `<option value="${c}">${esc(NAMES[c])}</option>`).join("")}</select></div>
    </div>`).join("");
  $$("#review .review").forEach((el) => {
    const answer = async (cat) => {
      await api(`/api/payments/${el.dataset.id}`, { method: "PUT", json: { category: cat } });
      toast(`Saved as ${NAMES[cat]}. TrackR will remember this merchant.`); go("home");
    };
    $$("[data-cat]", el).forEach((b) => (b.onclick = () => answer(b.dataset.cat)));
    $("select", el).onchange = (e) => e.target.value && answer(e.target.value);
  });
}

async function startDemo() {
  toast("Setting up demo data…");
  try { await api("/api/demo", { method: "POST" }); toast("Showing demo data. Leave it any time in Settings."); go("home"); }
  catch (e) { toast(e.message); }
}
const APP_NAMES = { zomato: "Zomato", swiggy: "Swiggy", blinkit: "Blinkit", gpay: "Google Pay" };

async function previewNudge(app, hour) {
  const box = $("#overlay-preview");
  box.hidden = false;
  box.innerHTML = `<div class="nudge"><div class="app">Opening ${esc(APP_NAMES[app] || app)}</div><p class="line"><span class="spin"></span> Thinking of something witty…</p></div>`;
  try {
    const n = await api("/api/nudge/preview", { json: { app, hour: hour !== undefined ? +hour : null } });
    box.innerHTML = `<div class="nudge ${n.strength}">
      <div class="app">You're opening ${esc(APP_NAMES[app] || app)}</div>
      <p class="line">${esc(n.line)}</p>
      <button class="ghost" id="hear-nudge">🔊 Hear it</button>
      <div class="grid2"><div class="stat"><div class="k">Spent this week</div><div class="v">${esc(n.spent_week)}</div></div>
        <div class="stat"><div class="k">Left till Sunday</div><div class="v">${esc(n.left_till_sunday || "—")}</div></div></div>
      <p class="small muted">Counts ${esc(n.scope)}${/spending$/.test(n.scope || "") ? "" : " spending"} · ${n.source === "ai" ? "line written by Sarvam AI" : n.moment === "budget" ? "budget check" : "handwritten backup line"}${n.error ? " · " + esc(n.error) : ""}</p>
      <div class="grid2" style="margin-top:10px"><button data-act="continue">Continue</button><button class="primary" data-act="not_today">Not today</button></div>
      <p class="small muted" style="text-align:center;margin-top:8px">"Not today" closes the app and counts the money as saved.</p></div>`;
    if ($("#hear-nudge")) $("#hear-nudge").onclick = (e) => speak(n.line, LANG, e.currentTarget);
    $$("[data-act]", box).forEach((b) => (b.onclick = async () => {
      const r = await api("/api/nudge/event", { json: { line: n.line, moment: n.moment, app, action: b.dataset.act } });
      box.hidden = true;
      if (b.dataset.act === "not_today") toast(r.saved ? `Nice. About ${R(r.saved)} stays with you.` : "Nice. That money stays with you.");
      if (tab === "home") go("home");
    }));
  } catch (e) {
    box.innerHTML = `<div class="nudge"><p>${esc(e.message)}</p><button class="block">Close</button></div>`;
    $("button", box).onclick = () => (box.hidden = true);
  }
  box.onclick = (e) => { if (e.target === box) box.hidden = true; };
}

async function buy() {
  const item = $("#buy-item").value.trim(), price = parseFloat($("#buy-price").value);
  if (!item || !(price > 0)) return toast("Enter an item and a price");
  const out = $("#buy-out"); out.innerHTML = `<p><span class="spin"></span> Checking your budget…</p>`;
  try {
    const r = await api("/api/buy", { json: { item, price } });
    const label = { buy: "Buy it", wait: "Wait", skip: "Skip it" }[r.verdict];
    out.innerHTML = `<div class="banner ${r.verdict === "buy" ? "good" : r.verdict === "wait" ? "warn" : "bad"}" style="margin-top:12px">
      <div class="big">${label}</div><div class="small">Prism: ${Math.round(r.probability * 100)}% sure ·
      buy ${Math.round(r.probabilities.buy * 100)}% · wait ${Math.round(r.probabilities.wait * 100)}% · skip ${Math.round(r.probabilities.skip * 100)}%</div></div>
      <p>${esc(r.why)}</p>`;
  } catch (e) { out.innerHTML = `<div class="banner warn">${esc(e.message)}</div>`; }
}

// ---------- BILLS ----------
let bill = null;
async function viewBills() {
  $("#view").innerHTML = `
    <h1>Split a bill</h1>
    <p class="intro">Ate out with friends? TrackR reads the bill and works out who owes what.</p>
    <div class="how"><div><b>1</b>Add the bill</div><div><b>2</b>Check the items</div><div><b>3</b>Split &amp; send</div></div>
    <section class="card" id="bill-start">
      <h2>Add the bill</h2>
      <p class="help">A PDF, photo or screenshot. Sarvam Document AI reads the items, taxes and total for you.</p>
      <label class="btn primary block" style="text-align:center;margin:12px 0 0;color:#fff;font-size:17px">Upload a bill
        <input id="bill-file" type="file" accept="application/pdf,image/png,image/jpeg" hidden></label>
      <button id="bill-sample" class="block" style="margin-top:10px">No bill handy? Try a sample one</button>
      <p class="small" style="margin-top:8px"><a href="/api/bills/sample.pdf" id="see-sample" target="_blank" rel="noopener">See the sample bill</a> ·
        <a href="#" id="bill-manual">Enter a bill by hand</a></p>
    </section>
    <div id="bill-area"></div>`;
  $("#bill-file").onchange = async (e) => {
    const f = e.target.files[0]; if (!f) return;
    if (Android && Android.api) {
      if (f.size > 20 * 1024 * 1024) return toast("That file is over 20 MB");
      startBill(() => new Promise((ok, fail) => {
        const fr = new FileReader();
        fr.onload = () => api("/api/bills", { json: { name: f.name, type: f.type, data_b64: String(fr.result).split(",")[1] || "" } }).then(ok, fail);
        fr.onerror = () => fail(new Error("Couldn't read that file"));
        fr.readAsDataURL(f);
      }));
      return;
    }
    const fd = new FormData(); fd.append("file", f);
    startBill(() => api("/api/bills", { method: "POST", body: fd }));
  };
  $("#bill-sample").onclick = () => startBill(() => api("/api/bills/sample", { method: "POST" }));
  if (Android && Android.openSampleBill) $("#see-sample").onclick = (e) => { e.preventDefault(); Android.openSampleBill(); };
  $("#bill-manual").onclick = (e) => { e.preventDefault(); bill = blankBill(); renderBill(); };
  const pending = sessionStorage.getItem("trackr_bill");
  if (pending) { sessionStorage.removeItem("trackr_bill"); pollBill(+pending, Date.now()); }
}

function blankBill() {
  return { id: null, status: "ready", merchant: "", bill_date: "", items: [{ name: "", qty: 1, line_total: 0, label: "veg" }],
    discount: 0, delivery_fee: 0, other_fees: 0, food_tax: 0, alcohol_tax: 0, tip: 0, grand_total: 0, doubtful: [], candidates: [] };
}

async function startBill(call) {
  const area = $("#bill-area");
  area.innerHTML = `<section class="card"><h2>Reading your bill</h2><ul class="steps" id="steps">
    <li class="now">Uploading</li><li>Sarvam Document AI is reading it</li><li>Prism is labelling items</li><li>Checking the totals</li></ul>
    <p class="small muted" id="elapsed"></p></section>`;
  try {
    const r = await call();
    if (r.status === "failed") throw new Error(r.error);
    pollBill(r.id, Date.now());
  } catch (e) { billFailed(e.message); }
}

async function pollBill(id, t0) {
  const steps = $$("#steps li");
  const mark = (n) => steps.forEach((li, i) => { li.className = i < n ? "done" : i === n ? "now" : ""; });
  mark(1);
  for (;;) {
    const el = $("#elapsed"); if (!el) return; // user navigated away
    el.textContent = `${Math.round((Date.now() - t0) / 1000)} s`;
    let b;
    try { b = await api(`/api/bills/${id}`); } catch (e) { return billFailed(e.message); }
    if (b.status === "ready") { mark(4); bill = b; renderBill(); $("#bill-area").scrollIntoView({ behavior: "smooth" }); return; }
    if (b.status === "failed") return billFailed(b.error);
    if (b.progress === "running") mark(1);
    await new Promise((r) => setTimeout(r, 2000));
  }
}

function billFailed(msg) {
  $("#bill-area").innerHTML = `<div class="banner warn">${esc(msg || "Couldn't read the bill.")}</div>
    <button id="bill-hand" class="block">Enter it by hand instead</button>`;
  $("#bill-hand").onclick = () => { bill = blankBill(); renderBill(); };
}

const EXTRAS = [["discount", "Discount"], ["delivery_fee", "Delivery fee"], ["other_fees", "Service & other fees"],
  ["food_tax", "Food tax (GST)"], ["alcohol_tax", "Alcohol tax (VAT)"], ["tip", "Tip"]];

function renderBill() {
  const b = bill, doubt = new Set(b.doubtful || []);
  const chk = b.check;
  const rupeeVal = (p) => (p ? (p / 100).toString() : "");
  $("#bill-area").innerHTML = `
    <section class="card">
      ${chk ? (chk.adds_up ? `<div class="banner good">The parts add up to the total ✓</div>`
        : `<div class="banner warn">The parts add up to ${Rp(chk.computed)}, but the total says ${Rp(b.grand_total || 0)}. Check the highlighted fields.</div>`) : ""}
      <div class="grid2"><div><label>Merchant</label><input id="b-merchant" value="${esc(b.merchant || "")}"></div>
        <div><label>Date</label><input id="b-date" value="${esc(b.bill_date || "")}" placeholder="YYYY-MM-DD"></div></div>
      <h3>Items</h3>
      <p class="help">Check each item and pick who it's for. Fields in yellow need a second look.</p>
      <table class="items ${doubt.has("items") ? "doubt" : ""}"><thead><tr><th>Item</th><th>Qty</th><th>₹</th><th>For</th><th></th></tr></thead><tbody id="b-items">
        ${b.items.map((it, i) => itemRow(it, i)).join("")}</tbody></table>
      <button id="b-add" class="ghost">+ Add item</button>
      <div class="grid2">${EXTRAS.map(([k, l]) => `<div><label>${l}</label>
        <input data-x="${k}" type="number" inputmode="decimal" min="0" value="${rupeeVal(b[k])}" class="${doubt.has(k) ? "doubt" : ""}"></div>`).join("")}</div>
      <label>Grand total (₹)</label><input id="b-total" type="number" inputmode="decimal" min="0" value="${rupeeVal(b.grand_total)}" class="big ${doubt.has("grand_total") ? "doubt" : ""}">
      <button id="b-save" class="block" style="margin-top:12px">${b.id ? "Save changes" : "Save bill"}</button>
    </section>
    <div id="b-match"></div>
    ${b.id ? `<section class="card" id="split-card"><h2>Who was there?</h2>
      <p class="help">Add everyone and tap what they had. Veg eaters don't pay for chicken, non-drinkers don't pay for beer, and tax and tip follow what each person ate.</p>
      ${CAN_RECORD ? `<button id="p-mic" class="block" style="margin:10px 0 4px">🎤 Say who had what</button>
        <p class="small muted" id="p-heard">Try "Rahul is veg, Priya didn't drink", in any language.</p>` : ""}
      <div id="people"></div><button id="p-add" class="ghost">+ Add person</button>
      <button id="split-go" class="primary block" style="margin-top:8px">Work out who owes what</button><div id="split-out"></div></section>` : ""}`;

  if (b.id && !b.payment_id && b.candidates && b.candidates.length) {
    const p = b.candidates[0];
    $("#b-match").innerHTML = `<section class="card"><h2>Is this the payment?</h2>
      <p><b>${R(p.amount)}</b> to <b>${esc(p.merchant)}</b> on ${when(p.paid_ms)}</p>
      <div class="grid2"><button id="m-no">No</button><button id="m-yes" class="primary">Yes, that's it</button></div></section>`;
    $("#m-yes").onclick = async () => { bill = { ...bill, ...(await api(`/api/bills/${b.id}/match`, { json: { payment_id: p.id } })) }; toast("Bill linked to the payment"); $("#b-match").innerHTML = ""; showCounted(bill.counted); };
    $("#m-no").onclick = () => ($("#b-match").innerHTML = "");
  } else if (b.payment_id) {
    $("#b-match").innerHTML = `<div class="banner good">Linked to your payment ✓</div>`;
  }

  $("#b-add").onclick = () => { collectBill(); bill.items.push({ name: "", qty: 1, line_total: 0, label: "veg" }); renderBill(); };
  $$("[data-del]").forEach((x) => (x.onclick = () => { collectBill(); bill.items.splice(+x.dataset.del, 1); renderBill(); }));
  $("#b-save").onclick = saveBill;
  if (b.id) {
    const people = JSON.parse(localStorage.getItem("trackr_people") || "null") ||
      [{ name: "Me", nonveg: true, drinks: false }, { name: "Friend 1", nonveg: true, drinks: true }, { name: "Friend 2", nonveg: false, drinks: false }];
    renderPeople(people);
    $("#p-add").onclick = () => { const ps = collectPeople(); ps.push({ name: `Friend ${ps.length}`, nonveg: true, drinks: false }); renderPeople(ps); };
    $("#split-go").onclick = doSplit;
    bindMic($("#p-mic"), "/api/voice/people", (r) => { renderPeople(r.people); $("#p-heard").textContent = `Heard: ${r.heard}. Check it below, then split.`; },
      () => ({ current: JSON.stringify(collectPeople()) }));
  }
}

function itemRow(it, i) {
  const lab = it.label || "shared";
  return `<tr data-i="${i}"><td><input data-f="name" value="${esc(it.name)}" placeholder="Item" aria-label="Item name"></td>
    <td style="width:52px"><input data-f="qty" type="number" min="0" step="any" value="${it.qty ?? 1}" aria-label="Quantity"></td>
    <td style="width:86px"><input data-f="line_total" type="number" inputmode="decimal" min="0" value="${it.line_total ? it.line_total / 100 : ""}" aria-label="Amount in rupees"></td>
    <td style="width:98px"><select data-f="label" aria-label="Who it's for">${["veg", "nonveg", "alcohol", "shared"].map((l) =>
      `<option value="${l}" ${l === lab ? "selected" : ""}>${{ veg: "Veg", nonveg: "Non-veg", alcohol: "Alcohol", shared: "Shared" }[l]}</option>`).join("")}</select></td>
    <td style="width:34px"><button class="ghost" data-del="${i}" aria-label="Remove item" style="padding:4px">✕</button></td></tr>`;
}

const toPaise = (v) => Math.round((parseFloat(v) || 0) * 100);
function collectBill() {
  bill.merchant = $("#b-merchant").value.trim(); bill.bill_date = $("#b-date").value.trim();
  bill.items = $$("#b-items tr").map((tr) => ({
    name: $("[data-f=name]", tr).value.trim(), qty: parseFloat($("[data-f=qty]", tr).value) || 1,
    line_total: toPaise($("[data-f=line_total]", tr).value), label: $("[data-f=label]", tr).value }));
  EXTRAS.forEach(([k]) => (bill[k] = toPaise($(`[data-x=${k}]`).value)));
  bill.grand_total = toPaise($("#b-total").value);
}

async function saveBill() {
  collectBill();
  const body = { merchant: bill.merchant || null, bill_date: bill.bill_date || null, grand_total: bill.grand_total,
    items: bill.items.filter((i) => i.name), ...Object.fromEntries(EXTRAS.map(([k]) => [k, bill[k]])) };
  if (!body.grand_total) return toast("Enter the grand total");
  try {
    bill = await api(bill.id ? `/api/bills/${bill.id}` : "/api/bills/manual", { method: bill.id ? "PUT" : "POST", json: body });
    toast("Bill saved"); renderBill();
  } catch (e) { toast(e.message); }
}

function renderPeople(ps) {
  $("#people").innerHTML = ps.map((p, i) => `<div class="row wrap person" style="margin:8px 0">
    <input data-p="name" value="${esc(p.name)}" style="flex:1;min-width:84px;width:84px" aria-label="Name">
    <button class="chip ${p.nonveg ? "on" : ""}" data-p="nonveg" aria-pressed="${p.nonveg}">Ate non-veg</button>
    <button class="chip ${p.drinks ? "on" : ""}" data-p="drinks" aria-pressed="${p.drinks}">Had drinks</button>
    ${ps.length > 1 ? `<button class="ghost" data-rm="${i}" aria-label="Remove person" style="padding:4px">✕</button>` : ""}</div>`).join("");
  $$("#people .chip").forEach((c) => (c.onclick = () => c.classList.toggle("on")));
  $$("#people [data-rm]").forEach((x) => (x.onclick = () => { const a = collectPeople(); a.splice(+x.dataset.rm, 1); renderPeople(a); }));
}
function collectPeople() {
  return $$("#people .person").map((el) => ({ name: $("[data-p=name]", el).value.trim() || "Someone",
    nonveg: $("[data-p=nonveg]", el).classList.contains("on"), drinks: $("[data-p=drinks]", el).classList.contains("on") }));
}

/** Says what this payment adds to your spending now, and lets you change it. */
function showCounted(c, full = false) {
  const el = $("#counted"); if (!el) return;
  if (!c && !full) {
    el.innerHTML = `<p class="small muted">${bill.payment_id ? 'Name yourself "Me" and split again, and TrackR will count only your share.' : "Link this bill to a payment and TrackR will count only your share as spending."}</p>`;
    return;
  }
  el.innerHTML = full ? `<div class="banner">Counting the full payment as your spending. <button class="ghost" id="cnt">Count only my share</button></div>`
    : `<div class="banner good">You paid <b>${Rp(c.paid)}</b>, but only <b>${Rp(c.mine)}</b> counts as your spending. ${Rp(c.paid - c.mine)} is for your friends to pay back.
      <button class="ghost" id="cnt">Count all of it instead</button></div>`;
  $("#cnt").onclick = async () => {
    try { const r = await api(`/api/bills/${bill.id}/count`, { json: { mine: full } }); showCounted(r.counted, !full); }
    catch (e) { toast(e.message); }
  };
}

async function doSplit() {
  const people = collectPeople();
  localStorage.setItem("trackr_people", JSON.stringify(people));
  const out = $("#split-out");
  try {
    const r = await api(`/api/bills/${bill.id}/split`, { json: { people } });
    out.innerHTML = `<ul class="list" style="margin-top:10px">${r.shares.map((s) => `<li><span><b>${esc(s.name)}</b>
      <div class="sub">items ${Rp(s.items)} · tax ${Rp(s.food_tax + s.alcohol_tax)} · fees+tip ${Rp(s.fees + s.tip)}${s.discount ? ` · discount ${Rp(s.discount)}` : ""}</div></span>
      <span class="amt big">${Rp(s.total)}</span></li>`).join("")}
      <li><span class="muted">Total</span><span class="amt">${Rp(r.grand_total)}</span></li></ul>
      <div id="counted"></div>
      <label for="wa">WhatsApp message</label><textarea id="wa">${esc(r.message)}</textarea>
      <label for="wa-lang">Send it in</label><select id="wa-lang">${langOptions("en")}</select>
      <div class="grid2" style="margin-top:8px"><button id="wa-copy">Copy</button><button id="wa-send" class="primary">Send on WhatsApp</button></div>`;
    showCounted(r.counted);
    if ($("#wa-lang")) $("#wa-lang").onchange = async (e) => {
      const sel = e.target; sel.disabled = true;
      try { $("#wa").value = (await api("/api/translate", { json: { text: r.message, lang: sel.value } })).text; }
      catch (err) { toast(err.message); sel.value = "en"; $("#wa").value = r.message; }
      sel.disabled = false;
    };
    $("#wa-copy").onclick = async () => { await navigator.clipboard.writeText($("#wa").value); toast("Copied"); };
    $("#wa-send").onclick = () => {
      const text = $("#wa").value;
      if (Android) Android.shareText(text); else window.open("https://wa.me/?text=" + encodeURIComponent(text), "_blank", "noopener");
    };
  } catch (e) { out.innerHTML = `<div class="banner warn">${esc(e.message)}</div>`; }
}

// ---------- CHAT ----------
const chatLog = [];
async function viewChat() {
  $("#view").innerHTML = `<h1>Ask TrackR</h1>
    <p class="intro">Ask anything about your spending${CAN_RECORD ? ", by typing or with 🎤" : ""}, in English or 10 Indian languages. Answers come from your own payments.</p>
    <div class="chat" id="chat"></div>
    <div id="sugg"><div class="sect-label" style="margin-left:0">Try asking</div><div class="chips" style="margin:8px 0 10px">
      ${["How much did I spend on food delivery this week?", "इस महीने और पिछले महीने की तुलना करो", "ಕೊನೆಯ ಬಿಲ್‌ನಲ್ಲಿ ಏನೇನು ಇತ್ತು?", "இந்த மாதம் எவ்வளவு செலவு செய்தேன்?"]
        .map((q) => `<button class="chip">${esc(q)}</button>`).join("")}</div></div>
    <form class="composer" id="chat-form"><input id="chat-in" placeholder="Ask about your spending" maxlength="500" autocomplete="off">
      ${CAN_RECORD ? `<button type="button" id="chat-mic" aria-label="Ask by voice">🎤</button>` : ""}
      <button class="primary" aria-label="Send">Send</button></form>`;
  renderChat();
  $$("#sugg .chip").forEach((c) => (c.onclick = () => ask(c.textContent)));
  bindMic($("#chat-mic"), "/api/voice/ask", (r) => ask(r.text, r.lang));
  $("#chat-form").onsubmit = (e) => { e.preventDefault(); const v = $("#chat-in").value.trim(); if (v) ask(v); };
}
function renderChat(thinking) {
  const el = $("#chat"); if (!el) return;
  el.innerHTML = chatLog.map((m, i) => `<div class="msg ${m.role === "user" ? "user" : "bot"}">${esc(m.content)}${m.tools && m.tools.length ? `<div class="tools">used ${esc([...new Set(m.tools)].join(", "))}</div>` : ""}${m.role !== "user" && !m.failed ? `<button class="ghost listen" data-say="${i}">🔊 Listen</button>` : ""}</div>`).join("")
    + (thinking ? `<div class="msg bot"><span class="spin"></span></div>` : "");
  $$("[data-say]", el).forEach((b) => (b.onclick = () => speak(chatLog[+b.dataset.say].content, chatLog[+b.dataset.say].lang, b)));
  window.scrollTo(0, document.body.scrollHeight);
}
/** `spoken`: the language of a voice question. The answer is then read aloud too. */
async function ask(q, spoken) {
  $("#chat-in").value = ""; $("#sugg").hidden = true;
  chatLog.push({ role: "user", content: q }); renderChat(true);
  try {
    const r = await api("/api/chat", { json: { messages: chatLog.slice(-20).map(({ role, content }) => ({ role, content })) } });
    chatLog.push({ role: "assistant", content: r.reply || "(no reply)", tools: r.tools_used, lang: spoken });
    if (spoken && r.reply) speak(r.reply, spoken);
  } catch (e) { chatLog.push({ role: "assistant", content: e.message, failed: true }); }
  renderChat();
}

// ---------- MAP ----------
let lastSummary = "";
let map = null, layer = null, report = null, pieMode = "category", sliceFilter = null, period = { period: "this_month" };
async function viewMap() {
  $("#view").innerHTML = `<h1>Spend map</h1>
    <div class="chips" id="per" style="margin:8px 0">
      <button class="chip" data-p="this_week">This week</button><button class="chip" data-p="this_month">This month</button>
      <button class="chip" data-p="custom">Custom</button></div>
    <div id="custom" class="row" hidden><input type="date" id="d1" aria-label="From"><input type="date" id="d2" aria-label="To"><button id="d-go">Go</button></div>
    <p class="intro">Where you paid in person. A bigger circle means more money spent there. Tap one for details.</p>
    <div id="map" role="region" aria-label="Map of in-person spending"></div>
    <p class="small muted" id="pick-hint" hidden>Tap the map where you paid.</p>
    <div id="rep"></div>`;
  $$("#per .chip").forEach((c) => c.classList.toggle("on", c.dataset.p === period.period));
  $$("#per .chip").forEach((c) => (c.onclick = () => {
    if (c.dataset.p === "custom") { $("#custom").hidden = false; return; }
    period = { period: c.dataset.p }; viewMap();
  }));
  $("#d-go").onclick = () => { const a = $("#d1").value, b = $("#d2").value; if (a && b) { period = { period: "custom", start: a, end: b }; viewMap(); } };
  if (period.period === "custom") { $("#custom").hidden = false; $("#d1").value = period.start; $("#d2").value = period.end; }

  if (map) { map.remove(); map = null; }
  if (window.L) {
    map = L.map("map", { zoomControl: true, scrollWheelZoom: false }).setView([12.95, 77.63], 12);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19,
      attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors' }).addTo(map);
    layer = L.layerGroup().addTo(map);
  } else { $("#map").innerHTML = `<p class="muted" style="padding:16px">The map couldn't load (offline?). The report below still works.</p>`; }

  const q = new URLSearchParams(period).toString();
  report = await api(`/api/report?${q}`);
  NAMES = report.category_names;
  sliceFilter = null;
  drawPins(); renderReport();
  lastSummary = "";
  api("/api/report/summary", { json: period }).then((s) => { lastSummary = s.summary; refillSummary(); })
    .catch(() => { lastSummary = " "; refillSummary(); });
}

function drawPins() {
  if (!map) return;
  layer.clearLayers();
  const pins = report.clusters.map((c) => {
    let pays = c.payments;
    if (sliceFilter && pieMode === "category") pays = pays.filter((p) => (p.category || "other") === sliceFilter);
    if (sliceFilter && pieMode === "place" && sliceFilter !== `pin:${c.id}`) pays = [];
    const total = pays.reduce((a, p) => a + p.amount, 0);
    return { c, pays, total };
  }).filter((x) => x.total > 0);
  const max = Math.max(1, ...pins.map((x) => x.total));
  pins.forEach(({ c, pays, total }) => {
    const radius = 8 + 26 * Math.sqrt(total / max); // area ∝ money
    const m = L.circleMarker([c.lat, c.lon], { radius, color: "#fff", weight: 2, fillColor: "#1E6B52", fillOpacity: 0.75 }).addTo(layer);
    m.bindPopup(`<b>${esc(c.name)}</b>${c.area ? `<br><span style="color:#6F7A75">${esc(c.area)}</span>` : ""}
      <br>Total <b>${R(total)}</b> · ${visits(pays.length)} · avg ${R(total / pays.length)}
      <ul style="padding-left:16px;margin:6px 0;max-height:140px;overflow:auto">${pays.slice(0, 12).map((p) => `<li>${R(p.amount)} · ${esc(p.merchant)} · ${when(p.paid_ms)}</li>`).join("")}</ul>`);
  });
  if (pins.length) map.fitBounds(L.latLngBounds(pins.map((x) => [x.c.lat, x.c.lon])).pad(0.25), { maxZoom: 15 });
}

function sliceName(key) {
  if (pieMode === "category") return NAMES[key] || "Other";
  if (key === "online") return "Online";
  if (key === "unmapped") return "In person, no location";
  if (key === "other") return "Other places";
  const c = report.clusters.find((x) => `pin:${x.id}` === key); return c ? c.name : key;
}
function sliceColor(key, i) {
  if (pieMode === "category") return CAT_COLOR[key] || "var(--s-gray)";
  if (key === "online") return "var(--s-gray2)";
  if (key === "unmapped" || key === "other") return "var(--s-gray)";
  return SLOTS[i % SLOTS.length];
}

function renderReport() {
  const r = report;
  const slices = pieMode === "category" ? r.pie_category : r.pie_place;
  $("#rep").innerHTML = `
    <section class="card">
      <div class="muted small">Spent ${esc(r.label)}</div>
      <div class="hero-num">${R(r.total)}</div>
      ${r.target ? `<div class="muted">target ${R(r.target)} for this period</div>
        <div class="bar ${r.total > r.target ? "bad" : r.total > 0.8 * r.target ? "warn" : ""}"><i style="width:${Math.min(100, (100 * r.total) / r.target)}%"></i></div>` : ""}
      <div class="grid2" style="margin-top:10px">
        <div class="stat"><div class="k">On the map</div><div class="v">${R(r.mapped)}</div></div>
        <div class="stat"><div class="k">Online</div><div class="v">${R(r.online)}</div></div>
        <div class="stat"><div class="k">In person, no location</div><div class="v">${R(r.unmapped)}</div></div>
        <div class="stat"><div class="k">Places</div><div class="v">${r.clusters.length}</div></div>
      </div>
      <p class="small muted" style="margin-top:8px">On the map + online + no location always adds up to the total.</p>
      <p id="summary" class="muted" style="margin-top:10px"><span class="spin"></span></p>
    </section>
    <section class="card">
      <div class="row between"><h2 style="margin:0">Breakdown</h2>
        <div class="chips"><button class="chip ${pieMode === "category" ? "on" : ""}" data-m="category">By category</button>
        <button class="chip ${pieMode === "place" ? "on" : ""}" data-m="place">By place</button></div></div>
      <div class="pie-wrap" style="margin-top:12px">${pieSvg(slices)}
        <ul class="legend">${slices.map((s, i) => `<li data-k="${esc(s.key)}" class="${sliceFilter === s.key ? "on" : ""}">
          <span class="sw" style="background:${sliceColor(s.key, i)}"></span><span class="nm">${esc(sliceName(s.key))}</span>
          <span class="amt">${R(s.amount)}</span><span class="small muted num" style="width:44px;text-align:right">${s.pct}%</span></li>`).join("")}</ul></div>
      ${sliceFilter ? `<button class="ghost" id="clear-f">Show everything on the map</button>` : `<p class="small muted">Tap a slice to filter the map.</p>`}
    </section>
    <section class="card"><h2>Places, ranked</h2>
      <ul class="list">${r.ranked_places.map((p, i) => `<li><span>${i + 1}. ${esc(p.name)}<div class="sub">${visits(p.visits)}</div></span><span class="amt">${R(p.total)}</span></li>`).join("") || `<li class="muted">No mapped payments in this period.</li>`}</ul>
    </section>
    ${r.unmapped_payments.length ? `<section class="card"><h2>Add a place</h2>
      <p class="small muted">Older SMS have no location. Add one by hand: tap "Add", then tap the map.</p>
      <ul class="list">${r.unmapped_payments.slice(0, 6).map((p) => `<li><span>${esc(p.merchant)}<div class="sub">${when(p.paid_ms)}</div></span>
        <span class="row"><span class="amt">${R(p.amount)}</span><button class="chip" data-add="${p.id}">Add</button></span></li>`).join("")}</ul></section>` : ""}
    <section class="card"><h2>Share report</h2>
      <label class="row" style="color:var(--ink)"><input type="checkbox" id="show-names" style="width:auto;min-height:0"> Show place names (hidden by default)</label>
      <button id="share" class="primary block" style="margin-top:10px">Share as image</button></section>`;

  $$("[data-m]").forEach((b) => (b.onclick = () => { pieMode = b.dataset.m; sliceFilter = null; drawPins(); renderReport(); refillSummary(); }));
  $$(".legend li, .pie path").forEach((el) => (el.onclick = () => {
    const k = el.dataset.k; if (k === "online" || k === "unmapped" || k === "other") { sliceFilter = null; } else { sliceFilter = sliceFilter === k ? null : k; }
    drawPins(); renderReport(); refillSummary();
  }));
  if ($("#clear-f")) $("#clear-f").onclick = () => { sliceFilter = null; drawPins(); renderReport(); refillSummary(); };
  $$("[data-add]").forEach((b) => (b.onclick = () => addPlace(+b.dataset.add)));
  $("#share").onclick = shareReport;
  bindPieTips();
}
function refillSummary() { const el = $("#summary"); if (el && lastSummary) el.textContent = lastSummary; }

function pieSvg(slices) {
  const total = slices.reduce((a, s) => a + s.amount, 0) || 1;
  let a0 = -Math.PI / 2;
  const cx = 80, cy = 80, r = 78;
  const paths = slices.map((s, i) => {
    const a1 = a0 + (2 * Math.PI * s.amount) / total;
    const large = a1 - a0 > Math.PI ? 1 : 0;
    const d = slices.length === 1 ? `M ${cx} ${cy - r} A ${r} ${r} 0 1 1 ${cx - 0.01} ${cy - r} Z`
      : `M ${cx} ${cy} L ${cx + r * Math.cos(a0)} ${cy + r * Math.sin(a0)} A ${r} ${r} 0 ${large} 1 ${cx + r * Math.cos(a1)} ${cy + r * Math.sin(a1)} Z`;
    const mid = (a0 + a1) / 2; a0 = a1;
    const lbl = s.pct >= 9 ? `<text x="${cx + r * 0.62 * Math.cos(mid)}" y="${cy + r * 0.62 * Math.sin(mid) + 5}" text-anchor="middle" font-size="14" font-weight="700" fill="#fff" pointer-events="none">${Math.round(s.pct)}%</text>` : "";
    const dim = sliceFilter && sliceFilter !== s.key ? ' opacity="0.35"' : "";
    return `<path d="${d}" fill="${sliceColor(s.key, i)}" stroke="#fff" stroke-width="2" data-k="${esc(s.key)}" data-tip="${esc(sliceName(s.key))}: ${R(s.amount)} (${s.pct}%)"${dim}></path>${lbl}`;
  }).join("");
  return `<svg class="pie" viewBox="0 0 160 160" width="160" height="160" role="img" aria-label="Pie chart of spending">${paths}</svg>`;
}
function bindPieTips() {
  let tip = $(".tip"); if (!tip) { tip = document.createElement("div"); tip.className = "tip"; tip.hidden = true; document.body.appendChild(tip); }
  $$(".pie path").forEach((p) => {
    p.onmousemove = (e) => { tip.hidden = false; tip.textContent = p.dataset.tip; tip.style.left = e.clientX + 12 + "px"; tip.style.top = e.clientY + 12 + "px"; };
    p.onmouseleave = () => (tip.hidden = true);
  });
}

function addPlace(pid) {
  if (!map) return toast("The map isn't available");
  $("#pick-hint").hidden = false; window.scrollTo(0, 0); toast("Tap the map where you paid");
  map.once("click", async (e) => {
    $("#pick-hint").hidden = true;
    const name = prompt("Name this place (optional)", "") || null;
    await api(`/api/payments/${pid}`, { method: "PUT", json: { lat: e.latlng.lat, lon: e.latlng.lng, place: name, is_online: false } });
    toast("Place added"); viewMap();
  });
}

function shareReport() {
  const r = report, names = $("#show-names").checked;
  const slices = r.pie_category;
  const c = document.createElement("canvas"); c.width = 1080; c.height = 1350;
  const g = c.getContext("2d");
  const css = getComputedStyle(document.documentElement);
  const col = (v) => (v.startsWith("var(") ? css.getPropertyValue(v.slice(4, -1)).trim() : v);
  g.fillStyle = "#F6F4EE"; g.fillRect(0, 0, c.width, c.height);
  g.fillStyle = "#15201C"; g.font = "800 54px system-ui, sans-serif"; g.fillText("TrackR spend report", 70, 120);
  g.fillStyle = "#4A5651"; g.font = "36px system-ui, sans-serif"; g.fillText(r.label, 70, 175);
  g.fillStyle = "#15201C"; g.font = "800 110px system-ui, sans-serif"; g.fillText(R(r.total), 70, 310);
  if (r.target) { g.fillStyle = "#4A5651"; g.font = "36px system-ui, sans-serif"; g.fillText(`target ${R(r.target)}`, 70, 365); }
  g.font = "32px system-ui, sans-serif"; g.fillStyle = "#4A5651";
  g.fillText(`Online ${R(r.online)}  ·  In person ${R(r.mapped + r.unmapped)}`, 70, 420);
  // pie
  const total = slices.reduce((a, s) => a + s.amount, 0) || 1; let a0 = -Math.PI / 2;
  slices.forEach((s) => {
    const a1 = a0 + (2 * Math.PI * s.amount) / total;
    g.beginPath(); g.moveTo(290, 700); g.arc(290, 700, 210, a0, a1); g.closePath();
    g.fillStyle = col(CAT_COLOR[s.key] || "var(--s-gray)"); g.fill(); g.strokeStyle = "#F6F4EE"; g.lineWidth = 4; g.stroke(); a0 = a1;
  });
  g.font = "32px system-ui, sans-serif";
  slices.forEach((s, i) => {
    const y = 540 + i * 62;
    g.fillStyle = col(CAT_COLOR[s.key] || "var(--s-gray)"); g.fillRect(560, y - 24, 26, 26);
    g.fillStyle = "#15201C"; g.fillText(`${NAMES[s.key] || "Other"}`, 604, y);
  });
  g.textAlign = "right"; slices.forEach((s, i) => { g.fillStyle = "#4A5651"; g.fillText(`${R(s.amount)}  ${Math.round(s.pct)}%`, 1010, 540 + i * 62); });
  g.textAlign = "left";
  g.fillStyle = "#15201C"; g.font = "700 38px system-ui, sans-serif"; g.fillText("Top places", 70, 1010);
  g.font = "32px system-ui, sans-serif";
  r.ranked_places.slice(0, 4).forEach((p, i) => {
    const y = 1065 + i * 54;
    g.fillStyle = "#15201C"; g.fillText(`${i + 1}. ${names ? p.name : "Place " + (i + 1)}  (${visits(p.visits)})`, 70, y);
    g.textAlign = "right"; g.fillText(R(p.total), 1010, y); g.textAlign = "left";
  });
  g.fillStyle = "#6F7A75"; g.font = "26px system-ui, sans-serif";
  g.fillText(names ? "Made with TrackR" : "Made with TrackR · exact locations hidden", 70, 1310);
  c.toBlob(async (blob) => {
    const file = new File([blob], "trackr-report.png", { type: "image/png" });
    if (Android) { const fr = new FileReader(); fr.onload = () => Android.shareImage(fr.result.split(",")[1]); fr.readAsDataURL(blob); return; }
    if (navigator.canShare && navigator.canShare({ files: [file] })) { try { await navigator.share({ files: [file], title: "TrackR report" }); return; } catch (_) { /* cancelled */ } }
    const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = "trackr-report.png"; a.click();
  }, "image/png");
}

// ---------- MORE ----------
async function viewMore() {
  const d = await api("/api/dashboard");
  NAMES = d.category_names;
  const pays = await api("/api/payments?period=this_month");
  const ct = Object.fromEntries(d.category_targets.map((c) => [c.category, c.target]));
  $("#view").innerHTML = `<h1>Settings</h1>
    ${Android ? `<section class="card"><h2>Phone permissions</h2>
      <p class="help">What TrackR is allowed to do on this phone. Location is optional.</p>
      <ul class="perm-list">${permRows()}</ul>
      <button id="perm" class="block">Change permissions</button>
      ${Android.isDebug() ? `<button id="testsms" class="block" style="margin-top:10px">Paste test SMS (debug)</button>` : ""}</section>
<section class="card"><h2>Sarvam API key</h2>
      <p class="help">Optional. Your key turns on smart labels, witty nudges, bill reading and chat. It's stored encrypted on this phone and only ever sent to Sarvam. Get a key at dashboard.sarvam.ai.</p>
      <div id="key-state" class="small" style="margin:8px 0"></div>
      <div class="row"><input id="key-in" type="password" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="Paste your key" maxlength="200">
        <button id="key-save">Save</button></div>
      <button id="key-del" class="ghost" hidden>Remove key</button>
    </section>` : ""}
    <section class="card"><h2>Targets</h2>
      <p class="help">How much you want to spend in a month. The food and grocery targets are optional extra limits.</p>
      <label for="t-month">Monthly target (₹)</label><input id="t-month" type="number" min="0" value="${d.status.target ? d.status.target / 100 : ""}">
      <label for="t-food">Food delivery target (₹, optional)</label><input id="t-food" type="number" min="0" value="${ct.food_delivery ? ct.food_delivery / 100 : ""}">
      <label for="t-groc">Groceries target (₹, optional)</label><input id="t-groc" type="number" min="0" value="${ct.groceries ? ct.groceries / 100 : ""}">
      <button id="t-save" class="block" style="margin-top:12px">Save targets</button>
    </section>
    <section class="card"><h2>Nudges</h2>
      <p class="help">The short card TrackR shows before you spend.</p>
      <label for="lang">Language for nudges</label>
      <select id="lang">${langOptions(d.settings.lang)}</select>
      <label class="row" style="color:var(--ink);margin-top:14px"><input type="checkbox" id="nudges_on" style="width:auto;min-height:0"> Show a nudge when I open Zomato, Swiggy or Blinkit${Android ? ", or a UPI app like Google Pay" : ""}</label>
      <label class="row" style="color:var(--ink)"><input type="checkbox" id="notify_on" style="width:auto;min-height:0"> One reminder a day, 20 minutes before I usually order</label>
    </section>
    <section class="card"><h2>Payments this month</h2>
      <p class="help">Wrong category? Change it here and TrackR remembers it for that shop.</p>
      <details><summary class="small" style="cursor:pointer;color:var(--accent);font-weight:650;padding:6px 0">Add a payment by hand</summary>
        <div class="grid2"><div><label>Paid to</label><input id="m-merchant" maxlength="120"></div><div><label>Amount (₹)</label><input id="m-amt" type="number" min="1"></div></div>
        <label>Category</label><select id="m-cat">${Object.entries(NAMES).map(([k, v]) => `<option value="${k}">${esc(v)}</option>`).join("")}</select>
        <button id="m-add" class="block" style="margin-top:10px">Add payment</button></details>
      <ul class="list">${pays.payments.slice(0, 40).map((p) => `<li><span>${esc(p.merchant)}<div class="sub">${when(p.paid_ms)} ·
        <select data-pid="${p.id}" style="min-height:32px;padding:2px 6px;width:auto;font-size:13px">${Object.entries(NAMES).map(([k, v]) =>
        `<option value="${k}" ${k === p.category ? "selected" : ""}>${esc(v)}</option>`).join("")}</select>
        ${p.is_online ? "· online" : ""}${p.paid_total ? ` · your share of ${R(p.paid_total)}` : ""}</div></span><span class="amt">${R(p.amount)}</span></li>`).join("")}</ul>
    </section>
    <section class="card"><h2>Your data</h2>
      <p class="small muted">TrackR stores only amount, merchant, time, reference number and (if you allow) location${Android ? ", on this phone" : ""}. Never your SMS text.</p>
      <button id="del" class="block danger">Delete my data</button>
      ${d.settings.is_demo ? `<button id="exit" class="block" style="margin-top:10px">Leave the demo</button>`
        : Android ? `<button id="try-demo2" class="block" style="margin-top:10px">Try with demo data</button>` : ""}
    </section>
    <p class="small muted" style="text-align:center">Labels by Sarvam Prism · words by Sarvam 105B · bills by Sarvam Document AI · voice by Saaras, Dictate and Bulbul · translation by Mayura</p>`;

  $("#lang").value = d.settings.lang;
  $("#nudges_on").checked = d.settings.nudges_on; $("#notify_on").checked = d.settings.notify_on;
  const saveSet = async () => {
    await api("/api/settings", { method: "PUT", json: { lang: $("#lang").value, nudges_on: $("#nudges_on").checked, notify_on: $("#notify_on").checked } });
    LANG = $("#lang").value;
    if (Android) Android.refreshPack(); toast("Saved");
  };
  ["#lang", "#nudges_on", "#notify_on"].forEach((s) => ($(s).onchange = saveSet));
  $("#t-save").onclick = async () => {
    const v = (s) => parseFloat($(s).value) || null;
    await api("/api/target", { method: "PUT", json: { monthly: v("#t-month"), categories: { food_delivery: v("#t-food"), groceries: v("#t-groc") } } });
    toast("Targets saved");
  };
  $$("[data-pid]").forEach((s) => (s.onchange = async () => { await api(`/api/payments/${s.dataset.pid}`, { method: "PUT", json: { category: s.value } }); toast("Updated, and remembered for this merchant"); }));
  $("#m-add").onclick = async () => {
    const merchant = $("#m-merchant").value.trim(), amt = parseFloat($("#m-amt").value);
    if (!merchant || !(amt > 0)) return toast("Enter who you paid and how much");
    try { await savePayment({ merchant, amount_paise: Math.round(amt * 100), category: $("#m-cat").value }); viewMore(); }
    catch (e) { toast(e.message); }
  };
  if ($("#perm")) $("#perm").onclick = () => Android.openPermissions();
  if ($("#key-in")) bindKey();
  if ($("#try-demo2")) $("#try-demo2").onclick = startDemo;
  if ($("#testsms")) $("#testsms").onclick = () => Android.openTestSms();
  $("#del").onclick = async () => {
    const where = Android ? (d.settings.is_demo ? "the demo data" : "all your TrackR data on this phone") : "all your TrackR data from the server";
    if (!confirm(`Delete ${where}? This can't be undone.`)) return;
    await api("/api/me", { method: "DELETE" });
    if (Android) { Android.dataDeleted(); return; }
    localStorage.removeItem("trackr_token"); token = null; landing();
  };
  if ($("#exit")) $("#exit").onclick = async () => {
    if (Android && Android.api) { await api("/api/demo", { method: "DELETE" }); toast("Back to your own data"); go("home"); return; }
    localStorage.removeItem("trackr_token"); token = null; landing();
  };
}

function permRows() {
  const p = phonePerms();
  return [["sms", "Read payment SMS"], ["usage", "Notice when an app opens"], ["overlay", "Show the nudge over apps"],
    ["notifications", "Notifications"], ["location", "Location (optional)"]]
    .map(([k, l]) => `<li><span>${l}</span>${p[k] ? `<span class="on">✓ On</span>` : `<span class="off">Off</span>`}</li>`).join("");
}

async function bindKey() {
  const show = (set) => {
    $("#key-state").innerHTML = set ? `<span style="color:var(--accent);font-weight:650">✓ Key saved</span>` : `<span class="muted">No key yet. Sarvam features show a message until you add one.</span>`;
    $("#key-del").hidden = !set; $("#key-in").placeholder = set ? "Paste a new key to replace it" : "Paste your key";
  };
  show((await api("/api/key")).set);
  $("#key-save").onclick = async () => {
    const key = $("#key-in").value.trim(); if (!key) return toast("Paste your key first");
    $("#key-save").disabled = true; $("#key-state").innerHTML = `<span class="spin"></span> Checking the key with Sarvam…`;
    try { const r = await api("/api/key", { method: "PUT", json: { key } }); $("#key-in").value = ""; show(true); toast(r.message, 5000); }
    catch (e) { show(false); toast(e.message, 5000); }
    $("#key-save").disabled = false;
  };
  $("#key-del").onclick = async () => {
    if (!confirm("Remove your Sarvam key from this phone? Smart features pause until you add one again.")) return;
    await api("/api/key", { method: "DELETE" }); show(false); toast("Key removed");
  };
}

start();
