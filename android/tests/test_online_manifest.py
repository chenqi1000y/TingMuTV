"""Source contracts; APK permission/identity checks belong to the build pipeline."""
from test_offline_manifest import A, manifest

def test_only_online_requests_network_and_does_not_request_media_or_storage():
    assert {p.get(A + "name") for p in manifest("online").findall("uses-permission")} == {
        "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"
    }
    assert not manifest("main").findall("uses-permission")
    app = manifest("main").find("application")
    assert app.get(A + "allowBackup") == "false"
    assert app.get(A + "usesCleartextTraffic") == "false"


def test_online_entry_is_explicit_tv_launcher_without_external_data_or_deep_links():
    app = manifest("online").find("application")
    assert not app.findall("service") and not app.findall("receiver")
    activities = app.findall("activity")
    assert len(activities) == 1
    activity = activities[0]
    assert activity.get(A + "name") == ".online.OnlineActivity"
    assert activity.get(A + "screenOrientation") == "landscape"
    assert [a.get(A + "name") for a in activity.findall(".//action")] == ["android.intent.action.MAIN"]
    assert [c.get(A + "name") for c in activity.findall(".//category")] == [
        "android.intent.category.LEANBACK_LAUNCHER"]
    assert not activity.findall(".//data")
