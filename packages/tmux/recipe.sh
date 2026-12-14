PKG_NAME=tmux
PKG_VERSION=3.8
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=ISC
PKG_LICENSE_FILE=share/licenses/tmux/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED="libevent-2.1.so libncursesw.so.6 libdl.so libc.so"
PKG_DEPENDS="libevent ncurses"
PKG_PROVIDES=tmux
PKG_CONFLICTS=
PKG_SOURCE_URL=https://github.com/tmux/tmux/releases/download/3.8/tmux-3.8.tar.gz
PKG_SOURCE_SHA256=e79c699c7e949dccd0a4a125e17b8d1261e311b16979dbc8eb34542f3966d82e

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
    archive="$WORK/tmux.tar.gz"
    if [ ! -f "$archive" ]; then
        curl -fsSL --retry 3 --max-time 180 "$PKG_SOURCE_URL" -o "$archive"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$archive" | sha256sum -c -
    deps="$WORK/deps"
    ncurses_pkg=$(find "$REPO/pool/ncurses" -name 'ncurses-*.bpkg' | sort | head -1)
    libevent_pkg=$(find "$REPO/pool/libevent" -name 'libevent-*.bpkg' | sort | head -1)
    [ -n "$ncurses_pkg" ] && [ -n "$libevent_pkg" ]
    extract_package "$ncurses_pkg" "$deps/ncurses"
    extract_package "$libevent_pkg" "$deps/libevent"
    source_dir="$WORK/tmux-src"
    rm -rf "$source_dir"
    mkdir -p "$source_dir"
    tar -xzf "$archive" -C "$source_dir" --strip-components=1
    cd "$source_dir"
    export CPPFLAGS="-I$deps/ncurses/root/include -I$deps/ncurses/root/include/ncursesw -I$deps/libevent/root/include $CPPFLAGS"
    export LDFLAGS="-L$deps/ncurses/root/lib -L$deps/libevent/root/lib -Wl,-rpath-link,$deps/ncurses/root/lib -Wl,-rpath-link,$deps/libevent/root/lib $LDFLAGS"
    export PKG_CONFIG_LIBDIR="$deps/libevent/root/lib/pkgconfig:$deps/ncurses/root/lib/pkgconfig"
    # Bionic HAS forkpty (pty.h, API 23+) but cross configure can't probe it; seed the cache var
    # so compat.h doesn't redeclare it with a conflicting (non-const) prototype.
    ac_cv_search_forkpty="none required" ./configure --prefix="$STAGE" --host=aarch64-linux-android \
        --enable-utf8proc=no
    # Bionic glob() is API 28+ (we target 26): build a minimal fnmatch-based compat glob
    # covering tmux cmd-source-file usage (plain patterns + * ? [...] per path segment).
    cat > compat-glob.c <<'EOF'
#include <glob.h>
#include <fnmatch.h>
#include <dirent.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
static int has_meta(const char *s) { return strpbrk(s, "*?[") != NULL; }
int glob(const char *pattern, int flags, int (*errfunc)(const char *, int), glob_t *pglob) {
    (void)flags; (void)errfunc;
    pglob->gl_pathc = 0; pglob->gl_pathv = NULL; pglob->gl_offs = 0;
    if (!has_meta(pattern)) {
        /* literal path: match iff it exists (access via fopen-free stat-free check) */
        FILE *f = fopen(pattern, "r");
        if (!f) return GLOB_NOMATCH;
        fclose(f);
{/* fallthrough to single match below */}
        pglob->gl_pathv = calloc(2, sizeof(char *));
        if (!pglob->gl_pathv) return GLOB_NOSPACE;
        pglob->gl_pathv[0] = strdup(pattern);
        pglob->gl_pathc = 1;
        return 0;
    }
    /* Split into dir part + basename pattern; scan dir non-recursively (tmux use case). */
    const char *slash = strrchr(pattern, '/');
    const char *base = slash ? slash + 1 : pattern;
    char dirbuf[4096];
    const char *dir = ".";
    if (slash && slash != pattern) {
        size_t n = (size_t)(slash - pattern);
        if (n >= sizeof(dirbuf)) return GLOB_NOSPACE;
        memcpy(dirbuf, pattern, n); dirbuf[n] = 0; dir = dirbuf;
    } else if (slash == pattern) {
        dir = "/";
    }
    /* Reject multi-segment meta patterns (return NOMATCH honestly). */
    if (has_meta(dir)) return GLOB_NOMATCH;
    DIR *d = opendir(dir);
    if (!d) return GLOB_NOMATCH;
    size_t cap = 0, count = 0;
    struct dirent *de;
    while ((de = readdir(d)) != NULL) {
        if (fnmatch(base, de->d_name, 0) != 0) continue;
        if (count >= cap) {
            size_t ncap = cap ? cap * 2 : 16;
            char **nv = realloc(pglob->gl_pathv, (ncap + 1) * sizeof(char *));
            if (!nv) { closedir(d); return GLOB_NOSPACE; }
            pglob->gl_pathv = nv; cap = ncap;
        }
        if (slash) {
            char joined[4096];
            snprintf(joined, sizeof(joined), "%s/%s", dir, de->d_name);
            pglob->gl_pathv[count++] = strdup(joined);
        } else {
            pglob->gl_pathv[count++] = strdup(de->d_name);
        }
    }
    closedir(d);
    if (count == 0) return GLOB_NOMATCH;
    pglob->gl_pathv[count] = NULL;
    pglob->gl_pathc = count;
    return 0;
}
void globfree(glob_t *pglob) {
    if (!pglob || !pglob->gl_pathv) return;
    for (size_t i = 0; i < pglob->gl_pathc; i++) free(pglob->gl_pathv[i]);
    free(pglob->gl_pathv);
    pglob->gl_pathv = NULL; pglob->gl_pathc = 0;
}
EOF
    # Compile compat glob in bionic mode and append to tmux link via LIBS-like EXTRA.
    $CC $CFLAGS -c compat-glob.c -o compat-glob.o
    make -j"${JOBS:-2}" LIBS="$source_dir/compat-glob.o -L$deps/ncurses/root/lib -lncursesw -L$deps/libevent/root/lib -levent_core -lm"
    make install LIBS="$source_dir/compat-glob.o -L$deps/ncurses/root/lib -lncursesw -L$deps/libevent/root/lib -levent_core -lm"
    rm -rf "$STAGE/share/man"
    "$STRIP" "$STAGE/bin/tmux"
    mkdir -p "$STAGE/share/licenses/$PKG_NAME"
    cp COPYING "$STAGE/share/licenses/$PKG_NAME/LICENSE" 2>/dev/null || cp LICENSE "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
