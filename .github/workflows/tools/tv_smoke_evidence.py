"""Validate AndroidJUnitRunner receipts and allow only sanitized cold HOME evidence."""
from collections import Counter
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


def parse_suite_lines(lines, expected_class):
    """Consume raw runner protocol, retaining only expected test identities and counts."""
    expected = 2 if expected_class == ISOLATION else STARTERS[expected_class]
    counts = Counter()
    status = {}
    terminal = {}
    tests_started = set()
    for line in lines:
        line = line.rstrip("\r\n")
        if line.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED",
                            "INSTRUMENTATION_STATUS: Error=")):
            counts["runner_abort"] += 1
        if line.startswith("INSTRUMENTATION_RESULT: shortMsg="):
            counts["short_result"] += 1
        if "FAILURES!!!" in line:
            counts["runner_failure_summary"] += 1
        if line.startswith("INSTRUMENTATION_CODE:"):
            counts["final_markers"] += 1
            if line == "INSTRUMENTATION_CODE: -1":
                counts["final_ok"] += 1
        match = re.fullmatch(r"INSTRUMENTATION_STATUS: (class|test|numtests)=(.+)", line)
        if match:
            key, value = match.groups()
            status[key] = value if len(value) <= 160 else None
            continue
        if line.startswith("INSTRUMENTATION_STATUS: stack="):
            # -2 alone does not tell assertion from test/setup exception.
            status["assertion"] = bool(re.match(
                r"^INSTRUMENTATION_STATUS: stack=(?:java\.lang\.AssertionError|"
                r"junit\.framework\.(?:AssertionFailedError|ComparisonFailure)|"
                r"org\.junit\.ComparisonFailure)(?::|$)", line))
            continue
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            continue
        match = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d{1,3})", line)
        if not match:
            counts["protocol_errors"] += 1
            status.clear()
            continue
        code = int(match[1])
        name = status.get("test") or ""
        if (status.get("class") != expected_class or status.get("numtests") != str(expected)
                or re.fullmatch(r"[a-z][a-zA-Z0-9]*", name) is None):
            counts["protocol_errors"] += 1
        elif code == 1:
            if name in tests_started or name in terminal or len(tests_started) >= expected:
                counts["protocol_errors"] += 1
            else:
                tests_started.add(name)
        elif code in (0, -1, -2, -3, -4):
            if code == -2:
                counts["assertions" if status.get("assertion") else "test_failures"] += 1
            elif code == -1:
                counts["runner_test_errors"] += 1
            elif code == -3:
                counts["ignored"] += 1
            if name not in tests_started or name in terminal:
                counts["protocol_errors"] += 1
            else:
                terminal[name] = code
        else:
            counts["protocol_errors"] += 1
        status.clear()

    reason = "verified"
    if counts["runner_abort"] or counts["short_result"]:
        reason = "runner_abort_or_short_result"
    elif counts["assertions"]:
        reason = "junit_reported_assertion"
    elif counts["test_failures"] or counts["runner_failure_summary"]:
        reason = "junit_failure_without_assertion_evidence"
    elif counts["runner_test_errors"]:
        reason = "runner_test_error"
    elif counts["protocol_errors"] or counts["final_markers"] > 1:
        reason = "protocol_mismatch"
    elif not counts["final_markers"]:
        reason = "runner_completion_missing"
    elif counts["final_ok"] != 1:
        reason = "runner_non_success_completion"
    elif len(terminal) != expected or set(terminal) != tests_started:
        reason = "test_receipt_incomplete"
    elif expected_class == ISOLATION:
        if set(terminal) != {ISOLATION_BIND, ISOLATION_LOCK} or set(terminal.values()) != {0, -4}:
            reason = "unexpected_isolation_test_results"
    elif set(terminal.values()) != {0}:
        reason = "unexpected_non_pass_test_results"

    print(f"INSTRUMENTATION_REPORT protocol={reason} expected={expected} "
          f"started={len(tests_started)} finished={len(terminal)} passed={sum(v == 0 for v in terminal.values())} "
          f"assertions={counts['assertions']} other_junit_failures={counts['test_failures']} "
          f"runner_errors={counts['runner_test_errors']} ignored={counts['ignored']} "
          f"assumptions={sum(v == -4 for v in terminal.values())} runner_final_markers={counts['final_markers']} "
          f"protocol_errors={counts['protocol_errors']}")
    if reason != "verified":
        return False
    for name, code in sorted(terminal.items()):
        print(f"{expected_class}#{name} {'PASS' if code == 0 else 'SKIP (JUnit assumption not met)'}")
    if expected_class == ISOLATION:
        if terminal[ISOLATION_BIND] == 0:
            print("WEBVIEW_ISOLATION=PASSED (installed provider; no network or site sign-in)")
        else:
            print("WEBVIEW_ISOLATION=SKIPPED (unsupported provider; both sites passed the separate fail-closed test)")
    return True


def parse_suite(log_path, expected_class):
    with log_path.open(errors="replace") as lines:
        require(parse_suite_lines(lines, expected_class))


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
            case "suite-stdin", [expected_class]:
                sys.stdin.reconfigure(errors="replace")
                require(parse_suite_lines(sys.stdin, expected_class))
            case _:
                raise ValueError()
    except (ValueError, KeyError, OSError, ET.ParseError, struct.error):
        # Never echo unexpected device contents, log lines, or paths in public output.
        sys.exit("TV evidence did not meet capture or test requirements")
