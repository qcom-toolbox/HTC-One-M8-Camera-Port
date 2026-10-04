#!/usr/bin/env python3
"""
htc_port.py - port HTC Sense apps (Camera, Gallery) from a TWRP system backup
to a custom Android 11 ROM (tested: LineageOS 18.1 on the HTC One M8).

It reads the apps and their native libraries out of YOUR OWN TWRP backup, then:
  * bundles the native libs into the APK (lib/armeabi-v7a), because the stock
    ROM kept them in /system/lib and a custom ROM does not have them
  * lowers targetSdkVersion to 22 (Android 11 rejects the apps' writes to
    Settings.System for apps that target 23+)
  * Camera only: adds a tiny Application subclass that watches DCIM/100MEDIA and
    asks Android's media scanner to index new photos, so they appear in galleries
  * re-signs the APK with a local debug key and (optionally) installs it with adb

Nothing from HTC is shipped in this repository; everything is taken from the
backup you point the script at.

Requires: python3 (3.8+), tar, zip, java + javac, Android SDK (build-tools with
zipalign/apksigner/d8, and any platform with android.jar), adb (only to install).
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

APPS = {
    "camera": {
        "member": "/system/priv-app/Camera/Camera.apk",
        "package": "com.htc.camera",
        "scanner": True,   # inject the media-scan Application subclass
        "out": "Camera-fixed.apk",
        # Only these library families are bundled (names appear in the app's code
        # and in the libs' DT_NEEDED closure). Anything else is a platform lib.
        "libs": r"^lib(htccamera|morpho_[A-Za-z0-9_]+|panoramaplus|panostitcher|"
                r"cimagegif-jni|gifdecoder2|securitysdk-[0-9.]+|tbdecode)\.so$",
    },
    "gallery": {
        "member": "/system/priv-app/HMS_Gallery/HMS_Gallery.apk",
        "package": "com.htc.album",
        "scanner": False,
        "out": "HTC-Gallery-fixed.apk",
        "libs": r"^lib(HMSGallery_[A-Za-z0-9_\-]+|opencv_porting|gnustl_shared|exif2|"
                r"exif_lib1[A-Za-z0-9_]*|alDynamicWarping_SDW_TWO|alDE_SDE_TWO|"
                r"image_codec_engine|vima|omron_common|amapv302(ex)?|bv_panodata_hdk_v6|"
                r"features_android|gifdecoder2|image_feature|jni_gifCreator|jni_fe|"
                r"morpho_[A-Za-z0-9_]+|panoglviewer_hdk_v14|rmp)\.so$",
    },
}

# Libraries every Android ships (NDK public libs). Never bundled.
PUBLIC_LIBS = {
    "libc", "libm", "libdl", "liblog", "libstdc++", "libz", "libGLESv1_CM",
    "libGLESv2", "libGLESv3", "libEGL", "libandroid", "libjnigraphics",
    "libOpenSLES", "libOpenMAXAL", "libmediandk", "libvulkan", "libnativewindow",
    "libcamera2ndk", "libaaudio", "libsync", "libc++",
}
# Platform-private libs: bundling the old Android 6 copies would break the app.
PLATFORM_LIBS = {
    "libcutils", "libutils", "libui", "libgui", "libbinder", "libmedia",
    "libandroid_runtime", "libandroidfw", "libnativehelper", "libcamera_client",
    "libhardware", "libhardware_legacy", "libjpeg", "libstlport", "libril",
    "libhwui", "libskia", "libsqlite", "libicuuc", "libicui18n", "libcrypto",
    "libssl", "libbinder", "libstagefright", "libOpenCL", "libopencv_core",
    "libopencv_objdetect", "libopencv_imgproc", "libopencv_highgui",
    "libopencv_photo", "libtbb", "libalign_image_stack", "libjpeg_turbo",
}
# Words that appear in dex files but are not our libraries.
SEED_STOPWORDS = {
    "android", "log", "input", "power", "radio", "sync", "overlay", "jpeg", "png",
    "Utils", "base", "binder", "effects", "media", "xml", "exif", "GLESv2",
    "OpenCL", "z", "m", "c", "dl", "EGL", "jnigraphics", "stdc++",
}


def die(msg):
    sys.exit("error: " + msg)


def run(cmd, **kw):
    return subprocess.run(cmd, check=True, **kw)


# --------------------------------------------------------------------------- #
# Environment
# --------------------------------------------------------------------------- #
def find_sdk():
    cands = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
             os.path.expanduser("~/Library/Android/sdk"),
             os.path.expanduser("~/Android/Sdk")]
    for c in cands:
        if c and os.path.isdir(os.path.join(c, "build-tools")):
            return c
    die("Android SDK not found. Set ANDROID_HOME (needs build-tools and a platform).")


def version_key(name):
    return [int(x) if x.isdigit() else 0 for x in re.split(r"[.\-]", name)]


def sdk_tools(sdk):
    bts = sorted(os.listdir(os.path.join(sdk, "build-tools")), key=version_key)
    for bt in reversed(bts):
        d = os.path.join(sdk, "build-tools", bt)
        if all(os.path.exists(os.path.join(d, t)) for t in ("zipalign", "apksigner", "d8")):
            break
    else:
        die("no build-tools with zipalign/apksigner/d8 found in " + sdk)
    jars = sorted(glob.glob(os.path.join(sdk, "platforms", "android-*", "android.jar")),
                  key=lambda p: version_key(os.path.basename(os.path.dirname(p))))
    if not jars:
        die("no platforms/android-*/android.jar found in " + sdk)
    for tool in ("javac", "zip", "tar"):
        if not shutil.which(tool):
            die("missing required tool: " + tool)
    return {
        "zipalign": os.path.join(d, "zipalign"),
        "apksigner": os.path.join(d, "apksigner"),
        "d8": os.path.join(d, "d8"),
        "android_jar": jars[-1],
    }


# --------------------------------------------------------------------------- #
# TWRP backup access
# --------------------------------------------------------------------------- #
def find_parts(folder):
    parts = sorted(glob.glob(os.path.join(folder, "system.ext4.win[0-9]*")) +
                   glob.glob(os.path.join(folder, "system.ext4.tar*")) +
                   glob.glob(os.path.join(folder, "system.f2fs.win[0-9]*")))
    parts = [p for p in parts if not p.endswith(".sha2")]
    if not parts:
        die("no system.ext4.win000 (or system.ext4.tar) found in " + folder +
            "\nPoint me at the TWRP backup folder that contains the system image dump."
            "\nEncrypted backups are not supported.")
    return parts


def index_parts(parts):
    """member path (with leading /) -> archive part."""
    index = {}
    for p in parts:
        print("  indexing %s ..." % os.path.basename(p))
        out = subprocess.run(["tar", "-tf", p], stdout=subprocess.PIPE,
                             stderr=subprocess.DEVNULL).stdout.decode("utf8", "replace")
        for line in out.splitlines():
            m = line if line.startswith("/") else "/" + line
            index.setdefault(m, p)
    if not index:
        die("could not read any tar members (is the backup compressed or encrypted?)")
    return index


def extract(index, members, dest):
    by_part = {}
    for m in members:
        by_part.setdefault(index[m], []).append(m)
    for part, mem in by_part.items():
        # TWRP stores absolute paths; tar strips the leading '/' for us.
        subprocess.run(["tar", "-xf", part, "-C", dest] + mem, check=True,
                       stderr=subprocess.DEVNULL)


# --------------------------------------------------------------------------- #
# ELF / dex helpers (stdlib only)
# --------------------------------------------------------------------------- #
def elf_needed(path):
    """DT_NEEDED entries of a 32-bit little-endian ELF."""
    with open(path, "rb") as f:
        d = f.read()
    if d[:4] != b"\x7fELF" or d[4] != 1 or d[5] != 1:
        return []
    phoff, = struct.unpack_from("<I", d, 0x1C)
    phentsize, phnum = struct.unpack_from("<HH", d, 0x2A)
    loads, dyn = [], None
    for i in range(phnum):
        t, off, vaddr, _, filesz, _, _, _ = struct.unpack_from("<8I", d, phoff + i * phentsize)
        if t == 1:
            loads.append((vaddr, off, filesz))
        elif t == 2:
            dyn = (off, filesz)
    if not dyn:
        return []

    def v2o(v):
        for va, off, sz in loads:
            if va <= v < va + sz:
                return off + (v - va)
        return None

    needed, strtab = [], None
    for i in range(dyn[1] // 8):
        tag, val = struct.unpack_from("<iI", d, dyn[0] + i * 8)
        if tag == 0:
            break
        if tag == 1:
            needed.append(val)
        elif tag == 5:
            strtab = v2o(val)
    if strtab is None:
        return []
    names = []
    for o in needed:
        end = d.index(b"\0", strtab + o)
        names.append(d[strtab + o:end].decode("ascii", "replace"))
    return names


def dex_words(apk):
    words = set()
    import zipfile
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if re.match(r"classes\d*\.dex$", n):
                for m in re.finditer(rb"[A-Za-z0-9_.+\-]{3,}", z.read(n)):
                    words.add(m.group().decode("ascii"))
    return words


# --------------------------------------------------------------------------- #
# Binary AndroidManifest.xml patching
# --------------------------------------------------------------------------- #
def _pool(d):
    sp = 8
    hsz = struct.unpack_from("<H", d, sp + 2)[0]
    ssz = struct.unpack_from("<I", d, sp + 4)[0]
    n, _, flags, sstart, _ = struct.unpack_from("<5I", d, sp + 8)
    offs = struct.unpack_from("<%dI" % n, d, sp + hsz)
    utf8 = bool(flags & 0x100)

    def get(i):
        p = sp + sstart + offs[i]
        if utf8:
            l = d[p]; p += 1 if l < 0x80 else 2
            l2 = d[p]; p += 1 if l2 < 0x80 else 2
            b = p
            while d[p] != 0:
                p += 1
            return d[b:p].decode("utf8", "replace")
        l = struct.unpack_from("<H", d, p)[0]
        return d[p + 2:p + 2 + 2 * l].decode("utf16", "replace")
    return sp + ssz, n, get


def _elements(d):
    """yield (offset_of_attrs, attr_count, tag_name, get) for each start tag."""
    first, n, get = _pool(d)
    pos = first
    while pos < len(d):
        t, _, sz = struct.unpack_from("<HHI", d, pos)
        if t == 0x102:
            _, nm, astart, _, ac = struct.unpack_from("<IIHHH", d, pos + 16)
            yield pos + 16 + astart, ac, get(nm), get
        pos += sz


def patch_manifest(data, min_sdk, target_sdk, new_app_name=None):
    """Lower min/target SDK; optionally rename the <application> class in place
    (same length). Returns (patched_bytes, application_class_name)."""
    d = bytearray(data)
    app_name = None
    for a, ac, tag, get in list(_elements(d)):
        for k in range(ac):
            ap = a + k * 20
            _, an, raw, _, _, vt, vd = struct.unpack_from("<IIIHBBI", d, ap)
            nm = get(an)
            if tag == "uses-sdk":
                if nm == "targetSdkVersion":
                    struct.pack_into("<I", d, ap + 16, target_sdk)
                elif nm == "minSdkVersion":
                    struct.pack_into("<I", d, ap + 16, min(vd, min_sdk))
            elif tag == "application" and nm == "name" and raw != 0xFFFFFFFF:
                app_name = get(raw)
    if new_app_name:
        if app_name is None or len(app_name) != len(new_app_name):
            die("application class name replacement must keep the same length")
        d = bytearray(d.replace(app_name.encode(), new_app_name.encode())
                      .replace(app_name.encode("utf-16-le"), new_app_name.encode("utf-16-le")))
    return bytes(d), app_name


# --------------------------------------------------------------------------- #
# Media-scan Application subclass (camera)
# --------------------------------------------------------------------------- #
SCANNER_JAVA = """package %(pkg)s;

import android.media.MediaScannerConnection;
import android.os.Environment;
import android.os.FileObserver;
import java.io.File;

public class %(new)s extends %(old)s {
    private static FileObserver sObserver;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            final File dir = new File(Environment.getExternalStorageDirectory(), "DCIM/100MEDIA");
            dir.mkdirs();
            File[] existing = dir.listFiles();
            if (existing != null) {
                for (File f : existing) scan(f);
            }
            sObserver = new FileObserver(dir, FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
                @Override
                public void onEvent(int event, String name) {
                    if (name != null) scan(new File(dir, name));
                }
            };
            sObserver.startWatching();
        } catch (Throwable ignored) {
        }
    }

    private void scan(File f) {
        if (f.isFile()) {
            MediaScannerConnection.scanFile(getApplicationContext(),
                    new String[]{f.getAbsolutePath()}, null, null);
        }
    }
}
"""


def build_scanner_dex(tools, work, app_class):
    pkg, old = app_class.rsplit(".", 1)
    new = old[:-1] + ("1" if old.endswith("0") else "0")
    src = os.path.join(work, "scan", "src", *pkg.split("."))
    stub = os.path.join(work, "scan", "stub", *pkg.split("."))
    os.makedirs(src); os.makedirs(stub)
    with open(os.path.join(stub, old + ".java"), "w") as f:
        f.write("package %s;\npublic class %s extends android.app.Application {}\n" % (pkg, old))
    with open(os.path.join(src, new + ".java"), "w") as f:
        f.write(SCANNER_JAVA % {"pkg": pkg, "new": new, "old": old})
    out, stubout, dexout = [os.path.join(work, "scan", x) for x in ("out", "stubout", "dexout")]
    for p in (out, stubout, dexout):
        os.makedirs(p)
    jar = tools["android_jar"]
    javac = ["javac", "--release", "8", "-Xlint:-options"]
    run(javac + ["-cp", jar, "-d", stubout, os.path.join(stub, old + ".java")])
    run(javac + ["-cp", jar + os.pathsep + stubout, "-d", out, os.path.join(src, new + ".java")])
    classes = [os.path.join(r, f) for r, _, fs in os.walk(out) for f in fs if f.endswith(".class")]
    run([tools["d8"], "--min-api", "21", "--lib", jar, "--classpath", stubout,
         "--output", dexout] + classes)
    return os.path.join(dexout, "classes.dex"), pkg + "." + new


# --------------------------------------------------------------------------- #
# Keystore, build, install
# --------------------------------------------------------------------------- #
def ensure_keystore():
    ks = os.path.expanduser("~/.htc-port/debug.keystore")
    if not os.path.exists(ks):
        os.makedirs(os.path.dirname(ks), exist_ok=True)
        run(["keytool", "-genkeypair", "-keystore", ks, "-storepass", "android",
             "-keypass", "android", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048",
             "-validity", "10000", "-dname", "CN=htc-port debug"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return ks


def resolve_libs(apk, index, libdirs_cache, work, allow):
    """Pick the native libs to bundle: dex-referenced names found in the backup
    plus their transitive DT_NEEDED closure (minus public/platform libs)."""
    avail = {}
    for m in index:
        mm = re.match(r"^/system/(?:vendor/)?lib/(lib[^/]+\.so)$", m)
        if mm:
            avail.setdefault(mm.group(1), m)
    seeds = set()
    for w in dex_words(apk):
        if w in SEED_STOPWORDS or len(w) < 3:
            continue
        name = "lib%s.so" % w
        if name in avail and allow.match(name):
            seeds.add(name)
    chosen, queue = {}, sorted(seeds)
    while queue:
        name = queue.pop()
        stem = name[:-3]
        if name in chosen or stem in PUBLIC_LIBS or stem in PLATFORM_LIBS:
            continue
        if name not in avail or not allow.match(name):
            continue
        chosen[name] = avail[name]
        if name not in libdirs_cache:
            extract(index, [avail[name]], work)
            libdirs_cache.add(name)
        path = os.path.join(work, avail[name].lstrip("/"))
        for dep in elf_needed(path):
            queue.append(dep)
    return chosen


def build_app(key, spec, index, tools, outdir, ks):
    print("\n== %s ==" % key)
    work = tempfile.mkdtemp(prefix="htcport-")
    try:
        extract(index, [spec["member"]], work)
        apk = os.path.join(work, spec["member"].lstrip("/"))
        if not os.path.exists(apk):
            die("%s not found in the backup (member %s)" % (key, spec["member"]))

        allow = re.compile(spec["libs"])
        libs = resolve_libs(apk, index, set(), work, allow)
        if key == "gallery":
            # libHMSGallery_* are loaded by computed names; take them all.
            extra = [m for m in index if re.match(r"^/system/lib/libHMSGallery_[^/]+\.so$", m)]
            have = set(libs)
            todo = [m for m in extra if os.path.basename(m) not in have]
            if todo:
                extract(index, todo, work)
            for m in extra:
                libs[os.path.basename(m)] = m
            # their dependencies
            queue = [dep for m in extra for dep in elf_needed(os.path.join(work, m.lstrip("/")))]
            avail = {os.path.basename(m): m for m in index
                     if re.match(r"^/system/(?:vendor/)?lib/lib[^/]+\.so$", m)}
            while queue:
                name = queue.pop()
                stem = name[:-3]
                if (name in libs or stem in PUBLIC_LIBS or stem in PLATFORM_LIBS
                        or name not in avail or not allow.match(name)):
                    continue
                extract(index, [avail[name]], work)
                libs[name] = avail[name]
                queue += elf_needed(os.path.join(work, avail[name].lstrip("/")))
        print("  bundling %d native libraries" % len(libs))

        stage = os.path.join(work, "stage")
        libdir = os.path.join(stage, "lib", "armeabi-v7a")
        os.makedirs(libdir)
        for name, member in libs.items():
            shutil.copy(os.path.join(work, member.lstrip("/")), os.path.join(libdir, name))

        import zipfile
        with zipfile.ZipFile(apk) as z:
            manifest = z.read("AndroidManifest.xml")

        extra_dex, new_app = None, None
        if spec["scanner"]:
            _, app_class = patch_manifest(manifest, 21, 22)
            if not app_class:
                die("camera manifest has no custom <application android:name>")
            extra_dex, new_app = build_scanner_dex(tools, work, app_class)
            print("  media-scan hook: %s -> %s" % (app_class, new_app))
        manifest, _ = patch_manifest(manifest, 21, 22, new_app)
        with open(os.path.join(stage, "AndroidManifest.xml"), "wb") as f:
            f.write(manifest)

        unsigned = os.path.join(work, "in.apk")
        shutil.copy(apk, unsigned)
        run(["zip", "-q", "-d", unsigned, "META-INF/*"], stdout=subprocess.DEVNULL)
        run(["zip", "-q", unsigned, "AndroidManifest.xml"], cwd=stage)
        run(["zip", "-q", "-0", "-r", unsigned, "lib"], cwd=stage)
        if extra_dex:
            with zipfile.ZipFile(unsigned) as z:
                n = len([x for x in z.namelist() if re.match(r"classes\d*\.dex$", x)])
            shutil.copy(extra_dex, os.path.join(stage, "classes%d.dex" % (n + 1)))
            run(["zip", "-q", unsigned, "classes%d.dex" % (n + 1)], cwd=stage)
        aligned = os.path.join(work, "aligned.apk")
        run([tools["zipalign"], "-f", "-p", "4", unsigned, aligned])
        out = os.path.join(outdir, spec["out"])
        run([tools["apksigner"], "sign", "--ks", ks, "--ks-pass", "pass:android",
             "--key-pass", "pass:android", "--out", out, aligned],
            stderr=subprocess.DEVNULL)
        if os.path.exists(out + ".idsig"):
            os.remove(out + ".idsig")
        print("  wrote %s" % out)
        return out
    finally:
        shutil.rmtree(work, ignore_errors=True)


def adb(*args, **kw):
    return subprocess.run(["adb"] + list(args), stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, **kw).stdout.decode("utf8", "replace")


def install(apk, package):
    print("  installing %s ..." % package)
    adb("push", apk, "/data/local/tmp/htcport.apk")
    out = adb("shell", "pm", "install", "-r", "-g", "/data/local/tmp/htcport.apk")
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:
        print("  existing copy is signed with a different key; it must be uninstalled")
        print("  (this deletes that app's data).")
        if input("  uninstall and retry? [y/N] ").strip().lower() != "y":
            print("  skipped")
            return
        adb("uninstall", package)
        out = adb("shell", "pm", "install", "-r", "-g", "/data/local/tmp/htcport.apk")
    adb("shell", "rm", "/data/local/tmp/htcport.apk")
    print("  " + (out.strip().splitlines() or ["?"])[-1])
    adb("shell", "appops", "set", package, "WRITE_SETTINGS", "allow")


# --------------------------------------------------------------------------- #
def ask(prompt, default=None):
    s = input(prompt + (" [%s]" % default if default else "") + ": ").strip()
    return s or default


def main():
    ap = argparse.ArgumentParser(description="Port HTC Sense Camera/Gallery from a TWRP backup.")
    ap.add_argument("--backup", help="TWRP backup folder containing system.ext4.win000")
    ap.add_argument("--apps", nargs="+", choices=list(APPS) + ["all"],
                    help="which apps to build (default: ask)")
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

    apps = args.apps
    if not apps:
        apps = [a for a in ask("Apps to port (camera, gallery, all)", "all").replace(",", " ").split()]
    if "all" in apps:
        apps = list(APPS)

    tools = sdk_tools(find_sdk())
    ks = ensure_keystore()
    parts = find_parts(backup)
    print("System image parts:")
    index = index_parts(parts)
    os.makedirs(args.out, exist_ok=True)

    built = []
    for a in apps:
        built.append((a, build_app(a, APPS[a], index, tools, args.out, ks)))

    do_install = args.install
    if not do_install and not args.no_install and shutil.which("adb"):
        do_install = ask("\nInstall on the connected phone with adb? (y/n)", "n").lower().startswith("y")
    if do_install:
        if not [l for l in adb("devices").splitlines()[1:] if l.strip().endswith("device")]:
            die("no adb device connected (check USB debugging / cable)")
        for a, apk in built:
            install(apk, APPS[a]["package"])
        print("\nTip: if photos don't show up in your gallery app, run once:\n"
              "  adb shell content call --uri content://media/external_primary "
              "--method scan_volume --arg external_primary")
    print("\nDone.")


if __name__ == "__main__":
    main()
