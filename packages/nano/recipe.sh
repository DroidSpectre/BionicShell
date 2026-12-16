PKG_NAME=nano
PKG_VERSION=9.3
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/nano/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libncursesw.so.6 libdl.so libc.so"
PKG_DEPENDS=ncurses
PKG_PROVIDES=nano
PKG_CONFLICTS=
PKG_SOURCE_URL=https://mirrors.edge.kernel.org/gnu/nano/nano-9.3.tar.xz
PKG_SOURCE_SHA256=a9affc52c9596ee0682bcdd4ceb3c0b235eb221d83d733dfd9b0dff45897cb0d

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
    archive="$WORK/nano.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    deps="$WORK/deps"
    ncurses_pkg=$(find "$REPO/pool/ncurses" -name 'ncurses-*.bpkg' | sort | head -1)
    [ -n "$ncurses_pkg" ]
    extract_package "$ncurses_pkg" "$deps/ncurses"
    source_dir="$WORK/nano-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw $CPPFLAGS"
    export LDFLAGS="-L$deps/ncurses/root/lib -Wl,-rpath-link,$deps/ncurses/root/lib $LDFLAGS"
    # Cross guess says bionic realpath does not work; gnulib then
    # substitutes its own realpath which calls faccessat(AT_EACCESS)
    # -> seccomp SIGSYS on device at interactive startup. Preset yes.
    gl_cv_func_realpath_works=yes ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --enable-utf8 --disable-nls --disable-speller
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/info" "$STAGE/share/locale"
    "$STRIP" "$STAGE/bin/nano"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
