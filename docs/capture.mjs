// README screenshots from the demo (made-up data). Backend on :8000. Writes docs/screenshots/*.png.
import { writeFileSync, mkdirSync } from "node:fs";
import { launch } from "../video/cdp.mjs";

const OUT = new URL("./screenshots/", import.meta.url);
mkdirSync(OUT, { recursive: true });
const W = 390, H = 844, DPR = 2;

const BRIDGE = `(() => {
  const reply = (id, s, b) => setTimeout(() => window.__trackrReply(id, s, b), 0);
  window.TrackRAndroid = {
    api(id, method, path, body) {
      if (path === "/api/key") return reply(id, 200, JSON.stringify({ set: true, verified: true, message: "Key saved and working." }));
      const headers = { "X-TrackR-Token": localStorage.getItem("trackr_token") || "" };
      if (body) headers["Content-Type"] = "application/json";
      fetch(location.origin + path, { method, headers, body: body || undefined }).then(async (r) => {
        let t = await r.text();
        if (path === "/api/dashboard" && r.ok) {
          const d = JSON.parse(t); d.on_phone = true; d.sarvam_key_set = !window.__setupShot;
          if (window.__setupShot) { d.settings.is_demo = false; d.status = { ...d.status, target: 0 }; }
          t = JSON.stringify(d);
        }
        reply(id, r.status, t);
      }).catch(() => reply(id, 500, "{}"));
    },
    permissions: () => JSON.stringify(window.__setupShot ? { sms: true, usage: true, overlay: false, notifications: true, location: false }
                                                          : { sms: true, usage: true, overlay: true, notifications: true, location: true }),
    isDebug: () => false, openPermissions() {}, openTestSms() {}, refreshPack() {}, notifyAlert() {},
    openSampleBill() {}, shareText() {}, shareImage() {}, dataDeleted() {},
  };
})();`;

const b = await launch(9341);
const { send, evaluate, waitFor, sleep } = b;
await send("Emulation.setDeviceMetricsOverride", { width: W, height: H, deviceScaleFactor: DPR, mobile: true });
async function shot(name) {
  await sleep(500);
  const r = await send("Page.captureScreenshot", { format: "png", fromSurface: true });
  writeFileSync(new URL(name + ".png", OUT), Buffer.from(r.data, "base64"));
  console.log("captured", name);
}
const click = (sel) => evaluate(`document.querySelector(${JSON.stringify(sel)}).click(), true`);
const scrollTo = (sel, off = 70) => evaluate(`(() => { const e = document.querySelector(${JSON.stringify(sel)}); window.scrollTo(0, e.getBoundingClientRect().top + window.scrollY - ${off}); return true; })()`);
const noSpin = (sel) => `!!document.querySelector(${JSON.stringify(sel)}) && !document.querySelector(${JSON.stringify(sel + " .spin")})`;

try {
  await send("Page.addScriptToEvaluateOnNewDocument", { source: BRIDGE });
  await send("Page.navigate", { url: "http://127.0.0.1:8000/demo" });
  await waitFor("!!document.querySelector('#demo')");
  await click("#demo");
  await waitFor("!!document.querySelector('.hero-num') && !!document.querySelector('.status')", 30000, "home");
  await shot("home");

  // First-run checklist (as a fresh phone would see it).
  await evaluate("window.__setupShot = true, true");
  await click("[data-tab=home]");
  await waitFor("!!document.querySelector('.setup')", 15000, "setup");
  await shot("setup");
  await evaluate("window.__setupShot = false, true");
  await click("[data-tab=home]");
  await waitFor("!!document.querySelector('.status')", 15000, "home again");

  for (const [name, sel] of [["nudge", "[data-app=zomato][data-hour='0']"], ["nudge-upi", "[data-app=gpay]"]]) {
    await evaluate("window.scrollTo(0, 0), true");
    await click(sel);
    await waitFor(noSpin("#overlay-preview .nudge"), 60000, name);
    await shot(name);
    await evaluate("document.querySelector('#overlay-preview').hidden = true, true");
  }

  await click("[data-tab=bills]");
  await waitFor("!!document.querySelector('#bill-sample')");
  await shot("bills");
  await click("#bill-sample");
  await waitFor("!!document.querySelector('#b-total')", 90000, "bill ready");
  await scrollTo("#bill-area", 8);
  await shot("bill");
  await click("#split-go");
  await waitFor("!!document.querySelector('#split-out li')", 30000, "split");
  await scrollTo("#split-out", 8);
  await shot("split");

  await click("[data-tab=chat]");
  await waitFor("!!document.querySelector('#chat-in')");
  for (const q of ["How much did I spend on food delivery this week?", "ಕಳೆದ ತಿಂಗಳಿಗಿಂತ ಈ ತಿಂಗಳು ಹೆಚ್ಚು ಖರ್ಚು ಮಾಡಿದ್ದೇನಾ?"]) {
    const n = await evaluate("document.querySelectorAll('.msg').length");
    await evaluate(`document.querySelector('#chat-in').value = ${JSON.stringify(q)}; document.querySelector('#chat-form').requestSubmit(); true`);
    await waitFor(`document.querySelectorAll('.msg').length >= ${n + 2} && !document.querySelector('.msg .spin')`, 90000, "chat");
  }
  await evaluate("window.scrollTo(0, document.body.scrollHeight), true");
  await shot("ask");

  await click("[data-tab=map]");
  await waitFor("document.querySelectorAll('.leaflet-tile-loaded').length >= 6 && !!document.querySelector('.legend')", 60000, "map");
  await waitFor(noSpin("#summary"), 60000, "summary");
  await sleep(1200);
  await shot("map");
  await scrollTo(".pie-wrap", 150);
  await shot("pie");

  await click("[data-tab=more]");
  await waitFor("(document.querySelector('#key-state') || {}).innerText?.includes('Key saved')", 30000, "settings");
  await evaluate("window.scrollTo(0, 0), true");
  await shot("settings");
} finally {
  b.close();
}
