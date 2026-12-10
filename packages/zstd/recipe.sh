PKG_NAME=zstd
PKG_VERSION=1.5.7
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE="BSD-3-Clause OR GPL-2.0-only"
PKG_LICENSE_FILE=share/licenses/zstd/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libz.so libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=zstd
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/facebook/zstd/archive/refs/tags/v1.5.7.tar.gz
PKG_SOURCE_SHA256=37d7284556b20954e56e1ca85b80226768902e2edabd3b649e9e72c0c9012ee3

stage() {
    archive="$WORK/zstd.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/zstd-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    make -j"${JOBS:-2}" -C lib
    make -j"${JOBS:-2}" -C programs zstd
    make install PREFIX="$STAGE"
    "$STRIP" "$STAGE/bin/zstd"
    find "$STAGE/lib" -type f -name '*.so*' -exec "$STRIP" {} +
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
