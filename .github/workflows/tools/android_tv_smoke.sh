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
  a shell cmd connectivity airplane-mode enable >/dev/null
  a shell svc wifi disable
  a shell svc data disable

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

  stage=instrumentation
  a shell am force-stop "$package"
  timeout 120s "$adb_bin" -s "$serial" shell am instrument -w -r \
    -e class tv.tingmu.shell.online.OnlineLauncherTest "$test_package/$runner" > "$tv_dir/instrument.log"
  # am instrument can exit zero for a failed test; require a positive test count and no failure markers.
  grep -Eq '^[[:space:]]*OK \([1-9][0-9]* tests?\)[[:space:]]*$' "$tv_dir/instrument.log"
  if grep -Eq 'FAILURES|INSTRUMENTATION_(FAILED|ABORTED)' "$tv_dir/instrument.log"; then exit 1; fi
  grep -Eo 'OK \([1-9][0-9]* tests?\)' "$tv_dir/instrument.log" | tee -a "$receipt"
  record 'TV_SMOKE_STATUS=PASSED: Android TV emulator only (not physical TV, network, login or playback acceptance)'
}
case "${1:-}" in
  prepare) prepare ;;
  run) run_tv ;;
  *) exit 2 ;;
esac
