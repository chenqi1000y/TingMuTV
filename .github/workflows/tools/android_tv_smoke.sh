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

offline() {
  [[ "$(a shell cmd connectivity airplane-mode | tr -d '\r')" == enabled ]] &&
    a shell dumpsys connectivity | tr -d '\r' > "$tv_dir/connectivity.txt" &&
    grep -Eq '^[[:space:]]*Active default network: none[[:space:]]*$' "$tv_dir/connectivity.txt"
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

run_tv() {
  local app=artifacts/runtime/apk/TingMuTV-online-debug.apk
  local test_apk=artifacts/runtime/test/TingMuTV-online-debug-androidTest.apk
  stage=artifact_integrity
  emulator_pid=
  finish() {
    rc=$?
    trap - EXIT
    if (( rc != 0 )); then record "TV_SMOKE_STATUS=FAILED stage=$stage"; fi
    if [[ -n "$emulator_pid" ]]; then
      timeout 10s "$adb_bin" -s "$serial" emu kill >/dev/null 2>&1 || kill "$emulator_pid" 2>/dev/null || true
    fi
    exit "$rc"
  }
  trap finish EXIT

  test "$(git rev-parse HEAD)" = "$GITHUB_SHA"
  [[ "$VERIFIED_APP_SHA" =~ ^[0-9a-f]{64}$ && "$VERIFIED_TEST_SHA" =~ ^[0-9a-f]{64}$ ]]
  printf '%s  %s\n%s  %s\n' "$VERIFIED_APP_SHA" "$app" "$VERIFIED_TEST_SHA" "$test_apk" | sha256sum --check --status
  record "apk_sha256=$VERIFIED_APP_SHA"
  record "instrumentation_apk_sha256=$VERIFIED_TEST_SHA"

  stage=emulator_boot
  "$emulator" "@$avd" -port 5554 -no-window -no-audio -no-boot-anim -no-metrics -no-snapshot \
    -wipe-data -accel on -gpu swiftshader -cores 2 -memory 2048 > "$tv_dir/emulator.log" 2>&1 &
  emulator_pid=$!
  a() { timeout 20s "$adb_bin" -s "$serial" "$@"; }
  timeout 150s "$adb_bin" -s "$serial" wait-for-device
  local booted=0
  local limit=$((SECONDS + 120))
  while (( SECONDS < limit )); do
    if [[ "$(a shell getprop sys.boot_completed | tr -d '\r' || true)" = 1 ]]; then
      booted=1
      break
    fi
    kill -0 "$emulator_pid"
    sleep 2
  done
  (( booted == 1 ))
  [[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ]]
  [[ "$(a shell getprop ro.build.version.sdk | tr -d '\r')" = 36 ]]
  [[ "$(a shell pm has-feature android.software.leanback | tr -d '\r')" = true ]]
  record "emulator_profile=$(a shell getprop ro.product.model | tr -d '\r') api=36"
  record "resolution=$(a shell wm size | tr -d '\r' | paste -sd ';')"
  # No test accounts, cookies, QR codes, playback or network acceptance belong in this smoke.
  stage=emulator_network_isolation
  a shell cmd connectivity airplane-mode enable >/dev/null
  if [[ "$(a shell pm has-feature android.hardware.wifi | tr -d '\r')" == true ]]; then
    a shell svc wifi disable
  fi
  # Plain Android TV has no phone service. Do not call svc data on it.
  if [[ "$(a shell pm has-feature android.hardware.telephony | tr -d '\r')" == true ]]; then
    a shell svc data disable
  fi
  # Some TV images may keep Ethernet up in airplane mode. This affects only the new AVD.
  if ! offline; then a shell ifconfig eth0 down > "$tv_dir/ethernet.log" 2>&1 || true; fi
  local net_attempt
  for net_attempt in 1 2 3 4 5; do
    if offline; then break; fi
    sleep 2
  done
  if ! offline; then
    record 'Cannot confirm airplane mode with no default guest network; no APK installed, no screen captured'
    return 1
  fi
  record 'guest airplane mode enabled; no active default network'

  stage=install_exact_apks
  [[ -z "$(a shell pm path "$package" | tr -d '\r' || true)" ]]
  a install --no-streaming "$app"
  a install --no-streaming -t "$test_apk"
  a shell pm list instrumentation "$package" | tr -d '\r' |
    grep -Fx "instrumentation:$test_package/$runner (target=$package)"

  stage=leanback_cold_launch
  a shell am force-stop "$package"
  a shell input keyevent KEYCODE_WAKEUP
  a shell wm dismiss-keyguard
  a shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.LEANBACK_LAUNCHER -p "$package" > "$tv_dir/resolve.log"
  tr -d '\r' < "$tv_dir/resolve.log" | grep -Fx "$package/$launcher"
  a shell am start -W -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER \
    -p "$package" > "$tv_dir/start.log"
  tr -d '\r' < "$tv_dir/start.log" | grep -Fx 'Status: ok'
  a shell pidof "$package" >/dev/null
  record 'exact APK installation, TV launcher resolution and cold launch: pass'

  stage=home_screenshot
  cold_home_screenshot

  local suites=(
    tv.tingmu.shell.online.OnlineLauncherTest
    tv.tingmu.shell.online.ui.OnlineHomeDeviceTest
    tv.tingmu.shell.online.viewer.SiteWebViewIsolationDeviceTest
  )
  local class_name short class_log unsuccessful=0
  for class_name in "${suites[@]}"; do
    short="${class_name##*.}"
    stage="instrumentation_$short"
    class_log="$tv_dir/$short.log"
    offline
    a shell am force-stop "$package"
    if timeout 120s "$adb_bin" -s "$serial" shell am instrument -w -r \
      -e class "$class_name" "$test_package/$runner" > "$class_log" 2>&1 &&
      python3 "$checker" suite "$class_log" "$class_name" > "$tv_dir/test-result.txt"; then
      while IFS= read -r line; do record "$line"; done < "$tv_dir/test-result.txt"
    else
      record "INSTRUMENTATION_CLASS=FAILED $class_name (nonzero, incomplete or invalid test result)"
      unsuccessful=1
    fi
  done
  stage=instrumentation_results
  (( unsuccessful == 0 ))
  record 'TV_SMOKE_STATUS=COMPLETED: Android TV emulator only; see per-class passes and skips (not physical TV, network, login or playback acceptance)'

}
case "${1:-}" in
  prepare) prepare ;;
  run) run_tv ;;
  *) exit 2 ;;
esac
