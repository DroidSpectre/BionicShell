PKG_NAME=diffutils
PKG_VERSION=3.12
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/diffutils/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=diffutils
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/diffutils/diffutils-3.12.tar.xz
PKG_SOURCE_SHA256=7c8b7f9fc8609141fdea9cece85249d308624391ff61dedaf528fcb337727dfd

stage() {
    archive="$WORK/diffutils.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/diffutils-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # The gnulib strcasecmp run-test has no cross guess; preset it
    # (bionic works). No -std override: clang 14 gnu2x breaks gnulib
    # __nodiscard__ headers; default std configured fine before this.
    gl_cv_func_strcasecmp_works=yes ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/info" "$STAGE/share/doc"
    for b in diff cmp diff3 sdiff; do
        [ -f "$STAGE/bin/$b" ] && "$STRIP" "$STAGE/bin/$b"
    done
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
