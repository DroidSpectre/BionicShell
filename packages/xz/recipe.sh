PKG_NAME=xz
PKG_VERSION=5.8.1
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE="GPL-2.0-or-later OR LGPL-2.1-or-later"
PKG_LICENSE_FILE=share/licenses/xz/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="liblzma.so.5 libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=xz
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/tukaani-project/xz/releases/download/v5.8.1/xz-5.8.1.tar.xz
PKG_SOURCE_SHA256=0b54f79df85912504de0b14aec7971e3f964491af1812d83447005807513cd9e

stage() {
    archive="$WORK/xz.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/xz-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    SKIP_WERROR_CHECK=yes ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls --disable-doc
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/doc" "$STAGE/share/info"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} + 2>/dev/null || true
    "$STRIP" "$STAGE/bin/xz" "$STAGE/bin/xzdec" 2>/dev/null || true
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
