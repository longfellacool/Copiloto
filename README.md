# Copiloto

Hands-free, bilingual (English / Spanish) message reader for Android.
Say **"Hey Google, open Copiloto"** and it reads your new WhatsApp and SMS
messages aloud, asks if you want to reply, listens, reads your reply back,
and sends it when you say yes.

## How a message goes

1. "Mom on WhatsApp says: ¿Ya vienes?"
2. "¿Quieres responder?" → **"Sí"** (or just say the reply directly)
3. "¿Qué le digo?" → **"Ya voy, llego en diez minutos"**
4. "Voy a mandar: Ya voy, llego en diez minutos. ¿Lo mando?" → **"Dale"**
5. "Enviado." → next message

Prompts switch to the language of each message. Say "stop" / "ya estuvo"
at any yes/no question to end.

## Build on your Mac (8 GB is fine)

1. Install **Android Studio** (free). Open this folder with *File → Open*.
2. Let it finish syncing (first time downloads Gradle and the Android SDK).
3. On your phone: *Settings → About phone →* tap **Build number** 7 times,
   then turn on **USB debugging** in *Developer options*.
4. Plug the phone in and press **Run ▶**. Skip the emulator — the real phone
   is lighter on your Mac and the app needs real WhatsApp notifications.
5. In the app, tap **Allow access** (turn on Copiloto under notification
   access), then **Allow microphone**.

Tip for 8 GB: close Chrome while building; `gradle.properties` already caps
Gradle's memory.

## Or build it on GitHub (no Android Studio needed)

Push this folder to a GitHub repo. Every push to `main` runs
`.github/workflows/build.yml`, which builds the app in the cloud.
Open the repo's **Actions** tab → the latest run → download
**Copiloto-apk**, unzip it, and install the `.apk` on your phone
(allow "Install unknown apps" for your browser or Files app when asked).

## Over-the-air updates

Every push to `main` builds a signed APK and publishes it as a GitHub
**Release**. When Copiloto opens, it quietly checks for a newer Release and
downloads it. An **Install update** button appears; tap it (when parked) and
Android asks you to confirm. It never interrupts reading messages.

One-time setup:

1. Make the repo **public** (the app reads Releases without a login).
2. In `app/src/main/java/com/christian/copiloto/Updater.kt`, set
   `UPDATE_REPO = "longfellacool/copiloto"` (already done).
3. Add the four `SIGNING_*` secrets from `GITHUB-SECRETS.txt` (in the separate
   signing-key download) under *Settings → Secrets and variables → Actions*.
4. Install the first APK from the Releases page by hand. The first update
   asks you to allow "Install unknown apps" for Copiloto; after that it's one tap.

Keep the signing key private and backed up. Every update must be signed with
it, so if it's lost the app has to be uninstalled and reinstalled. Builds from
Android Studio on your Mac are signed differently, so they can't update over
a GitHub-installed copy (uninstall first when switching).

## Files

| File | What it does |
|---|---|
| `MessageListenerService.kt` | Catches WhatsApp/SMS notifications and saves them |
| `MessageStore.kt` | Keeps the latest unread message per chat |
| `VoiceAssistant.kt` | The talk–listen–confirm–send loop |
| `ReplySender.kt` | Sends the reply through the notification's Reply button |
| `Language.kt` | Guesses English vs Spanish; yes/no words (incl. "órale", "simón", "nel") |
| `MainActivity.kt` | One giant button + permission setup |
| `Updater.kt` | Checks GitHub Releases, downloads and installs updates |

To add another app (e.g. Messenger), add its package name to
`SUPPORTED_APPS` in `MessageListenerService.kt`.

## Known limits (next steps)

- Only messages that arrive while the service is running are caught.
- Reply language follows the incoming message; a mixed Spanglish reply is
  recognized in that one language.
- Group chats read the group name as the sender.

## License

GPL-3.0 (see `LICENSE`). The reply code is adapted from
[Watomatic](https://github.com/adeekshith/watomatic), so this app must stay
open source if you publish it.
