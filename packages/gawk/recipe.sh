PKG_NAME=gawk
PKG_VERSION=5.3.1
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/gawk/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=gawk
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/gawk/gawk-5.3.1.tar.xz
PKG_SOURCE_SHA256=694db764812a6236423d4ff40ceb7b6c4c441301b72ad502bb5c27e00cd56f78

stage() {
    archive="$WORK/gawk.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/gawk-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ax_cv_check_cflags___no_pie=no ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls \
        --disable-profiling
    make -j"${JOBS:-2}"
    make install
    # Same .l2s staging-link artifact as gzip on this FS: materialize
    # gawk from its staging payload, drop staging links, relink awk.
    cp -- "$STAGE/bin/gawk" "$STAGE/bin/.gawk.tmp" 2>/dev/null || true
    if [ -f "$STAGE/bin/.gawk.tmp" ]; then
        rm -f "$STAGE/bin/gawk" "$STAGE/bin/gawk-5.3.1"
        mv "$STAGE/bin/.gawk.tmp" "$STAGE/bin/gawk"
        ln -s gawk "$STAGE/bin/gawk-5.3.1"
    fi
    for f in "$STAGE/bin/".l2s.*; do
        [ -e "$f" ] || [ -L "$f" ] || continue
        rm -f "$f"
    done
    rm -rf "$STAGE/share/man" "$STAGE/share/info" "$STAGE/share/doc"
    "$STRIP" "$STAGE/bin/gawk"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
