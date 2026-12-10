PKG_NAME=libarchive
PKG_VERSION=3.8.11
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=BSD-2-Clause
PKG_LICENSE_FILE=share/licenses/libarchive/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libarchive.so libz.so libdl.so libc.so"
PKG_DEPENDS=zlib
PKG_PROVIDES="tar bsdtar"
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/libarchive/libarchive/releases/download/v3.8.11/libarchive-3.8.11.tar.gz
PKG_SOURCE_SHA256=900fe9fc7237c2b04f090f3c3648de8fe597525771f5035016537ce2d667d12b

stage() {
    archive="$WORK/libarchive.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/libarchive-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$source_dir/contrib/android/include"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --disable-static --enable-bsdtar=shared --disable-bsdcat \
        --disable-bsdcpio --disable-xattr --disable-acl --disable-rpath \
        --without-bz2lib --without-iconv --without-lz4 --without-zstd \
        --without-lzma --without-openssl --without-xml2 --without-expat
    make -j"${JOBS:-2}"
    make install
    rm -f "$STAGE"/lib/*.la
    ln -s bsdtar "$STAGE/bin/tar"
    ln -s bsdunzip "$STAGE/bin/unzip"
    "$STRIP" "$STAGE/bin/bsdtar"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} +
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
