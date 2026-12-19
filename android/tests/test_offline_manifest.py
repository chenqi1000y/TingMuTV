"""Host-side source-manifest contracts; these do not exercise a television or an APK."""
from pathlib import Path
from xml.etree import ElementTree as ET

SRC = Path(__file__).resolve().parents[1] / "app/src"
A = "{http://schemas.android.com/apk/res/android}"
T = "{http://schemas.android.com/tools}"


def manifest(source_set):
    return ET.parse(SRC / source_set / "AndroidManifest.xml").getroot()


def test_debug_explicitly_removes_internet_even_from_dependencies():
    debug = manifest("offline")
    internet = [p for p in debug.findall("uses-permission")
                if p.get(A + "name") == "android.permission.INTERNET"]
    assert len(internet) == 1 and internet[0].get(T + "node") == "remove"
    assert manifest("main").find("application").get(A + "usesCleartextTraffic") == "false"


def test_tv_requires_leanback_without_touchscreen():
    features = {f.get(A + "name"): f.get(A + "required")
                for f in manifest("main").findall("uses-feature")}
    assert features["android.software.leanback"] == "true"
    assert features["android.hardware.touchscreen"] == "false"


def test_only_debug_activity_is_landscape_tv_launcher_not_a_deeplink():
    assert not manifest("main").findall(".//activity")
    activities = manifest("offline").findall(".//activity")
    assert len(activities) == 1
    activity = activities[0]
    assert activity.get(A + "name") == ".MainActivity"
    assert activity.get(A + "screenOrientation") == "landscape"
    assert [action.get(A + "name") for action in activity.findall(".//action")] == [
        "android.intent.action.MAIN"]
    assert [category.get(A + "name") for category in activity.findall(".//category")] == [
        "android.intent.category.LEANBACK_LAUNCHER"]
    assert not activity.findall(".//data")
