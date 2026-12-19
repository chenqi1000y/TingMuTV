#!/usr/bin/env bash
# This only targets the new, empty TV AVD on a hosted GitHub runner.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "${RUNNER_ENVIRONMENT:-}" = github-hosted
test "${RUNNER_OS:-}" = Linux
test "${RUNNER_ARCH:-}" = X64

receipt=artifacts/tv-smoke.txt
tv_dir="$RUNNER_TEMP/tingmu-tv"
export ANDROID_USER_HOME="$tv_dir/user"
export ANDROID_AVD_HOME="$tv_dir/avd"
export JAVA_HOME="$JAVA_HOME_17_X64"
export PATH="$JAVA_HOME/bin:$PATH"
image='system-images;android-36;android-tv;x86_64'
image_root="$ANDROID_HOME/${image//;/\/}"
adb_bin="$ANDROID_HOME/platform-tools/adb"
emulator="$ANDROID_HOME/emulator/emulator"
cmdline="$ANDROID_HOME/cmdline-tools/latest/bin"
avd=tingmu_tv_api36
serial=emulator-5554
package=tv.tingmu.app.debug
launcher=tv.tingmu.shell.online.OnlineActivity
test_package="$package.test"
runner=androidx.test.runner.AndroidJUnitRunner

record() {
  printf '%s\n' "$*" | tee -a "$receipt" "$GITHUB_STEP_SUMMARY"
}
unavailable() {
  record "TV_SMOKE_STATUS=SKIPPED: $*"
  printf 'ready=false\n' >> "$GITHUB_OUTPUT"
  exit 0
}
prepare() {
  mkdir -p artifacts "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
  printf 'commit=%s\nrun=%s\nattempt=%s\n' "$GITHUB_SHA" "$GITHUB_RUN_ID" "$GITHUB_RUN_ATTEMPT" > "$receipt"
  test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
  [[ -c /dev/kvm ]] || unavailable 'standard runner exposes no /dev/kvm'
  if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
    # Narrow, ephemeral ACL. No changed membership, world-write, or runner fallback.
    (command -v setfacl && sudo -n setfacl -m "u:$(id -un):rw" /dev/kvm) ||
      unavailable 'runner user has no KVM access and the targeted ACL was unavailable'
  fi
  [[ -r /dev/kvm && -w /dev/kvm ]] || unavailable '/dev/kvm is not accessible'
  [[ -x "$adb_bin" && -x "$cmdline/sdkmanager" && -x "$cmdline/avdmanager" ]] ||
    unavailable 'expected SDK command-line tools or adb are absent'
  local required=()
  [[ -x "$emulator" ]] || required+=('emulator')
  [[ -s "$image_root/package.xml" ]] || required+=("$image")
  if (( ${#required[@]} )); then
    [[ -s "$ANDROID_HOME/licenses/android-sdk-license" ]] ||
      unavailable 'no pre-existing Android SDK license record; no new terms accepted'
    # SDK Manager checks the existing licenses and gets only these stable official packages.
    # EOF is intentional: no y, no --licenses, no generated license, no mirrored archives.
    if ! timeout 360s "$cmdline/sdkmanager" --sdk_root="$ANDROID_HOME" --channel=0 \
      --install "${required[@]}" </dev/null > "$tv_dir/sdkmanager.log" 2>&1; then
      if grep -Eiq 'license[^[:space:]]* (not accepted|must be accepted)|not accepted.{0,60}license|Accept\? \(y/N\)' "$tv_dir/sdkmanager.log"; then
        unavailable 'current SDK terms are not covered by the runner license; no new terms accepted'
      fi
      unavailable 'SDK Manager could not fetch/install the exact official stable TV/Emulator packages within six minutes'
    fi
  fi
  [[ -x "$emulator" && -s "$image_root/package.xml" ]] ||
    unavailable 'the official Android TV API 36 x86_64 package or Android Emulator is unavailable'
  "$emulator" -accel-check > "$tv_dir/accel.log" 2>&1 ||
    unavailable 'Android Emulator cannot use KVM on this runner'
  grep -Eiq 'KVM .* (installed and usable|is usable)' "$tv_dir/accel.log" ||
    unavailable 'Android Emulator did not confirm a usable KVM hypervisor'
  # AOSP's TV Ethernet switch avoids mounting the virtual device when VirtioWifi is supported.
  # Still demand positive in-guest proof below: support for the argument is not isolation proof.
  timeout 15s "$emulator" -help-no-ethernet > "$tv_dir/emulator-help.log" 2>&1 ||
    unavailable 'Android Emulator did not provide its supported options'
  grep -Eiq 'Disable (the )?virtual Ethernet interface' "$tv_dir/emulator-help.log" ||
    unavailable 'official Android Emulator build does not advertise the TV Ethernet isolation option'
  # Explicit TV display hardware profile; never substitute a handset profile or image.
  if ! timeout 30s "$cmdline/avdmanager" create avd --name "$avd" --package "$image" \
    --device tv_1080p </dev/null > "$tv_dir/avdmanager.log" 2>&1; then
    unavailable 'Android AVD Manager did not create the official 1080p TV profile'
  fi
  record "TV_SMOKE_STATUS=READY (not a test result)"
  record "image=$image"
  image_revision=$(sed -n 's/^Pkg\.Revision=//p' "$image_root/source.properties")
  emulator_revision=$(sed -n 's/^Pkg\.Revision=//p' "$ANDROID_HOME/emulator/source.properties")
  record "image_revision=$image_revision emulator_revision=$emulator_revision"
  printf 'ready=true\n' >> "$GITHUB_OUTPUT"
}

checker=.github/workflows/tools/tv_smoke_evidence.py

host_namespace_identity() {
  local current
  current=$(readlink /proc/self/ns/net) || return 1
  [[ "$current" =~ ^net:\[[0-9]+\]$ &&
     "${TV_RUNNER_NETNS:-}" =~ ^net:\[[0-9]+\]$ &&
     "$current" == "${TV_EXPECTED_NETNS:-}" && "$current" != "${TV_RUNNER_NETNS:-}" &&
     "${TV_RUNNER_UID:-}" =~ ^[1-9][0-9]*$ && "$EUID" == "$TV_RUNNER_UID" ]] || return 1
  awk '
    /^NoNewPrivs:/ && $2 == 1 { blocked++ }
    /^Cap(Inh|Prm|Eff|Bnd|Amb):/ && $2 ~ /^0+$/ { zero++ }
    END { exit !(blocked == 1 && zero == 5) }
  ' /proc/self/status
}

attest_owned_emulator_process() {
  local proc="/proc/$emulator_pid" stat state netns
  host_egress_reason=owned_emulator_child_missing
  [[ -d "$proc" ]] || return 1
  host_egress_reason=owned_emulator_stat_unreadable
  if ! stat=$(cat "$proc/stat" 2>/dev/null); then
    if [[ ! -d "$proc" ]]; then host_egress_reason=owned_emulator_child_missing; fi
    return 1
  fi
  # /proc/PID/stat wraps the command in parentheses; only extract the one-letter state.
  state="${stat##*) }"
  state="${state%% *}"
  case "$state" in
    Z) host_egress_reason=owned_emulator_child_zombie; return 1 ;;
    X|x) host_egress_reason=owned_emulator_child_dead; return 1 ;;
    R|S|D|T|t|I|W|P) ;;
    *) host_egress_reason=owned_emulator_stat_unrecognized; return 1 ;;
  esac
  host_egress_reason=owned_emulator_child_unavailable
  kill -0 "$emulator_pid" 2>/dev/null || return 1
  host_egress_reason=owned_emulator_namespace_unreadable
  if ! netns=$(readlink "$proc/ns/net" 2>/dev/null); then
    if [[ ! -d "$proc" ]]; then host_egress_reason=owned_emulator_child_missing; fi
    return 1
  fi
  host_egress_reason=owned_emulator_namespace_mismatch
  [[ "$netns" == "$TV_EXPECTED_NETNS" ]]
}

verify_no_host_egress() {
  # This is the *Linux host namespace* where the unprivileged emulator and adb run.
  # The same loopback/local-only requirements apply, with fixed reason codes on failure.
  host_egress_reason=host_identity_or_privileges_unverified
  host_namespace_identity || return 1
  local family verdict
  if [[ -n "${emulator_pid:-}" ]]; then attest_owned_emulator_process || return 1; fi
  host_egress_reason=host_link_query_failed
  verdict=$(/usr/sbin/ip -o link show 2>/dev/null | awk '
    NF {
      entries++
      if ($2 == "lo:" && $3 ~ /<[^>]*LOOPBACK[^>]*>/ &&
          $3 ~ /[<,]UP[,>]/) loopback++
    }
    END { print (entries == 1 && loopback == 1) ? "ok" : "host_links_not_loopback_only" }
  ') || return 1
  host_egress_reason="$verdict"
  [[ "$verdict" == ok ]] || return 1
  for family in 4 6; do
    host_egress_reason="host_ipv${family}_route_query_failed"
    verdict=$(/usr/sbin/ip -o "-$family" route show table all 2>/dev/null | awk '
      !NF { next }
      ($1 == "local" || $1 == "broadcast") &&
        $2 ~ /^(127[.]|::1([/]|$))/ && $3 == "dev" && $4 == "lo" { next }
      { unexpected++ }
      END { print unexpected ? "unexpected_routes" : "ok" }
    ') || return 1
    host_egress_reason="host_ipv${family}_$verdict"
    [[ "$verdict" == ok ]] || return 1
  done
  host_egress_reason=verified
}

shutdown_namespace() {
  local result="$1"
  trap - EXIT
  if ! timeout 12s /usr/bin/sudo -n /usr/sbin/ip netns delete "$managed_netns" >/dev/null 2>&1; then
    record 'TV_SMOKE_STATUS=FAILED reason=namespace_cleanup_failed'
    result=1
  elif (( result == 0 )) && [[ "${contained_completed:-0}" == 1 ]]; then
    record 'TV_SMOKE_STATUS=COMPLETED: Android TV emulator only; see per-class passes and skips (not physical TV, network, login or playback acceptance)'
  fi
  exit "$result"
}

run_in_loopback_namespace() {
  # Only setup/removal of this single fresh namespace needs temporary host privilege.
  # The engine, adb server and whole smoke then run as the original non-root GitHub user,
  # without capabilities or inherited proxy, credential, or adb configuration variables.
  # Leave the ADB socket at its local default; AOSP treats a numeric hostname as remote
  # for daemon startup, even when that hostname is a loopback IP address.
  local expected original run_home inner_rc
  test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
  if [[ "$EUID" == 0 || ! "${GITHUB_RUN_ID:-}" =~ ^[0-9]+$ ||
        ! "${GITHUB_RUN_ATTEMPT:-}" =~ ^[0-9]+$ ||
        ! -x /usr/bin/sudo || ! -x /usr/sbin/ip || ! -x /usr/bin/setpriv ]]; then
    record 'TV_SMOKE_STATUS=SKIPPED reason=host_namespace_tools_unavailable no_apk_installed'
    return 0
  fi
  if ! original=$(readlink /proc/self/ns/net) || [[ ! "$original" =~ ^net:\[[0-9]+\]$ ]]; then
    record 'TV_SMOKE_STATUS=SKIPPED reason=runner_namespace_unreadable no_apk_installed'
    return 0
  fi
  managed_netns="tingmu-tv-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT-$$"
  if ! timeout 12s /usr/bin/sudo -n /usr/sbin/ip netns add "$managed_netns" >/dev/null 2>&1; then
    record 'TV_SMOKE_STATUS=SKIPPED reason=namespace_creation_unavailable no_apk_installed'
    return 0
  fi
  contained_completed=0
  trap 'shutdown_namespace "$?"' EXIT
  trap 'exit 143' TERM
  trap 'exit 130' INT
  if ! timeout 12s /usr/bin/sudo -n /usr/sbin/ip -n "$managed_netns" link set dev lo up >/dev/null 2>&1 ||
     ! expected=$(timeout 12s /usr/bin/sudo -n /usr/sbin/ip netns exec "$managed_netns" \
       /usr/bin/readlink /proc/self/ns/net 2>/dev/null) ||
     [[ ! "$expected" =~ ^net:\[[0-9]+\]$ || "$expected" == "$original" ]]; then
    record 'TV_SMOKE_STATUS=SKIPPED reason=namespace_loopback_or_identity_unavailable no_apk_installed'
    return 0
  fi
  run_home=$(mktemp -d "$tv_dir/inner-home.XXXXXX")
  inner_rc=0
  /usr/bin/sudo -n /usr/sbin/ip netns exec "$managed_netns" \
    /usr/bin/setpriv --reuid "$EUID" --regid "$(id -g)" --init-groups \
      --no-new-privs --bounding-set=-all --inh-caps=-all --ambient-caps=-all \
    /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin LANG=C.UTF-8 HOME="$run_home" \
      TMPDIR="$run_home" \
      GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=github-hosted RUNNER_OS=Linux RUNNER_ARCH=X64 \
      RUNNER_TEMP="$RUNNER_TEMP" JAVA_HOME_17_X64="$JAVA_HOME_17_X64" ANDROID_HOME="$ANDROID_HOME" \
      GITHUB_SHA="$GITHUB_SHA" GITHUB_RUN_ID="$GITHUB_RUN_ID" GITHUB_RUN_ATTEMPT="$GITHUB_RUN_ATTEMPT" \
      GITHUB_STEP_SUMMARY="$GITHUB_STEP_SUMMARY" VERIFIED_APP_SHA="$VERIFIED_APP_SHA" \
      VERIFIED_TEST_SHA="$VERIFIED_TEST_SHA" TV_RUNNER_UID="$EUID" TV_RUNNER_NETNS="$original" \
      TV_EXPECTED_NETNS="$expected" \
    /usr/bin/bash .github/workflows/tools/android_tv_smoke.sh contained-run \
      2>"$tv_dir/contained-stderr.log" || inner_rc=$?
  if (( inner_rc != 0 )); then
    record 'TV_CONTAINED_RUN=FAILED see_sanitized_smoke_receipt'
    return "$inner_rc"
  fi
  contained_completed=1
}

airplane_state() { a shell cmd connectivity airplane-mode 2>/dev/null | tr -d '\r'; }

offline() {
  # Stream only fixed classifications out of Android diagnostics. No raw network state is
  # retained, and "missing output" or a failed shell call can never establish isolation.
  local mode state family
  if ! verify_no_host_egress; then
    network_status="$host_egress_reason"
    return 1
  fi
  network_status=airplane_query_failed
  if ! mode=$(airplane_state); then
    if grep -Fxq 'disabled' <<< "$mode"; then network_status=airplane_not_enabled; fi
    return 1
  fi
  network_status=airplane_not_enabled
  [[ "$mode" == enabled ]] || return 1

  network_status=connectivity_query_failed
  if ! state=$(a shell dumpsys -t 6 connectivity 2>/dev/null | awk '
    { sub(/\r$/, ""); sub(/^[[:space:]]+/, ""); sub(/[[:space:]]+$/, "") }
    /^Active default network:/ {
      defaults++
      if ($0 == "Active default network: none") absent++
      else default_observed++
    }
    $0 == "Current Networks:" { sections++; inside=1; next }
    inside && ($0 == "Status for known UIDs:" || $0 == "Network Requests:") {
      done++; inside=0
    }
    inside && NF { connected++ }
    END {
      if (default_observed) print "default_network_present_or_unknown"
      else if (connected) print "network_agents_present"
      else if (defaults != 1 || absent != 1) print "default_state_unknown"
      else if (sections != 1 || done != 1 || inside) print "network_agents_state_unknown"
      else print "no_default_or_registered_networks"
    }'); then
    case "$state" in
      default_network_present_or_unknown|network_agents_present) network_status="$state" ;;
    esac
    return 1
  fi
  network_status="$state"
  [[ "$state" == no_default_or_registered_networks ]] || return 1

  for family in 4 6; do
    network_status="ipv${family}_route_query_failed"
    if ! state=$(a shell ip -o "-$family" route show table all 2>/dev/null | awk '
      {
        sub(/\r$/, "")
        if ($1 ~ /^(unicast|local|unreachable|blackhole|prohibit|throw|broadcast|multicast|anycast|nat)$/) {
          type=$1
          destination=$2
        } else {
          type="unicast"
          destination=$1
        }
      }
      !NF { next }
      destination == "default" || destination == "0.0.0.0/0" || destination == "::/0" {
        if (type == "unicast") defaults++
        next
      }
      destination !~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+(\/[0-9]+)?$/ &&
        destination !~ /^[[:xdigit:]:.]*:[[:xdigit:]:.]*(\/[0-9]+)?$/ { unknown++ }
      END {
        if (unknown) print "route_output_unknown"
        else if (defaults) print "default_route_present"
        else print "no_routable_default"
      }'); then
      if [[ "$state" == default_route_present ]]; then network_status="ipv${family}_read_failed_with_default"; fi
      return 1
    fi
    network_status="ipv${family}_$state"
    case "$state" in no_routable_default|default_route_present) ;; *) return 1;; esac
    if [[ "$family" == 4 ]]; then guest_ipv4="$state"; else guest_ipv6="$state"; fi
  done
  network_status=isolated
}

verify_owned_tv_emulator() {
  if [[ ! "${emulator_pid:-}" =~ ^[1-9][0-9]*$ ]]; then
    network_status=owned_emulator_pid_unavailable
    return 1
  fi
  if ! verify_no_host_egress; then
    network_status="$host_egress_reason"
    return 1
  fi
}

record_runtime_attestation_loss() {
  local observed="$1" code=0
  record "EMULATOR_RUNTIME_ATTESTATION=FAILED reason=$observed"
  # wait is safe here only once /proc proved this owned child is absent or dead.
  case "$observed" in
    owned_emulator_child_missing|owned_emulator_child_zombie|owned_emulator_child_dead)
      wait "$emulator_pid" 2>/dev/null || code=$?
      record "EMULATOR_CHILD_WAIT_STATUS=$code"
      emulator_pid=
      ;;
  esac
}

offline_before_instrumentation() {
  local attempt transport
  for attempt in 1 2; do
    verify_owned_tv_emulator || return 1
    if offline; then
      verify_owned_tv_emulator || return 1
      if (( attempt == 2 )); then
        record 'GUEST_NETWORK_READ_RETRY=RECOVERED full_isolation_reverified'
      fi
      return 0
    fi
    # Retry a failed read once, not a successful query with unknown state, disabled
    # airplane mode, or any substantive report of a registered/default network.
    case "$network_status" in
      airplane_query_failed|connectivity_query_failed|ipv4_route_query_failed|ipv6_route_query_failed) ;;
      *) return 1 ;;
    esac
    verify_owned_tv_emulator || return 1
    # An adb state observed *after* a failure is diagnostic only; it cannot prove
    # why the original command failed and can never establish guest isolation.
    if [[ "$(timeout 4s "$adb_bin" -s "$serial" get-state 2>/dev/null || true)" == device ]]; then
      transport=device_after_failed_read
    else
      transport=unavailable_after_failed_read
    fi
    if (( attempt == 2 )); then
      record "GUEST_NETWORK_READ_RETRY=EXHAUSTED reason=$network_status adb=$transport"
      return 1
    fi
    record "GUEST_NETWORK_READ_RETRY=PENDING reason=$network_status adb=$transport next_attempt=2"
    sleep 2
  done
  return 1
}

isolate_guest_network() {
  local mode ready=0 attempt
  # sys.boot_completed may precede readiness of the connectivity shell service.
  for attempt in {1..8}; do
    if mode=$(airplane_state) && [[ "$mode" == enabled || "$mode" == disabled ]]; then
      ready=1
      break
    fi
    sleep 2
  done
  if (( ! ready )); then
    record 'GUEST_NETWORK_ISOLATION=FAILED reason=connectivity_service_not_ready no_apk_installed'
    return 1
  fi
  if ! a shell cmd connectivity airplane-mode enable >/dev/null 2>&1; then
    record 'GUEST_NETWORK_ISOLATION=FAILED reason=airplane_command_failed no_apk_installed'
    return 1
  fi
  if [[ "$(a shell pm has-feature android.hardware.wifi 2>/dev/null | tr -d '\r')" == true ]] &&
    ! a shell svc wifi disable >/dev/null 2>&1; then
    record 'GUEST_NETWORK_ISOLATION=FAILED reason=wifi_disable_failed no_apk_installed'
    return 1
  fi
  # A plain Android TV does not have a telephony service.
  if [[ "$(a shell pm has-feature android.hardware.telephony 2>/dev/null | tr -d '\r')" == true ]] &&
    ! a shell svc data disable >/dev/null 2>&1; then
    record 'GUEST_NETWORK_ISOLATION=FAILED reason=cellular_disable_failed no_apk_installed'
    return 1
  fi
  # Network teardown is asynchronous. Neither silence nor the startup flag waives these checks.
  for attempt in {1..10}; do
    if offline; then
      record "GUEST_NETWORK_ISOLATION=VERIFIED airplane_enabled no_default_or_registered_networks host_egress_blocked ipv4_guest=$guest_ipv4 ipv6_guest=$guest_ipv6"
      return 0
    fi
    sleep 2
  done
  record "GUEST_NETWORK_ISOLATION=FAILED reason=$network_status no_apk_installed"
  return 1
}

cold_home_screenshot() {
  # Do not capture or publish any login, QR, WebView, post-D-pad or third-party view.
  owned_window() {
    a shell dumpsys window windows | tr -d '\r' > "$tv_dir/windows.txt" &&
      grep -Eq '^[[:space:]]*mCurrentFocus=.* tv[.]tingmu[.]app[.]debug/tv[.]tingmu[.]shell[.]online[.]OnlineActivity[ }]' \
        "$tv_dir/windows.txt"
  }
  if ! offline; then
    record 'HOME_SCREENSHOT=SKIP (guest offline state was not verified)'
    return 0
  fi
  local ready=0 attempt
  for attempt in 1 2 3; do
    if owned_window &&
      a shell uiautomator dump --compressed /data/local/tmp/tingmu-ci-home.xml > /dev/null &&
      a exec-out cat /data/local/tmp/tingmu-ci-home.xml > "$tv_dir/home.xml" &&
      python3 "$checker" home "$tv_dir/home.xml" 2>/dev/null; then
      ready=1
      break
    fi
    sleep 1
  done
  if (( ready != 1 )); then
    record 'HOME_SCREENSHOT=SKIP (app-owned cold HOME could not be confirmed)'
    return 0
  fi
  mkdir -p artifacts/tv-screens
  if a exec-out screencap -p > "$tv_dir/home-raw.png" &&
    owned_window && offline &&
    python3 "$checker" png "$tv_dir/home-raw.png" "$tv_dir/home-sanitized.png"; then
    mv "$tv_dir/home-sanitized.png" artifacts/tv-screens/home-1080p.png
    record 'HOME_SCREENSHOT=SAVED (1920x1080, cold HOME; no visual-match or login claim)'
    record "home_screenshot_sha256=$(sha256sum artifacts/tv-screens/home-1080p.png | cut -d' ' -f1)"
  else
    record 'HOME_SCREENSHOT=SKIP (guarded capture or 1080p format check failed)'
  fi
}

a() { timeout 20s "$adb_bin" -s "$serial" "$@"; }

serial_free() {
  local devices
  devices=$(timeout 8s "$adb_bin" devices) || return 1
  ! grep -Eq '^emulator-5554([[:space:]]|$)' <<< "$devices"
}

stop_owned_emulator() {
  [[ -n "$emulator_pid" ]] || return 0
  local tick pid="$emulator_pid"
  # Only touch the child spawned by this job, never an entire adb server or other emulator.
  if kill -0 "$pid" 2>/dev/null; then
    kill -TERM "$pid" 2>/dev/null || true
    for tick in 1 2 3 4; do
      kill -0 "$pid" 2>/dev/null || break
      sleep 1
    done
    if kill -0 "$pid" 2>/dev/null; then
      kill -KILL "$pid" 2>/dev/null || true
      for tick in 1 2 3; do
        kill -0 "$pid" 2>/dev/null || break
        sleep 1
      done
    fi
  fi
  if kill -0 "$pid" 2>/dev/null; then return 1; fi
  wait "$pid" 2>/dev/null || true
  emulator_pid=
}

classify_emulator_log() {
  local log="$1"
  # Never include raw emulator text, paths or IPs in public receipts.
  if grep -Eiq 'address already in use|could not bind|cannot bind|port.*already (used|in use)' "$log"; then
    printf '%s\n' port_in_use
  elif grep -Eiq 'failed to (open|initialize).*(/dev/kvm|KVM)|KVM.*(permission denied|not found|disabled)' "$log"; then
    printf '%s\n' kvm_unavailable
  elif grep -Eiq 'no space left|not enough (disk )?space|cannot allocate memory' "$log"; then
    printf '%s\n' host_resources_unavailable
  elif grep -Eiq 'unknown AVD|broken AVD system path|unknown option|invalid GPU mode|failed to initialize (EGL|OpenGL|renderer)' "$log"; then
    printf '%s\n' emulator_configuration_error
  else
    printf '%s\n' no_known_startup_error
  fi
}

start_local_adb() {
  local adb_log="$tv_dir/adb-start.log" status=0 reason
  timeout 15s "$adb_bin" start-server > "$adb_log" 2>&1 || status=$?
  if (( status == 0 )); then
    record 'EMULATOR_ADB_SERVER=STARTED local_socket_in_attested_namespace'
    return 0
  fi
  # Fixed diagnostics only; never echo private process logs or socket addresses.
  reason=adb_server_unavailable
  if (( status == 124 )); then
    reason=adb_server_start_timeout
  elif grep -Fqi 'cannot start server on remote host' "$adb_log"; then
    reason=adb_remote_socket_refused
  elif grep -Fqi 'address already in use' "$adb_log"; then
    reason=adb_socket_in_use
  elif grep -Eiq 'permission denied|operation not permitted' "$adb_log"; then
    reason=adb_permission_refused
  fi
  record "EMULATOR_STARTUP=FAILED reason=$reason no_apk_installed"
  return 1
}

start_tv_emulator() {
  local attempt start limit budget stop_deadline child transport reported log rc hint
  local deadline=$((SECONDS + 300))
  # Bring up adb before the emulator so discovery cannot race server startup.
  start_local_adb || return 1
  # Keep the existing GLES software renderer; isolate one variable in the hosted
  # TV smoke. Android documents this flag for workloads that do not need Vulkan.
  record 'EMULATOR_GRAPHICS_REQUEST gpu=swiftshader vulkan=disabled_by_cli'
  for attempt in 1 2; do
    if ! serial_free; then
      record 'EMULATOR_STARTUP=FAILED reason=serial_not_free no_apk_installed'
      return 1
    fi
    start=$SECONDS
    limit=$deadline
    if (( attempt == 1 && start + 170 < deadline )); then limit=$((start + 170)); fi
    if (( SECONDS >= limit )); then break; fi
    log="$tv_dir/emulator-attempt-$attempt.log"
    transport=not_connected
    child=running
    reported=0
    rc=none
    # Both attempts cold-boot the same official image using freshly wiped guest userdata.
    "$emulator" "@$avd" -port 5554 -no-window -no-audio -no-boot-anim -no-metrics -no-snapshot \
      -wipe-data -no-ethernet -accel on -gpu swiftshader -feature -Vulkan -cores 2 -memory 2048 > "$log" 2>&1 &
    emulator_pid=$!
    record "EMULATOR_STARTUP=ATTEMPT number=$attempt"
    while (( SECONDS < limit )); do
      if ! kill -0 "$emulator_pid" 2>/dev/null; then
        rc=0
        wait "$emulator_pid" || rc=$?
        emulator_pid=
        child=exited
        break
      fi
      budget=$((limit - SECONDS))
      if (( budget < 2 )); then break; fi
      if [[ "$(timeout 5s "$adb_bin" -s "$serial" get-state 2>/dev/null || true)" == device ]]; then
        transport=connected
        if (( reported == 0 )); then
          record "EMULATOR_ADB_CONNECTED number=$attempt elapsed_seconds=$((SECONDS - start))"
          reported=1
          # A responding guest is allowed more time for Android startup, within the shared cap.
          if (( attempt == 1 && start + 230 < deadline )); then limit=$((start + 230)); fi
        fi
        if [[ "$(timeout 5s "$adb_bin" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then
          record "EMULATOR_STARTUP=BOOTED number=$attempt elapsed_seconds=$((SECONDS - start))"
          return 0
        fi
      fi
      sleep 2
    done
    hint=$(classify_emulator_log "$log")
    record "EMULATOR_ATTEMPT_NOT_BOOTED number=$attempt child=$child exit_status=$rc adb=$transport elapsed_seconds=$((SECONDS - start)) diagnosis=$hint"
    if ! stop_owned_emulator; then
      record 'EMULATOR_STARTUP=FAILED reason=owned_child_did_not_stop no_apk_installed'
      return 1
    fi
    # Retry once only for an undiagnosed startup failure, with no APK installation yet.
    if (( attempt == 2 )) || [[ "$hint" != no_known_startup_error ]]; then break; fi
    stop_deadline=$((SECONDS + 15))
    until serial_free || (( SECONDS >= stop_deadline )); do sleep 2; done
  done
  record 'EMULATOR_STARTUP=FAILED reason=official_tv_guest_did_not_boot no_apk_installed'
  return 1
}

launch_failure() {
  # All callers use fixed or locally classified codes, never shell/device content.
  record "LEANBACK_COLD_LAUNCH=FAILED reason=$1"
  return 1
}

verify_cold_launch_report() {
  local component="$1"
  awk -v expected="$component" '
    { sub(/\r$/, ""); sub(/[[:space:]]+$/, ""); sub(/^[[:space:]]+/, "") }
    /^Error([:[:space:]]|$)|^Exception[:[:space:]]|^Warning: Activity not started/ { bad++ }
    /^Status:/ { statuses++; if ($0 == "Status: ok") ok++; if ($0 == "Status: timeout") timeout++ }
    /^LaunchState:/ { states++; if ($0 == "LaunchState: COLD") cold++ }
    /^Activity:/ { targets++; if ($0 == "Activity: " expected) matched++ }
    $0 == "Complete" { done++ }
    END {
      if (bad) print "reported_launch_error"
      else if (timeout) print "android_launch_timeout"
      else if (statuses != 1 || ok != 1 || done != 1) print "launch_completion_unverified"
      else if (states != 1 || cold != 1) print "launch_not_cold"
      else if (targets != 1 || matched != 1) print "launched_activity_mismatch"
      else print "verified"
    }
  '
}

top_activity_matches() {
  local component="$1"
  a shell dumpsys -t 6 activity activities 2>/dev/null | awk -v expected="$component" '
    $1 == "ResumedActivity:" {
      seen++
      if ($2 ~ /^ActivityRecord\{/ && $3 ~ /^u[0-9]+$/ && $4 == expected) target++
    }
    END { exit !(seen == 1 && target == 1) }
  '
}

launch_leanback_cold() {
  local component expected="$package/$launcher" report reason attempt pre_pid
  local code=0 live_pid
  local intent=(-a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -p "$package")
  # Resolve through the installed MAIN+LEANBACK filter, as Android's Leanback
  # getLaunchIntent does. A blind explicit intent alone proves no manifest launcher.
  component=$(a shell cmd package resolve-activity --components --user current "${intent[@]}" 2>/dev/null | tr -d '\r') || {
    launch_failure resolve_command_failed; return 1
  }
  if [[ "$component" != "$expected" ]]; then launch_failure tv_filter_did_not_resolve_to_expected_activity; return 1; fi
  record 'LEANBACK_RESOLUTION=VERIFIED package_restricted_main_and_leanback_filter'
  if ! a shell am force-stop --user current "$package" >/dev/null 2>&1; then launch_failure force_stop_failed; return 1; fi
  if ! a shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 ||
     ! a shell wm dismiss-keyguard >/dev/null 2>&1; then launch_failure display_not_ready; return 1; fi
  pre_pid=$(a shell pidof "$package" 2>&1 | tr -d '\r') || code=$?
  # Toybox pidof returns 1 with no match and no output. A running process,
  # unavailable adb shell, or malformed result does not establish a cold launch.
  if [[ "$code" != 1 || -n "$pre_pid" ]]; then launch_failure prelaunch_process_absence_unverified; return 1; fi

  # With MAIN+LEANBACK still attached, start the component that was actually
  # resolved and checked. Implicit activity starts require CATEGORY_DEFAULT,
  # which the official TV launcher filter need not (and does not) declare.
  code=0
  report=$(a shell am start -W --user current -f 0x10000000 "${intent[@]}" -n "$component" 2>&1) || code=$?
  if (( code != 0 )); then
    reason=launch_command_failed
    if (( code == 124 )); then reason=adb_launch_command_timeout
    elif grep -Fqi 'unable to resolve' <<< "$report"; then reason=launch_intent_unresolved
    elif grep -Eiq 'Error type 3|Activity class .* does not exist' <<< "$report"; then reason=activity_not_found
    elif grep -Eiq 'SecurityException|Permission Denial|not exported' <<< "$report"; then reason=launch_permission_refused
    fi
    launch_failure "$reason"; return 1
  fi
  reason=$(verify_cold_launch_report "$component" <<< "$report") || {
    launch_failure launch_receipt_parse_failed; return 1
  }
  if [[ "$reason" != verified ]]; then launch_failure "$reason"; return 1; fi

  reason=top_resumed_activity_unverified
  for attempt in {1..8}; do
    if top_activity_matches "$component"; then
      reason=resumed_app_process_missing_or_invalid
      if live_pid=$(a shell pidof "$package" 2>/dev/null | tr -d '\r') &&
         [[ "$live_pid" =~ ^[1-9][0-9]*$ ]]; then
        cold_launcher_pid="$live_pid"
        record 'LEANBACK_COLD_LAUNCH=VERIFIED status_ok cold_launch expected_top_activity app_process_running'
        return 0
      fi
    fi
    sleep 1
  done
  launch_failure "$reason"
}

blackbox_home_dpad() (
  # Independent of the APK's AndroidJUnitRunner. Existing cold screenshot runs first.
  # Only bounded read-only accessibility observations and two non-activating keys.
  local finish_by=$((SECONDS + 48))
  local expected='tv.tingmu.app.debug/tv.tingmu.shell.online.OnlineActivity'
  local focus blackbox_reason
  a() {
    local budget=$((finish_by - SECONDS))
    (( budget > 0 )) || return 124
    if (( budget > 13 )); then budget=13; fi
    timeout --kill-after=1s "${budget}s" "$adb_bin" -s "$serial" "$@"
  }
  owned_offline_home_process() {
    local current_pid
    blackbox_reason=containment_unverified
    verify_owned_tv_emulator && offline || return 1
    blackbox_reason=expected_foreground_activity_unverified
    top_activity_matches "$expected" || return 1
    # Android 16 DisplayContent.dump owns the live input-window focus marker.
    a shell dumpsys -t 6 window displays 2>/dev/null | awk -v component="$expected" '
      $1 ~ /^mCurrentFocus=/ {
        seen++
        sub(/\r$/, "")
        if (NF == 3 && $1 ~ /^mCurrentFocus=Window\{[0-9a-f]+$/ &&
            $2 ~ /^u[0-9]+$/ && $3 == component "}") matching++
      }
      END { exit !(seen == 1 && matching == 1) }
    ' || return 1
    blackbox_reason=cold_app_process_unverified
    current_pid=$(a shell pidof "$package" 2>/dev/null | tr -d '\r') || return 1
    [[ "$current_pid" == "$cold_launcher_pid" ]]
  }
  read_owned_home_focus() {
    owned_offline_home_process || return 1
    blackbox_reason=app_owned_home_focus_unverified
    # A fresh shell-only file inside the disposable TV, deleted by that same shell.
    # The stream is parsed immediately: no host file/tree/screenshot is retained.
    local observed
    observed=$(
      a exec-out 'umask 077; f=$(mktemp /data/local/tmp/tingmu-home-check.XXXXXX) || exit 1; trap "rm -f -- \"$f\"" EXIT; uiautomator dump --compressed "$f" >/dev/null 2>&1 && test -s "$f" && cat "$f"' 2>/dev/null |
        python3 "$checker" home-focus-stdin 2>/dev/null
    ) || return 1
    owned_offline_home_process || return 1
    blackbox_reason=app_owned_home_focus_unverified
    case "$observed" in HONGGUO|DOUYIN) focus="$observed" ;; *) return 1;; esac
  }
  send_guarded_direction() {
    local key="$1"
    case "$key" in KEYCODE_DPAD_RIGHT|KEYCODE_DPAD_LEFT) ;; *) return 1 ;; esac
    owned_offline_home_process || return 1
    blackbox_reason=direction_dispatch_unverified
    a shell input dpad keyevent "$key" >/dev/null 2>&1 || return 1
    owned_offline_home_process
  }
  if [[ "$package/$launcher" != "$expected" || ! "${cold_launcher_pid:-}" =~ ^[1-9][0-9]*$ ]]; then
    record 'BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=preflight reason=exact_cold_launcher_unverified'
    return 0
  fi
  if ! read_owned_home_focus; then
    record "BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=initial_home reason=$blackbox_reason"
    return 0
  fi
  if [[ "$focus" != HONGGUO ]]; then
    record 'BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=initial_home reason=expected_initial_hongguo_focus_missing'
    return 0
  fi
  record 'BLACKBOX_HOME_DPAD_INITIAL=HONGGUO'
  if ! send_guarded_direction KEYCODE_DPAD_RIGHT || ! read_owned_home_focus; then
    record "BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=after_right reason=$blackbox_reason"
    return 0
  fi
  if [[ "$focus" != DOUYIN ]]; then
    record 'BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=after_right reason=expected_douyin_focus_missing'
    return 0
  fi
  record 'BLACKBOX_HOME_DPAD_RIGHT=DOUYIN'
  if ! send_guarded_direction KEYCODE_DPAD_LEFT || ! read_owned_home_focus; then
    record "BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=after_left reason=$blackbox_reason"
    return 0
  fi
  if [[ "$focus" != HONGGUO ]]; then
    record 'BLACKBOX_HOME_DPAD=NOT_VERIFIED stage=after_left reason=initial_focus_not_restored'
    return 0
  fi
  record 'BLACKBOX_HOME_DPAD=VERIFIED subset_native_home_only right_douyin left_hongguo'
)

run_tv() {
  local app=artifacts/runtime/apk/TingMuTV-online-debug.apk
  local test_apk=artifacts/runtime/test/TingMuTV-online-debug-androidTest.apk
  stage=host_egress_attestation
  emulator_pid=
  adb_started=0
  finish() {
    rc=$?
    trap - EXIT
    if (( rc != 0 )); then record "TV_SMOKE_STATUS=FAILED stage=$stage"; fi
    stop_owned_emulator || true
    if (( adb_started )) && host_namespace_identity; then
      timeout 10s "$adb_bin" kill-server >/dev/null 2>&1 || true
    fi
    exit "$rc"
  }
  trap finish EXIT
  if ! verify_no_host_egress; then
    record "HOST_EGRESS_ISOLATION=FAILED reason=$host_egress_reason no_apk_installed"
    return 1
  fi
  record 'HOST_EGRESS_ISOLATION=VERIFIED dedicated_loopback_only no_nonloopback_routes'
  stage=artifact_integrity

  test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
  [[ "$VERIFIED_APP_SHA" =~ ^[0-9a-f]{64}$ && "$VERIFIED_TEST_SHA" =~ ^[0-9a-f]{64}$ ]]
  printf '%s  %s\n%s  %s\n' "$VERIFIED_APP_SHA" "$app" "$VERIFIED_TEST_SHA" "$test_apk" | sha256sum --check --status
  record "apk_sha256=$VERIFIED_APP_SHA"
  record "instrumentation_apk_sha256=$VERIFIED_TEST_SHA"

  stage=emulator_boot
  adb_started=1
  start_tv_emulator
  [[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ]]
  [[ "$(a shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]]
  [[ "$(a shell pm has-feature android.software.leanback | tr -d '\r')" = true ]]
  record "emulator_profile=$(a shell getprop ro.product.model | tr -d '\r') api=36"
  record "resolution=$(a shell wm size | tr -d '\r' | paste -sd ';')"
  # No test accounts, cookies, QR codes, playback or network acceptance belong in this smoke.
  stage=emulator_network_isolation
  isolate_guest_network

  stage=install_exact_apks
  [[ -z "$(a shell pm path "$package" | tr -d '\r' || true)" ]]
  a install --no-streaming "$app"
  a install --no-streaming -t "$test_apk"
  a shell pm list instrumentation "$package" | tr -d '\r' |
    grep -Fx "instrumentation:$test_package/$runner (target=$package)"

  stage=leanback_cold_launch
  launch_leanback_cold

  stage=home_screenshot
  cold_home_screenshot

  stage=blackbox_home_dpad
  blackbox_home_dpad || true  # Optional evidence; the original instrumented suites still run.

  local suites=(
    tv.tingmu.shell.online.OnlineLauncherTest
    tv.tingmu.shell.online.ui.OnlineHomeDeviceTest
    tv.tingmu.shell.online.viewer.SiteWebViewIsolationDeviceTest
  )
  local class_name short unsuccessful=0 transport adb_outcome
  local -a attempt_rc
  local receipt_fragment="$tv_dir/test-result.txt"
  for class_name in "${suites[@]}"; do
    short="${class_name##*.}"
    stage="instrumentation_$short"
    if ! offline_before_instrumentation; then
      record "GUEST_NETWORK_ISOLATION=FAILED reason=$network_status before_instrumentation=$short"
      if ! verify_owned_tv_emulator; then record_runtime_attestation_loss "$network_status"; fi
      return 1
    fi
    if ! a shell am force-stop "$package" >/dev/null 2>&1; then
      record "INSTRUMENTATION_CLASS=FAILED $class_name phase=force_stop"
      if ! verify_owned_tv_emulator; then record_runtime_attestation_loss "$network_status"; fi
      return 1
    fi
    phase_token=
    phase_args=()
    if [[ "$class_name" == tv.tingmu.shell.online.OnlineLauncherTest ]]; then
      phase_token=$(python3 -c 'import secrets; print(secrets.token_hex(16))' 2>/dev/null) || phase_token=
      if [[ "$phase_token" =~ ^[0-9a-f]{32}$ ]]; then phase_args=(-e tingmuPhaseToken "$phase_token"); fi
    fi
    if ! verify_owned_tv_emulator; then record_runtime_attestation_loss "$network_status"; return 1; fi
    record "INSTRUMENTATION_CLASS=START $class_name"
    # Raw runner stdout/stderr flows directly to a whitelist parser, never to disk
    # or GitHub logs. Only its sanitized summary and the two exit statuses survive.
    if timeout 120s "$adb_bin" -s "$serial" shell am instrument -w -r \
      -e class "$class_name" "${phase_args[@]}" "$test_package/$runner" 2>&1 |
      TINGMU_TEST_PHASE_TOKEN="$phase_token" python3 "$checker" suite-stdin "$class_name" > "$receipt_fragment" 2>/dev/null; then
      while IFS= read -r line; do record "$line"; done < "$receipt_fragment"
    else
      attempt_rc=("${PIPESTATUS[@]}")
      case "${attempt_rc[0]}" in
        0) adb_outcome=command_ok ;;
        124) adb_outcome=command_deadline ;;
        *) adb_outcome=command_nonzero ;;
      esac
      record "INSTRUMENTATION_CLASS=FAILED $class_name adb=$adb_outcome adb_exit=${attempt_rc[0]} parser_exit=${attempt_rc[1]}"
      # A nonzero adb exit may accompany a complete-looking JUnit report. Never
      # release the per-test PASS lines unless both pipeline commands succeeded.
      while IFS= read -r line; do
        if [[ "$line" == "INSTRUMENTATION_REPORT "* ]]; then record "$line"; fi
      done < "$receipt_fragment"
      if ! verify_owned_tv_emulator; then record_runtime_attestation_loss "$network_status"; return 1; fi
      if [[ "$(timeout 4s "$adb_bin" -s "$serial" get-state 2>/dev/null || true)" == device ]]; then
        transport=device_after_failure
      else
        transport=unavailable_after_failure
      fi
      record "EMULATOR_RUNTIME_ATTESTATION=VERIFIED adb=$transport"
      unsuccessful=1
    fi
  done

  stage=instrumentation_results
  (( unsuccessful == 0 ))
  record 'TV_GUEST_TESTS=COMPLETED; final smoke result follows host namespace cleanup'

}
case "${1:-}" in
  prepare) prepare ;;
  run) run_in_loopback_namespace ;;
  contained-run) run_tv ;;
  *) exit 2 ;;
esac
