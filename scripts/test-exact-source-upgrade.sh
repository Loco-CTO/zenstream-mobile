#!/usr/bin/env bash
set -euo pipefail

# This runner is destructive only inside a fresh, uniquely suffixed emulator app.
# Do not use on a primary device, or with an existing app/package or release signing.
baseline_ref="${1:-refs/tags/v1.11.2}"
candidate_version="${2:-1.12.0}"
candidate_ref="${3:-HEAD}"
repo_root="$(git rev-parse --show-toplevel)"
candidate_sha="$(git -C "$repo_root" rev-parse --verify "$candidate_ref^{commit}")"
baseline_sha="$(git -C "$repo_root" rev-parse --verify "$baseline_ref^{commit}")"
baseline_version="$(git -C "$repo_root" show "$baseline_sha:version.properties" | sed -n 's/^version=//p')"
if [[ "${ZENSTREAM_DISPOSABLE_EMULATOR:-}" != 1 || ! "${ANDROID_SERIAL:-}" =~ ^emulator-[0-9]+$ ]]; then
  echo 'Set ZENSTREAM_DISPOSABLE_EMULATOR=1 and ANDROID_SERIAL to a disposable AVD.' >&2
  exit 65
fi
if [[ "$(adb -s "$ANDROID_SERIAL" shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ]]; then
  echo 'Refusing to run on a non-emulator device.' >&2
  exit 65
fi
python3 - "$baseline_version" "$candidate_version" "$baseline_sha" "$candidate_sha" <<'PY'
import re
import sys
old, new, old_sha, new_sha = sys.argv[1:]
def android_code(value):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", value):
        raise SystemExit(f"Invalid release version {value!r}")
    major, minor, patch = map(int, value.split("."))
    code = major * 1_000_000 + minor * 1_000 + patch
    if minor > 999 or patch > 999 or not (1 <= code <= 2_100_000_000):
        raise SystemExit(f"Invalid Android versionCode for {value}")
    return code
if old_sha == new_sha or android_code(old) >= android_code(new):
    raise SystemExit("Upgrade requires distinct source commits and an increasing versionCode")
print(f"Source upgrade: {old} ({old_sha}) -> {new} ({new_sha})")
PY

scratch="$(mktemp -d "${TMPDIR:-/tmp}/zenstream-source-upgrade.XXXXXX")"
suffix=".upgradeqa_$(openssl rand -hex 5)"
package="com.zenstream.zenstreammobile$suffix"
adb_args=(adb -s "$ANDROID_SERIAL")
app_installed=false
test_installed=false
cleanup() {
  if $test_installed; then "${adb_args[@]}" uninstall "$package.test" >/dev/null 2>&1 || true; fi
  if $app_installed; then "${adb_args[@]}" uninstall "$package" >/dev/null 2>&1 || true; fi
  rm -rf -- "$scratch"
}
trap cleanup EXIT
if [[ -n "$("${adb_args[@]}" shell pm path "$package" | tr -d '\r')" ||
      -n "$("${adb_args[@]}" shell pm path "$package.test" | tr -d '\r')" ]]; then
  echo "Refusing to use a package that already exists: $package" >&2
  exit 65
fi
chmod 700 "$scratch"
mkdir "$scratch/baseline" "$scratch/candidate"
git -C "$repo_root" archive --format=tar "$baseline_sha" | tar -xf - -C "$scratch/baseline"
git -C "$repo_root" archive --format=tar "$candidate_sha" | tar -xf - -C "$scratch/candidate"
# Only the dedicated synthetic instrumentation fixture is injected into the exact older source.
fixture_rel=app/src/androidTest/java/com/zenstream/zenstreammobile/offline/OfflineUpgradeFixtureTest.kt
cp "$repo_root/$fixture_rel" "$scratch/baseline/$fixture_rel"
cp "$repo_root/$fixture_rel" "$scratch/candidate/$fixture_rel"

export ORG_GRADLE_PROJECT_zenstreamApplicationIdSuffix="$suffix"
export ANDROID_CI_DEBUG_STORE_FILE="$scratch/upgrade-debug.p12"
export ANDROID_CI_DEBUG_STORE_PASSWORD="$(openssl rand -hex 24)"
export ANDROID_CI_DEBUG_KEY_PASSWORD="$ANDROID_CI_DEBUG_STORE_PASSWORD"
export ANDROID_CI_DEBUG_KEY_ALIAS="upgrade-test"
keytool -genkeypair -noprompt -storetype PKCS12 \
  -keystore "$ANDROID_CI_DEBUG_STORE_FILE" -storepass:env ANDROID_CI_DEBUG_STORE_PASSWORD \
  -alias "$ANDROID_CI_DEBUG_KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 7 \
  -dname 'CN=ZenStream Disposable Source Upgrade'
# Debug build only; deliberately do not use any inherited release-signing settings.
unset ANDROID_RELEASE_STORE_FILE ANDROID_RELEASE_STORE_PASSWORD ANDROID_RELEASE_KEY_ALIAS ANDROID_RELEASE_KEY_PASSWORD

build() {
  local tree="$1" version="$2"
  (cd "$tree" && bash ./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest \
    -PzenstreamVersion="$version" -PzenstreamMain=0 -PzenstreamRelease=false)
}
build "$scratch/baseline" "$baseline_version"
build "$scratch/candidate" "$candidate_version"
apk=app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
aapt="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK required}}/build-tools/37.0.0/aapt"
apksigner="${aapt%/*}/apksigner"
apk_check() {
  "$aapt" dump badging "$1" | sed -n '1p' | grep -F "name='$package'" | grep -F "versionName='$2'"
}
apk_check "$scratch/baseline/$apk" "$baseline_version"
apk_check "$scratch/candidate/$apk" "$candidate_version"
# The application APKs must already use this job's own signingConfig. Android
# Gradle Plugin can use a different signer for androidTest APKs, so normalize
# only those test APKs before installing them alongside their exact app builds.
if ! expected_digest="$(
  keytool -exportcert -keystore "$ANDROID_CI_DEBUG_STORE_FILE" \
    -storepass:env ANDROID_CI_DEBUG_STORE_PASSWORD -alias "$ANDROID_CI_DEBUG_KEY_ALIAS" |
    openssl dgst -sha256 -r | cut -d ' ' -f 1
)" || [[ ! "$expected_digest" =~ ^[[:xdigit:]]{64}$ ]]; then
  echo 'APK signing preflight: could not read the disposable certificate.' >&2
  exit 1
fi
verify_disposable_signer() {
  local artifact="$1" label="$2" output digest
  if ! output="$(LC_ALL=C "$apksigner" verify --print-certs "$artifact" 2>&1)"; then
    printf 'APK signing preflight: %s signature did not verify.\n%s\n' "$label" "$output" >&2
    return 1
  fi
  # SDK build-tools 37 uses labels such as "V2 Signer:".
  digest="$(
    printf '%s\n' "$output" |
      sed -nE 's/^[[:space:]]*(Signer #[0-9]+[[:space:]]+|Signer \([^)]*\):?[[:space:]]+|V[0-9]+(\.[0-9]+)? Signer( #[0-9]+)?:[[:space:]]+)certificate SHA-256 digest:[[:space:]]*([[:xdigit:]]+)[[:space:]]*$/\4/p' |
      tr '[:upper:]' '[:lower:]'
  )"
  if [[ ! "$digest" =~ ^[[:xdigit:]]{64}$ ]]; then
    printf 'APK signing preflight: %s did not report exactly one APK signer digest.\n%s\n' "$label" "$output" >&2
    return 1
  fi
  if [[ "$digest" != "$expected_digest" ]]; then
    printf 'APK signing preflight: %s signer does not match the disposable certificate (expected %s, got %s).\n' \
      "$label" "$expected_digest" "$digest" >&2
    return 1
  fi
  printf 'APK signing preflight: %s verified with the disposable certificate.\n' "$label"
}
sign_test_apk() {
  local artifact="$1" label="$2" signed="${1%.apk}-upgrade-signed.apk"
  printf 'APK signing preflight: sign %s with the disposable certificate.\n' "$label"
  if ! "$apksigner" sign --in "$artifact" --out "$signed" \
      --ks "$ANDROID_CI_DEBUG_STORE_FILE" --ks-type PKCS12 \
      --ks-pass env:ANDROID_CI_DEBUG_STORE_PASSWORD --ks-key-alias "$ANDROID_CI_DEBUG_KEY_ALIAS" \
      --key-pass env:ANDROID_CI_DEBUG_KEY_PASSWORD \
      --debuggable-apk-permitted true --alignment-preserved true --v4-signing-enabled false; then
    printf 'APK signing preflight: could not sign %s with the disposable certificate.\n' "$label" >&2
    return 1
  fi
  verify_disposable_signer "$signed" "$label" || return 1
  mv -- "$signed" "$artifact"
  rm -f -- "$artifact.idsig"
}
verify_disposable_signer "$scratch/baseline/$apk" "baseline app APK"
verify_disposable_signer "$scratch/candidate/$apk" "candidate app APK"
sign_test_apk "$scratch/baseline/$test_apk" "baseline instrumentation APK"
sign_test_apk "$scratch/candidate/$test_apk" "candidate instrumentation APK"

"${adb_args[@]}" install "$scratch/candidate/$apk"
app_installed=true
"${adb_args[@]}" install "$scratch/candidate/$test_apk"
test_installed=true
# The controller runs valid, expired and revoked accounts. Between each pair it
# resets the disposable debug package, never between the old seed and new launch.
python3 "$repo_root/scripts/test-session-cold-start.py" \
  --upgrade-from-apk "$scratch/baseline/$apk" --upgrade-to-apk "$scratch/candidate/$apk" \
  --upgrade-from-test-apk "$scratch/baseline/$test_apk" --upgrade-to-test-apk "$scratch/candidate/$test_apk"

# Independent offline-only case. The old source publishes a real checked-in MP4
# with the live app Room/storage path; after install -r the candidate resolves it.
"${adb_args[@]}" shell pm clear "$package"
"${adb_args[@]}" install -r -d "$scratch/baseline/$apk"
"${adb_args[@]}" install -r -d "$scratch/baseline/$test_apk"
instrument() {
  local phase="$1" out
  out="$("${adb_args[@]}" shell am instrument -w \
    -e class com.zenstream.zenstreammobile.offline.OfflineUpgradeFixtureTest \
    -e exactSourceUpgradePhase "$phase" "$package.test/androidx.test.runner.AndroidJUnitRunner")"
  printf '%s\n' "$out"
  grep -Fq 'OK (1 test)' <<<"$out" && ! grep -Fq 'FAILURES' <<<"$out"
}
instrument seed
"${adb_args[@]}" install -r "$scratch/candidate/$apk"
"${adb_args[@]}" install -r "$scratch/candidate/$test_apk"
instrument verify
echo 'Exact-source in-place upgrade retained a verified downloaded video.'
