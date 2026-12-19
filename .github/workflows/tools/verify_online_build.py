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


def checked_manifest(path, online, version_code=None):
    manifest = ET.parse(path).getroot()
    package = manifest.get("package")
    require(package == ("tv.tingmu.app.hongguo.debug" if online else "tv.tingmu.offlinedemo"),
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
        require(int(manifest.get(NS + "versionCode", "-1")) == version_code,
                "wrong online Debug version code")
        for feature in ("android.software.leanback", "android.hardware.touchscreen"):
            entries = [f.get(NS + "required", "true") for f in manifest.findall("uses-feature")
                       if f.get(NS + "name") == feature]
            require(entries == ["false"], f"{feature} must be optional in compatibility APK")
        launchers = {category: [] for category in ("android.intent.category.LEANBACK_LAUNCHER",
                                                   "android.intent.category.LAUNCHER")}
        for activity in [*app.findall("activity"), *app.findall("activity-alias")]:
            for intent in activity.findall("intent-filter"):
                actions = {el.get(NS + "name") for el in intent.findall("action")}
                categories = {el.get(NS + "name") for el in intent.findall("category")}
                for category in launchers.keys() & categories:
                    require(actions == {"android.intent.action.MAIN"} and not intent.findall("data"),
                            f"unexpected launcher intent: {category}")
                    require(activity.get(NS + "exported") == "true", "launcher not exported")
                    launchers[category].append(activity.get(NS + "name"))
        require(all(entries == ["tv.tingmu.shell.online.OnlineActivity"] for entries in launchers.values()),
                f"unexpected compatibility launchers: {launchers}")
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
    parser.add_argument("--version-code", type=int, required=True)
    args = parser.parse_args()
    offline = list((args.build / "intermediates").glob(
        "merged_manifest*/offlineDebug/processOfflineDebugMainManifest/AndroidManifest.xml"))
    require(len(offline) == 1, "expected exactly one offlineDebug merged main manifest")
    result = {"offline_merged_manifest_package": checked_manifest(offline[0], False),
              "online_apk_manifest_package": checked_manifest(args.decoded_online_manifest, True, args.version_code),
              "versionCode": args.version_code,
              "launcherChecks": ["LEANBACK_LAUNCHER", "LAUNCHER"],
              "unit_tests": {v: unit_results(args.build / "test-results" / f"test{v}UnitTest")
                             for v in ("OnlineDebug", "OfflineDebug")}}
    print(json.dumps(result, indent=2))
