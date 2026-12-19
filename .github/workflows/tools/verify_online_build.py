"""CI postconditions over actual Gradle outputs; never reads Android app data."""
from collections import Counter
from pathlib import Path
import argparse
import json
from xml.etree import ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
INTERNET = "android.permission.INTERNET"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def checked_manifest(path, online):
    manifest = ET.parse(path).getroot()
    package = manifest.get("package")
    require(package == ("tv.tingmu.app.debug" if online else "tv.tingmu.offlinedemo"),
            f"unexpected {path.name} package: {package}")
    permissions = {node.get(NS + "name") for node in manifest
                   if node.tag.startswith("uses-permission")}
    require((INTERNET in permissions) == online, f"{package}: internet permission")
    if online:
        require("android.permission.ACCESS_NETWORK_STATE" in permissions,
                "online APK lacks ACCESS_NETWORK_STATE for reachability UI")
        app = manifest.find("application")
        require(app is not None, "missing online application")
        for key, value in (("debuggable", "true"), ("allowBackup", "false"),
                           ("usesCleartextTraffic", "false")):
            require(app.get(NS + key) == value, f"online application {key}")
        launchers = []
        for activity in [*app.findall("activity"), *app.findall("activity-alias")]:
            for intent in activity.findall("intent-filter"):
                actions = {el.get(NS + "name") for el in intent.findall("action")}
                categories = {el.get(NS + "name") for el in intent.findall("category")}
                if "android.intent.action.MAIN" in actions and "android.intent.category.LEANBACK_LAUNCHER" in categories:
                    require(activity.get(NS + "exported") == "true", "TV launcher not exported")
                    launchers.append(activity.get(NS + "name"))
        require(launchers == ["tv.tingmu.shell.online.OnlineActivity"], f"TV launchers: {launchers}")
    return package


def unit_results(report_dir):
    counts = Counter()
    for report in sorted(report_dir.glob("TEST-*.xml")):
        suite = ET.parse(report).getroot()
        require(suite.tag == "testsuite", f"unexpected report: {report.name}")
        for key in ("tests", "skipped", "failures", "errors"):
            counts[key] += int(suite.attrib[key])
    require(counts["tests"] > counts["skipped"] and counts["errors"] == counts["failures"] == 0,
            f"missing or failing unit tests: {report_dir.name} {dict(counts)}")
    return dict(counts)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("build", type=Path)
    parser.add_argument("decoded_online_manifest", type=Path)
    args = parser.parse_args()
    offline = list((args.build / "intermediates").glob(
        "merged_manifest*/offlineDebug/processOfflineDebugMainManifest/AndroidManifest.xml"))
    require(len(offline) == 1, "expected exactly one offlineDebug merged main manifest")
    result = {"offline_merged_manifest_package": checked_manifest(offline[0], False),
              "online_apk_manifest_package": checked_manifest(args.decoded_online_manifest, True),
              "unit_tests": {v: unit_results(args.build / "test-results" / f"test{v}UnitTest")
                             for v in ("OnlineDebug", "OfflineDebug")}}
    print(json.dumps(result, indent=2))
