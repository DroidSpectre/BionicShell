PKG_NAME=findutils
PKG_VERSION=4.10.0
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/findutils/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=findutils
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/findutils/findutils-4.10.0.tar.xz
PKG_SOURCE_SHA256=1387e0b67ff247d2abde998f90dfbf70c1491391a59ddfecb8ae698789f0a4f5

stage() {
    archive="$WORK/findutils.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/findutils-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # Compat (2026-12-18): bionic declares timezone_t (header-present)
    # but tzalloc/tzfree/mktime_z/localtime_rz only __INTRODUCED_IN(35)
    # (absent at API 26 link). Keep HAVE_TIMEZONE_T=1 (typedef matches
    # bionic) and force gnulib to compile its portable time_rz.c
    # implementations by uncommenting the conditional append/object
    # lines in the generated Makefile (exact pin: findutils 4.10.0).
    ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls \
        --disable-year2038
    sed -i 's|^#am__append_102 =|am__append_102 =|' gl/lib/Makefile
    sed -i 's|^#am__objects_102 =|am__objects_102 =|' gl/lib/Makefile
    sed -i 's|^#\tlibgnulib_a-time_rz\.$(OBJEXT)|\tlibgnulib_a-time_rz.$(OBJEXT)|' gl/lib/Makefile
    # time_rz.c dereferences timezone_t as gnulib's struct tm_zone*;
    # bionic's timezone_t is opaque. Cast-patch the dereferences
    # (exact pin 4.10.0; verified single-TU compile 2026-12-18).
    patch -p1 < "$RECIPE_DIR/time_rz-bionic.patch"
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/info" "$STAGE/share/doc"
    for b in find xargs; do "$STRIP" "$STAGE/bin/$b"; done
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
