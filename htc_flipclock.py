#!/usr/bin/env python3
"""
htc_flipclock.py - build HTC Sense's clock widgets ("Clock Weather 1-7": analog,
digital, dual, flip clock, 4x1 weather clock, transparent 4x1, weather) for
modern Android (12 - 17) from YOUR OWN TWRP backup of a stock HTC ROM.

The stock HtcWeatherClockWidget cannot be ported as-is: its clocks are custom
views (e.g. com.htc.android.home.clock.FlipClockView) hosted by HTC's Sense
launcher, and its weather comes from HTC's weather sync provider. Neither exists
on any other ROM or launcher. So this script builds a small new widget app
(flipclock/) that re-creates the widgets from HTC's own layouts (positions,
sizes, fonts) with standard RemoteViews that every launcher supports. All the
artwork (cards, digits, dials, hands, panels, weather icons, previews), the
Sense theme packs, the Roboto fonts and HTC's translated weather condition names
are taken from the backup at build time. Weather comes from Open-Meteo.

Requires: python3 (3.8+), tar, zip, java + javac (11+), Android SDK
(build-tools with aapt2/zipalign/apksigner/d8, a platform with android.jar),
adb (only to install).
"""
import argparse
import glob
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
import zlib

import htc_port
from htc_port import die, run, ask

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "flipclock")
PACKAGE = "dev.senseport.flipclock"
WIDGET_APK = "/system/priv-app/HtcWeatherClockWidget/HtcWeatherClockWidget.apk"
THEME_APKS = r"^/system/customize/resource/theme/[^/]+/WeatherClock\.apk$"
FONTS = ["Roboto-Light.ttf", "Roboto-Regular.ttf", "Roboto-Medium.ttf",
         "RobotoCondensed-Regular.ttf", "RobotoCondensed-Bold.ttf"]

# our resource name -> resource name in HtcWeatherClockWidget (xxhdpi artwork)
ASSETS = {}
NODPI = {}  # same, but kept at pixel size (AnalogClock hands and their dials)


def _assets():
    a = ASSETS
    # flip clock (Clock Weather 4)
    for d in range(10):
        a["fc_digit_%d" % d] = "clock_weather_%d" % d
    a.update({
        "fc_am": "clock_weather_am", "fc_pm": "clock_weather_pm",
        "fc_tab_up": "clock_weather_clock_tab_up", "fc_tab_down": "clock_weather_clock_tab_down",
        "fc_bg_top": "clock_weather_bg_tab_up", "fc_bg_bottom": "clock_weather_bg_tab_bottom",
        "fc_shadow_left": "clock_weather_bg_shadow_left",
        "fc_shadow_right": "clock_weather_bg_shadow_right",
        "fc_location": "clock_weather_icon_location_dark_s",
        "fc_launcher": "icon_launcher_world_clock",
        "fc_panel_dark": "common_panel_dark", "fc_panel_light": "common_panel_light",
    })
    # digital 2x1 (Clock Weather 2)
    for t in ("day", "night"):
        for d in range(10):
            a["fc_num_%d_%s" % (d, t)] = "clock_number_%d_%s" % (d, t)
        a["fc_num_point_%s" % t] = "clock_number_point_%s" % t
    # 4x1 digits (Clock Weather 5 / 6): default italic and centered sets
    for d in range(10):
        a["fc_wcd_%d_dark" % d] = "weather_clock_default_%d_dark" % d
        a["fc_wcd_%d_light" % d] = "weather_clock_default_%d_light" % d
        a["fc_wcc_%d" % d] = "weather_clock_centered_%d" % d
    a.update({"fc_wcd_colon_dark": "weather_clock_default_colon_dark",
              "fc_wcd_colon_light": "weather_clock_default_colon_light",
              "fc_wcc_colon": "weather_clock_centered_colon"})
    # weather icons: colour (flip), outline for light / dark backgrounds
    for n in list(range(1, 9)) + list(range(11, 27)) + list(range(29, 45)):
        a["fc_wx_%02d" % n] = "weather_colorgraphic_xl_%02d" % n
        a["fc_vl_%02d" % n] = "weather_vectorgraphic_light_xl_%02d" % n
        a["fc_vd_%02d" % n] = "weather_vectorgraphic_dark_xl_%02d" % n
    # widget picker previews, in "Clock Weather 1..7" order
    for i, n in enumerate(["preview_clock_analog_a", "preview_clock_digital_xsmall",
                           "preview_clock_dual_half", "preview_clock_weather_half",
                           "preview_clock_weather_quarter", "preview_clock_transparent_quarter",
                           "preview_weather_xsmall"], 1):
        a["fc_prev_%d" % i] = n
    # analog (Clock Weather 1) in three sizes, and the dual clock (Clock Weather 3)
    for size in ("small", "half", "full"):
        for part in ("panel", "hour", "minute", "second", "hub"):
            for t in ("day", "night"):
                NODPI["fc_a_%s_%s_%s" % (size, part, t)] = "clock_a_%s_%s_%s" % (size, part, t)
    for part in ("hour", "minute", "second", "hub", "panel_day", "panel_night"):
        NODPI["fc_d_" + part] = "clock_dual_" + part


_assets()
# transparent stand-in dials (size = the real dial) for AnalogClock
CLEAR_DIALS = {"fc_a_small_clear": 198, "fc_a_half_clear": 492, "fc_a_full_clear": 876,
               "fc_d_clear": 444}


def drawable_index(z):
    """resource name -> zip member, preferring xxhdpi."""
    names = {}
    for n in z.namelist():
        d, base = os.path.split(n)
        if not d.startswith("res/drawable"):
            continue
        stem = base.split(".")[0]
        if "xxhdpi" in d or stem not in names:
            names[stem] = n
    return names


def ext(member):
    # compiled 9-patches have lost their guide border: copy them as plain PNGs
    # (the app does the 9-slice itself, see Paper.panel)
    return os.path.splitext(member)[1]


def copy_assets(apk, resdir):
    """Copy the HTC artwork into res/drawable-xxhdpi (and -nodpi) under our names."""
    with zipfile.ZipFile(apk) as z:
        names = drawable_index(z)
        wanted = dict(ASSETS)
        wanted.update(NODPI)
        missing = [src for src in wanted.values() if src not in names]
        if missing:
            die("these images are missing from HtcWeatherClockWidget.apk (different Sense "
                "version?): " + ", ".join(sorted(missing)))
        for table, folder in ((ASSETS, "drawable-xxhdpi"), (NODPI, "drawable-nodpi")):
            out = os.path.join(resdir, folder)
            os.makedirs(out, exist_ok=True)
            for ours, theirs in table.items():
                member = names[theirs]
                with open(os.path.join(out, ours + ext(member)), "wb") as f:
                    f.write(z.read(member))
    for name, size in CLEAR_DIALS.items():
        with open(os.path.join(resdir, "drawable-nodpi", name + ".png"), "wb") as f:
            f.write(clear_png(size))
    print("  copied %d images from the stock widget" % (len(ASSETS) + len(NODPI)))


def copy_themes(index, work, resdir):
    """The Sense theme packs' clock digits and icons (styles "theme1" / "theme2")."""
    members = sorted(m for m in index if re.match(THEME_APKS, m))
    if not members:
        print("  no Sense theme packs in this backup (theme digit styles skipped)")
        return
    htc_port.extract(index, members, work)
    out = os.path.join(resdir, "drawable-xxhdpi")
    for i, m in enumerate(members[:2], 1):
        with zipfile.ZipFile(os.path.join(work, m.lstrip("/"))) as z:
            names = drawable_index(z)
            table = {"fc_theme%d_point" % i: "weather_clock_point_dark"}
            for d in range(10):
                table["fc_theme%d_%d_h" % (i, d)] = "weather_clock_%d_dark_hour" % d
                table["fc_theme%d_%d_m" % (i, d)] = "weather_clock_%d_dark_minute" % d
            for n in list(range(1, 9)) + list(range(11, 27)) + list(range(29, 45)):
                table["fc_theme%d_wx_%02d" % (i, n)] = "weather_vectorgraphic_dark_xl_%02d" % n
            if any(v not in names for v in table.values()):
                print("  theme pack %s is incomplete, skipped" % m)
                continue
            for ours, theirs in table.items():
                with open(os.path.join(out, ours + ext(names[theirs])), "wb") as f:
                    f.write(z.read(names[theirs]))
    print("  copied %d Sense theme pack(s)" % min(2, len(members)))


def copy_fonts(index, work, assetdir):
    """Sense's fonts, so the widgets look the same whatever the phone's system font is."""
    out = os.path.join(assetdir, "fonts")
    os.makedirs(out, exist_ok=True)
    members = ["/system/fonts/" + f for f in FONTS if "/system/fonts/" + f in index]
    if members:
        htc_port.extract(index, members, work)
    for m in members:
        shutil.copy(os.path.join(work, m.lstrip("/")), out)
    print("  copied %d fonts" % len(members))


def clear_png(size):
    """A fully transparent RGBA PNG."""
    raw = b"".join(b"\0" + b"\0\0\0\0" * size for _ in range(size))

    def chunk(t, data):
        c = struct.pack(">I", len(data)) + t + data
        return c + struct.pack(">I", zlib.crc32(t + data) & 0xffffffff)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def write_conditions(aapt2, apk, resdir):
    """HTC's weather condition names in every language the ROM has, as
    res/values-*/conditions.xml (array htc_weather_conditions)."""
    out = subprocess.run([aapt2, "dump", "resources", apk], stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL).stdout.decode("utf8", "replace")
    m = re.search(r"array/htc_weather_conditions\n(.*?)(?=\n    resource |\Z)", out, re.S)
    if not m:
        die("htc_weather_conditions not found in the stock widget")
    count = 0
    for cfg, body in re.findall(r"\n      \(([^)]*)\) \(array\) size=\d+\n(.*?)(?=\n      \(|\Z)",
                                "\n" + m.group(1), re.S):
        items = [s.encode("latin1", "backslashreplace").decode("unicode_escape")
                 if "\\u" in s else s.replace('\\"', '"')
                 for s in re.findall(r'"((?:[^"\\]|\\.)*)"', body)]
        if len(items) < 40:
            continue
        folder = "values" + ("-" + cfg if cfg else "")
        os.makedirs(os.path.join(resdir, folder), exist_ok=True)
        with open(os.path.join(resdir, folder, "conditions.xml"), "w", encoding="utf8") as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                    '    <string-array name="htc_weather_conditions">\n')
            for s in items:
                s = (s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                     .replace("'", "\\'").replace('"', '\\"'))
                f.write("        <item>%s</item>\n" % s)
            f.write("    </string-array>\n</resources>\n")
        count += 1
    print("  weather condition names in %d languages" % count)


def build(backup, outdir):
    sdk = htc_port.find_sdk()
    tools = htc_port.sdk_tools(sdk)
    bt = os.path.dirname(tools["d8"])
    aapt2 = os.path.join(bt, "aapt2")
    if not os.path.exists(aapt2):
        die("aapt2 not found in " + bt)
    jar = tools["android_jar"]
    ks = htc_port.ensure_keystore()

    parts = htc_port.find_parts(backup)
    print("System image parts:")
    index = htc_port.index_parts(parts)
    if WIDGET_APK not in index:
        die("%s is not in this backup" % WIDGET_APK)

    work = tempfile.mkdtemp(prefix="flipclock-")
    try:
        htc_port.extract(index, [WIDGET_APK], work)
        stock = os.path.join(work, WIDGET_APK.lstrip("/"))
        stage = os.path.join(work, "stage")
        res = os.path.join(stage, "res")
        shutil.copytree(os.path.join(SRC, "res"), res)
        copy_assets(stock, res)
        copy_themes(index, work, res)
        copy_fonts(index, work, os.path.join(stage, "assets"))
        write_conditions(aapt2, stock, res)

        print("  compiling resources")
        flat = os.path.join(work, "res.zip")
        gen = os.path.join(work, "gen")
        base = os.path.join(work, "base.apk")
        run([aapt2, "compile", "--dir", res, "-o", flat])
        run([aapt2, "link", "-I", jar, "--manifest", os.path.join(SRC, "AndroidManifest.xml"),
             "-A", os.path.join(stage, "assets"), "--java", gen, "-o", base, flat])

        print("  compiling java")
        classes = os.path.join(work, "classes")
        srcs = [os.path.join(r, f) for d in (os.path.join(SRC, "src"), gen)
                for r, _, fs in os.walk(d) for f in fs if f.endswith(".java")]
        run(["javac", "--release", "11", "-Xlint:-options", "-nowarn", "-cp", jar,
             "-d", classes] + srcs)
        dex = os.path.join(work, "dex")
        os.makedirs(dex)
        class_files = [os.path.join(r, f) for r, _, fs in os.walk(classes)
                       for f in fs if f.endswith(".class")]
        run([tools["d8"], "--release", "--min-api", "31", "--lib", jar,
             "--output", dex] + class_files)
        run(["zip", "-q", base, "classes.dex"], cwd=dex)

        aligned = os.path.join(work, "aligned.apk")
        run([tools["zipalign"], "-f", "-p", "4", base, aligned])
        os.makedirs(outdir, exist_ok=True)
        out = os.path.join(outdir, "HTC-FlipClock.apk")
        run([tools["apksigner"], "sign", "--ks", ks, "--ks-pass", "pass:android",
             "--key-pass", "pass:android", "--out", out, aligned],
            stderr=subprocess.DEVNULL)
        if os.path.exists(out + ".idsig"):
            os.remove(out + ".idsig")
        print("  wrote %s" % out)
        return out
    finally:
        shutil.rmtree(work, ignore_errors=True)


def install(apk):
    if not [l for l in htc_port.adb("devices").splitlines()[1:] if l.strip().endswith("device")]:
        die("no adb device connected (check USB debugging / cable)")
    print("  installing %s ..." % PACKAGE)
    out = htc_port.adb("install", "-r", apk)
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:
        print("  existing copy is signed with a different key; it must be uninstalled first")
        if input("  uninstall and retry? [y/N] ").strip().lower() != "y":
            print("  skipped")
            return
        htc_port.adb("uninstall", PACKAGE)
        out = htc_port.adb("install", "-r", apk)
    print("  " + (out.strip().splitlines() or ["?"])[-1])


def main():
    ap = argparse.ArgumentParser(description="Build HTC Sense's clock widgets "
                                             "from a TWRP backup.")
    ap.add_argument("--backup", help="TWRP backup folder containing system.ext4.win000")
    ap.add_argument("--out", default="out", help="output folder (default: ./out)")
    ap.add_argument("--install", action="store_true", help="install with adb after building")
    ap.add_argument("--no-install", action="store_true", help="never install (skip the prompt)")
    args = ap.parse_args()

    backup = args.backup or ask("Path to the TWRP backup folder (the one with system.ext4.win000)")
    if not backup:
        die("a backup folder is required")
    backup = os.path.abspath(os.path.expanduser(backup.strip().strip("'\"")))
    if not os.path.isdir(backup):
        die("not a folder: " + backup)

    print("\n== Sense clocks ==")
    apk = build(backup, args.out)

    do_install = args.install
    if not do_install and not args.no_install and shutil.which("adb"):
        do_install = ask("\nInstall on the connected phone with adb? (y/n)", "n").lower().startswith("y")
    if do_install:
        install(apk)
    print("\nDone. Long-press your home screen > Widgets > Sense Clocks.")


if __name__ == "__main__":
    sys.exit(main())
