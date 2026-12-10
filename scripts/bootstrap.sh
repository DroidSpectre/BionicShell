#!/system/bin/sh
set -eu

PRIVATE_REPO="$HOME/usr/etc/bpm/repo"
if [ -d "$PRIVATE_REPO/stable/arm64-v8a/bionic" ]; then
  REPO="$PRIVATE_REPO"
else
  REPO="/sdcard/Download/BionicShell_File_Cabinet/repo"
fi
REPO="${BPM_REPO:-$REPO}"
PREFIX="${BPM_PREFIX:-$HOME/usr}"
WORK="${BPM_BOOTSTRAP_WORK:-$HOME/tmp/bpm-bootstrap}"

PACKAGES="
ca-certificates:2026-11-05-r1:367b5e2ff5b078be44a04eb1c5f6e7bf8730f82db61307eb7c07fdf8b7edb56b:pool/ca-certificates/ca-certificates-2026-11-05-r1-arm64-v8a-bionic.bpkg
zlib:1.3.1-r1:5b1b96ea2d5e1978a730ee2bb003ef9b1b70815a2c5ad1fd0b2733c2e6dc4468:pool/zlib/zlib-1.3.1-r1-arm64-v8a-bionic.bpkg
openssl:3.5.9-r1:859f0fbba0915b07370b143f132d02d70c8be4f659823af2f3415b64c687f2aa:pool/openssl/openssl-3.5.9-r1-arm64-v8a-bionic.bpkg
curl:8.23.0-r1:b13cf538efd860e1e373bb020687d9de9f3bd1465f918069849ca977219875e1:pool/curl/curl-8.23.0-r1-arm64-v8a-bionic.bpkg
jq:1.8.2-r1:fca0e6a2d68c04e4199da51187b4feb57186e6fce0d93b72691ba545b2826743:pool/jq/jq-1.8.2-r1-arm64-v8a-bionic.bpkg
bash:5.3-r1:88202e1d2cdc582d1d9ac64a4927be81312b21987f94caafe9bed8f02432a06a:pool/bash/bash-5.3-r1-arm64-v8a-bionic.bpkg
libarchive:3.8.11-r1:2abee66985f33421814c07764fbd1f3d1e0e5edaf5145acf861b9de9c5848d0b:pool/libarchive/libarchive-3.8.11-r1-arm64-v8a-bionic.bpkg
toybox:0.8.15-r1:73481519cc1f84a2f368a692190f02a1292179303d8da6e41892900b98263344:pool/toybox/toybox-0.8.15-r1-arm64-v8a-bionic.bpkg
bpm:0.1.0-r4:bf16fd18d99c8d5021b00b3b85844e2b55d848e8624232818161300ec9f74736:pool/bpm/bpm-0.1.0-r4-arm64-v8a-bionic.bpkg
"

die() { echo "bootstrap: $*" >&2; exit 1; }
log() { echo "bootstrap: $*"; }

tar_extract() {
  if tar --help 2>&1 | grep -q '^[[:space:]]*--zstd'; then
    tar --zstd -xf "$1" -C "$2"
  else
    tar -Zxf "$1" -C "$2"
  fi
}

install_one() {
  name="$1"
  version="$2"
  expected="$3"
  file="$4"
  source="$REPO/$file"
  [ -f "$source" ] || die "missing package: $source"
  echo "$expected  $source" | sha256sum -c - > /dev/null || die "sha256 mismatch: $name"

  package_dir="$WORK/$name-$version"
  payload_dir="$package_dir/payload"
  root_dir="$package_dir/root"
  rm -rf "$package_dir"
  mkdir -p "$package_dir" "$payload_dir" "$root_dir"
  tar_extract "$source" "$package_dir"
  [ -f "$package_dir/manifest.json" ] || die "missing manifest: $name"
  [ -f "$package_dir/payload.tar.zst" ] || die "missing payload: $name"
  tar_extract "$package_dir/payload.tar.zst" "$payload_dir"

  manifest_sha=$(sed -n 's/.*"sha256"[[:space:]]*:[[:space:]]*"\([0-9a-f]*\)".*/\1/p' \
    "$package_dir/manifest.json" | head -n 1)
  [ -n "$manifest_sha" ] || die "manifest sha256 missing: $name"
  payload_sha=$(sha256sum "$package_dir/payload.tar.zst" | awk '{print $1}')
  [ "$payload_sha" = "$manifest_sha" ] || die "payload sha256 mismatch: $name"

  cp -a "$payload_dir/." "$PREFIX/"
  log "installed $name $version"
}

mkdir -p "$PREFIX/bin" "$PREFIX/lib" "$PREFIX/etc/bpm" "$WORK"
native_dir=""
if [ -n "${BIONICSHELL_NATIVE:-}" ] && [ -x "$BIONICSHELL_NATIVE/liblauncher.so" ]; then
  native_dir="$BIONICSHELL_NATIVE"
elif [ -f "$PREFIX/etc/bpm/native-dir" ]; then
  IFS= read -r native_dir < "$PREFIX/etc/bpm/native-dir" || true
  if [ -z "$native_dir" ] || [ ! -x "$native_dir/liblauncher.so" ]; then
    native_dir=""
  fi
fi
if [ -n "$native_dir" ]; then
  printf '%s\n' "$native_dir" > "$PREFIX/etc/bpm/native-dir"
  if [ -f "$native_dir/libzstd.so" ]; then
    rm -f "$PREFIX/bin/zstd"
    ln -s "$native_dir/libzstd.so" "$PREFIX/bin/zstd"
  fi
fi
printf '%s\n' "$PACKAGES" | while IFS=: read -r name version expected file; do
  [ -n "$name" ] || continue
  install_one "$name" "$version" "$expected" "$file"
done
log "bootstrap complete"
