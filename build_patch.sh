#!/usr/bin/env bash
# Builds the TWRP flashable zips:
#   overuse-controller-patch.zip      installs the app into /system/priv-app
#   overuse-controller-uninstall.zip  removes it and resets animation scales
set -euo pipefail
cd "$(dirname "$0")"

APK_PATH="${1:-app/build/outputs/apk/release/app-release.apk}"
OUTPUT_ZIP="${2:-overuse-controller-patch.zip}"
UNINSTALL_ZIP="${3:-overuse-controller-uninstall.zip}"
BUILD_DIR="build/patch"
VERSION="$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" app/build.gradle)"
META="META-INF/com/google/android"

if [ ! -f "$APK_PATH" ]; then
  echo "Missing APK: $APK_PATH" >&2
  exit 1
fi

# Inlines twrp/common/functions.sh and the version into an update-binary.
render_binary() {
  python3 - "$1" "$2" "$VERSION" <<'PY'
import sys
src, out, version = sys.argv[1:]
funcs = open("twrp/common/functions.sh").read()
text = open(src).read().replace("__FUNCTIONS__", funcs).replace("__VERSION__", version)
with open(out, "w", newline="\n") as f:
    f.write(text)
PY
  chmod 0755 "$2"
}

rm -rf "$BUILD_DIR" "$OUTPUT_ZIP" "$UNINSTALL_ZIP"

# --- install zip
INST="$BUILD_DIR/install"
mkdir -p "$INST/$META" "$INST/system/priv-app/OveruseController"
cp "$APK_PATH" "$INST/system/priv-app/OveruseController/OveruseController.apk"
render_binary twrp/install/update-binary "$INST/$META/update-binary"
echo "#dummy - update-binary is a shell script" > "$INST/$META/updater-script"
(cd "$INST" && zip -qr "$OLDPWD/$OUTPUT_ZIP" META-INF system)

# --- uninstall zip
UNIN="$BUILD_DIR/uninstall"
mkdir -p "$UNIN/$META"
render_binary twrp/uninstall/update-binary "$UNIN/$META/update-binary"
echo "#dummy - update-binary is a shell script" > "$UNIN/$META/updater-script"
(cd "$UNIN" && zip -qr "$OLDPWD/$UNINSTALL_ZIP" META-INF)

echo "Created: $OUTPUT_ZIP, $UNINSTALL_ZIP (v$VERSION)"
