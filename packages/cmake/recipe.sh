PKG_NAME=cmake
PKG_VERSION=3.31.6
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=BSD-3-Clause
PKG_LICENSE_FILE=share/licenses/cmake/Copyright.txt
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so libm.so libz.so.1 libssl.so.3 libcrypto.so.3 libarchive.so libbz2.so.1.0 liblzma.so.5 libzstd.so.1 libncursesw.so.6 libc++_shared.so"
PKG_DEPENDS="zlib openssl ncurses libarchive bzip2 xz zstd"
PKG_PROVIDES=cmake
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/Kitware/CMake/releases/download/v3.31.6/cmake-3.31.6.tar.gz
PKG_SOURCE_SHA256=653427f0f5014750aafff22727fb2aa60c6c732ca91808cfb78ce22ddd9e55f0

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
    archive="$WORK/cmake.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 300 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    deps="$WORK/deps"
    openssl_pkg=$(find "$REPO/pool/openssl" -name 'openssl-*.bpkg' | sort | head -1)
    openssl_dev_pkg=$(find "$REPO/pool/openssl-dev" -name 'openssl-dev-*.bpkg' | sort | head -1)
    zlib_pkg=$(find "$REPO/pool/zlib" -name 'zlib-*.bpkg' | sort | head -1)
    ncurses_pkg=$(find "$REPO/pool/ncurses" -name 'ncurses-*.bpkg' | sort | head -1)
    libarchive_pkg=$(find "$REPO/pool/libarchive" -name 'libarchive-*.bpkg' | sort | head -1)
    bzip2_pkg=$(find "$REPO/pool/bzip2" -name 'bzip2-*.bpkg' | sort | head -1)
    xz_pkg=$(find "$REPO/pool/xz" -name 'xz-*.bpkg' | sort | head -1)
    zstd_pkg=$(find "$REPO/pool/zstd" -name 'zstd-*.bpkg' | sort | head -1)
    [ -n "$openssl_pkg" ] && [ -n "$openssl_dev_pkg" ] && [ -n "$zlib_pkg" ] && [ -n "$ncurses_pkg" ]
    [ -n "$libarchive_pkg" ] && [ -n "$bzip2_pkg" ] && [ -n "$xz_pkg" ] && [ -n "$zstd_pkg" ]
    extract_package "$openssl_pkg" "$deps/openssl"
    extract_package "$openssl_dev_pkg" "$deps/openssl-dev"
    extract_package "$zlib_pkg" "$deps/zlib"
    extract_package "$ncurses_pkg" "$deps/ncurses"
    extract_package "$libarchive_pkg" "$deps/libarchive"
    extract_package "$bzip2_pkg" "$deps/bzip2"
    extract_package "$xz_pkg" "$deps/xz"
    extract_package "$zstd_pkg" "$deps/zstd"
    cp -a "$deps/openssl-dev/root/include/." "$deps/openssl/root/include/"
    source_dir="$WORK/cmake-pristine-data"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # Single-stage cross build with SYSTEM cmake (host tool).
    # Bootstrap-stage cmake (3.31, limited binary) + native rebuild
    # proved fragile and unnecessary: system cmake 3.25 configured,
    # built (100%) and linked this tree in manual proof 2026-12-26.
    command -v cmake >/dev/null 2>&1 || { echo "cmake recipe requires host cmake in PATH" >&2; exit 1; }
    HOST_CMAKE="$(command -v cmake)"
    # Host clang 14 + NDK r28 libc++ headers skew (needs Clang>=16):
    # prefer clang++-19 when present (verified: iostream compiles).
    if command -v clang++-19 >/dev/null 2>&1; then
        CXX19="$(command -v clang++-19) --target=aarch64-linux-android26 --sysroot=$SYSROOT -fuse-ld=lld -rtlib=compiler-rt"
        export CXX="$CXX19"
    else
        export CXX="${CXX:-$CC}"
    fi
    export CPPFLAGS="-I$deps/openssl/root/include -I$deps/zlib/root/include -I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw -I$deps/libarchive/root/include -I$deps/bzip2/root/include -I$deps/xz/root/include -I$deps/zstd/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/openssl/root/lib -L$deps/zlib/root/lib -L$deps/ncurses/root/lib -L$deps/libarchive/root/lib -L$deps/bzip2/root/lib -L$deps/xz/root/lib -L$deps/zstd/root/lib -Wl,-rpath-link,$deps/openssl/root/lib -Wl,-rpath-link,$deps/zlib/root/lib -Wl,-rpath-link,$deps/ncurses/root/lib -Wl,-rpath-link,$deps/libarchive/root/lib -Wl,-rpath-link,$deps/bzip2/root/lib -Wl,-rpath-link,$deps/xz/root/lib -Wl,-rpath-link,$deps/zstd/root/lib -lc++abi -L$SYSROOT/../lib/clang/19/lib/linux/aarch64 -lunwind $LDFLAGS"
    for _patch in "$RECIPE_DIR/patches/cmlibuv-pthread-fixes.patch" \
                  "$RECIPE_DIR/patches/cmlibuv-process-affinity.patch" \
                  "$RECIPE_DIR/patches/cmaffinity-android.patch" \
                  "$RECIPE_DIR/patches/cmcurl-socket.patch"; do
        patch -p1 < "$_patch"
    done
    CCBIN="$(command -v clang)"
    CXXBIN="$(command -v clang++-19 || command -v clang++)"
    rm -rf build-android
    "$HOST_CMAKE" -S . -B build-android -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_VERSION=1 \
        -DCMAKE_ANDROID_ARCH_ABI=arm64-v8a -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
        -DCMAKE_C_COMPILER="$CCBIN" -DCMAKE_CXX_COMPILER="$CXXBIN" \
        -DCMAKE_C_COMPILER_TARGET=aarch64-linux-android26 -DCMAKE_CXX_COMPILER_TARGET=aarch64-linux-android26 \
        -DCMAKE_SYSROOT="$SYSROOT" \
        -DCMAKE_C_FLAGS="-D_GNU_SOURCE --target=aarch64-linux-android26 --sysroot=$SYSROOT -fuse-ld=lld -rtlib=compiler-rt -I$deps/openssl/root/include -I$deps/zlib/root/include -I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw -I$deps/libarchive/root/include -I$deps/bzip2/root/include -I$deps/xz/root/include -I$deps/zstd/root/include" \
        -DCMAKE_CXX_FLAGS="-D_GNU_SOURCE --target=aarch64-linux-android26 --sysroot=$SYSROOT -fuse-ld=lld -rtlib=compiler-rt -I$deps/openssl/root/include -I$deps/zlib/root/include -I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw -I$deps/libarchive/root/include -I$deps/bzip2/root/include -I$deps/xz/root/include -I$deps/zstd/root/include" \
        -DCMAKE_EXE_LINKER_FLAGS="-lc++abi -L$SYSROOT/../lib/clang/19/lib/linux/aarch64 -lunwind -L$deps/openssl/root/lib -L$deps/zlib/root/lib -L$deps/ncurses/root/lib -L$deps/libarchive/root/lib -L$deps/bzip2/root/lib -L$deps/xz/root/lib -L$deps/zstd/root/lib -Wl,-z,max-page-size=16384" \
        -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY \
        -DOPENSSL_ROOT_DIR="$deps/openssl/root" -DOPENSSL_INCLUDE_DIR="$deps/openssl/root/include" \
        -DOPENSSL_SSL_LIBRARY="$deps/openssl/root/lib/libssl.so" \
        -DOPENSSL_CRYPTO_LIBRARY="$deps/openssl/root/lib/libcrypto.so" \
        -DCMAKE_FIND_ROOT_PATH="$deps/openssl/root;$deps/zlib/root;$deps/ncurses/root;$deps/libarchive/root;$deps/bzip2/root;$deps/xz/root;$deps/zstd/root" \
        -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=ONLY \
        -DHAVE_LIBSOCKET=OFF \
        -DCMAKE_USE_SYSTEM_LIBRARY_ZLIB=ON -DCMAKE_USE_SYSTEM_LIBRARY_BZIP2=ON -DCMAKE_USE_SYSTEM_LIBRARY_LIBLZMA=ON -DCMAKE_USE_SYSTEM_LIBRARY_ZSTD=ON -DCMAKE_USE_SYSTEM_LIBRARY_LIBARCHIVE=ON \
        -DCMAKE_USE_SYSTEM_ZLIB=ON -DCMAKE_USE_SYSTEM_BZIP2=ON -DCMAKE_USE_SYSTEM_LIBLZMA=ON -DCMAKE_USE_SYSTEM_ZSTD=ON -DCMAKE_USE_SYSTEM_LIBARCHIVE=ON -DCMAKE_USE_OPENSSL=ON \
        -DCMAKE_ZLIB_INCLUDE_DIR="$deps/zlib/root/include" \
        -DCMAKE_ZLIB_LIBRARY="$deps/zlib/root/lib/libz.so" \
        -DBUILD_TESTING=OFF -DCMAKE_INSTALL_PREFIX="$STAGE"
    find build-android -name link.txt -exec sed -i 's| -lrt||g' {} +
    "$HOST_CMAKE" --build build-android --parallel "${JOBS:-2}"
    "$HOST_CMAKE" --install build-android
    rm -rf "$STAGE/share/man" "$STAGE/share/doc/cmake/help" "$STAGE/doc"
    # Ship libc++ runtime alongside (bin/* NEED libc++_shared.so;
    # device resolves via LD_LIBRARY_PATH=$PREFIX/lib). Source: NDK
    # sysroot API-agnostic shared STL (8.9M). License: LLVM/NCSA in
    # sysroot notices; keep with package.
    mkdir -p "$STAGE/lib"
    cp "$SYSROOT/usr/lib/aarch64-linux-android/libc++_shared.so" "$STAGE/lib/libc++_shared.so"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp Copyright.txt "$STAGE/share/licenses/$PKG_NAME/Copyright.txt"
}
