"""Verify the identity and offline notices of a built Android or browser artifact."""

import argparse
from html.parser import HTMLParser
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile


ROOT = Path(__file__).resolve().parents[1]
APP_ID = "org.wiringworkbench.electromontazh"
AUTHOR = "Ilya Mikhailovich Pakhmutov"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def project_text(name):
    return (ROOT / name).read_text(encoding="utf-8").strip()


def find_aapt():
    exe = "aapt.exe" if os.name == "nt" else "aapt"
    for variable in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk = os.environ.get(variable)
        if sdk:
            path = Path(sdk) / "build-tools" / "34.0.0" / exe
            if path.is_file():
                return str(path)
    path = shutil.which(exe)
    require(path, "Set ANDROID_HOME to an SDK with Build Tools 34.0.0, or add aapt to PATH.")
    return path


def check_apk(path):
    gradle = project_text("app/build.gradle")
    version = re.search(r"(?m)^\s*versionName\s+['\"]([^'\"]+)['\"]", gradle)
    code = re.search(r"(?m)^\s*versionCode\s+(\d+)\b", gradle)
    require(version and code, "Cannot read versionName and versionCode from app/build.gradle.")
    with zipfile.ZipFile(path) as apk:
        for name in ("LICENSE", "NOTICE", "app/src/main/assets/licenses/THIRD_PARTY.txt"):
            asset = "assets/" + name.removeprefix("app/src/main/assets/")
            require(apk.namelist().count(asset) == 1, f"Expected exactly one {asset}.")
            value = apk.read(asset).decode("utf-8").replace("\r\n", "\n").strip()
            require(value == project_text(name), f"Stale {asset} in APK.")
    aapt = find_aapt()

    def dump(topic, *args):
        return subprocess.check_output(
            [aapt, "dump", topic, str(path), *args], encoding="utf-8", errors="replace"
        )

    badging = dump("badging")
    package = next((line for line in badging.splitlines() if line.startswith("package:")), "")
    for key, value in (("name", APP_ID), ("versionName", version[1]), ("versionCode", code[1])):
        require(f"{key}='{value}'" in package, f"Unexpected {key} in APK; expected {value}.")
    # aapt badging can omit a literal label when no localized resources exist.
    if "application-label:'Electromontazh'" not in badging:
        tree = dump("xmltree", "AndroidManifest.xml")
        attributes = tree.partition("E: application (")[2].partition("E:")[0]
        require(re.search(r'android:label(?:\([^)]*\))?="Electromontazh"', attributes),
                "Incorrect application label.")
    require("sdkVersion:'26'" in badging, "Unexpected minimum SDK.")
    require("launchable-activity: name='ru.electromontazh.lite.MainActivity'" in badging,
            "Missing expected launcher activity.")
    require("android.permission.INTERNET" not in dump("permissions"),
            "The public Android app must not request INTERNET.")
    print(f"Android package, version, launcher, permissions and notices OK: {APP_ID} {version[1]} ({code[1]})")


class PortablePage(HTMLParser):
    def __init__(self):
        super().__init__()
        self.author = ""
        self.current = None
        self.notices = {}
        self.summary = []

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == "meta" and values.get("name") == "author":
            self.author = values.get("content")
        if tag in ("script", "iframe", "img", "audio", "video", "source", "embed"):
            require("src" not in values and "srcset" not in values,
                    f"Unexpected external resource on <{tag}>.")
        if tag == "link":
            require("href" not in values, "The portable file must not load a separate stylesheet.")
        if tag == "pre":
            self.current = values.get("id")
            require(self.current not in self.notices, "Duplicate preformatted notice.")
            self.notices[self.current] = []
        if tag == "summary":
            self.current = "summary"

    def handle_endtag(self, tag):
        if tag in ("pre", "summary"):
            self.current = None

    def handle_data(self, data):
        if self.current == "summary":
            self.summary.append(data)
        elif self.current in self.notices:
            self.notices[self.current].append(data)


def check_html(path):
    page = PortablePage()
    page.feed(path.read_text(encoding="utf-8"))
    page.close()
    require(page.author == AUTHOR and f"© 2026 {AUTHOR}" in "".join(page.summary),
            "Missing browser author metadata or visible credit.")
    for name in ("NOTICE", "LICENSE"):
        body = "".join(page.notices.get("project-" + name.lower(), [])).strip()
        require(body == project_text(name), f"Missing or stale browser {name}.")
    print("Portable HTML author, visible credit, inline resources and offline notices OK.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, help="Android APK (uses Android SDK aapt)")
    parser.add_argument("--html", type=Path, help="Portable HTML file")
    args = parser.parse_args()
    if not (args.apk or args.html):
        parser.error("Pass --apk, --html or both.")
    try:
        require(AUTHOR in project_text("NOTICE"), "Unexpected project copyright.")
        if args.apk:
            check_apk(args.apk)
        if args.html:
            check_html(args.html)
    except (OSError, ValueError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        raise SystemExit(f"Distribution check failed: {exc}") from exc


if __name__ == "__main__":
    main()
