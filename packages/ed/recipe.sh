PKG_NAME=ed
PKG_VERSION=1.22
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/ed/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=ed
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/ed/ed-1.22.tar.lz
PKG_SOURCE_SHA256=7eb22c30a99dcdb50a8630ef7ff3e4642491ac4f8cd1aa9f3182264df4f4ad08

stage() {
    archive="$WORK/ed.tar.lz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/ed-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -I lzip -xf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android CC="$CC" LDFLAGS="-Wl,-z,max-page-size=16384"
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man" "$STAGE/share/info" "$STAGE/share/doc"
    "$STRIP" "$STAGE/bin/ed"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
