# Sourced by build.sh and flash.sh. Reads CITS_BOARD (default: xiao-esp32c5) and
# CITS_VARIANT (optional) and sets build_dir and idf_args for idf.py. Every
# build gets its own sdkconfig so profiles never leak into each other.
default_board=xiao-esp32c5
board="${CITS_BOARD:-$default_board}"
variant="${CITS_VARIANT:-}"

list_names() { for f in "$1"/*.defaults; do basename "$f" .defaults; done | paste -sd' ' -; }
if [[ ! "$board" =~ ^[a-z0-9-]+$ || ! -f "boards/$board.defaults" ]]; then
  echo "Unknown CITS_BOARD '$board'. Available: $(list_names boards)" >&2
  exit 2
fi
defaults="sdkconfig.defaults;boards/$board.defaults"
suffix=""
[[ "$board" == "$default_board" ]] || suffix="-$board"
if [[ -n "$variant" ]]; then
  if [[ ! "$variant" =~ ^[a-z0-9-]+$ || ! -f "variants/$variant.defaults" ]]; then
    echo "Unknown CITS_VARIANT '$variant'. Available: $(list_names variants)" >&2
    exit 2
  fi
  defaults="$defaults;variants/$variant.defaults"
  suffix="$suffix+$variant"
fi
build_dir="${CITS_BUILD_DIR:-build$suffix}"
mkdir -p "$build_dir"
build_dir="$(cd "$build_dir" && pwd)"
idf_args=(-B "$build_dir" -D IDF_TARGET=esp32c5 -D "SDKCONFIG=$build_dir/sdkconfig" -D "SDKCONFIG_DEFAULTS=$defaults")
