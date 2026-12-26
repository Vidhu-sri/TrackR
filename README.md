# TrackR: a money coach that speaks up before you spend

Sarvam Year-End Hackathon, **Save More Money** track.

TrackR reads UPI payments from bank SMS, understands what you bought from an uploaded bill, and shows a short,
funny nudge the moment you open Zomato, Swiggy or Blinkit. Food apps send witty notifications to make you order;
TrackR uses the same charm to make you pause.

<p>
<img src="docs/screenshots/3-nudge.png" width="270" alt="Nudge over Zomato at 12:40 am">
<img src="docs/screenshots/2-home.png" width="270" alt="Home: spent, target, safe per day">
<img src="docs/screenshots/5-split.png" width="270" alt="Fair bill split">
</p>

## Try the demo in 2 minutes

1. Open the dashboard and tap **Try the demo**. That loads about 2.5 months of realistic, made-up payments, with no login.
2. On **Home**, tap **Zomato at 12:40 am** to see the nudge the phone would show.
3. Open **Bills**, then **Use the sample bill**. Sarvam Document AI reads it in about 7 to 10 seconds. Confirm the matching
   ₹2,845 payment and tap **Split the bill**: a veg non-drinker, a non-veg drinker and a non-veg non-drinker each pay what
   they actually had.
   On the split card, tap **Say who had what** and say "Rahul is veg, Priya didn't drink". Then pick a language under
   **Send it in** to get the WhatsApp message in your friend's language.
4. On **Home**, tap **Say a cash payment** and say "forty rupees for chai". Cash never sends an SMS, so TrackR listens instead.
5. Open **Ask**, tap the mic and speak in any of the languages below, or type `How much did I spend on food delivery this week?` or `ಈ ತಿಂಗಳು ಮತ್ತು ಕಳೆದ ತಿಂಗಳ ಖರ್ಚು ಹೋಲಿಸಿ`.
6. Open **Map** to see the clustered pins, the pie by category or by place, and **Share as image**.

## Where each Sarvam product is used

| Product | Where | What it does |
|---|---|---|
| **Sarvam Prism** (`sarvam-prism`) | `backend/app/labels.py` | One call per payment: category (choice), online or in person (yes/no), impulse (5-level score). Below 0.8 top probability, the dashboard asks you with one tap and remembers your answer for that merchant. |
| | `backend/app/nudges.py` | Picks the best of the candidate lines (choice), the strength (gentle/strong), and a safety yes/no per line, all in one call. |
| | `backend/app/bills.py` | Labels every bill item veg / non-veg / alcohol / shared in one call (the item list is billed once). |
| | `POST /api/buy` | "Should I buy this?": buy / wait / skip with its probability. |
| **Sarvam 105B** (`sarvam-105b`) | `backend/app/nudges.py` | Writes 5 short lines from facts that code computed (spend, limit, order count, usual time, last bill). |
| | `backend/app/chat.py` | Chat with tool calling: `get_spend`, `list_payments`, `compare_periods`, `get_bill_items`. Read-only, no free-form SQL. Replies in your language. |
| | `POST /api/buy`, `POST /api/report/summary` | Two-sentence explanations, using only numbers that code computed. |
| **Document AI Extract** (`doc_ai.extract`) | `backend/app/bills.py`, `main.py` | Schema extraction of merchant, date, items (name, qty, line total), discount, delivery and other fees, food tax, alcohol tax, tip and grand total. The job is polled with visible progress. |

| **Saaras** (`saaras:v4`) | `backend/app/voice.py`, `POST /api/voice/ask` | Spoken questions, with the language detected. The answer is read back. |
| | `POST /api/voice/people` | "Rahul is veg, Priya didn't drink", translated to English, then turned into the split table by 105B. |
| **Dictate** (`dictate-v1`) | `POST /api/voice/payment` | Logs cash payments by voice. A draft you check first: the amount is filled in only if it was said as money ("50 rupees"), and left blank or flagged when unclear. |
| **Bulbul** (`bulbul:v4-flash`) | `POST /api/speak` | Reads nudges and answers aloud, in a voice for each language. |
| **Mayura** (`mayura:v1`) | `POST /api/translate`, `backend/app/nudges.py` | Split messages in a friend's language (names and amounts are never sent for translation), and backup nudges in languages with no handwritten ones. A translation that changes a number is thrown away. |
| **Token Factory** (`gemma4`) | `backend/app/nudges.py` | A second nudge writer. It and 105B write at the same time, and Prism picks the best line without knowing who wrote it. |

**Languages:** Hindi, Kannada, Tamil, Telugu, Malayalam, Marathi, Bengali, Gujarati, Punjabi and Odia, plus English and
Hinglish, for nudges, chat, voice and split messages, in the phone app and on the web. Screen labels are in English.

On the phone the same features live in `android/app/src/main/java/com/trackr/app/`: `Voice.java`, `Sarvam.java`, `Nudges.java` and
`LocalApi.java`. The handwritten overlay lines are translated once when you pick a language, so the nudge still appears instantly.

**Rule: code does all the maths.** The models only label, choose and explain. Every number in an AI nudge is checked
against the computed facts (any script: Kannada and Devanagari digits too). If one doesn't match, a handwritten line is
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
- **Privacy:** on the phone, payments stay on the phone. Labelling sends Sarvam the merchant, UPI ID, amount and time, never the SMS
  text. Recordings, translations and speech are passed to Sarvam and not stored or cached by TrackR. Logs contain no personal data. **More → Delete my data**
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

### Backend and web dashboard

```bash
cd backend
pip install -r requirements.txt
cp ../.env.example ../.env          # then paste your key after SARVAM_API_KEY= in .env (never commit it)
python hello_sarvam.py              # one sarvam-105b call and one sarvam-prism call
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
# open http://localhost:8000 and tap "Try the demo"
```

Tests: `cd backend && python -m pytest -q` (75 tests: month start, target limits, split maths, map totals,
nudge number checks, voice and translation checks, and API behaviour with Sarvam switched off).

`python check_voice.py` makes one real call to each voice and language product and prints what failed, if anything.

### Put the demo online

The `Dockerfile` runs on any container host. On Render: **New → Blueprint**, pick this repo (it reads `render.yaml`), and paste
`SARVAM_API_KEY`. AI calls stop at `TRACKR_DAILY_AI_CALLS` a day (3,000 by default) and `TRACKR_AI_CALLS_PER_10_MIN` per
visitor (120), and everything then falls back to the built-in lines and manual entry. The daily count is kept on disk, so a host with
a temporary disk resets it on a redeploy or restart. For a hard ceiling, use a Sarvam account with limited credits. The microphone needs HTTPS or `localhost`.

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
5. Paste your Sarvam key under **More → Sarvam API key**. The phone calls Sarvam directly, with no TrackR server.
6. Debug builds have **More → Paste test SMS** for testing without real payments, plus buttons that show the nudge immediately.

Unit tests: `cd android && ./gradlew testDebugUnitTest` (made-up bank and wallet SMS, skip rules, month start,
nudge moments, 14-day no-repeat, split and map maths, spoken amounts and languages).

## Features

1. **Payments from SMS**: parsed on the phone; skips OTPs, credits, failed payments, collect requests, refunds and
   duplicates; never reads a balance as the amount (PhonePe wallet SMS show both); month start is the 1st at 00:00.
2. **Smart labels** (Prism): category, online or in person, and impulse score in one call; asks with one tap below 0.8 and remembers the answer.
3. **Creative nudges**: 105B writes 5 lines, Prism picks one; cached on the phone. Moments: ordering again, late night,
   quick grocery run, near the limit, good streak. handwritten backup lines (English, Hinglish, Kannada).
   Under 15 words, no repeats within 14 days, no jokes about body, health, family or money troubles. Shows spent this week and what's left, with
   **Continue** / **Not today** (logged). At most one reminder a day, 20 minutes before your usual order time.
4. **Bills** (Document AI): PDF, photo or screenshot, by upload or via Android's **Share** menu. It checks that the parts add up,
   highlights doubtful fields for editing, and matches the bill to a payment by total and time.
5. **Fair split**: each item is shared only by the people it applies to; food tax, fees, tip and discount are split in proportion to
   what each person had; alcohol tax goes to drinkers only. Paise-exact, with a WhatsApp-ready message.
6. **Targets and dashboard**: weekly limit = what's left ÷ days left × 7 (fewer near month end); safe-per-day;
   month-end forecast; 80% and 100% alerts; a suggested target from past spending (you decide); categories, top merchants,
   impulse spending, and money saved by "Not today". **Should I buy this?** gives Prism's verdict plus two sentences from 105B.
7. **Chat** (105B + read-only tools) in English and 10 Indian languages, typed or spoken.
8. **Spend map report**: Leaflet + OpenStreetMap (credit visible), nearby payments grouped, circle area ∝ money spent; tap a pin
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

| | | |
|---|---|---|
| ![Landing](docs/screenshots/1-landing.png) | ![Bill read by Document AI](docs/screenshots/4-bill.png) | ![Chat in Kannada](docs/screenshots/6-chat.png) |
| ![Spend map](docs/screenshots/7-map.png) | ![Report totals and summary](docs/screenshots/8-report.png) | ![Pie by category](docs/screenshots/9-pie.png) |

Map tiles © OpenStreetMap contributors. All payments, people and the sample bill are made up.
