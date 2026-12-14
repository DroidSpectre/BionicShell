PKG_NAME=less
PKG_VERSION=710
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=BSD-3-Clause-or-GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/less/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libncursesw.so.6 libdl.so libc.so"
PKG_DEPENDS=ncurses
PKG_PROVIDES=less
PKG_CONFLICTS=
PKG_SOURCE_URL=https://www.greenwoodsoftware.com/less/less-710.tar.gz
PKG_SOURCE_SHA256=d1008fb78dcae1323ddab664bcb352a61f022b1b131bd8018548e021d975ec7a

extract_package() {
    package="$1"
    destination="$2"
    rm -rf "$destination"
    mkdir -p "$destination"
    tar --zstd -xf "$package" -C "$destination"
    mkdir -p "$destination/root"
    tar --zstd -xf "$destination/payload.tar.zst" -C "$destination/root"
}

stage() {
    archive="$WORK/less.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    deps="$WORK/deps"
    ncurses_pkg=$(find "$REPO/pool/ncurses" -name 'ncurses-*.bpkg' | sort | head -1)
    [ -n "$ncurses_pkg" ]
    extract_package "$ncurses_pkg" "$deps/ncurses"
    source_dir="$WORK/less-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw $CPPFLAGS"
    export LDFLAGS="-L$deps/ncurses/root/lib -Wl,-rpath-link,$deps/ncurses/root/lib $LDFLAGS"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-curses
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man"
    "$STRIP" "$STAGE/bin/less"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
