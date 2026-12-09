#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
# Sets build_dir (absolute, because merging runs from inside it) and idf_args.
source scripts/board.sh
cargo test --locked --features firmware
cargo fmt --check
cargo clippy --locked --all-targets --features firmware -- -D warnings
# Selecting the target through CMake also initializes a fresh sdkconfig, without
# set-target's implicit fullclean (which rejects a Cargo-only build directory).
idf.py "${idf_args[@]}" build
mkdir -p dist
dist_dir="$PWD/dist"
(
  cd "$build_dir"
  esptool --chip esp32c5 merge-bin --format raw -o "$dist_dir/cits-to-go-firmware-rs$suffix.bin" @flash_args
)
sha256sum "dist/cits-to-go-firmware-rs$suffix.bin" > "dist/SHA256SUMS$suffix"
