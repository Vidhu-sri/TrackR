# TrackR: a money coach that speaks up before you spend

Sarvam Year-End Hackathon, **Save More Money** track.

TrackR is an Android app. It reads UPI payments from bank SMS, logs cash when you say it out loud, splits a bill by who
actually had what, and shows a short, funny nudge the moment you open Zomato, Swiggy, Blinkit or a UPI app. Food apps send
witty notifications to make you order; TrackR uses the same charm to make you pause.

**Built on 8 Sarvam products** · **10 Indian languages** · **no TrackR server on the phone**

<p>
<img src="docs/screenshots/nudge.png" width="250" alt="Nudge over Zomato at 12:40 am">
<img src="docs/screenshots/home.png" width="250" alt="Home: spent this month, target, what you can spend per day">
<img src="docs/screenshots/split.png" width="250" alt="Fair bill split">
</p>

## 📲 Install on your Android phone

### [⬇️ Download TrackR.apk](https://github.com/Vidhu-sri/TrackR/releases/latest/download/TrackR.apk)

1. Open the link above **on your phone**. Your browser downloads `TrackR.apk`.
2. Open the downloaded file. If Android asks, allow **Install unknown apps** for your browser, then tap **Install**.
   This build isn't from the Play Store, so Play Protect may ask you to confirm. Tap **Install anyway**.
3. Open TrackR. It explains each permission before asking, and the **Get started** card on Home shows what's left to set up.
4. Optional: in **Settings → Sarvam API key**, paste your own key from [dashboard.sarvam.ai](https://dashboard.sarvam.ai)
   to turn on the AI features (smart labels, witty nudges, bill reading, chat and voice). Everything else works without it.

Needs Android 7.0 or newer. There's no account and no TrackR server: your payments stay on your phone.
To look around first, tap **Try with demo data**.

## Try it in your browser

The website's **`/app`** page looks like the app and has the three features that need no phone, with your own bills and amounts and no sample payments:

- **Split a bill:** photograph or upload one, say or tap who had what, and send the split on WhatsApp in any of 10 Indian languages.
- **Should I buy this?** Enter the item, the price and what you have left this month.
- **Say what you spent**, in any of those languages, and Prism files it.

## Try the demo in 2 minutes

1. Open TrackR ([on your phone](#android-app-on-a-real-phone-usb) or [in a browser](#backend-and-web-dashboard), at `/demo`) and choose **Try the demo**. That loads
   about 2.5 months of realistic, made-up payments, with no login. On the phone, first add your Sarvam key under **Settings**, which the
   AI steps need.
2. On **Home**, tap **Zomato at 12:40 am** to see the nudge the phone would show.
3. Open **Bills**, then **No bill handy? Try a sample one**. Sarvam Document AI reads it in about 7 to 10 seconds. Confirm the matching
   ₹2,845 payment and tap **Work out who owes what**: a veg non-drinker, a non-veg drinker and a non-veg non-drinker each pay what
   they actually had.
   On the split card, tap **Say who had what** and say "Rahul is veg, Priya didn't drink". Then pick a language under
   **Send it in** to get the WhatsApp message in your friend's language.
4. On **Home**, tap **Say a cash payment** and say "forty rupees for chai". Cash never sends an SMS, so TrackR listens instead.
5. Open **Ask**, tap the mic and speak in any of the languages below, or type `How much did I spend on food delivery this week?` or `ಈ ತಿಂಗಳು ಮತ್ತು ಕಳೆದ ತಿಂಗಳ ಖರ್ಚು ಹೋಲಿಸಿ`.
6. Open **Map** to see the clustered pins, the pie by category or by place, and **Share as image**.

## The Sarvam stack

| Product | What it does in TrackR |
|---|---|
| **Sarvam Prism** (`sarvam-prism`) | Labels every payment in one call: category, online or in person, and impulse score. Below 0.8 probability, TrackR asks you with one tap and remembers the answer. It also picks the best nudge and checks that it's kind, labels bill items veg / non-veg / alcohol / shared, and answers "Should I buy this?" |
| **Sarvam 105B** (`sarvam-105b`) | Writes nudges from facts that code computed, answers questions about your spending with read-only tools, turns "Rahul is veg" into the split table, and writes short explanations. |
| **Document AI Extract** | Reads a bill from a PDF, photo or screenshot: items, quantities, fees, food tax, alcohol tax, tip and total. |
| **Saaras** (`saaras:v4`) | Hears your questions and detects the language. For splits, it hears who had what and translates it to English. |
| **Dictate** (`dictate-v1`) | Turns "forty rupees for chai" into a draft cash payment. |
| **Bulbul** (`bulbul:v4-flash`) | Reads answers and nudges aloud. |
| **Mayura** (`mayura:v1`) | Puts the split message into a friend's language, and translates the built-in nudges. |
| **Token Factory** (`gemma4`) | A second nudge writer. It and 105B write at the same time, and Prism picks the best line without knowing who wrote it. |

<details>
<summary>Where to find each one in the code</summary>

| Product | Phone (`android/app/src/main/java/com/trackr/app/`) | Web (`backend/app/`) |
|---|---|---|
| Prism | `Labels.java`, `Nudges.java`, `Bills.java`, `LocalApi.java` | `labels.py`, `nudges.py`, `bills.py`, `main.py` |
| 105B | `Nudges.java`, `Chat.java`, `Voice.java`, `LocalApi.java` | `nudges.py`, `chat.py`, `voice.py`, `main.py` |
| Document AI | `Bills.java`, `LocalApi.java` | `bills.py`, `main.py` |
| Saaras, Dictate, Bulbul, Mayura | `Voice.java` | `voice.py` |
| Token Factory | `Nudges.java` | `nudges.py` |

Every request goes through one file: `Sarvam.java` on the phone, `sarvam.py` on the web.

</details>

### Languages

Hindi, Kannada, Tamil, Telugu, Malayalam, Marathi, Bengali, Gujarati, Punjabi and Odia, plus English and Hinglish.

| | How it works |
|---|---|
| Nudges | Pick a language under **Settings**. The AI writes in it, and the built-in lines are translated once so the nudge still appears instantly. |
| Ask | Type or speak in any of them. The answer comes back in the same language. |
| Voice | Say cash payments and who had what in any of them. |
| Split messages | Pick the language your friend reads. |

Buttons and menus are in English.

### Checks on what the AI says

- **Cash amounts:** filled in only when you said the number as money ("50 rupees"). If you said other numbers too, TrackR asks you to
  check; if it can't tell, it leaves the amount blank. Nothing is saved until you confirm.
- **Translations:** thrown away if any number changed. In split messages, people's names and amounts are copied, never sent for translation.
- **Nudges:** every number is checked against the facts, and Prism rejects unkind lines.

**Rule: code does all the maths.** The models only label, choose and explain. Every number in an AI nudge is checked
against the computed facts, in any Indian script. If one doesn't match, a handwritten line is
used instead. Every call sets `max_tokens` (Prism takes none), handles empty replies (it retries once with reasoning off), and
fails with a clear message so you can carry on by hand.

## Architecture

TrackR comes in two forms that share one dashboard (`backend/static`).

```
Phone (Java, com.trackr.app): no TrackR server       Web demo (Python, FastAPI, SQLite)
 ├ SMS parsed and stored on the phone                 ├ same dashboard, made-up payments
 ├ app monitor, 1 s, screen on                        ├ voice in and out, cash by voice, translation
 ├ overlay from a cached pack (no network)            ├ daily and per-visitor AI limits
 ├ voice in and out, cash by voice, translation       │
 └ LocalApi ──── your own key ────▶ Sarvam            └ server key ────────────────▶ Sarvam
```

- **Keys:** on the phone you paste your own Sarvam key, which is stored encrypted and never logged. The web demo keeps its key in
  an environment variable on the server. No key is in the repo.
- **Access (web):** each demo visitor gets a random 256-bit token. The server stores only its
  SHA-256, and every row is scoped to it.
- **Privacy:** on the phone, your payment history stays on the phone. Labelling sends Sarvam the merchant, UPI ID, amount and time, never the SMS
  text. Recordings, translations and speech are passed to Sarvam and not stored or cached by TrackR. Logs contain no personal data. **Settings → Delete my data**
  removes everything.

### Database tables (`backend/app/db.py`)

| Table | Holds |
|---|---|
| `devices` | token hash, language, monthly target, nudge and reminder switches, demo flag |
| `category_targets` | optional per-category monthly targets (e.g. food delivery ₹2,000) |
| `payments` | amount (paise), merchant, UPI ID, reference (unique per device), time, category and its probability, needs-review, online, impulse, lat/lon, place, source |
| `merchant_labels` | your one-tap answers, remembered per merchant |
| `nudges` | generated lines with moment, strength, source (ai/backup) and the facts used |
| `nudge_events` | shown / continue / not today, with estimated money saved |
| `alerts` | the 80% and 100% alerts, each once per month |
| `bills`, `bill_items` | extracted bill, doubtful fields, linked payment; items with veg/non-veg/alcohol/shared labels |
| `splits` | people and the paise-exact result |

## Setup

### Android app on a real phone (USB)

1. On the phone: **Settings → About phone → tap Build number 7 times**, then **Developer options → USB debugging: on**.
2. Connect by USB and accept the "Allow USB debugging?" prompt on the phone.
3. On the laptop:
   ```bash
   adb devices                         # must show your phone as "device" (not "unauthorized")
   cd android && ./gradlew installDebug
   ```
4. Open TrackR. It explains each permission before asking for it:
   - **Read payment SMS** (needed for automatic payments)
   - **Usage access** (to notice Zomato / Swiggy / Blinkit opening)
   - **Display over other apps** (the nudge card)
   - **Notifications** (daily reminder, 80% and 100% alerts)
   - **Location**, optional (spend map; everything else works without it)
   - **Battery: don't restrict**, optional
   - **Microphone**, optional: asked for the first time you tap a mic button
5. Paste your Sarvam key under **Settings → Sarvam API key**. The phone calls Sarvam directly, with no TrackR server.
6. Debug builds have **Settings → Paste test SMS** for testing without real payments, plus buttons that show the nudge immediately.

Unit tests: `cd android && ./gradlew testDebugUnitTest` (made-up bank and wallet SMS, skip rules, month start,
nudge moments, 14-day no-repeat, split and map maths, spoken amounts and languages).

### Backend and web dashboard

```bash
cd backend
pip install -r requirements.txt
cp ../.env.example ../.env          # then paste your key after SARVAM_API_KEY= in .env (never commit it)
python hello_sarvam.py              # one sarvam-105b call and one sarvam-prism call
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
# launch page: http://localhost:8000     dashboard: http://localhost:8000/demo, then tap "Try the demo"
```

Tests: `cd backend && python -m pytest -q` (107 tests: month start, target limits, split maths, map totals,
nudge number checks, voice and translation checks, the waitlist, and API behaviour with Sarvam switched off).

`python check_voice.py` makes one real call to each voice and language product and prints what failed, if anything.

### Launch page

`backend/site` is the public website, served at `/`: one 3D phone and 384 coins (three.js, no build step) that rearrange as you
scroll. The coin stacks are to scale with the demo month and the sample bill. It isn't bundled into the Android app.

### Put it online

**Railway:** **New Project → Deploy from GitHub repo**, pick this repo (it builds the `Dockerfile`), then:

1. Right-click the service → **Attach volume**, mount path `/data`. Waitlist emails are kept there. Without a volume, sign-ups are
   refused rather than lost on the next deploy.
2. Under **Variables**, add `RAILWAY_RUN_UID` = `0` (Railway mounts volumes as root), `SARVAM_API_KEY`, and `TRACKR_ADMIN_PASSWORD`.
3. Under **Settings → Networking**, choose **Generate Domain**.

Download the waitlist at `/waitlist.csv`, with any username and that password.

The `Dockerfile` runs on any other container host too (set `TRACKR_WAITLIST_DB` to a file on a lasting disk). On Render: **New → Blueprint**, pick this repo (it reads `render.yaml`), and paste
`SARVAM_API_KEY`. AI calls stop at `TRACKR_DAILY_AI_CALLS` a day (3,000 by default) and `TRACKR_AI_CALLS_PER_10_MIN` per
visitor (120), and everything then falls back to the built-in lines and manual entry. The daily count is kept on disk, so a host with
a temporary disk resets it on a redeploy or restart. For a hard ceiling, use a Sarvam account with limited credits. The microphone needs HTTPS or `localhost`.

## Features

1. **Payments from SMS**: parsed on the phone; skips OTPs, credits, failed payments, collect requests, refunds and
   duplicates; never reads a balance as the amount (PhonePe wallet SMS show both); month start is the 1st at 00:00.
2. **Smart labels** (Prism): category, online or in person, and impulse score in one call; asks with one tap below 0.8 and remembers the answer.
3. **Creative nudges**: 105B and Gemma 4 each write lines, Prism picks one; cached on the phone. Moments: ordering again, late
   night, quick grocery run, near the limit, good streak. UPI apps get a plain budget line. Handwritten backup lines in English,
   Hinglish and Kannada, translated for the other languages.
   Under 15 words, no repeats within 14 days, no jokes about body, health, family or money troubles. Shows spent this week and what's left, with
   **Continue** / **Not today** (logged). At most one reminder a day, 20 minutes before your usual order time.
4. **Bills** (Document AI): PDF, photo or screenshot, by upload or via Android's **Share** menu. It checks that the parts add up,
   highlights doubtful fields for editing, and matches the bill to a payment by total and time.
5. **Fair split**: each item is shared only by the people it applies to; food tax, fees, tip and discount are split in proportion to
   what each person had; alcohol tax goes to drinkers only. Paise-exact. Set who had what by tapping, or just say it, then send
   the WhatsApp message in your friend's language.
   **Only your share counts:** you paid ₹4,800, but if ₹400 was yours, your spending goes up by ₹400. One tap counts it all instead.
6. **Targets and dashboard**: weekly limit = what's left ÷ days left × 7 (fewer near month end); safe-per-day;
   month-end forecast; 80% and 100% alerts; a suggested target from past spending (you decide); categories, top merchants,
   impulse spending, and money saved by "Not today". **Should I buy this?** gives Prism's verdict plus two sentences from 105B.
7. **Ask** (105B + read-only tools) in English and 10 Indian languages, typed or spoken, with answers read aloud.
8. **Cash by voice**: cash never sends an SMS, so say it instead. TrackR drafts the payment and you confirm it. It also asks before
   saving what looks like the same payment twice.
9. **Spend map report**: Leaflet + OpenStreetMap (credit visible), nearby payments grouped, circle area ∝ money spent; tap a pin
   for its details; pie by category or by place (at most 6 slices, ₹ and %); this week / this month / custom dates; online
   and unmapped totals shown separately, so the map, the pie and the total always agree; add a place by hand for old SMS; a two-sentence
   summary; **Share as image** with places hidden by default.

## What came from the older app (PaymentZeroFin)

The Android app reuses and extends [PaymentZeroFin](https://github.com/Venkata-Sai-Vishwanath-robo/PaymentZeroFin)
(`com.upi.budget.tracker`). TrackR uses a new application ID, `com.trackr.app`, so it won't clash with the Play Store app.

| PaymentZeroFin | TrackR |
|---|---|
| `SMSParser` (amount regex, UPI + sent/paid filter, inbox query) | `SmsParser` + `Sync.importHistory`: fixed the month start (it kept the current time of day); fixed the PhonePe wallet TODO (balance read as amount); added merchant, UPI ID and reference extraction, plus skip rules |
| `SMSReceiver` (parsing was commented out) | `SmsReceiver`: joins multi-part SMS, parses on the phone, queues fields only |
| `UPIAppMonitorService` (UsageStats, every 5 s) | `AppMonitorService`: Zomato, Swiggy and Blinkit; every 1 s, screen on only; daily reminder |
| `OverlayViewService` (WindowManager text banner) | `NudgeOverlay`: nudge card with spent / left and Continue / Not today, drawn from the cached pack |
| `BootReceiver` | `BootReceiver` (unchanged idea) |
| Permission checks in `MainActivity` / `SettingsActivity` | `PermissionsActivity`: explains each one first; location and battery are optional |

## Screenshots

| Get started | Home | The nudge (food app) | The nudge (UPI app) |
|---|---|---|---|
| ![First-run checklist](docs/screenshots/setup.png) | ![Home](docs/screenshots/home.png) | ![Nudge over Zomato](docs/screenshots/nudge.png) | ![Budget check over Google Pay](docs/screenshots/nudge-upi.png) |
| **Split a bill** | **Check the items** | **Who owes what** | **Ask in any language** |
| ![Bills: three steps](docs/screenshots/bills.png) | ![Bill read by Document AI](docs/screenshots/bill.png) | ![Fair split](docs/screenshots/split.png) | ![Chat in English and Kannada](docs/screenshots/ask.png) |
| **Spend map** | **Breakdown** | **Settings** | |
| ![Spend map](docs/screenshots/map.png) | ![Pie by category](docs/screenshots/pie.png) | ![Permissions and key](docs/screenshots/settings.png) | |

Regenerate them with `node docs/capture.mjs` while the backend runs on port 8000.
Map tiles © OpenStreetMap contributors. All payments, people and the sample bill are made up.
