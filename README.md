# NetConnect

The Android app that turns a phone into [NetShell](../NetShell)'s trackpad, keyboard and
notification relay.

This repository is only the wrapper: the Java that hosts a WebView, the notification listener, the
launcher icons and the build script. The page inside the WebView is served by the computer itself
(`http://<computer>:8787`), so the app never carries a copy of it — whatever NetShell serves is what
the phone shows.

## Installing

NetShell's Settings → Devices pane shows two QR codes. "Get the app" points at the newest release
here:

```
https://github.com/theskysanctum/netshell-connect/releases/latest/download/netconnect.apk
```

"Pair this phone" then opens the freshly installed app with the computer's address and pairing code
already filled in.

Android asks once whether to install an app from this source. The app talks cleartext to a LAN
address only, which `android/res/xml/network_security_config.xml` allows and nothing else.

The first run offers three ways in. **Find my computer** sends one UDP probe to the Wi-Fi and
lists every NetShell that answers (port 8786, `NETSHELL-CONNECT/1`; the answer carries the
name and the web port, never a secret). **Scan the QR code** reads the code the computer draws
with the phone camera. **Type the address instead** keeps the field for a network that will not
pass broadcasts. The pairing screen itself lives in the page.

## Building

```sh
bash scripts/build-android.sh
```

No Gradle, no Android Studio: `aapt2`, `javac`, `d8`, `zipalign` and `apksigner` from the SDK are
enough. It needs `build-tools` and `platforms/android-34` installed, in `ANDROID_HOME` or the usual
per-user SDK location. The APK lands in `android/netconnect.apk`.

## Releasing

Nothing is tagged by hand and nothing is built on one machine. Every commit that lands on `stable`
builds the app in the `APK` workflow and publishes it as that run's release, tagged `build-<run>`,
with `netconnect.apk` attached. Because the shell's QR encodes
`releases/latest/download/netconnect.apk`, phones pick up a new build without the shell changing at
all, and the website's download button reads the same release.

The branches follow NetShell's rules. `stable` is the only branch that publishes, and it takes a
pull request with the `apk` check green; `nightly` and `staging` build the app to prove it still
compiles from them, and publish nothing. A merged pull request deletes its own branch, and only the
newest three builds are kept.

## Signing

`android/debug.keystore` is committed on purpose. It is the throwaway debug key (store and key
password `android`), and committing it is what makes CI builds and local builds share one signature,
so a new APK installs over the old one instead of demanding an uninstall first. It is not a secret
and it proves nothing about who built the app — it is not a publisher identity, and this APK is not
meant for a store.

## Notifications

`NotificationRelay` is a `NotificationListenerService`: Android only binds it after the user grants
Notification access, and it forwards each posted notification to the paired computer. Nothing leaves
the local network.

It works on its own, without the page or the WebView: each notification becomes one small POST to
the computer's `/notify` endpoint, authenticated with the pairing token the page hands over
(`NetConnect.rememberToken`) the first time it is open with a pairing. Android binds the listener
whenever a notification is posted, so notifications still reach the computer while the app is in the
background or closed — no foreground service and no socket to keep alive. Until the page has passed
the token over once, the relay has nothing to post with and stays quiet.
