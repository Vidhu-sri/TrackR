// Renders scene.html frame by frame in headless Edge, then encodes an MP4 with the soundtrack.
//   node render.mjs                -> out/trackr.mp4   (frames saved in out/frames/, so a rerun resumes)
//   node render.mjs --stills 2,6   -> out/still-2.png, out/still-6.png (layout checks)
// Edge is restarted every 400 frames and whenever a frame takes too long, so a hang can't stall the render.
import { spawnSync, execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync, existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { launch } from "./cdp.mjs";

const FPS = 30, TOTAL = 80, RESTART_EVERY = 400, FRAME_TIMEOUT = 20000;
const here = fileURLToPath(new URL(".", import.meta.url));
const out = here + "out/", frames = out + "frames/";
mkdirSync(frames, { recursive: true });
const stillsArg = process.argv.indexOf("--stills");
const stills = stillsArg > 0 ? process.argv[stillsArg + 1].split(",").map(Number) : null;
const withTimeout = (p, ms, what) => Promise.race([p, new Promise((_, no) => setTimeout(() => no(new Error("timeout: " + what)), ms))]);

let b = null, port = 9340;
async function open() {
  if (b) b.close();
  b = await launch(port++);
  await b.send("Emulation.setDeviceMetricsOverride", { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false });
  await b.send("Page.navigate", { url: new URL("./scene.html", import.meta.url).href });
  await b.waitFor("typeof window.ready === 'function'", 20000);
  await withTimeout(b.evaluate("window.ready()"), 30000, "assets");
}
async function frame(t, format = "jpeg") {
  await b.evaluate(`window.render(${t}), true`);
  const r = await b.send("Page.captureScreenshot", format === "png" ? { format } : { format, quality: 94 });
  return Buffer.from(r.data, "base64");
}
const name = (i) => `${frames}${String(i).padStart(5, "0")}.jpg`;

try {
  await open();
  if (stills) {
    for (const t of stills) { writeFileSync(`${out}still-${t}.png`, await frame(t, "png")); console.log("still", t); }
  } else {
    const n = Math.round(TOTAL * FPS);
    const t0 = Date.now();
    let sinceRestart = 0;
    for (let i = 0; i < n; i++) {
      if (existsSync(name(i))) continue;
      if (sinceRestart >= RESTART_EVERY) { await open(); sinceRestart = 0; }
      for (let attempt = 1; ; attempt++) {
        try {
          writeFileSync(name(i), await withTimeout(frame(i / FPS), FRAME_TIMEOUT, "frame " + i));
          break;
        } catch (e) {
          if (attempt >= 4) throw e;
          console.log(`${e.message}; restarting Edge (try ${attempt + 1})`);
          await open(); sinceRestart = 0;
        }
      }
      sinceRestart++;
      if (i % 150 === 0) console.log(`frame ${i}/${n}  ${Math.round((Date.now() - t0) / 1000)}s`);
    }
    b.close(); b = null;
    const ffmpeg = execFileSync("python", ["-c", "import imageio_ffmpeg as f; print(f.get_ffmpeg_exe())"]).toString().trim();
    const music = out + "music.wav";
    if (!existsSync(music)) throw new Error("run: python music.py  (writes out/music.wav)");
    console.log("encoding…");
    const r = spawnSync(ffmpeg, ["-y", "-loglevel", "error", "-framerate", String(FPS), "-i", frames + "%05d.jpg", "-i", music,
      "-c:v", "libx264", "-preset", "slow", "-crf", "17", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "192k",
      "-shortest", "-movflags", "+faststart", out + "trackr.mp4"], { stdio: "inherit" });
    if (r.status !== 0) throw new Error("ffmpeg failed");
    console.log("wrote", out + "trackr.mp4");
  }
} finally {
  if (b) b.close();
}
