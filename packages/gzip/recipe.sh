PKG_NAME=gzip
PKG_VERSION=1.14
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/gzip/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=gzip
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/gzip/gzip-1.14.tar.xz
PKG_SOURCE_SHA256=01a7b881bd220bfdf615f97b8718f80bdfd3f6add385b993dcf6efd14e8c0ac6

stage() {
    archive="$WORK/gzip.tar.xz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/gzip-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls
    make -j"${JOBS:-2}"
    make install
    # gzip install creates .l2s.* staging-linked gunzip/uncompress on
    # this FS (absolute targets); bpkg requires relative in-package
    # links. Normalize both names to plain files/symlinks to gzip.
    cp -- "$STAGE/bin/gunzip" "$STAGE/bin/.gunzip.tmp" 2>/dev/null || true
    rm -f "$STAGE/bin/gunzip" "$STAGE/bin/uncompress"
    if [ -f "$STAGE/bin/.gunzip.tmp" ]; then
        mv "$STAGE/bin/.gunzip.tmp" "$STAGE/bin/gunzip"
    else
        cp -- "$STAGE/bin/gzip" "$STAGE/bin/gunzip"
    fi
    ln -s gzip "$STAGE/bin/uncompress"
    for f in "$STAGE/bin/".l2s.*; do
        [ -e "$f" ] || [ -L "$f" ] || continue
        rm -f "$f"
    done
    rm -rf "$STAGE/share/man" "$STAGE/share/info"
    "$STRIP" "$STAGE/bin/gzip"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
