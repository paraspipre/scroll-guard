# Pixie AI

An AI assistant that lives on your Android phone. It cuts doomscrolling in YouTube Shorts, Instagram and X, and does things for you in other apps. The AI models run on the phone.
Earlier versions were called ScrollGuard, and the repository and package still carry that name.
Needs Android 12 or newer and a 64-bit phone.

## Install

**[Download PixieAI.apk](https://github.com/paraspipre/scroll-guard/releases/download/latest/PixieAI.apk)** (Android 12 or newer)

![Three steps: tap Download, allow your browser to install apps, and if Android warns you tap More details and Install anyway](docs/install.svg)

- Install it only if you trust the person who sent you this link. Android warns because the app is not from the Play Store.
- If you had to pause Play Protect, turn it back on right after installing. The app can remind you.
- With Android's Advanced Protection on, this app can't be installed.
- Then open the app. Its setup guide shows the remaining steps.

## What Pixie, the assistant, can do

Everything needs the talking model (2.6 GB, optional) and runs on the phone.

- **Missions:** a team of agents for bigger jobs. The lead makes a plan and shows it, then a researcher reads web pages, a shopper compares prices, an inbox agent sorts notifications, and others send messages, set reminders or use apps. A checker drops every figure that is not on the page it came from. Research and prices run in the background.
- **Think and do:** judges a job post against the facts under "About me", fills in forms, replies in chats and applies for jobs. It answers only from those facts, asks when it doesn't know, and never ticks an agreement by itself.
- **Teach Pixie:** show a job once and repeat it by name, with other words if you like. A step can be "decide", "answer" or "write a reply".

It asks before it sends or submits anything unless you switch that off under "About me", and it never deletes, pays or types passwords.
LinkedIn doesn't allow automated tools and may restrict accounts that use them.

## Fix things without a new install

Edit [`remote/config.json`](remote/config.json) on GitHub, raise `revision` by one, and commit to `main`.
Phones check it every few hours, or at once with **More > Check now**. A broken file is ignored.

You can change: the view names used to find each feed, skip words, the AI model and its prompt, scam patterns, plans, a news message,
and `disabled_apps` to switch the guard off in one app. Changes to the Kotlin code still need a new APK: raise `versionCode`,
then set `latest_version_code` and `latest_version_name` in the same file so the app offers the update.

## Folder structure

```
scroll-guard/
  settings.gradle.kts
  build.gradle.kts                      <- the short one (2 plugins)
  gradle.properties
  README.md
  gradle/wrapper/gradle-wrapper.properties
  .github/workflows/build-apk.yml
  app/
    build.gradle.kts                    <- the long one (android { ... })
    src/main/
      AndroidManifest.xml
      res/values/strings.xml
      res/xml/accessibility_service.xml
      res/drawable/ic_launcher.xml
      java/com/paras/scrollguard/
        MainActivity.kt    setup, settings, recap, saved posts
        GuardService.kt    sessions, limits, skipping, cards
        ScreenReader.kt    finds the current post in each app
        Rules.kt           instant keyword checks
        LocalModel.kt      on-device AI model
        ModelDownload.kt   downloads the AI model
        Overlay.kt         full-screen cards
        Ui.kt              colours, buttons and bars
        Store.kt           history and saved posts
        Config.kt          rules read from GitHub
        Safety.kt          heat, battery, memory and crash limits
        Pages.kt           guide, recap, buddy, scam check, plans, privacy, reports
        Reminders.kt       notifications and the unknown-caller warning
        Adult.kt           adult words and addresses
        PictureCheck.kt    adult picture check
        Team.kt            the agents: lead, researcher, shopper, inbox, messenger, checker
        Web.kt             opens web pages and reads their text
        MissionActivity.kt, MissionService.kt   the Missions page and its background work
        Work.kt, Me.kt     judging, forms, replies, job applications, facts about you
        Hands.kt, Agent.kt taps, types and reads the screen; uses an app step by step
        Routines.kt        jobs that were shown once
        Lab.kt             experiments
        Desk.kt            AI server: answers questions for RetailMind with the phone's own model
        Assistant.kt       understands requests, searches, opens apps
        Finder.kt          finds photos and files, read only
        Wake.kt            listens for the wake phrase
        PixieActivity.kt   assistant setup
        Talk.kt            conversation model (Gemma 4 E2B, optional, on the phone)
        TalkActivity.kt    hands-free conversation screen
        Prefs.kt           settings and defaults
        Commands.kt        goal, focus, pause and spoken sentences
        VoiceActivity.kt   the voice popup
        VoiceTile.kt       Guard Voice button in quick settings
        GuardWidget.kt     home screen widget
        WidgetSetupActivity.kt   widget editor
      also in res: layout/widget.xml, drawable/widget_background.xml, drawable/ic_mic.xml, xml/guard_widget.xml
```

## Try it on your phone

1. Open the `scroll-guard` folder in Android Studio and let it sync.
2. Connect your phone with USB debugging on and press Run.
3. In the app: agree, turn on the guard, download the model.

## Get a link for friends

1. Put the folder in a **public** GitHub repo, on the `main` branch.
2. The Build APK action runs by itself and publishes the app.
3. Share: `https://github.com/paraspipre/scroll-guard/releases/download/latest/PixieAI.apk`

Friends open the link, allow installs from their browser, and follow the setup screen.
Play Protect may warn them because the app is not from the Play Store.

**Before you share it, set a fixed signing key.** Otherwise each build is signed differently and friends must uninstall before updating.
Android Studio already made a key at `~/.android/debug.keystore`. Convert it with `base64 -w0 ~/.android/debug.keystore`
(on a Mac: `base64 -i ~/.android/debug.keystore`) and save the output as a repo secret named `DEBUG_KEYSTORE_B64`.
Raise `versionCode` in `app/build.gradle.kts` for each update.

## Known limits

- It reads captions, hashtags and on-screen labels, not the video itself. A reel with no caption is hard to judge.
- On Instagram it covers Reels, not the home feed. On YouTube it covers Shorts, not normal videos.
- App updates can break detection. Fix `screens` in `remote/config.json`.
- Quiz questions come from captions, so some will be weak.
- Saved posts reopen through a search, because Android does not expose the post's link.
- Scam check reads what you type, paste or say. It can't listen to calls.
- No payments exist. `everything_unlocked` in `remote/config.json` gives everyone Plus.

- Adult content is found by address, words and a picture check. It can still miss some, and now and then flag a harmless picture. Private tabs can't be picture-checked. Apps other than browsers, YouTube, Instagram and X are not covered: use the family DNS in Rules for those.
- The wake phrase works while the screen is on. After a restart, open the app once.

## Models and libraries

Gemma 4 E2B (Apache-2.0) for talking, planning, filling forms and reading pictures, Qwen3 0.6B (Apache-2.0) for the feed, [Marqo/nsfw-image-detection-384](https://huggingface.co/Marqo/nsfw-image-detection-384) converted to 8-bit ONNX (Apache-2.0), Vosk small English (Apache-2.0).

## Tests

Push to the `testing` branch to run the app on a virtual phone with stand-in feeds (`testing/`). Results land in the `test-results` branch.
