PKG_NAME=rsync
PKG_VERSION=3.3.0
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/rsync/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libz.so libcrypto.so libssl.so libdl.so libc.so"
PKG_DEPENDS="openssl zlib"
PKG_PROVIDES=rsync
PKG_CONFLICTS=
PKG_SOURCE_URL=https://download.samba.org/pub/rsync/src/rsync-3.3.0.tar.gz
PKG_SOURCE_SHA256=7399e9a6708c32d678a72a63219e96f23be0be2336e50fd1348498d07041df90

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
    archive="$WORK/rsync.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    deps="$WORK/deps"
    openssl_pkg=$(find "$REPO/pool/openssl" -name 'openssl-*.bpkg' | sort | head -1)
    openssl_dev_pkg=$(find "$REPO/pool/openssl-dev" -name 'openssl-dev-*.bpkg' | sort | head -1)
    zlib_pkg=$(find "$REPO/pool/zlib" -name 'zlib-*.bpkg' | sort | head -1)
    [ -n "$openssl_pkg" ] && [ -n "$openssl_dev_pkg" ] && [ -n "$zlib_pkg" ]
    extract_package "$openssl_pkg" "$deps/openssl"
    extract_package "$openssl_dev_pkg" "$deps/openssl-dev"
    extract_package "$zlib_pkg" "$deps/zlib"
    source_dir="$WORK/rsync-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/openssl-dev/root/include -I$deps/zlib/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/openssl/root/lib -L$deps/zlib/root/lib -Wl,-rpath-link,$deps/openssl/root/lib -Wl,-rpath-link,$deps/zlib/root/lib $LDFLAGS"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-included-popt \
        --without-iconv --disable-acl-support --disable-xattr-support \
        --disable-zstd --disable-lz4 --disable-xxhash \
        rsync_cv_HAVE_GETTIMEOFDAY=yes
    make -j"${JOBS:-2}" rsync
    mkdir -p "$STAGE/bin"
    install -m 755 rsync "$STAGE/bin/rsync"
    rm -rf "$STAGE/share/man" "$STAGE/share/locale"
    "$STRIP" "$STAGE/bin/rsync"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
