#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

typedef int (*execve_function)(const char *, char *const[], char *const[]);
typedef int (*spawn_function)(pid_t *, const char *,
                              const posix_spawn_file_actions_t *,
                              const posix_spawnattr_t *,
                              char *const[], char *const[]);

static execve_function real_execve;
static spawn_function real_spawn;

// Env-gated dispatch journal for on-device diagnosis (Phase 2 probe).
// Appends one line per intercepted exec to $BIONICSHELL_SHIM_LOG when
// set; no-op otherwise. Format: route, path, errno-after.
static void shim_log(const char *route, const char *path, int err) {
    const char *logPath = getenv("BIONICSHELL_SHIM_LOG");
    if (logPath == NULL || logPath[0] == '\0') {
        return;
    }
    int fd = open(logPath, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
    if (fd < 0) {
        return;
    }
    char buf[1024];
    int n = snprintf(buf, sizeof(buf), "pid=%d route=%s path=%s errno=%d\n",
                     (int) getpid(), route ? route : "?", path ? path : "?", err);
    if (n > 0) {
        ssize_t ignored = write(fd, buf, (size_t) n < sizeof(buf) ? (size_t) n : sizeof(buf) - 1);
        (void) ignored;
    }
    close(fd);
}

static void load_symbols(void) {
    if (real_execve == NULL) {
        real_execve = (execve_function) dlsym(RTLD_NEXT, "execve");
    }
    if (real_spawn == NULL) {
        real_spawn = (spawn_function) dlsym(RTLD_NEXT, "posix_spawn");
    }
}

static int enabled(void) {
    const char *value = getenv("BIONICSHELL_EXEC_SHIM");
    return value != NULL && strcmp(value, "1") == 0;
}

static int has_prefix(const char *path, const char *prefix) {
    return prefix != NULL && prefix[0] != '\0'
            && strncmp(path, prefix, strlen(prefix)) == 0;
}

static int app_path(const char *path) {
    if (path == NULL) {
        return 0;
    }
    if (strncmp(path, "/data/", 6) != 0) {
        return 0;
    }
    const char *prefix = getenv("BIONICSHELL_PREFIX");
    const char *home = getenv("HOME");
    return has_prefix(path, prefix) || has_prefix(path, home)
            || strstr(path, "/lib/") != NULL;
}

static int blocked(const char *path) {
    if (path == NULL) {
        return 1;
    }
    if (strcmp(path, "/system/bin/linker64") == 0) {
        return 1;
    }
    const char *launcher = getenv("BIONICSHELL_LAUNCHER");
    if (launcher != NULL && strcmp(path, launcher) == 0) {
        return 1;
    }
    if (strstr(path, "/liblauncher.so") != NULL
            || strstr(path, "/libbexec") != NULL
            || strstr(path, "/libgloader.so") != NULL
            || strstr(path, "/libmloader.so") != NULL) {
        return 1;
    }
    return 0;
}

static int is_elf(const char *path) {
    unsigned char magic[4];
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return 0;
    }
    ssize_t count = read(fd, magic, sizeof(magic));
    close(fd);
    return count == (ssize_t) sizeof(magic)
            && magic[0] == 0x7f && magic[1] == 'E'
            && magic[2] == 'L' && magic[3] == 'F';
}

static int is_script(const char *path) {
    unsigned char magic[2];
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return 0;
    }
    ssize_t count = read(fd, magic, sizeof(magic));
    close(fd);
    return count == 2 && magic[0] == '#' && magic[1] == '!';
}

static int direct_exec(const char *target, char *const argv[], char *const envp[]) {
    size_t count = 0;
    while (argv[count] != NULL) {
        count++;
    }
    const char *abi = getenv("BIONICSHELL_ABI");
    const char *loader;
    char **args;
    if (abi != NULL && strcmp(abi, "glibc") == 0) {
        loader = getenv("BIONICSHELL_GLIBC_LOADER");
        const char *base = getenv("BIONICSHELL_GLIBC_LIB");
        const char *native = getenv("BIONICSHELL_NATIVE");
        if (loader == NULL || base == NULL) {
            return -1;
        }
        char libraries[PATH_MAX * 2];
        if (native != NULL && native[0] != '\0') {
            snprintf(libraries, sizeof(libraries), "%s:%s", base, native);
        } else {
            snprintf(libraries, sizeof(libraries), "%s", base);
        }
        args = (char **) calloc(count + 4, sizeof(char *));
        if (args == NULL) {
            return -1;
        }
        args[0] = (char *) loader;
        args[1] = (char *) "--library-path";
        args[2] = libraries;
        args[3] = (char *) target;
        for (size_t i = 1; i < count; i++) {
            args[i + 3] = argv[i];
        }
        args[count + 3] = NULL;
        int status = real_execve(loader, args, envp);
        free(args);
        return status;
    }
    if (abi != NULL && strcmp(abi, "musl") == 0) {
        loader = getenv("BIONICSHELL_MUSL_LOADER");
        const char *base = getenv("BIONICSHELL_MUSL_LIB");
        const char *native = getenv("BIONICSHELL_NATIVE");
        if (loader == NULL || base == NULL) {
            return -1;
        }
        char libraries[PATH_MAX * 2];
        if (native != NULL && native[0] != '\0') {
            snprintf(libraries, sizeof(libraries), "%s:%s", base, native);
        } else {
            snprintf(libraries, sizeof(libraries), "%s", base);
        }
        args = (char **) calloc(count + 4, sizeof(char *));
        if (args == NULL) {
            return -1;
        }
        args[0] = (char *) loader;
        args[1] = (char *) "--library-path";
        args[2] = libraries;
        args[3] = (char *) target;
        for (size_t i = 1; i < count; i++) {
            args[i + 3] = argv[i];
        }
        args[count + 3] = NULL;
        int status = real_execve(loader, args, envp);
        free(args);
        return status;
    }
    args = (char **) calloc(count + 2, sizeof(char *));
    if (args == NULL) {
        return -1;
    }
    args[0] = (char *) "/system/bin/linker64";
    args[1] = (char *) target;
    for (size_t i = 1; i < count; i++) {
        args[i + 1] = argv[i];
    }
    args[count + 1] = NULL;
    int status = real_execve(args[0], args, envp);
    free(args);
    return status;
}

static int run_script(const char *target, char *const argv[], char *const envp[]) {
    size_t count = 0;
    while (argv[count] != NULL) {
        count++;
    }
    char **args = (char **) calloc(count + 2, sizeof(char *));
    if (args == NULL) {
        return -1;
    }
    args[0] = (char *) "/system/bin/sh";
    args[1] = (char *) target;
    for (size_t i = 1; i < count; i++) {
        args[i + 1] = argv[i];
    }
    args[count + 1] = NULL;
    int status = real_execve(args[0], args, envp);
    free(args);
    return status;
}

// Cross-ABI preload hygiene: a glibc/musl-preloaded process exec'ing a
// bionic target (e.g. system() -> /system/bin/sh) must not leak its
// preload into the bionic loader. Returns a malloc'd envp copy with
// LD_PRELOAD rewritten to the bionic shim, or NULL if no rewrite needed
// (caller frees non-NULL / uses original envp on NULL).
static char **bionic_envp(char *const envp[]) {
    const char *abi = getenv("BIONICSHELL_ABI");
    if (abi == NULL || (strcmp(abi, "glibc") != 0 && strcmp(abi, "musl") != 0)) {
        return NULL;
    }
    const char *native = getenv("BIONICSHELL_NATIVE");
    if (native == NULL || native[0] == '\0') {
        return NULL;
    }
    size_t count = 0;
    while (envp[count] != NULL) {
        count++;
    }
    char **copy = (char **) calloc(count + 2, sizeof(char *));
    if (copy == NULL) {
        return NULL;
    }
    char *preload = (char *) malloc(PATH_MAX);
    if (preload == NULL) {
        free(copy);
        return NULL;
    }
    snprintf(preload, PATH_MAX, "LD_PRELOAD=%s/libbexec.so", native);
    size_t out = 0;
    int replaced = 0;
    for (size_t i = 0; i < count; i++) {
        if (strncmp(envp[i], "LD_PRELOAD=", 11) == 0) {
            if (!replaced) {
                copy[out++] = preload;
                replaced = 1;
            }
        } else {
            copy[out++] = envp[i];
        }
    }
    if (!replaced) {
        copy[out++] = preload;
    }
    copy[out] = NULL;
    return copy;
}

// Frees a bionic_envp() result (array + owned preload string).
static void free_bionic_envp(char **copy) {
    if (copy == NULL) {
        return;
    }
    for (size_t i = 0; copy[i] != NULL; i++) {
        if (strncmp(copy[i], "LD_PRELOAD=", 11) == 0) {
            free(copy[i]);
            break;
        }
    }
    free(copy);
}

static int dispatch(const char *path, char *const argv[], char *const envp[]) {
    load_symbols();
    if (real_execve == NULL) {
        errno = ENOSYS;
        return -1;
    }
    if (!enabled() || !app_path(path) || blocked(path)) {
        // Only rewrite for genuine bionic targets (system shells/binaries
        // exec'd from a glibc/musl process). Blocked paths (loaders,
        // launcher, linker) must keep the per-ABI preload Task 1 set.
        char **fixed = NULL;
        if (!blocked(path)) {
            fixed = bionic_envp(envp);
        }
        int rc = real_execve(path, argv, fixed != NULL ? (char *const *) fixed : envp);
        int saved = errno;
        free_bionic_envp(fixed);
        errno = saved;
        shim_log("passthrough", path, errno);
        return rc;
    }
    if (is_elf(path)) {
        int rc = direct_exec(path, argv, envp);
        shim_log("elf", path, errno);
        return rc;
    }
    if (is_script(path)) {
        int rc = run_script(path, argv, envp);
        shim_log("script", path, errno);
        return rc;
    }
    int rc = real_execve(path, argv, envp);
    shim_log("other", path, errno);
    return rc;
}

int execve(const char *path, char *const argv[], char *const envp[]) {
    return dispatch(path, argv, envp);
}

int execv(const char *path, char *const argv[]) {
    return dispatch(path, argv, environ);
}

static int find_in_path(const char *file, char *output, size_t size) {
    if (strchr(file, '/') != NULL) {
        if (access(file, X_OK) == 0) {
            snprintf(output, size, "%s", file);
            return 1;
        }
        return 0;
    }
    const char *path = getenv("PATH");
    if (path == NULL) {
        return 0;
    }
    const char *cursor = path;
    while (*cursor != '\0') {
        const char *end = strchr(cursor, ':');
        size_t length = end == NULL ? strlen(cursor) : (size_t) (end - cursor);
        int written = snprintf(output, size, "%.*s/%s", (int) length, cursor, file);
        if (written > 0 && (size_t) written < size && access(output, X_OK) == 0) {
            return 1;
        }
        if (end == NULL) {
            break;
        }
        cursor = end + 1;
    }
    return 0;
}

int execvpe(const char *file, char *const argv[], char *const envp[]) {
    char path[PATH_MAX];
    if (!find_in_path(file, path, sizeof(path))) {
        errno = ENOENT;
        return -1;
    }
    return dispatch(path, argv, envp);
}

int execvp(const char *file, char *const argv[]) {
    return execvpe(file, argv, environ);
}

int posix_spawn(pid_t *pid, const char *path,
                const posix_spawn_file_actions_t *file_actions,
                const posix_spawnattr_t *attrp,
                char *const argv[], char *const envp[]) {
    load_symbols();
    if (real_spawn == NULL) {
        return ENOSYS;
    }
    if (!enabled() || !app_path(path) || blocked(path)
            || file_actions != NULL || attrp != NULL) {
        char **fixed = blocked(path) ? NULL : bionic_envp(envp);
        int rc = real_spawn(pid, path, file_actions, attrp, argv,
                            fixed != NULL ? (char *const *) fixed : envp);
        free_bionic_envp(fixed);
        shim_log("spawn-fallback", path, rc);
        return rc;
    }
    int error_pipe[2];
    if (pipe(error_pipe) != 0) {
        return errno;
    }
    pid_t child = fork();
    if (child < 0) {
        int error = errno;
        close(error_pipe[0]);
        close(error_pipe[1]);
        return error;
    }
    if (child == 0) {
        close(error_pipe[0]);
        fcntl(error_pipe[1], F_SETFD, FD_CLOEXEC);
        shim_log("spawn-child", path, 0);
        dispatch(path, argv, envp);
        int error = errno;
        write(error_pipe[1], &error, sizeof(error));
        _exit(127);
    }
    close(error_pipe[1]);
    int error = 0;
    ssize_t count = read(error_pipe[0], &error, sizeof(error));
    close(error_pipe[0]);
    shim_log("spawn-parent", path, count == (ssize_t) sizeof(error) ? error : 0);
    if (count == (ssize_t) sizeof(error)) {
        waitpid(child, NULL, 0);
        return error;
    }
    *pid = child;
    return 0;
}

int posix_spawnp(pid_t *pid, const char *file,
                 const posix_spawn_file_actions_t *file_actions,
                 const posix_spawnattr_t *attrp,
                 char *const argv[], char *const envp[]) {
    char path[PATH_MAX];
    if (!find_in_path(file, path, sizeof(path))) {
        return ENOENT;
    }
    return posix_spawn(pid, path, file_actions, attrp, argv, envp);
}

// Android seccomp kills setfsuid(151)/setfsgid(152) with SIGSYS for
// app processes. ncurses _nc_safe_open/fopen calls them around file
// opens (drop fsuid to real uid, restore after). In this single-uid
// app the fsuid already equals the real uid, so no-op interposers
// preserving the previous-uid return value are semantically safe:
// return getuid()/getgid() (the value a successful no-change call
// would report) without issuing the syscall. Verified on-device via
// LD_PRELOAD syscall logger (death between access->0 and open).
int setfsuid(uid_t uid) {
    (void) uid;
    return (int) getuid();
}

int setfsgid(gid_t gid) {
    (void) gid;
    return (int) getgid();
}
