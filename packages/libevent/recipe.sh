PKG_NAME=libevent
PKG_VERSION=2.1.12
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=BSD-3-Clause
PKG_LICENSE_FILE=share/licenses/libevent/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=libevent
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/libevent/libevent/releases/download/release-2.1.12-stable/libevent-2.1.12-stable.tar.gz
PKG_SOURCE_SHA256=92e6de1be9ec176428fd2367677e61ceffc2ee1cb119035037a27d346b0403bb

stage() {
    archive="$WORK/libevent.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/libevent-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --disable-openssl --disable-libevent-regress --disable-samples
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/doc" "$STAGE/share/man"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} + 2>/dev/null || true
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
