# htc-sense-port

Port **HTC Sense Camera** and **HTC Gallery** from a TWRP backup of the stock
HTC ROM to a custom **Android 11** ROM on the **HTC One M8** (`htc_m8`). Made and
tested with a personal One M8 dump (stock `MRA58K`) and LineageOS 18.1.

One script, `htc_port.py`. It asks for your TWRP system image dump, pulls the apps
and their native libraries out of it, patches them so they run on Android 11,
re-signs them and (optionally) installs them over `adb`.

> **Nothing from HTC is in this repository.** The script reads the apps from *your
> own* backup. You are responsible for having the right to use that firmware. Not
> affiliated with or endorsed by HTC.

## Usage

```sh
python3 htc_port.py
```

It will prompt for the backup folder (the one containing `system.ext4.win000`),
which apps to build, and whether to install. Or non-interactively:

```sh
python3 htc_port.py --backup /path/to/TWRP/BACKUPS/<serial>/<date> --apps all --install
```

| flag | meaning |
| --- | --- |
| `--backup DIR` | TWRP backup folder with `system.ext4.win000` (or `system.ext4.tar`) |
| `--apps camera gallery all` | which apps to build (default: ask) |
| `--out DIR` | where to write the APKs (default `./out`) |
| `--install` | install with adb after building |
| `--no-install` | never install, skip the prompt |

Requirements: Python 3.8+, `tar`, `zip`, Java + `javac`, the Android SDK
(build-tools with `zipalign`, `apksigner`, `d8`, plus any platform with
`android.jar`; set `ANDROID_HOME` if it is not in the default location), and `adb`
for installing. Unencrypted, uncompressed-or-gzip TWRP backups only.

## What it fixes

The stock apps crash on a custom ROM for reasons that are the same every time:

1. **Missing native libraries.** On the stock ROM the apps' `.so` files live in
   `/system/lib`; a custom ROM does not have them
   (`UnsatisfiedLinkError: library "libmorpho_image_stitcher3.so" not found`).
   The script bundles each app's own library families, plus their transitive
   `DT_NEEDED` dependencies, into the APK under `lib/armeabi-v7a`. Platform
   libraries (`libcutils`, `libbase`, `libart`, ...) are deliberately **not**
   bundled - the old Android 6 copies would break the app.
2. **`IllegalArgumentException: You cannot keep your settings in the secure
   settings.`** Android 11's SettingsProvider rejects the apps' writes to
   `Settings.System` when they target SDK 23+. The script lowers
   `targetSdkVersion` to 22 (and `minSdkVersion` to at most 21) in the binary
   manifest, which turns it into a warning. As a side effect the apps get their
   permissions at install time.
3. **Camera photos missing from galleries.** The camera registers photos with
   HTC's own `mediamanager` provider, not Android's MediaStore, so other gallery
   apps never see them. The script adds a tiny `Application` subclass (the app's
   own class name with its last letter changed, so the manifest can be patched
   in place) that watches `DCIM/100MEDIA` and calls `MediaScannerConnection`
   for each new file, and for existing files on start-up.

The APKs are re-signed with a local debug key (`~/.htc-port/debug.keystore`,
generated on first run). If the phone already has a copy signed with a different
key, the script asks before uninstalling it (that deletes the app's data).

## Known limitations

* **Camera is landscape-only.** HTC's UI is built for landscape and rotates its own
  icons; that rotation does not work on Android 11. Forcing portrait or sensor
  orientation in the manifest makes the app draw a black screen, so it is left
  as is. Hold the phone sideways.
* Only features that need standard libraries work. Anything that depends on
  HTC-private system services or libraries (e.g. some effects) may not.
* The camera's photo watcher only runs while the camera app is running.
* Tested on one device/ROM combination. Other HTC devices with a stock
  `system` dump may need different library families - see the `libs` patterns in
  `APPS` at the top of the script.

## How it works (short version)

`tar -tf` indexes the (possibly split) system image; only the needed members are
extracted. Library names are found by scanning the dex for strings that match
`lib<name>.so` in the backup, then following `DT_NEEDED` (parsed from the ELF
dynamic section). The binary manifest is edited in place (SDK numbers are
integers; the application class name is replaced by a string of equal length).
The result is zip-aligned and signed with `apksigner`.

## Clock widgets

The HTC Sense clock widgets (for any Android 12 - 17 phone) moved to their own
repo: [htc-sense-clocks](https://github.com/qcom-toolbox/htc-sense-clocks).

## License

MIT for the script (see `LICENSE`). HTC apps are not covered by it and are not
distributed here.
