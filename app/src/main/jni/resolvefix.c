#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <netdb.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

typedef int (*getaddrinfo_function)(const char *, const char *,
                                    const struct addrinfo *,
                                    struct addrinfo **);

static getaddrinfo_function real_getaddrinfo;

static void load_real(void) {
    if (real_getaddrinfo == NULL) {
        real_getaddrinfo = (getaddrinfo_function) dlsym(RTLD_NEXT, "getaddrinfo");
    }
}

static int numeric_host(const char *host) {
    struct in_addr address4;
    struct in6_addr address6;
    return inet_pton(AF_INET, host, &address4) == 1
            || inet_pton(AF_INET6, host, &address6) == 1;
}

static int should_proxy(const char *host) {
    if (host == NULL || host[0] == '\0' || numeric_host(host)) {
        return 0;
    }
    if (strcasecmp(host, "localhost") == 0) {
        return 0;
    }
    return 1;
}

static int read_resolution(const char *host, const char *service,
                           char *buffer, size_t size) {
    const char *launcher = getenv("BIONICSHELL_LAUNCHER");
    if (launcher == NULL || launcher[0] == '\0') {
        return 0;
    }
    int fds[2];
    if (pipe(fds) != 0) {
        return 0;
    }
    pid_t child = fork();
    if (child < 0) {
        close(fds[0]);
        close(fds[1]);
        return 0;
    }
    if (child == 0) {
        close(fds[0]);
        dup2(fds[1], STDOUT_FILENO);
        close(fds[1]);
        unsetenv("LD_PRELOAD");
        execl(launcher, launcher, "resolve", host,
              service == NULL ? "" : service, (char *) NULL);
        _exit(127);
    }
    close(fds[1]);
    size_t used = 0;
    while (used + 1 < size) {
        ssize_t count = read(fds[0], buffer + used, size - used - 1);
        if (count <= 0) {
            break;
        }
        used += (size_t) count;
    }
    buffer[used] = '\0';
    close(fds[0]);
    int status = 0;
    if (waitpid(child, &status, 0) < 0 || !WIFEXITED(status)
            || WEXITSTATUS(status) != 0) {
        return 0;
    }
    return used > 0;
}

static int append_entry(struct addrinfo **head, struct addrinfo **tail,
                        const char *family_text, const char *socktype_text,
                        const char *protocol_text, const char *address,
                        const char *canonical, const struct addrinfo *hints) {
    int family = atoi(family_text);
    int socktype = atoi(socktype_text);
    int protocol = atoi(protocol_text);
    if (hints != NULL && hints->ai_family != AF_UNSPEC
            && hints->ai_family != family) {
        return 0;
    }
    if (hints != NULL && hints->ai_socktype != 0
            && hints->ai_socktype != socktype) {
        return 0;
    }
    if (hints != NULL && hints->ai_protocol != 0
            && hints->ai_protocol != protocol) {
        return 0;
    }
    struct addrinfo numeric_hints;
    memset(&numeric_hints, 0, sizeof(numeric_hints));
    numeric_hints.ai_family = family;
    numeric_hints.ai_socktype = socktype;
    numeric_hints.ai_protocol = protocol;
    numeric_hints.ai_flags = AI_NUMERICHOST;
    struct addrinfo *entry = NULL;
    int status = real_getaddrinfo(address, NULL, &numeric_hints, &entry);
    if (status != 0) {
        return 0;
    }
    for (struct addrinfo *cursor = entry; cursor != NULL; cursor = cursor->ai_next) {
        if (hints != NULL && hints->ai_flags & AI_CANONNAME) {
            if (canonical != NULL && canonical[0] != '\0') {
                cursor->ai_canonname = strdup(canonical);
            }
        }
        if (*head == NULL) {
            *head = cursor;
        } else {
            (*tail)->ai_next = cursor;
        }
        *tail = cursor;
    }
    return 1;
}

static int proxy_lookup(const char *host, const char *service,
                        const struct addrinfo *hints,
                        struct addrinfo **result) {
    char buffer[16384];
    if (!read_resolution(host, service, buffer, sizeof(buffer))) {
        return 0;
    }
    struct addrinfo *head = NULL;
    struct addrinfo *tail = NULL;
    char *save_line = NULL;
    char *line = strtok_r(buffer, "\n", &save_line);
    while (line != NULL) {
        char *save_field = NULL;
        char *family = strtok_r(line, "\t", &save_field);
        char *socktype = strtok_r(NULL, "\t", &save_field);
        char *protocol = strtok_r(NULL, "\t", &save_field);
        char *address = strtok_r(NULL, "\t", &save_field);
        char *canonical = strtok_r(NULL, "\t", &save_field);
        if (family != NULL && socktype != NULL && protocol != NULL
                && address != NULL) {
            append_entry(&head, &tail, family, socktype, protocol,
                         address, canonical, hints);
        }
        line = strtok_r(NULL, "\n", &save_line);
    }
    if (head == NULL) {
        return 0;
    }
    *result = head;
    return 1;
}

int getaddrinfo(const char *host, const char *service,
                const struct addrinfo *hints, struct addrinfo **result) {
    load_real();
    if (real_getaddrinfo == NULL) {
        return EAI_SYSTEM;
    }
    if (!should_proxy(host)) {
        return real_getaddrinfo(host, service, hints, result);
    }
    struct addrinfo *proxied = NULL;
    if (proxy_lookup(host, service, hints, &proxied)) {
        *result = proxied;
        return 0;
    }
    return real_getaddrinfo(host, service, hints, result);
}

static struct hostent *host_lookup(const char *name, int family) {
    static char host_name[256];
    static unsigned char address[16];
    static char *addresses[2];
    static struct hostent host;
    struct addrinfo hints;
    struct addrinfo *result = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = family;
    hints.ai_socktype = SOCK_STREAM;
    int status = getaddrinfo(name, NULL, &hints, &result);
    if (status != 0 || result == NULL) {
        return NULL;
    }
    const void *source = NULL;
    size_t length = 0;
    if (family == AF_INET && result->ai_family == AF_INET) {
        source = &((struct sockaddr_in *) result->ai_addr)->sin_addr;
        length = 4;
    } else if (family == AF_INET6 && result->ai_family == AF_INET6) {
        source = &((struct sockaddr_in6 *) result->ai_addr)->sin6_addr;
        length = 16;
    }
    if (source == NULL) {
        freeaddrinfo(result);
        return NULL;
    }
    snprintf(host_name, sizeof(host_name), "%s", name);
    memcpy(address, source, length);
    addresses[0] = (char *) address;
    addresses[1] = NULL;
    host.h_name = host_name;
    host.h_aliases = NULL;
    host.h_addrtype = family;
    host.h_length = (int) length;
    host.h_addr_list = addresses;
    freeaddrinfo(result);
    return &host;
}

struct hostent *gethostbyname(const char *name) {
    return host_lookup(name, AF_INET);
}

struct hostent *gethostbyname2(const char *name, int family) {
    return host_lookup(name, family);
}
