# NetStar Remote

The Android app that turns a phone into [NetStar Shell](../netstar-shell)'s trackpad, keyboard, notification
relay and app remote.

This repository is only the wrapper: the Java that finds the computer, hosts a WebView, the
notification listener, the launcher icons and the build script. The page inside the WebView is
served by the computer itself (`http://<computer>:8787`), so the app never carries a copy of it —
whatever NetStar Shell serves is what the phone shows.

## Installing

NetStar Shell's Settings → Devices pane shows two QR codes. "Get the app" points at the newest release
here:

```
https://github.com/theskysanctum/netstar-remote/releases/latest/download/netstar-remote.apk
```

"Pair this phone" then opens the freshly installed app with the computer's address and pairing code
already filled in.

Android asks once whether to install an app from this source. The app talks cleartext to a LAN
address only, which `android/res/xml/network_security_config.xml` allows and nothing else.

The app opens straight onto the remote. It sends one UDP probe to the Wi-Fi (port 8786,
`NETSTAR-REMOTE/1`; the answer carries the name and the web port, never a secret), opens the
first NetStar Shell computer that answers, and scans again if that computer cannot be reached. There is
no connect screen, no address to type and no pairing code: the computer adds the phone as a device
when the page connects. A computer this phone used before is picked when several answer. A
`netstar-remote://pair` link from the computer's QR code still opens the app on that computer.

In the app's Settings screen, **Search for computers** sends the probe again and lists every
computer that answers; a tap on one opens its page in the app.

Phones that run an older build can still join with the code shown in the computer's
Settings → Devices.

## Building

```sh
bash scripts/build-android.sh
```

No Gradle, no Android Studio: `aapt2`, `javac`, `d8`, `zipalign` and `apksigner` from the SDK are
enough. It needs `build-tools` and `platforms/android-34` installed, in `ANDROID_HOME` or the usual
per-user SDK location. The APK lands in `android/netstar-remote.apk`.

## Releasing

Nothing is tagged by hand and nothing is built on one machine. Every commit that lands on `stable`
builds the app in the `APK` workflow and publishes it as that run's release, tagged `build-<run>`,
with `netstar-remote.apk` attached. Because the shell's QR encodes
`releases/latest/download/netstar-remote.apk`, phones pick up a new build without the shell changing at
all, and the website's download button reads the same release.

The branches follow NetStar Shell's rules, minus the two that only build. `stable` is the only branch
there is, and it takes a pull request with the `apk` check green. A merged pull request deletes its
own branch, and only the newest three builds are kept.

## Signing

Release builds use a release key kept outside the repository. Local builds read
`NETSTAR_REMOTE_KEYSTORE`, `NETSTAR_REMOTE_KEYSTORE_PASSWORD`, `NETSTAR_REMOTE_KEY_ALIAS` and
`NETSTAR_REMOTE_KEY_PASSWORD`. CI reads the same values from GitHub Secrets. The build stops when a
value is missing and never falls back to a debug key. Uninstall an older test-signed build once
before installing the first release-signed build.

## Android apps

The page reaches the phone's own apps through the same bridge that carries the device token:

- `listApps()` returns a JSON array of every app with a launcher icon — `label`, `package`, and
  `icon`, a 48 px PNG data URL — sorted by name, with this app left out.
- `openApp(package)` starts that app, the way a tap on its icon would.

## Notifications

`NotificationRelay` is a `NotificationListenerService`: Android only binds it after the user grants
Notification access, and it forwards each posted notification to the paired computer. Nothing leaves
the local network.

It works on its own, without the page or the WebView: each notification becomes one small POST to
the computer's `/notify` endpoint, authenticated with the device token the page hands over
(the page's bridge, `NetStarRemote.rememberToken`) the first time it connects. Android binds the listener
whenever a notification is posted, so notifications still reach the computer while the app is in the
background or closed — no foreground service and no socket to keep alive. Until the page has passed
the token over once, the relay has nothing to post with and stays quiet.
