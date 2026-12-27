PKG_NAME=make
PKG_VERSION=4.4.1
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/make/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=make
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/make/make-4.4.1.tar.gz
PKG_SOURCE_SHA256=dd16fb1d67bfab79a72f5e8390735c49e3e8e70b4945a15ab1f81ddb78658fb3

stage() {
    archive="$WORK/make.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/make-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/doc" "$STAGE/share/info" "$STAGE/share/locale"
    "$STRIP" "$STAGE/bin/gmake" "$STAGE/bin/make" 2>/dev/null || true
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
