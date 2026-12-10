PKG_NAME=curl
PKG_VERSION=8.23.0
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=curl
PKG_LICENSE_FILE=share/licenses/curl/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libssl.so.3 libcrypto.so.3 libz.so.1 libdl.so libc.so"
PKG_DEPENDS="openssl zlib ca-certificates"
PKG_PROVIDES=curl
PKG_CONFLICTS=
PKG_SOURCE_URL=https://curl.se/download/curl-8.23.0.tar.gz
PKG_SOURCE_SHA256=e3de77cfa6367083c776a26647fc9f633b538c06c3baa73d931a252ac8f72b49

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
    archive="$WORK/curl.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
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
    cp -a "$deps/openssl-dev/root/include/." "$deps/openssl/root/include/"
    source_dir="$WORK/curl-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/openssl/root/include -I$deps/zlib/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/openssl/root/lib -L$deps/zlib/root/lib -Wl,-rpath-link,$deps/openssl/root/lib -Wl,-rpath-link,$deps/zlib/root/lib $LDFLAGS"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-openssl="$deps/openssl/root" --with-zlib="$deps/zlib/root" \
        --disable-shared --disable-ldap --disable-ldaps --disable-rtsp \
        --disable-dict --disable-telnet --disable-tftp --disable-pop3 \
        --disable-imap --disable-smtp --disable-gopher --disable-mqtt \
        --disable-manual --disable-docs --without-libpsl --without-libidn2 \
        --without-nghttp2 --without-nghttp3 --without-brotli --without-zstd \
        --without-libssh2 --without-libssh --without-quiche
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/include" "$STAGE/lib" "$STAGE/share/man" "$STAGE/bin/curl-config"
    "$STRIP" "$STAGE/bin/curl"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
