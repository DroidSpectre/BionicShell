PKG_NAME=dash
PKG_VERSION=0.5.12
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=BSD-3-Clause
PKG_LICENSE_FILE=share/licenses/dash/COPYING
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libdl.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=dash
PKG_CONFLICTS=
PKG_SOURCE_URL=https://git.kernel.org/pub/scm/utils/dash/dash.git/snapshot/dash-0.5.12.tar.gz
PKG_SOURCE_SHA256=0d632f6b945058d84809cac7805326775bd60cb4a316907d0bd4228ff7107154

stage() {
    archive="$WORK/dash.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/dash-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    # bionic has wait4 only (no wait3); waitproc waits on any child.
    sed -i 's/wait3(status, flags, NULL)/wait4(-1, status, flags, NULL)/' src/jobs.c
    ./autogen.sh
    ./configure --prefix="$STAGE" --host=aarch64-linux-android --disable-nls
    make -j"${JOBS:-2}"
    make install
    rm -rf "$STAGE/share/man"
    "$STRIP" "$STAGE/bin/dash"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/COPYING"
}
