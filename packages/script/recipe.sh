PKG_NAME=script
PKG_VERSION=2.40.4
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-2.0-or-later
PKG_LICENSE_FILE=share/licenses/script/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=script
PKG_CONFLICTS=
PKG_SOURCE_URL=https://mirrors.edge.kernel.org/pub/linux/utils/util-linux/v2.40/util-linux-2.40.4.tar.xz
PKG_SOURCE_SHA256=5c1daf733b04e9859afdc3bd87cc481180ee0f88b5c0946b16fdec931975fb79

stage() {
    archive="$WORK/util-linux.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/util-linux-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # Build ONLY term-utils/script (+ its libcommon deps) via the
    # full util-linux configure with all other programs disabled.
    # Bionic HAS openpty (pty.h, API 23+) but cross configure cannot
    # probe it (runs no test binaries); seed the check like tmux.
    # Bionic libs have no libutil.so (openpty is in libc, API 23+):
    # drop -lutil from the script link line.
    sed -i 's/ -lutil//g' term-utils/Makemodule.am
    ac_cv_lib_util_openpty=yes LIBS="" ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --disable-all-programs --enable-scriptutils \
        --disable-nls --disable-wall --disable-login \
        --without-python --without-systemd --without-udev \
        --disable-libmount --disable-libsmartcols \
       
    make -j"${JOBS:-2}" script
    mkdir -p "$STAGE/bin"
    install -m 755 script "$STAGE/bin/script"
    rm -rf "$STAGE/share/man" "$STAGE/share/locale"
    "$STRIP" "$STAGE/bin/script"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
