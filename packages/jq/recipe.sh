PKG_NAME=jq
PKG_VERSION=1.8.2
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=MIT
PKG_LICENSE_FILE=share/licenses/jq/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libjq.so libonig.so libm.so libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=jq
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/jqlang/jq/releases/download/jq-1.8.2/jq-1.8.2.tar.gz
PKG_SOURCE_SHA256=71b8d6e8f5fe81f6c6d0d110e3892251f6ce76ed095abd315e26e6e1193af3af

stage() {
    archive="$WORK/jq.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/jq-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-oniguruma=builtin --disable-maintainer-mode
    make -j"${JOBS:-2}"
    make install
    "$STRIP" "$STAGE/bin/jq"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} +
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
