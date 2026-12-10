#include <arpa/inet.h>
#include <netdb.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>

int main(int argc, char **argv) {
    const char *host = argc > 1 ? argv[1] : "example.com";
    const char *service = argc > 2 ? argv[2] : "443";
    struct addrinfo hints;
    struct addrinfo *result = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    int status = getaddrinfo(host, service, &hints, &result);
    if (status != 0) {
        fprintf(stderr, "dns: %s\n", gai_strerror(status));
        return 1;
    }
    int count = 0;
    for (struct addrinfo *entry = result; entry != NULL && count < 4;
         entry = entry->ai_next) {
        char address[NI_MAXHOST];
        if (getnameinfo(entry->ai_addr, entry->ai_addrlen,
                        address, sizeof(address), NULL, 0, NI_NUMERICHOST) == 0) {
            printf("%s %s\n", entry->ai_family == AF_INET ? "A" : "AAAA",
                   address);
            count++;
        }
    }
    freeaddrinfo(result);
    return count == 0 ? 1 : 0;
}
