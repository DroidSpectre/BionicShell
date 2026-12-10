#include <stdio.h>
#include <string.h>

int main(int argc, char **argv) {
    printf("hello %s argc=%d argv0=%s\n", ABI, argc,
           argc > 0 ? argv[0] : "");
    return 0;
}
