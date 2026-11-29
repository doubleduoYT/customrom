# Shared helpers for the TWRP update-binary scripts. Sourced, not executed.
# TWRP calls update-binary as: update-binary <api> <outfd> <zip path>

OUTFD="$2"
ZIPFILE="$3"
PKG_DIR_NAME="OveruseController"
PKG_NAME="com.doubleduo.overusecontroller"
WORK="/tmp/overuse-controller"

ui_print() {
  echo "ui_print $1" > "/proc/self/fd/$OUTFD"
  echo "ui_print" > "/proc/self/fd/$OUTFD"
}

abort() {
  ui_print "! $1"
  cleanup
  exit 1
}

is_mounted() {
  grep -q " $1 " /proc/mounts
}

MOUNTED_SYSTEM=0
MOUNTED_DATA=0

# Uses TWRP's own fstab, so no device-specific block path is hard-coded.
mount_system() {
  if ! is_mounted /system; then
    mount /system 2>/dev/null || mount -o rw /system 2>/dev/null
    is_mounted /system || abort "Could not mount /system"
    MOUNTED_SYSTEM=1
  fi
  mount -o rw,remount /system 2>/dev/null
  # System-as-root layouts expose the real system dir at /system/system.
  if [ -f /system/system/build.prop ]; then SYS=/system/system; else SYS=/system; fi
  [ -f "$SYS/build.prop" ] || abort "No build.prop under /system"
}

mount_data() {
  if ! is_mounted /data; then
    mount /data 2>/dev/null
    is_mounted /data && MOUNTED_DATA=1
  fi
  is_mounted /data
}

cleanup() {
  rm -rf "$WORK"
  [ "$MOUNTED_DATA" = 1 ] && umount /data 2>/dev/null
  [ "$MOUNTED_SYSTEM" = 1 ] && umount /system 2>/dev/null
}

set_system_file() {
  # $1 path, $2 mode
  chown 0:0 "$1"
  chmod "$2" "$1"
  chcon u:object_r:system_file:s0 "$1" 2>/dev/null
}
