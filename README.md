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

## What it can do

The first page lists every group of features. Each has its own page and its own switch, and a group that is off does nothing at all.

- **Stop doomscrolling:** skips junk in YouTube Shorts, Instagram and X, ends the feed, and keeps score of your day and week.
- **Block adult content:** takes you out of adult pages and scrolls past adult posts.
- **Pixie assistant:** talk, or ask for a message, a call, a video, an app or a tap. "Hey Pixie" is optional.
- **Jobs:** say what you want, or show it once. More about it below.
- **Find my files:** finds photos and documents by what is in them. Read only.
- **Scam check:** checks what a caller or a message told you.
- **AI server:** answers questions for RetailMind with this phone's own model.
- **Lab:** small experiments with the model, and the hidden screen described below.

## Jobs

Jobs need the talking model (2.6 GB, optional), which runs on the phone.

- **Show it once:** do a job yourself while Pixie watches. A Learner works out which steps were buttons and which were your own choice, and you can correct it. Then say "do dinner order with butter chicken".
- **The team:** a Planner puts your wish in its place, an Operator finds the right button even if it has another name now, a Checker sends wrong picks back, and a Helper deals with offers and small questions. If nobody finds a way, it asks you to do that one step and goes on from there. See `Graph.kt`.
- **The Supervisor:** watches the screen while a job runs. An error, a sign-in or payment page, another app, the wrong person or dish, or going in circles stops the job, and you hear why.
- **Memory:** every run is written down step by step, with the agent that decided. You can read and share it on the job's page. New names of buttons are remembered, and "do it again" repeats the last run.
- **Say it:** for bigger requests the lead makes a plan and shows it. A researcher reads web pages, a shopper compares prices, an inbox agent sorts notifications, and others send messages, set reminders or use apps. A checker drops every figure that is not on the page it came from. Research and prices run in the background.
- **Questions on the way:** judges a job post against the facts under "About me", fills in forms, replies in chats and applies for jobs. It answers only from those facts, asks when it doesn't know, and never ticks an agreement by itself.

It asks before it sends or submits anything unless you switch that off under "About me", and it never deletes, pays or types passwords.
LinkedIn doesn't allow automated tools and may restrict accounts that use them.

## The hidden screen (experiment, off by default)

Taught jobs can run on a second screen that nobody sees, while you keep using your phone. Set it up under Lab > Hidden screen.

- Android allows this only to a helper with testing rights, so it needs the free app [Shizuku](https://shizuku.rikka.app/) and Wireless debugging. The phone is not rooted. Shizuku has to be started again after each restart of the phone.
- The helper knows three commands: make the screen, bring its app to you, take the screen away (`IScreen.aidl`). There is no command to delete, uninstall, clear or format, and the AI can't write commands.
- A small card with Stop stays on your screen. The hidden screen also ends when the job is done, after ten minutes, when the phone gets hot, when the battery is below 15%, or when Pixie ends.
- If Shizuku isn't running or an app refuses the second screen, the job runs on the normal screen.
- Shizuku itself is powerful. Allow only apps you trust there.

## Fix things without a new install

Edit [`remote/config.json`](remote/config.json) on GitHub, raise `revision` by one, and commit to `main`.
Phones check it every few hours, or at once with **Settings > Check now**. A broken file is ignored.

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
        MainActivity.kt    the list of features, model downloads, settings
        Features.kt        the groups, their switches and most of their pages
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
        MissionActivity.kt, MissionService.kt   the Jobs page and its background work
        Work.kt, Me.kt     judging, forms, replies, job applications, facts about you
        Hands.kt, Agent.kt taps, types and reads the screen; uses an app step by step
        Routines.kt        jobs that were shown once: watching, learning, planning
        Graph.kt           the agents that repeat a job on screens that look different
        JobActivity.kt     the page of one taught job
        Ears.kt            listening, with a second and third try
        Lab.kt             experiments
        Hidden.kt          the hidden second screen, its Shizuku helper and its page
        Desk.kt            AI server: answers questions for RetailMind with the phone's own model
        Assistant.kt       understands requests, searches, opens apps
        Finder.kt          finds photos and files, read only
        Wake.kt            listens for the wake phrase
        PixieActivity.kt   the assistant's page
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

- Adult content is found by address, words and a picture check. It can still miss some, and now and then flag a harmless picture. Private tabs can't be picture-checked. Apps other than browsers, YouTube, Instagram and X are not covered: use the family DNS on its page for those.
- A taught job can fail where an app doesn't report its buttons, or where many buttons have the same name, such as a list full of "ADD".
- The wake phrase works while the screen is on. After a restart, open the app once.

## Models and libraries

Gemma 4 E2B (Apache-2.0) for talking, planning, filling forms and reading pictures, Qwen3 0.6B (Apache-2.0) for the feed, [Marqo/nsfw-image-detection-384](https://huggingface.co/Marqo/nsfw-image-detection-384) converted to 8-bit ONNX (Apache-2.0), Vosk small English (Apache-2.0).

## Tests

Push to the `testing` branch to run the app on a virtual phone with stand-in feeds (`testing/`). Results land in the `test-results` branch.
