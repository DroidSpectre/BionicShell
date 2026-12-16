#include <errno.h>
#include <limits.h>
#include <netdb.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

static const char *NATIVE_DIR;
static const char *PREFIX;
static const char *SELF;

static int usage(void) {
    fprintf(stderr,
            "usage: liblauncher.so bionic <path> [args...]\n"
            "       liblauncher.so glibc <path> [args...]\n"
            "       liblauncher.so musl <path> [args...]\n"
            "       liblauncher.so script <path> [args...]\n"
            "       liblauncher.so resolve <host> [service]\n"
            "       liblauncher.so shim <capability> [args...]\n");
    return 127;
}

static const char *prefix_path(void) {
    const char *value = getenv("BIONICSHELL_PREFIX");
    if (value != NULL && value[0] != '\0') {
        return value;
    }
    const char *home = getenv("HOME");
    static char fallback[PATH_MAX];
    if (home == NULL || home[0] == '\0') {
        return "";
    }
    snprintf(fallback, sizeof(fallback), "%s/usr", home);
    return fallback;
}

static char *resolve_target(const char *target, char *buffer, size_t size) {
    if (strchr(target, '/') != NULL) {
        snprintf(buffer, size, "%s", target);
    } else {
        snprintf(buffer, size, "%s/bin/%s", PREFIX, target);
    }
    return buffer;
}

static void set_common_environment(const char *abi) {
    setenv("BIONICSHELL_LAUNCHER", SELF, 1);
    setenv("BIONICSHELL_NATIVE", NATIVE_DIR, 1);
    setenv("BIONICSHELL_PREFIX", PREFIX, 1);
    setenv("BIONICSHELL_ABI", abi, 1);
    if (strcmp(abi, "glibc") == 0) {
        char preload[PATH_MAX];
        snprintf(preload, sizeof(preload), "%s/libbexec-glibc.so", NATIVE_DIR);
        setenv("LD_PRELOAD", preload, 1);
        setenv("GLIBC_TUNABLES", "glibc.pthread.rseq=0", 1);
    }
    if (strcmp(abi, "musl") == 0) {
        char preload[PATH_MAX];
        snprintf(preload, sizeof(preload), "%s/libbexec-musl.so", NATIVE_DIR);
        setenv("LD_PRELOAD", preload, 1);
    }
}

static int exec_bionic(const char *target, int argc, char **argv) {
    char path[PATH_MAX];
    resolve_target(target, path, sizeof(path));
    set_common_environment("bionic");
    char **direct = (char **) calloc((size_t) argc + 1, sizeof(char *));
    if (direct == NULL) {
        return 127;
    }
    direct[0] = path;
    for (int i = 1; i < argc; i++) {
        direct[i] = argv[i];
    }
    direct[argc] = NULL;
    execv(path, direct);
    int direct_error = errno;
    free(direct);
    char **args = (char **) calloc((size_t) argc + 2, sizeof(char *));
    if (args == NULL) {
        return 127;
    }
    args[0] = (char *) "/system/bin/linker64";
    args[1] = path;
    for (int i = 1; i < argc; i++) {
        args[i + 1] = argv[i];
    }
    args[argc + 1] = NULL;
    execv(args[0], args);
    fprintf(stderr, "launcher: cannot exec %s: %s (direct: %s)\n",
            path, strerror(errno), strerror(direct_error));
    free(args);
    return 127;
}

static int exec_loader(const char *loader, const char *library_path,
                       const char *target, int argc, char **argv) {
    char path[PATH_MAX];
    resolve_target(target, path, sizeof(path));
    char **args = (char **) calloc((size_t) argc + 4, sizeof(char *));
    if (args == NULL) {
        return 127;
    }
    args[0] = (char *) loader;
    args[1] = (char *) "--library-path";
    args[2] = (char *) library_path;
    args[3] = path;
    for (int i = 1; i < argc; i++) {
        args[i + 3] = argv[i];
    }
    args[argc + 3] = NULL;
    execv(loader, args);
    fprintf(stderr, "launcher: cannot exec %s: %s\n", path, strerror(errno));
    free(args);
    return 127;
}

static int exec_script(const char *target, int argc, char **argv) {
    char path[PATH_MAX];
    resolve_target(target, path, sizeof(path));
    char **args = (char **) calloc((size_t) argc + 2, sizeof(char *));
    if (args == NULL) {
        return 127;
    }
    args[0] = (char *) "/system/bin/sh";
    args[1] = path;
    for (int i = 1; i < argc; i++) {
        args[i + 1] = argv[i];
    }
    args[argc + 1] = NULL;
    set_common_environment("bionic");
    execv(args[0], args);
    fprintf(stderr, "launcher: cannot exec %s: %s\n", path, strerror(errno));
    free(args);
    return 127;
}

static int resolve_name(int argc, char **argv) {
    if (argc < 1) {
        return 2;
    }
    const char *host = argv[0];
    const char *service = argc > 1 && argv[1][0] != '\0' ? argv[1] : NULL;
    struct addrinfo hints;
    struct addrinfo *result = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_flags = AI_CANONNAME;
    int status = getaddrinfo(host, service, &hints, &result);
    if (status != 0) {
        fprintf(stderr, "resolve: %s\n", gai_strerror(status));
        return 1;
    }
    for (struct addrinfo *entry = result; entry != NULL; entry = entry->ai_next) {
        char address[NI_MAXHOST];
        if (getnameinfo(entry->ai_addr, entry->ai_addrlen,
                        address, sizeof(address), NULL, 0, NI_NUMERICHOST) != 0) {
            continue;
        }
        printf("%d\t%d\t%d\t%s\t%s\n", entry->ai_family, entry->ai_socktype,
               entry->ai_protocol, address,
               entry->ai_canonname != NULL ? entry->ai_canonname : "");
    }
    freeaddrinfo(result);
    return 0;
}

static void json_string(FILE *output, const char *value) {
    fputc('"', output);
    for (const unsigned char *cursor = (const unsigned char *) value;
         *cursor != '\0'; cursor++) {
        switch (*cursor) {
            case '"':
                fputs("\\\"", output);
                break;
            case '\\':
                fputs("\\\\", output);
                break;
            case '\n':
                fputs("\\n", output);
                break;
            case '\r':
                fputs("\\r", output);
                break;
            case '\t':
                fputs("\\t", output);
                break;
            default:
                if (*cursor < 0x20) {
                    fprintf(output, "\\u%04x", *cursor);
                } else {
                    fputc(*cursor, output);
                }
        }
    }
    fputc('"', output);
}

static int run_shim(int argc, char **argv) {
    const char *socket_path = getenv("BIONICSHELL_SHIM_SOCKET");
    if (socket_path == NULL || socket_path[0] == '\0') {
        fprintf(stderr, "shim: BIONICSHELL_SHIM_SOCKET is not set\n");
        return 127;
    }
    if (argc < 1) {
        return 2;
    }
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        fprintf(stderr, "shim: socket: %s\n", strerror(errno));
        return 127;
    }
    struct sockaddr_un address;
    memset(&address, 0, sizeof(address));
    address.sun_family = AF_UNIX;
    if (strlen(socket_path) >= sizeof(address.sun_path)) {
        fprintf(stderr, "shim: socket path too long\n");
        close(fd);
        return 127;
    }
    strcpy(address.sun_path, socket_path);
    if (connect(fd, (struct sockaddr *) &address, sizeof(address)) != 0) {
        fprintf(stderr, "shim: connect: %s\n", strerror(errno));
        close(fd);
        return 127;
    }
    FILE *output = fdopen(fd, "w");
    if (output == NULL) {
        close(fd);
        return 127;
    }
    fputs("{\"capability\":", output);
    json_string(output, argv[0]);
    fputs(",\"args\":[", output);
    for (int i = 1; i < argc; i++) {
        if (i > 1) {
            fputc(',', output);
        }
        json_string(output, argv[i]);
    }
    fputs("]}\n", output);
    fflush(output);
    shutdown(fd, SHUT_WR);
    int input_fd = dup(fd);
    if (input_fd < 0) {
        fclose(output);
        return 127;
    }
    FILE *input = fdopen(input_fd, "r");
    if (input == NULL) {
        close(input_fd);
        fclose(output);
        return 127;
    }
    char buffer[4096];
    while (fgets(buffer, sizeof(buffer), input) != NULL) {
        fputs(buffer, stdout);
    }
    fclose(input);
    fclose(output);
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        return usage();
    }
    static char self[PATH_MAX];
    ssize_t length = readlink("/proc/self/exe", self, sizeof(self) - 1);
    if (length <= 0 || (size_t) length >= sizeof(self) - 1) {
        fprintf(stderr, "launcher: cannot resolve self: %s\n", strerror(errno));
        return 127;
    }
    self[length] = '\0';
    SELF = self;
    char *slash = strrchr(self, '/');
    if (slash == NULL) {
        return 127;
    }
    *slash = '\0';
    NATIVE_DIR = self;
    PREFIX = prefix_path();

    const char *mode = argv[1];
    if (strcmp(mode, "resolve") == 0) {
        return resolve_name(argc - 2, argv + 2);
    }
    if (strcmp(mode, "shim") == 0) {
        return run_shim(argc - 2, argv + 2);
    }
    if (strcmp(mode, "script") == 0) {
        if (argc < 3) {
            return usage();
        }
        return exec_script(argv[2], argc - 2, argv + 2);
    }
    if (strcmp(mode, "bionic") == 0) {
        if (argc < 3) {
            return usage();
        }
        return exec_bionic(argv[2], argc - 2, argv + 2);
    }
    char loader[PATH_MAX];
    if (strcmp(mode, "glibc") == 0) {
        snprintf(loader, sizeof(loader), "%s/libgloader.so", NATIVE_DIR);
        char libraries[PATH_MAX * 2];
        snprintf(libraries, sizeof(libraries), "%s/lib/glibc:%s/lib:%s",
                 PREFIX, PREFIX, NATIVE_DIR);
        set_common_environment("glibc");
        return exec_loader(loader, libraries, argv[2], argc - 2, argv + 2);
    }
    if (strcmp(mode, "musl") == 0) {
        snprintf(loader, sizeof(loader), "%s/libmloader.so", NATIVE_DIR);
        char libraries[PATH_MAX * 2];
        snprintf(libraries, sizeof(libraries), "%s/lib/musl:%s/lib:%s",
                 PREFIX, PREFIX, NATIVE_DIR);
        set_common_environment("musl");
        return exec_loader(loader, libraries, argv[2], argc - 2, argv + 2);
    }
    char tool[PATH_MAX];
    snprintf(tool, sizeof(tool), "%s/lib%s.so", NATIVE_DIR, mode);
    return exec_bionic(tool, argc - 1, argv + 1);
}
