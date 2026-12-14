PKG_NAME=openssh
PKG_VERSION=10.6p2
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=ISC
PKG_LICENSE_FILE=share/licenses/openssh/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libssl.so.3 libcrypto.so.3 libz.so.1 libdl.so libc.so"
PKG_DEPENDS="openssl zlib"
PKG_PROVIDES="openssh ssh"
PKG_CONFLICTS=
PKG_SOURCE_URL=https://cdn.openbsd.org/pub/OpenBSD/OpenSSH/portable/openssh-10.6p2.tar.gz
PKG_SOURCE_SHA256=9ae44872090cf2f06b3cf9ff147e7f16f309671340763ed2f99248398ae29d5b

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
    archive="$WORK/openssh.tar.gz"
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
    source_dir="$WORK/openssh-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/openssl/root/include -I$deps/zlib/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/openssl/root/lib -L$deps/zlib/root/lib -Wl,-rpath-link,$deps/openssl/root/lib -Wl,-rpath-link,$deps/zlib/root/lib $LDFLAGS"
    # OpenSSH defines empty __sentinel__ unless HAVE_ATTRIBUTE__SENTINEL__ (OpenBSD-only in configure);
    # that breaks bionic unistd.h. Pre-seed via CPPFLAGS-equivalent config override:
    # pass sentinel attribute support through CFLAGS-adjacent define.
    # Cross-compile cache seeds (run-tests cannot execute): bionic HAS these.
    ac_cv_func_bzero=yes ac_cv_have_decl_bzero=yes \
    ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        CFLAGS="$CFLAGS -DHAVE_ATTRIBUTE__SENTINEL__=1" \
        --with-ssl-dir="$deps/openssl/root" --with-zlib="$deps/zlib/root" \
        --disable-utmp --disable-utmpx --disable-wtmp --disable-wtmpx \
        --without-pam --without-selinux --without-kerberos5 \
        --without-stackprotect --with-rpath --with-maildir="$STAGE/var/mail"
    # Bionic has no getrrsetbyname/_res internals; stub the compat impl to a lookup error
    # (ssh JSON/DNS-fingerprint verify then fails soft; all other ssh paths unaffected).
    python3 - <<'PYEOF'
import pathlib
p = pathlib.Path('openbsd-compat/getrrsetbyname.c')
src = p.read_text()
marker = '#if !defined (HAVE_GETRRSETBYNAME) && !defined (HAVE_LDNS)'
assert marker in src
stub = ('int getrrsetbyname(const char *name, unsigned int class_, unsigned int type, unsigned int options, struct rrsetinfo **result) '
        '{ (void)name; (void)class_; (void)type; (void)options; if (result) *result = NULL; return 1; }\n'
        'void freerrset(struct rrsetinfo *rrset) { (void)rrset; }\n'
        '#undef bzero\n'
        'void bzero(void *b, size_t n) { (void)memset(b, 0, n); }\n')
# Replace whole implementation body after the guard's includes with stub + #endif, keeping header/types.
head, _, _tail = src.partition(marker)
# Find the function definition to replace: from 'getrrsetbyname(' first occurrence after marker to EOF.
idx = head.find('getrrsetbyname(')
p.write_text(head + stub)
print('stubbed getrrsetbyname')
PYEOF
    make -j"${JOBS:-2}"
    # Skip host-key generation (runs cross ssh-keygen on host) and check-config (runs sshd -t):
    # package ships config templates only; host keys are generated on-device at first sshd use.
    make install-files install-sysconf
    ./config.status --file=sshd_config.out:sshd_config.5 2>/dev/null || true
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp LICENCE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
    find "$STAGE/bin" "$STAGE/sbin" -type f -exec "$STRIP" {} + 2>/dev/null || true
}
