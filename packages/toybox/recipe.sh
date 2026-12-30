PKG_NAME=toybox
PKG_VERSION=0.8.15
PKG_REVISION=2
PKG_ABI=bionic
PKG_LICENSE=0BSD
PKG_LICENSE_FILE=share/licenses/toybox/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libm.so libz.so libc.so"
PKG_DEPENDS=
PKG_PROVIDES=coreutils
PKG_CONFLICTS=
PKG_SOURCE_URL=https://landley.net/toybox/downloads/toybox-0.8.15.tar.gz
PKG_SOURCE_SHA256=44e2bab43dfe2c171743297631ce558c6d9ed38b87a66fd751cef617574b375e

stage() {
    archive="$WORK/toybox.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 120 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    source_dir="$WORK/toybox-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CC=clang
    export CFLAGS="--target=aarch64-linux-android26 --sysroot=$SYSROOT $CFLAGS"
    export LDFLAGS="--target=aarch64-linux-android26 --sysroot=$SYSROOT -fuse-ld=lld -rtlib=compiler-rt $LDFLAGS"
    make android_defconfig
    sed -i 's/^CONFIG_TOYBOX_SELINUX=y/# CONFIG_TOYBOX_SELINUX is not set/' .config
    sed -i 's/^# CONFIG_TOYBOX_LSM_NONE is not set/CONFIG_TOYBOX_LSM_NONE=y/' .config
    sed -i 's/^CONFIG_TOYBOX_LIBCRYPTO=y/# CONFIG_TOYBOX_LIBCRYPTO is not set/' .config
    sed -i 's/^CONFIG_LSMOD=y/# CONFIG_LSMOD is not set/' .config
    sed -i 's/^CONFIG_GETENFORCE=y/# CONFIG_GETENFORCE is not set/' .config
    sed -i 's/^CONFIG_LOAD_POLICY=y/# CONFIG_LOAD_POLICY is not set/' .config
    sed -i 's/^CONFIG_RESTORECON=y/# CONFIG_RESTORECON is not set/' .config
    sed -i 's/^CONFIG_SETENFORCE=y/# CONFIG_SETENFORCE is not set/' .config
    sed -i 's/^CONFIG_CHCON=y/# CONFIG_CHCON is not set/' .config
    sed -i 's/^CONFIG_RUNCON=y/# CONFIG_RUNCON is not set/' .config
    sed -i 's/^CONFIG_ICONV=y/# CONFIG_ICONV is not set/' .config
    sed -i 's/^CONFIG_CHCON=y/# CONFIG_CHCON is not set/' .config
    # First-launch parity enables (pending applets, defaults off in
    # android_defconfig): hexdump/hd, wget, who, ftpget, host.
    # Each is a self-contained applet; verified by smoke tests.
    for cfg in HEXDUMP HD WGET WHO FTPGET HOST; do
      sed -i "s/^# CONFIG_${cfg} is not set/CONFIG_${cfg}=y/" .config
    done
    make -j"${JOBS:-2}"
    HOSTCC=cc make install PREFIX="$STAGE"
    # Flatten long-path layout: our PATH exposes only $PREFIX/bin.
    # Move usr/bin and usr/sbin applets into bin/ (symlink targets
    # already point at ../../bin/toybox, verified relative).
    if [ -d "$STAGE/usr/bin" ]; then
        for f in "$STAGE/usr/bin/"*; do
            [ -e "$f" ] || [ -L "$f" ] || continue
            mv "$f" "$STAGE/bin/"
        done
    fi
    if [ -d "$STAGE/usr/sbin" ]; then
        mkdir -p "$STAGE/sbin"
        for f in "$STAGE/usr/sbin/"*; do
            [ -e "$f" ] || [ -L "$f" ] || continue
            mv "$f" "$STAGE/sbin/"
        done
    fi
    # Repoint moved links: ../../bin/toybox escapes bin/ and sbin/.
    for f in "$STAGE/bin/"*; do
        if [ -L "$f" ] && [ "$(readlink "$f")" = "../../bin/toybox" ]; then
            rm -f "$f"
            ln -s toybox "$f"
        fi
    done
    if [ -d "$STAGE/sbin" ]; then
        for f in "$STAGE/sbin/"*; do
            if [ -L "$f" ] && [ "$(readlink "$f")" = "../../bin/toybox" ]; then
                rm -f "$f"
                ln -s ../bin/toybox "$f"
            fi
        done
    fi
    rm -rf "$STAGE/usr"
    # libarchive provides bsdtar as `tar`; drop toybox's tar applet.
    rm -f "$STAGE/bin/tar"
    "$STRIP" "$STAGE/bin/toybox"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
