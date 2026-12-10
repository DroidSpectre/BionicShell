PKG_NAME=zlib
PKG_VERSION=1.3.1
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=Zlib
PKG_LICENSE_FILE=share/licenses/zlib/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED=libc.so
PKG_DEPENDS=
PKG_PROVIDES=zlib
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/madler/zlib/archive/refs/tags/v1.3.1.tar.gz
PKG_SOURCE_SHA256=17e88863f3600672ab49182f217281b6fc4d3c762bde361935e436a95214d05c

stage() {
    archive="$WORK/zlib.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/zlib-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    CC="$CC" CFLAGS="$CFLAGS" LDFLAGS="$LDFLAGS" ./configure --prefix="$STAGE"
    make -j"${JOBS:-2}"
    make install
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} +
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
