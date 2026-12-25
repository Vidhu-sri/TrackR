# TrackR film

An 80-second product film: a hook, then every feature on a 3D phone, then the logo. Everything is generated
from this folder. There are no stock assets: the music is synthesized in code, and the phone screens are captured from the
app's demo data, so no one's real payments appear.

| File | What it does |
|---|---|
| `capture.mjs` | Opens the dashboard in headless Edge at phone size and captures every feature into `screens/` |
| `scene.html` | The film as one page: `render(t)` draws the frame at time `t` (3D phone, captions, callouts) |
| `music.py` | Synthesizes the soundtrack (A minor, 96 BPM) into `out/music.wav` |
| `render.mjs` | Renders all 2,400 frames (30 fps) and encodes `out/trackr.mp4` (H.264 + AAC) |
| `cdp.mjs` | A small DevTools-protocol client on Node's built-in WebSocket, so no npm packages are needed |

## Rebuild

```bash
# 1. backend with a Sarvam key in .env (for the AI lines, bill reading and chat)
cd backend && python -m uvicorn app.main:app --port 8000
# 2. in another terminal
cd video
node capture.mjs                 # screens/*.png
python music.py                  # out/music.wav  (numpy)
node render.mjs                  # out/trackr.mp4 (needs: pip install imageio-ffmpeg)
node render.mjs --stills 6,30    # single frames, for checking the layout
```

Requires Microsoft Edge (Windows' built-in browser), Node 22 or newer, Python with numpy, and `imageio-ffmpeg`.
