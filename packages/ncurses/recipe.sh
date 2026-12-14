PKG_NAME=ncurses
PKG_VERSION=6.6
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=MIT
PKG_LICENSE_FILE=share/licenses/ncurses/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=ncurses
PKG_CONFLICTS=
PKG_SOURCE_URL=https://invisible-mirror.net/archives/ncurses/ncurses-6.6.tar.gz
PKG_SOURCE_SHA256=355b4cbbed880b0381a04c46617b7656e362585d52e9cf84a67e2009b749ff11

stage() {
    archive="$WORK/ncurses.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/ncurses-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-shared --enable-widec --without-tests --enable-pc-files --with-pkg-config-libdir="$STAGE/lib/pkgconfig" \
        --without-cxx --without-ada --without-manpages \
        --with-terminfo-dirs="$STAGE/share/terminfo:/etc/terminfo:/usr/share/terminfo" \
        --disable-root-environ --disable-root-access
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/doc"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} + 2>/dev/null || true
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
