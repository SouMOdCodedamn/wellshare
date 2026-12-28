# WellShare

[![Tests](https://github.com/SouMOdCodedamn/wellshare/actions/workflows/tests.yml/badge.svg)](https://github.com/SouMOdCodedamn/wellshare/actions/workflows/tests.yml) [![Security](https://github.com/SouMOdCodedamn/wellshare/actions/workflows/security.yml/badge.svg)](https://github.com/SouMOdCodedamn/wellshare/actions/workflows/security.yml)

**Share your phone's Digital Wellbeing report with your mentor.**
An open-source Android app plus a mentor dashboard, built for hostels where everyone is on the same Wi-Fi.

**[Open the live demo](https://soumodcodedamn.github.io/wellshare/#demo)** (made-up students, no sign-in) · [Set it up](#setup) · [Privacy](PRIVACY.md) · [Security](SECURITY.md)

![A tour of the mentor dashboard: overview, students, one student's report, requests, app timers and quiet hours](docs/demo.gif)

**Built with** Kotlin (Android app), HTML, CSS and JavaScript (dashboard), Supabase with Row Level Security (database) and GitHub Actions (tests, security checks, APK builds).

- Each student's phone sends its daily screen time, unlocks, after-midnight use, top apps and top websites, **every hour**.
- The mentor sees one dashboard for the whole group, and a detailed report for every participant, day by day.
- **App timers:** mentors set daily limits on apps (for one student or the whole group). When a limit runs out, the app closes until midnight.
- **Quiet hours:** bedtime, study time or class hours, by day of the week. Only the apps the mentor allows open.
- **Blocks and a daily limit:** block apps or websites, or set one screen-time limit for the whole phone. Phone calls, SMS, the alarm clock, Settings and SOS always work.
- **Ask for more time:** the student asks from the block screen, the mentor approves or declines on the dashboard, and the phone follows within a minute or two.
- **SOS button:** calls the mentor and sends an alert with the student's location, shown at the top of the dashboard.
- **Uninstall password (optional):** a student can choose a password that gives them a moment to think before removing WellShare. Their mentor can see it, hears about wrong tries, and can help if it's forgotten.
- **Updates itself:** new versions install automatically from your GitHub releases. Students install the app once and never download it again.
- **Alerts:** the dashboard flags students who stop reporting (app uninstalled, phone off), turn off permissions or stop sharing.
- **One phone = one participant.** A phone can't register a second student, not even from a second user profile, a work profile or after reinstalling. A roll number can't be registered on a second phone.
- Free to run: GitHub (code, app downloads, dashboard hosting) + Supabase free tier (database).

![Mentor dashboard with demo data: an SOS alert, students needing attention, and the group register](docs/dashboard-demo.png)

![One student: daily chart, each day's top 5 apps and websites, and app timers](docs/student-detail.png)

---

## How it works

```
 Student's phone                    Supabase (database)                  Mentor
 ┌──────────────────┐  every hour   ┌─────────────────────────┐  sign in  ┌──────────────────────┐
 │ WellShare app    │ ────────────▶ │ register_device()       │ ◀──────── │ Dashboard on         │
 │ - usage log      │  7 days of    │ upload_usage()          │           │ GitHub Pages         │
 │ - site names     │  totals       │ send_sos()              │           │ - SOS + alerts       │
 │ - app timers  ◀──┼───────────────┤ timers + SOS number     │ ◀──────── │ - group register     │
 │ - SOS button     │  (in reply)   │ Row Level Security      │  timers   │ - per-student report │
 └──────────────────┘               └─────────────────────────┘           └──────────────────────┘
```

**Why same Wi-Fi doesn't matter:** students are told apart by their phone, not by network address. The app makes a one-way hash of the phone's hardware DRM ID. That ID is identical on every user profile of the phone and survives reinstalls, so the server can refuse a second registration from the same handset.

**Rules enforced by the database (they can't be bypassed by changing the app):**

| Rule | How |
|---|---|
| One phone → one participant | `device_hash` is unique |
| One participant → one phone | `(group, roll_no)` is unique |
| Reinstall on the same phone | Re-links the same student; history is kept |
| Upload token copied to another phone | Rejected (`DEVICE_MISMATCH`) |
| Phones can't read anyone's data | Phones may only call their own functions (register, upload, rules, requests, SOS) |
| Mentors change only their own group | Timers, quiet hours, blocks, limits, answers to requests, the SOS number and SOS "handled" go through functions that check the group |
| Students can't approve their own requests | Phones may only ask; deciding is a mentor function |
| New rules need the student's agreement | Students who joined before version 1.0 see what's new and agree first; the dashboard shows who hasn't yet |
| Mentor sees only their group | Row Level Security policies |
| Random people signing up | They see nothing (they aren't in the `mentors` table) |

---

## What you need

- A **GitHub** account (free) — <https://github.com/signup>
- A **Supabase** account (free) — <https://supabase.com>
- About 20–30 minutes. A laptop makes Step 3 easiest; everything else works from a phone browser.
- Students need **Android 8 or newer**. (iPhones don't let apps export Screen Time data, so iOS isn't possible.)

---

## Setup

### Step 1 — Create the database (Supabase)

1. Sign in to Supabase → **New project**. Pick a name (e.g. `wellshare`), set a database password (save it), and choose the region closest to you (e.g. **Mumbai**).
2. Wait until the project is ready, then open **SQL Editor** → **New query**.
3. Open [`supabase/schema.sql`](supabase/schema.sql) from this repo, copy **all** of its contents (not the file name), paste it into the editor and press **Run**. You should see "Success. No rows returned".
   - **Updating from an earlier version?** Just paste and run the newest `schema.sql` again. It upgrades the database in place and keeps all students and reports.
4. Recommended: **Authentication → Sign In / Providers** → turn **off** "Allow new users to sign up". Only the admin then creates mentor logins.

### Step 2 — Create the mentor login and the group

1. **Authentication → Users → Add user → Create new user.** Enter the mentor's email and a password, tick **Auto Confirm User**, and create it.
2. Back in **SQL Editor**, run this (change the three values):

   ```sql
   select public.setup_group('Boys Hostel Block A', 'BLOCKA25', 'mentor@college.edu');
   ```

   - `'Boys Hostel Block A'` is the group name the mentor sees.
   - `'BLOCKA25'` is the **join code** students type into the app.
   - Run it again with another code for more groups, or with another email to add a second mentor to the same group.
3. Copy two values for later (Supabase dashboard → **Project Settings**):
   - **Project URL** — looks like `https://abcdefghijkl.supabase.co` (under **Data API**, or on the project home page).
   - **Publishable key** — starts with `sb_publishable_` (under **API Keys**). Older projects can use the legacy **anon** key instead.

   Both are safe to put in the app: the database rules above are what protect the data. **Never** use the `secret` / `service_role` key.

### Step 3 — Put the code on GitHub

Create a new **public** repository on GitHub named `wellshare` (no README, no license — this project has them).

**Option A — with Git (recommended):** unzip the project, open a terminal in the `wellshare` folder and run:

```bash
git init -b main
git add .
git commit -m "WellShare first version"
git remote add origin https://github.com/YOUR-USERNAME/wellshare.git
git push -u origin main
```

**Option B — website only:** on the new repo page click **uploading an existing file**, drag in *everything inside* the unzipped `wellshare` folder, and commit.
Make sure the hidden `.github` folder came along: the **Actions** tab should list "Android app", "Mentor dashboard" and "Tests". If it doesn't, use **Add file → Create new file**, type the name `.github/workflows/android-release.yml`, paste that file's contents, and repeat for the other two workflow files.

### Step 4 — Add your secrets

Repo → **Settings → Secrets and variables → Actions → New repository secret.** Add:

| Name | Value |
|---|---|
| `SUPABASE_URL` | your Project URL |
| `SUPABASE_KEY` | your publishable (or anon) key |

### Step 5 — Publish the mentor dashboard

1. Repo → **Settings → Pages** → under *Build and deployment*, set **Source** to **GitHub Actions**.
2. **Actions** tab → **Mentor dashboard** → **Run workflow**.
3. After about a minute it's live at **`https://YOUR-USERNAME.github.io/wellshare/`**. The mentor signs in with the login from Step 2.

Want to look around first? Add `#demo` to the address to see made-up demo data.

### Step 6 — Build and publish the app

1. Repo → **Releases** (right-hand side) → **Draft a new release**.
2. **Choose a tag** → type `v1.0.0` → **Create new tag**. Title: `WellShare 1.0.0`. Leave **Set as a pre-release** unticked. Click **Publish release**.
3. The **Android app** workflow builds the APK (about 5 minutes) and attaches `WellShare-1.0.0.apk` to that release.

Share this link with students: **`https://github.com/YOUR-USERNAME/wellshare/releases/latest`**

> Set up the [permanent signing key](#permanent-signing-key-needed-for-automatic-updates) **before** students install. Phones only update themselves to versions signed with the same key.

### Step 7 — Students install and join

On each student's phone:

1. Open the releases link → tap **WellShare-x.y.z.apk** → download → **Install**. If asked, allow the browser to *install unknown apps*. If Play Protect warns about an unknown app, tap **More details → Install anyway**.
2. Open WellShare and read what's shared → tick the box → **Continue**.
3. **Open usage access settings** → tap **WellShare** → turn on **Permit usage access**.
   - **Switch greyed out / "Restricted setting"?** (Android 13+ does this for downloaded apps.) Go to **Settings → Apps → WellShare → ⋮ → Allow restricted settings**, then try again. The app shows these steps too.
4. **Open Accessibility settings** → **Installed apps** (or **Downloaded apps**) → **WellShare** → turn on **Use WellShare** → **Allow**. This powers app timers, quiet hours, blocks and website names. Same "restricted setting" fix as above if it's greyed out.
5. Enter the **group code**, **full name** and **roll number** → **Register this phone**.
6. **Set up SOS** → **Allow** (calls, location only when SOS is pressed, notifications).
7. **Let WellShare run in the background** → **Allow**. Without this, Android delays apps that are rarely opened, sometimes for days.
8. On Xiaomi, Redmi, Poco, Realme, Oppo, Vivo or OnePlus phones also: **Settings → Apps → WellShare → Battery → No restrictions / Unrestricted**, and turn on **Autostart** if the phone has it. The app shows a button for this.
9. **Get updates automatically** → **Allow** → turn on **Allow from this source** → back. From now on new versions install by themselves.
10. **Add an uninstall password?** (optional) → choose one, or tap **Suggest one for me** → **Set password** → **Activate** on Android's page. Or **No thanks**; it can be added later under **Settings → Uninstall password**. The app says that the mentor can see it.

That's it. The phone sends the last 7 days right away and then about every hour when online.

---

## Using the dashboard (mentors)

It works on phones and computers. On a phone, open the menu in Chrome and choose **Add to Home screen** to use it like an app. Keyboard shortcuts on a computer: **/** search, **S** students, **G** choose a group, **Esc** close.

- **Requests:** students asking for more time. Pick the minutes, then approve or decline. Extra time only counts for that day.
- **App timers:** search an app, choose the minutes and who it applies to. Limits can be changed in place.
- **Quiet hours and blocks:** quiet hours, the daily screen-time limit, blocked apps and blocked websites, for the group or one student. Quiet hours and blocks from both add up; a student's own timer or daily limit replaces the group's.

- **SOS:** a red bar at the top of every screen shows new SOS alerts with a Google Maps link to the student's location. Click **Mark as handled** once you've responded; the student's phone then shows "Your mentor has seen your alert". The dashboard checks for new alerts every minute while it's open, and the browser tab title shows **(1) SOS**.
- **Needs attention:** students with no report for 12+ hours (app uninstalled, phone off or offline), who stopped sharing, or who turned off usage access or Accessibility.
- **Students:** one row per student, one column per day (7, 14 or 30 days); on phones, one block per student with the last 7 days. Each cell shows that day's screen time as hours:minutes (5:24 = 5 h 24 min); darker means more. "–" means no report that day.
- **Last report** chip: ✓ green = within 2 h, ⚠ yellow = up to 12 h, ✕ red = longer or never.
- **Late-night users:** students averaging 30+ minutes between 00:00 and 05:00.
- **Group settings:** the **SOS phone number** the SOS button calls, the join code, light or dark theme, and CSV export.
- Tap a student for: their 30-day chart next to the group average, this week, **each day's top 5 apps and top 5 websites**, their own rules, SOS history, a day-by-day table, and **Reset phone link**.
- **Uninstall password help:** when a student types a wrong uninstall password or asks for help, they appear under **Needs attention**. Open the student → **Phone and SOS** to show the password or **turn it off for them**; their reports stay. After 3 wrong tries the app takes a 24-hour break, which turning it off ends.
- **Download CSV** exports the daily numbers for everyone.

Use the numbers to start a conversation. One heavy day is normal; patterns over weeks matter more.

---

## Permanent signing key (needed for automatic updates)

Android only installs an update over an old version if both were signed with the same key, so phones can only update themselves once you have one. Make it once, before students install:

**The easy way (works in a phone browser):**

1. [Open a codespace for this repo](https://codespaces.new/SouMOdCodedamn/wellshare) and tap **Create codespace**.
2. In the terminal, run:

   ```bash
   bash setup-key.sh
   ```

   It shows a code to enter at [github.com/login/device](https://github.com/login/device), then makes the key and saves the four secrets below. It never replaces a key you already have.
3. Download `signing-key/wellshare-key-backup.zip` and keep it somewhere safe and private. Then delete the codespace.

**By hand:**

1. On any computer with Java, run:

   ```bash
   keytool -genkeypair -v -keystore wellshare.jks -alias wellshare -keyalg RSA -keysize 4096 -validity 10000
   base64 -w0 wellshare.jks > wellshare.jks.txt
   ```

   Choose a strong password when asked. (On a Mac, use `base64 -i wellshare.jks -o wellshare.jks.txt`.)
2. Add four more repository secrets:

   | Name | Value |
   |---|---|
   | `ANDROID_KEYSTORE_BASE64` | the whole content of `wellshare.jks.txt` |
   | `ANDROID_KEYSTORE_PASSWORD` | the password you chose |
   | `ANDROID_KEY_ALIAS` | `wellshare` |
   | `ANDROID_KEY_PASSWORD` | the same password |

3. Keep `wellshare.jks` and its password somewhere safe and private. **Never commit it** (`.gitignore` already blocks it). Delete it from the codespace afterwards.

## Updating the app

Change the code, push, then publish a new **full** release with a higher tag (`v1.0.1`, `v1.1.0`, …). Students don't need to do anything:

1. The **Android app** workflow builds the APK and attaches it with `update.json` (version, checksum and signing key).
2. About twice a day every phone reads `update.json` from your latest full release. If it's newer, the phone downloads it, checks the checksum, the version and the signing key, and installs it.
3. **Android 12 and newer:** installs without a tap. **Android 8–11** (or when a phone asks anyway): the student gets a notification and taps **Install** once.
4. Registration and history are kept. The dashboard shows each phone's version.

WellShare also checks when a student opens it. **Settings → Updates** in the app shows the download progress, what's new (the text you write on the release) and **Check for updates**.

- **Test first:** tick **Set as a pre-release**. Phones ignore pre-releases, so you can install that APK on a test phone by hand. When it works, edit the release and untick **Set as a pre-release** to send it to everyone.
- **First time only:** phones on v0.2.0 or older don't have the updater yet, and were signed with a temporary key. Students install the first version with updates by hand, once (uninstall the old app first, then register again with the same roll number: their history is kept).
- Updates only work for apps signed with your permanent key. Without it, the release workflow warns "No automatic update".

---

## Troubleshooting

| Problem | Fix |
|---|---|
| Android app workflow fails at "Check server settings" | Add the `SUPABASE_URL` and `SUPABASE_KEY` secrets (Step 4), then re-run. |
| Dashboard shows "Demo data" | The secrets were missing when it was deployed. Add them and re-run **Mentor dashboard**. |
| "That group code doesn't exist" | Check the code from Step 2 (it isn't case-sensitive). |
| "This phone is already registered to another student" | Working as intended. If it's a mistake, the mentor uses **Reset phone link** on the wrong entry. |
| "This roll number is already linked to a different phone" | Student changed phones: mentor resets the old link, student registers again. |
| "You aren't a mentor of any group yet" | Run `setup_group(...)` with that mentor's exact email. |
| Student shows red "Never sent" / old date | Open the app and tap **Sync now**; check usage access and battery settings; log in to the hostel Wi-Fi portal if it has one. |
| Reports only arrive when the student opens the app | Battery optimisation is holding the app back. In the app, tap **Let WellShare run in the background**; on Xiaomi/Realme/Vivo/Oppo/OnePlus also set Battery → **No restrictions** and turn on **Autostart**. With Accessibility on, WellShare also uploads whenever the phone is unlocked (at most hourly). |
| App timer doesn't close the app | The student's Accessibility switch for WellShare is off (the dashboard shows "Timers off"), or the phone hasn't synced since the timer was set (wait up to an hour, or tap **Sync now**). |
| No websites for a student | Accessibility is off, or they use a browser WellShare doesn't read. Chrome, Brave, Edge, Samsung Internet, Vivaldi and Kiwi are supported; Firefox, Opera and DuckDuckGo are best-effort. |
| SOS button only opens the dialer | The student skipped the call permission. They can allow it in **Settings → Apps → WellShare → Permissions**. |
| SOS shows "Location not shared" | Location permission is off or the phone's location is turned off. |
| Can't install update ("App not installed") | The new APK was signed with a different key. Uninstall, reinstall, register again with the same roll number (history is kept). Then set up a permanent key. |
| Supabase project paused | Free projects pause after a period with no activity. Daily phone uploads normally keep it awake; you can resume it from the Supabase dashboard. |

## Honest limits

- **Android only.** Apple doesn't allow apps to read or export Screen Time.
- The app reads the usage of the **profile it's installed in**. A second profile on the same phone can't register as another student, but time spent *only* in another profile isn't counted.
- Numbers can differ a little from Digital Wellbeing, because each counts screen-on time slightly differently.
- Android keeps roughly 1–2 weeks of usage history, so a phone that is offline for longer loses the oldest days.
- A student can always uninstall the app or turn permissions off. Android doesn't tell an app it's being uninstalled, so the dashboard detects it as **no report for 12+ hours** (the same signal as a phone that is off or offline).
- The uninstall password makes removing WellShare a deliberate step, not an impossible one. Android has no way for a normal app to refuse being uninstalled: with Accessibility turned off (the dashboard shows this), or in Android's safe mode, the password isn't asked for. Only phones managed by an organization can block uninstalling completely.
- The uninstall password is stored in your database in readable form, because mentors need to read it. The app tells students not to reuse a password from anywhere else and offers a made-up one.
- Mentors hear about wrong uninstall passwords on the dashboard, within about 30 seconds while it is open. There is no push message to the mentor's phone.
- Timers, quiet hours and blocks can be avoided by turning off Accessibility; the dashboard shows that at the next sync. Phone calls, SMS, the alarm clock, Settings and the home screen are never blocked. Calls inside apps like WhatsApp are blocked together with the app, so allow the app in quiet hours if students need it.
- Blocked websites work in the browsers listed below. The site's own app has to be blocked separately.
- Website names are read from the address bar of Chrome, Brave, Edge, Samsung Internet, Vivaldi and Kiwi; Firefox, Opera and DuckDuckGo are best-effort. Only the site name is kept (e.g. `youtube.com`), never full addresses or searches. Incognito tabs are included.
- Android may delay hourly syncs while the phone is idle overnight, so short gaps at night are normal.
- Phones on Android 8 don't report unlock counts (shown as "–").
- A few phones without a Widevine DRM module fall back to Android's per-profile ID. The dashboard marks these as **Weaker phone ID**.

Tell participants exactly what is collected before they join. [`PRIVACY.md`](PRIVACY.md) is a ready-made notice you can edit and share.

---

## Security

WellShare's protection lives in the database rules, so it holds even though the code is public. The public key inside the app can't read or change anything on its own. Real secrets (the Supabase secret key, the database password, the signing key) are never in the code, and scanners fail the build if one appears. Traffic is HTTPS-only, data on the phone is encrypted with the Android Keystore, and release builds are obfuscated.

- **What's tested, and when:** [docs/SECURITY-TESTING.md](docs/SECURITY-TESTING.md): secret scanning, 184 security rules, 162 database tests, APK checks, CodeQL, and a weekly **Live security check** of your real setup (Actions tab).
- **Reporting a problem:** [SECURITY.md](SECURITY.md)
- **One-time settings for the repo owner:** Settings → Code security → turn on **Secret scanning**, **Push protection**, **Dependabot alerts** and **Private vulnerability reporting**.

## Project layout

```
android/               Android app (Kotlin, no third-party libraries)
  app/src/main/java/org/wellshare/app/
    MainActivity.kt    Consent → usage access → Accessibility → register → SOS setup → home screen + SOS
    Watcher.kt         Accessibility service: website names + app timers (+ list of apps never blocked)
    BlockActivity.kt   "Bedtime until 6:00" and other block screens, with "Ask for more time"
    AskPanel.kt        The request form
    RulesMath.kt       What may open and when: quiet hours, blocks, limits, extra time (pure Kotlin, unit-tested)
    RulesStore.kt      Keeps the mentor's rules on the phone, so they also work offline
    Ui.kt              Design tokens and view helpers
    UninstallLock.kt   Optional uninstall password (LockMath.kt: hashing, unit-tested; UnlockActivity.kt: asks for it)
    Updater.kt         In-app updates
    UsageCollector.kt  Reads Android's usage event log
    UsageMath.kt       Turns events into daily totals (pure Kotlin, unit-tested)
    SiteMath.kt        Address bar text → site name (pure Kotlin, unit-tested)
    SitesStore.kt      Seconds per website per day, kept on the phone for 10 days
    Sos.kt             Location (only when SOS is pressed) and calling
    Notify.kt          "Sharing with your mentor" notification with an SOS button
    DeviceId.kt        One stable, hashed ID per physical phone
    Api.kt             Calls the phone's database functions
    Sync.kt            Background upload every hour (JobScheduler)
    Secure.kt          AES-256-GCM encryption with a key kept in the Android Keystore
  app/src/test/...     Screen-time and website-name tests
dashboard/index.html   Mentor dashboard (single page, works on GitHub Pages; Inter font and Lucide icons included)
dashboard/build.py     Fills in settings and adds the Content-Security-Policy when deploying
supabase/schema.sql    Tables, security rules and functions
supabase/test/         Database rule tests incl. upgrade from v1 (in-memory Postgres, no account needed)
security/              Secret scanner, security rules, APK checks, live check, reviewed permission list
.github/workflows/     Build APK on release · deploy dashboard · run tests
```

## Run the tests yourself

```bash
# Database rules (needs Node.js 18+)
cd supabase/test && npm install && npm test

# Screen-time math and website names (needs a JDK and kotlinc)
cd android
kotlinc app/src/main/java/org/wellshare/app/UsageMath.kt app/src/test/java/org/wellshare/app/UsageMathTest.kt -include-runtime -d t.jar
java -cp t.jar org.wellshare.app.UsageMathTestKt
kotlinc app/src/main/java/org/wellshare/app/SiteMath.kt app/src/test/java/org/wellshare/app/SiteMathTest.kt -include-runtime -d s.jar
java -cp s.jar org.wellshare.app.SiteMathTestKt
kotlinc app/src/main/java/org/wellshare/app/RulesMath.kt app/src/test/java/org/wellshare/app/RulesMathTest.kt -include-runtime -d r.jar
java -cp r.jar org.wellshare.app.RulesMathTestKt
kotlinc app/src/main/java/org/wellshare/app/LockMath.kt app/src/test/java/org/wellshare/app/LockMathTest.kt -include-runtime -d l.jar
java -cp l.jar org.wellshare.app.LockMathTestKt
```

Both also run automatically on every push (the **Tests** workflow).

## Building on your own computer

Open the `android` folder in Android Studio, copy `local.properties.example` to `local.properties`, fill in your URL and key, then **Build → Build APK(s)**.

## Contributing

Issues and pull requests are welcome. Please keep the app free of trackers and third-party SDKs, and keep the data rules in `schema.sql` (with a test for any new rule).

## License

[MIT](LICENSE)
