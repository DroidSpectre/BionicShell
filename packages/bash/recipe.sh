PKG_NAME=bash
PKG_VERSION=5.3
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_LICENSE_FILE=share/licenses/bash/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES="bash sh"
PKG_CONFLICTS=
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/bash/bash-5.3.tar.gz
PKG_SOURCE_SHA256=0d5cd86965f869a26cf64f4b71be7b96f90a3ba8b3d74e27e8e9d9d5550f31ba

stage() {
    archive="$WORK/bash.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/bash-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --without-bash-malloc --disable-nls
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/lib/bash"
    "$STRIP" "$STAGE/bin/bash"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
