PKG_NAME=openssl-dev
PKG_VERSION=3.5.9
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=Apache-2.0
PKG_LICENSE_FILE=share/licenses/openssl-dev/LICENSE.txt
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED=
PKG_DEPENDS=openssl
PKG_PROVIDES=openssl-dev
PKG_CONFLICTS=
PKG_SOURCE_URL=https://www.openssl.org/source/openssl-3.5.9.tar.gz
PKG_SOURCE_SHA256=603f5602e2eef00d77fbd429d34dcd5822bb301757a1bc9cdb24c670f1eb859a

stage() {
    archive="$WORK/openssl.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/openssl-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # Configure only (generates configuration.h etc.); no compile.
    ./Configure linux-aarch64 shared no-tests no-docs no-asm \
        --prefix="$STAGE" --openssldir="$STAGE/etc/ssl" \
        CC=clang \
        CFLAGS="--target=aarch64-linux-android26 --sysroot=$SYSROOT $CFLAGS" \
        LDFLAGS="--target=aarch64-linux-android26 --sysroot=$SYSROOT -fuse-ld=lld -rtlib=compiler-rt $LDFLAGS" \
        AR="$AR" RANLIB="$RANLIB" >/dev/null
    make build_generated >/dev/null 2>&1 || make generate >/dev/null 2>&1 || true
    mkdir -p "$STAGE/include" "$STAGE/share/licenses/$PKG_NAME"
    cp -a include/. "$STAGE/include/"
    cp LICENSE.txt "$STAGE/share/licenses/$PKG_NAME/LICENSE.txt"
}
