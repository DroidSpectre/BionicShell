PKG_NAME=bpm
PKG_VERSION=0.1.0
PKG_REVISION=4
PKG_ABI=bionic
PKG_LICENSE=MIT
PKG_LICENSE_FILE=share/licenses/bpm/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED=
PKG_DEPENDS="bash jq curl openssl ca-certificates"
PKG_PROVIDES=bpm
PKG_CONFLICTS=
PKG_SOURCE_URL=
PKG_SOURCE_SHA256=

stage() {
    mkdir -p "$STAGE/bin" "$STAGE/lib/bpm" "$STAGE/etc/bpm" \
        "$STAGE/share/licenses/bpm"
    cp "$RECIPE_DIR/../../scripts/bpm.sh" "$STAGE/lib/bpm/bpm.sh"
    chmod 0755 "$STAGE/lib/bpm/bpm.sh"
    cat > "$STAGE/bin/bpm" <<'EOF'
#!/system/bin/sh
native="${BIONICSHELL_NATIVE:-}"
if [ -z "$native" ] || [ ! -x "$native/liblauncher.so" ]; then
  if [ -f "$PREFIX/etc/bpm/native-dir" ]; then
    native=$(/system/bin/head -n 1 "$PREFIX/etc/bpm/native-dir")
  fi
fi
if [ -z "$native" ] || [ ! -x "$native/liblauncher.so" ]; then
  echo "bpm: native launcher not found" >&2
  exit 127
fi
BIONICSHELL_NATIVE="$native"
export BIONICSHELL_NATIVE
exec "$native/liblauncher.so" bionic "$PREFIX/bin/bash" "$PREFIX/lib/bpm/bpm.sh" "$@"
EOF
    chmod 0755 "$STAGE/bin/bpm"
    cp "$RECIPE_DIR/../../app/src/main/assets/repo/bionicshell-2026.pub.pem" \
        "$STAGE/etc/bpm/public.pem"
    cp "$RECIPE_DIR/LICENSE" "$STAGE/share/licenses/bpm/LICENSE"
}
