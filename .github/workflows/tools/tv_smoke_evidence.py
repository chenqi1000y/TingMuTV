"""Validate AndroidJUnitRunner receipts and allow only sanitized cold HOME evidence."""
from pathlib import Path
import re
import struct
import sys
import zlib
from xml.etree import ElementTree as ET

PACKAGE = "tv.tingmu.app.debug"
STARTERS = {
    "tv.tingmu.shell.online.OnlineLauncherTest": 2,
    "tv.tingmu.shell.online.ui.OnlineHomeDeviceTest": 1,
}
ISOLATION = "tv.tingmu.shell.online.viewer.SiteWebViewIsolationDeviceTest"
ISOLATION_BIND = "installedProviderBindsBothProfilesWithoutLoadingSiteContent"
ISOLATION_LOCK = "installedProviderFailsClosedWithoutMultiProfile"


def require(ok):
    if not ok:
        raise ValueError()


def validate_home(path):
    """Accept a known static first-run app-owned HOME accessibility tree only."""
    nodes = list(ET.parse(path).iter("node"))
    require(nodes and all(node.get("package") == PACKAGE for node in nodes))
    require(not any((node.get("class") or "").endswith("WebView") for node in nodes))
    visible = " ".join((node.get("text") or "") + " " + (node.get("content-desc") or "")
                       for node in nodes)
    require(all(anchor in visible for anchor in ("厅幕 TV", "选择短剧平台", "红果短剧", "抖音短剧", "设置")))
    require(not any(unsafe in visible for unsafe in ("扫码", "二维码", "http://", "https://")))


def write_public_png(path, target):
    """Validate real 1920x1080 PNG screen data, dropping optional metadata chunks."""
    data = path.read_bytes()
    header = b"\x89PNG\r\n\x1a\n"
    require(data.startswith(header) and len(data) < 20 * 1024 * 1024)
    public = bytearray(header)
    seen = set()
    offset = len(header)
    while offset < len(data):
        require(offset + 12 <= len(data))
        length, kind = struct.unpack_from(">I4s", data, offset)
        end = offset + 12 + length
        require(end <= len(data))
        contents = data[offset + 8:end - 4]
        crc, = struct.unpack_from(">I", data, end - 4)
        require(zlib.crc32(kind + contents) == crc)
        if not seen:
            require(kind == b"IHDR" and length == 13 and struct.unpack_from(">II", contents) == (1920, 1080))
        elif kind == b"IHDR":
            raise ValueError()
        if kind in (b"IHDR", b"PLTE", b"IDAT", b"IEND", b"tRNS", b"sRGB", b"gAMA", b"cHRM"):
            public.extend(data[offset:end])
        seen.add(kind)
        offset = end
        if kind == b"IEND":
            require(offset == len(data) and length == 0 and b"IDAT" in seen)
            target.write_bytes(public)
            return
    raise ValueError()


def parse_suite(log_path, expected_class):
    """Machine statuses: 0=pass, -1/-2=error/failure, -3/-4=ignored/assumption."""
    expected = 2 if expected_class == ISOLATION else STARTERS[expected_class]
    raw = log_path.read_text(errors="replace")
    require(not re.search(r"FAILURES!!!|INSTRUMENTATION_(?:FAILED|ABORTED)|^INSTRUMENTATION_STATUS: Error=", raw, re.M))
    require(re.findall(r"^INSTRUMENTATION_CODE: (-?\d+)$", raw, re.M) == ["-1"])
    status = {}
    terminal = {}
    tests_started = set()
    for line in raw.splitlines():
        match = re.fullmatch(r"INSTRUMENTATION_STATUS: (class|test|numtests)=(.+)", line)
        if match:
            key, value = match.groups()
            status[key] = value
            continue
        match = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
        if not match:
            continue
        code = int(match[1])
        require(status.get("class") == expected_class and status.get("numtests") == str(expected))
        name = status.get("test", "")
        require(re.fullmatch(r"[a-z][a-zA-Z0-9]*", name) is not None)
        if code == 1:
            require(name not in tests_started and name not in terminal)
            tests_started.add(name)
        else:
            require(code in (0, -4) and name in tests_started and name not in terminal)
            terminal[name] = code
        status.clear()

    require(len(terminal) == expected and set(terminal) == tests_started)
    if expected_class == ISOLATION:
        require(set(terminal) == {ISOLATION_BIND, ISOLATION_LOCK} and set(terminal.values()) == {0, -4})
    else:
        require(set(terminal.values()) == {0})
    for name, code in sorted(terminal.items()):
        print(f"{expected_class}#{name} {'PASS' if code == 0 else 'SKIP (JUnit assumption not met)'}")
    if expected_class == ISOLATION:
        if terminal[ISOLATION_BIND] == 0:
            print("WEBVIEW_ISOLATION=PASSED (installed provider; no network or site sign-in)")
        else:
            print("WEBVIEW_ISOLATION=SKIPPED (unsupported provider; both sites passed the separate fail-closed test)")


if __name__ == "__main__":
    command, *args = sys.argv[1:]
    try:
        match command, args:
            case "home", [source]:
                validate_home(Path(source))
            case "png", [source, target]:
                write_public_png(Path(source), Path(target))
            case "suite", [source, expected_class]:
                parse_suite(Path(source), expected_class)
            case _:
                raise ValueError()
    except (ValueError, KeyError, OSError, ET.ParseError, struct.error):
        # Never echo unexpected device contents, log lines, or paths in public output.
        sys.exit("TV evidence did not meet capture or test requirements")
