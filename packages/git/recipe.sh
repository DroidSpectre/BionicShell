PKG_NAME=git
PKG_VERSION=2.56.1
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-2.0-only
PKG_LICENSE_FILE=share/licenses/git/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libssl.so.3 libcrypto.so.3 libz.so.1 libdl.so libc.so"
PKG_DEPENDS="openssl zlib ca-certificates"
PKG_PROVIDES=git
PKG_CONFLICTS=
PKG_SOURCE_URL=https://mirrors.edge.kernel.org/pub/software/scm/git/git-2.56.1.tar.xz
PKG_SOURCE_SHA256=f0b0bf89264b9bd2e1c640363e7529643989da76281600473c50745cd34a607f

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
    archive="$WORK/git.tar.xz"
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
    cp -a "$deps/openssl-dev/root/include/." "$deps/openssl/root/include/"
    source_dir="$WORK/git-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xJf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/openssl/root/include -I$deps/zlib/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/openssl/root/lib -L$deps/zlib/root/lib -Wl,-rpath-link,$deps/openssl/root/lib -Wl,-rpath-link,$deps/zlib/root/lib $LDFLAGS"
    # NO_ICONV/CSPRNG: bionic iconv/getrandom require API 28; min_api is 26.
    # CSPRNG_METHOD=openssl uses RAND_bytes (already linked) instead of getrandom.
    # NO_PTHREADS: bionic has no pthread_setcancelstate/PTHREAD_CANCEL_* (run-command.c atfork).
    # NO_RUST: git 2.56 Rust core is optional (Makefile NO_RUST); avoids host cargo.
    # Cross-compile cache: fopen(".") succeeds on this libc (run-test cannot execute when cross-compiling).
    ac_cv_fread_reads_directories=yes ac_cv_snprintf_returns_bogus=no \
    ac_cv_c_stack_direction=-1 ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --with-openssl="$deps/openssl/root" --with-zlib="$deps/zlib/root" \
        --without-curl --without-expat --without-iconv \
        --without-tcltk --without-python
    make -j"${JOBS:-2}" NO_CURL=1 NO_EXPAT=1 NO_GETTEXT=1 NO_TCLTK=1 NO_RUST=1 NO_ICONV=1 NO_PTHREADS=1 CSPRNG_METHOD=openssl PERL_PATH=/usr/bin/perl CC="$CC" LDFLAGS="-L$deps/zlib/root/lib -L$deps/openssl/root/lib -Wl,-z,max-page-size=16384"
    make install INSTALL_SYMLINKS=1 NO_CURL=1 NO_EXPAT=1 NO_GETTEXT=1 NO_TCLTK=1 NO_RUST=1 NO_ICONV=1 NO_PTHREADS=1 CSPRNG_METHOD=openssl PERL_PATH=/usr/bin/perl CC="$CC" LDFLAGS="-L$deps/zlib/root/lib -L$deps/openssl/root/lib -Wl,-z,max-page-size=16384"
    rm -rf "$STAGE/share/doc" "$STAGE/share/man" "$STAGE/libexec/git-core/templates/hooks"
    "$STRIP" "$STAGE/bin/git"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
