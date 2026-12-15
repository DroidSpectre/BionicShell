PKG_NAME=bzip2
PKG_VERSION=1.0.8
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE="bzip2-1.0.6"
PKG_LICENSE_FILE=share/licenses/bzip2/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libbz2.so.1.0 libc.so"
PKG_DEPENDS=
PKG_PROVIDES=bzip2
PKG_CONFLICTS=
PKG_SOURCE_URL=https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz
PKG_SOURCE_SHA256=ab5a03176ee106d3f0fa90e381da478ddae405918153cca248e682cd0c4a2269

stage() {
    archive="$WORK/bzip2.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/bzip2-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    mkdir -p "$STAGE/bin" "$STAGE/lib" "$STAGE/include"
    $CC $CFLAGS -fPIC -c blocksort.c huffman.c crctable.c randtable.c compress.c decompress.c bzlib.c
    $CC -shared -Wl,-soname,libbz2.so.1.0 -o "$STAGE/lib/libbz2.so.1.0" blocksort.o huffman.o crctable.o randtable.o compress.o decompress.o bzlib.o $LDFLAGS
    ln -s libbz2.so.1.0 "$STAGE/lib/libbz2.so.1"
    ln -s libbz2.so.1.0 "$STAGE/lib/libbz2.so"
    cp bzlib.h "$STAGE/include/"
    $CC $CFLAGS -o "$STAGE/bin/bzip2" bzip2.c -L"$STAGE/lib" -lbz2 $LDFLAGS -Wl,-rpath,'$ORIGIN/../lib'
    $CC $CFLAGS -o "$STAGE/bin/bzip2recover" bzip2recover.c $LDFLAGS
    ln -s bzip2 "$STAGE/bin/bunzip2"
    ln -s bzip2 "$STAGE/bin/bzcat"
    "$STRIP" "$STAGE/bin/bzip2" "$STAGE/bin/bzip2recover" "$STAGE/lib/libbz2.so.1.0"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
