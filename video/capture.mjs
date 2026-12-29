// Captures phone-sized screens of every TrackR feature from the demo (made-up data, never anyone's real payments).
// Needs the backend running on :8000 (with a Sarvam key in .env for the AI parts). Writes video/screens/*.png.
import { writeFileSync, mkdirSync } from "node:fs";
import { launch } from "./cdp.mjs";

const OUT = new URL("./screens/", import.meta.url);
mkdirSync(OUT, { recursive: true });
const W = 390, H = 797, DPR = 3;   // an iPhone-size screen minus the status bar the video draws

// Stand-in for the Android bridge so the page renders its phone layout (key settings, Google Pay chip).
const BRIDGE = `(() => {
  const reply = (id, s, b) => setTimeout(() => window.__trackrReply(id, s, b), 0);
  window.TrackRAndroid = {
    api(id, method, path, body) {
      if (path === "/api/key") return reply(id, 200, JSON.stringify({ set: true, verified: true, message: "Key saved and working." }));
      const headers = { "X-TrackR-Token": localStorage.getItem("trackr_token") || "" };
      if (body) headers["Content-Type"] = "application/json";
      fetch(location.origin + path, { method, headers, body: body || undefined }).then(async (r) => {
        let t = await r.text();
        if (path === "/api/dashboard" && r.ok) { const d = JSON.parse(t); d.on_phone = true; d.sarvam_key_set = true; t = JSON.stringify(d); }
        reply(id, r.status, t);
      }).catch(() => reply(id, 500, "{}"));
    },
    isDebug: () => false, openPermissions() {}, openTestSms() {}, refreshPack() {}, notifyAlert() {},
    openSampleBill() {}, shareText() {}, shareImage() {}, dataDeleted() {},
  };
})();`;

const b = await launch();
const { send, evaluate, waitFor, sleep } = b;
const metrics = (h) => send("Emulation.setDeviceMetricsOverride", { width: W, height: h, deviceScaleFactor: DPR, mobile: true });

async function shot(name, { full = false } = {}) {
  await sleep(400);
  if (full) {
    const h = await evaluate("Math.ceil(document.documentElement.scrollHeight)");
    await metrics(Math.min(h, 4200)); await sleep(500);
  }
  const r = await send("Page.captureScreenshot", { format: "png", fromSurface: true });
  writeFileSync(new URL(name + ".png", OUT), Buffer.from(r.data, "base64"));
  if (full) { await metrics(H); await sleep(300); }
  console.log("captured", name);
}
const click = (sel) => evaluate(`document.querySelector(${JSON.stringify(sel)}).click(), true`);
const scrollTo = (sel, off = 70) => evaluate(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); window.scrollTo(0, e.getBoundingClientRect().top + window.scrollY - ${off}); return true; })()`);
const noSpin = (sel) => `!!document.querySelector(${JSON.stringify(sel)}) && !document.querySelector(${JSON.stringify(sel + " .spin")})`;

try {
  await metrics(H);
  await send("Page.addScriptToEvaluateOnNewDocument", { source: BRIDGE });
  await send("Page.navigate", { url: "http://127.0.0.1:8000/demo" });
  await waitFor("!!document.querySelector('#demo')");
  await shot("01-landing");

  await click("#demo");
  await waitFor("!!document.querySelector('.hero-num') && document.body.innerText.toLowerCase().includes('spent in')", 30000, "home");
  await evaluate("document.fonts.ready.then(() => true)");
  await shot("02-home");
  await shot("02-home-full", { full: true });
  if (await evaluate("!!document.querySelector('#review')")) { await scrollTo("#review", 120); await shot("03-review"); }

  // Nudges: a fresh line written by Sarvam 105B and picked by Prism; late night; a UPI app.
  for (const [name, sel] of [["04-nudge", "[data-app=zomato]:not([data-hour])"], ["05-nudge-late", "[data-app=zomato][data-hour='0']"],
                             ["06-nudge-gpay", "[data-app=gpay]"]]) {
    await evaluate("window.scrollTo(0, 0), true");
    await click(sel);
    await waitFor(noSpin("#overlay-preview .nudge"), 60000, name);
    await shot(name);
    await evaluate("document.querySelector('#overlay-preview').hidden = true, true");
  }

  // Should I buy this?
  await evaluate(`document.querySelector('#buy-item').value = 'Noise-cancelling headphones'; document.querySelector('#buy-price').value = '8999'; true`);
  await click("#buy-go");
  await waitFor("!!document.querySelector('#buy-out .banner') || !!document.querySelector('#buy-out p:not(:has(.spin))')", 60000, "buy");
  await scrollTo("#buy-item", 160);
  await shot("07-buy");

  // Bills: Document AI reads the sample bill, Prism labels items, code checks the totals, then the fair split.
  await click("[data-tab=bills]");
  await waitFor("!!document.querySelector('#bill-sample')");
  await shot("08-bills");
  await click("#bill-sample");
  await waitFor("document.querySelectorAll('#steps li.done').length >= 1", 30000, "bill upload");
  await shot("09-bill-reading");
  await waitFor("!!document.querySelector('#b-total')", 90000, "bill ready");
  await scrollTo("#bill-area", 8);
  await shot("10-bill");
  await click("#split-go");
  await waitFor("!!document.querySelector('#split-out li')", 30000, "split");
  await scrollTo("#split-card", 8);
  await shot("11-split");
  await scrollTo("#split-out", 8);
  await shot("12-split-result");

  // Chat in English and Kannada with read-only tools.
  await click("[data-tab=chat]");
  await waitFor("!!document.querySelector('#chat-in')");
  for (const q of ["How much did I spend on food delivery this week?", "ಕಳೆದ ತಿಂಗಳಿಗಿಂತ ಈ ತಿಂಗಳು ಹೆಚ್ಚು ಖರ್ಚು ಮಾಡಿದ್ದೇನಾ?"]) {
    const n = await evaluate("document.querySelectorAll('.msg').length");
    await evaluate(`document.querySelector('#chat-in').value = ${JSON.stringify(q)}; document.querySelector('#chat-form').requestSubmit(); true`);
    await waitFor(`document.querySelectorAll('.msg').length >= ${n + 2} && !document.querySelector('.msg .spin')`, 90000, "chat");
  }
  await evaluate("window.scrollTo(0, document.body.scrollHeight), true");
  await shot("13-chat");

  // Spend map and report.
  await click("[data-tab=map]");
  await waitFor("document.querySelectorAll('.leaflet-tile-loaded').length >= 6 && !!document.querySelector('.legend')", 60000, "map");
  await waitFor(noSpin("#summary"), 60000, "summary");
  await sleep(1200);
  await shot("14-map");
  await scrollTo(".pie-wrap", 150);
  await shot("15-pie");

  // Settings: own Sarvam key, encrypted on the phone.
  await click("[data-tab=more]");
  await waitFor("(document.querySelector('#key-state') || {}).innerText?.includes('Key saved')", 30000, "settings");
  await scrollTo("#key-state", 260);
  await shot("16-settings");
} finally {
  b.close();
}
