#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: exec-parent <program> [args...]\n");
        return 2;
    }
    execv(argv[1], argv + 1);
    fprintf(stderr, "exec-parent: %s: %s\n", argv[1], strerror(errno));
    return 127;
}
