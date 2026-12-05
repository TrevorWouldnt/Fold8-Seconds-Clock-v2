#!/usr/bin/env bash
# Prepare APKs and the matching phone-key helper from a completed Android build.
set -euo pipefail

[[ "$#" -eq 1 ]] || { printf 'Usage: %s OUTPUT_DIRECTORY\n' "$0" >&2; exit 2; }
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
sdk_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$sdk_dir" ]] || { printf 'Set ANDROID_HOME to the Android SDK directory.\n' >&2; exit 2; }
build_tools="$sdk_dir/build-tools/35.0.0"
debug_apk="$project_dir/app/build/outputs/apk/debug/app-debug.apk"
release_apk="$project_dir/app/build/outputs/apk/release/app-release-unsigned.apk"

apk_version() {
    "$build_tools/aapt" dump badging "$1" |
        sed -n "s/^package: name='com\.fold8\.secondsclock' versionCode='\([1-9][0-9]*\)' .*/\1/p"
}

version="$(apk_version "$debug_apk")"
release_version="$(apk_version "$release_apk")"
[[ -n "$version" && "$version" == "$release_version" ]] || {
    printf 'The debug and release APKs must share the Fold8 Control Lab package and version.\n' >&2
    exit 1
}
python3 "$project_dir/tools/verify_apk.py" "$debug_apk" >&2
"$build_tools/apksigner" verify --verbose "$debug_apk" >&2

output="$1"
mkdir -p -- "$output"
stem="Fold8-Control-Lab-v$version"
cp -- "$debug_apk" "$output/$stem.apk"
cp -- "$release_apk" "$output/$stem-unsigned.apk"
bash "$project_dir/tools/package-sign-helper.sh" "$output/$stem.apk" \
    "$build_tools/lib/apksigner.jar" "$output/sign-v$version-with-phone-key.sh" "$version" >&2
cp -- "$project_dir/tools/prepare-update-from-archives.sh" "$output/"
(
    cd -- "$output"
    sha256sum "$stem.apk" "$stem-unsigned.apk" > SHA256SUMS
)
printf '%s\n' "$version"
