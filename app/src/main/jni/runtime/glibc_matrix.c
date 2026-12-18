#define _GNU_SOURCE
#include <dlfcn.h>
#include <link.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

static void *worker(void *arg) {
    return arg;
}

static int do_thread(void) {
    pthread_t thread;
    if (pthread_create(&thread, NULL, worker, NULL) != 0) {
        fprintf(stderr, "pthread_create failed\n");
        return 1;
    }
    if (pthread_join(thread, NULL) != 0) {
        fprintf(stderr, "pthread_join failed\n");
        return 1;
    }
    printf("pthread ok\n");
    return 0;
}

static int do_fork(void) {
    pid_t pid = fork();
    if (pid < 0) {
        perror("fork");
        return 1;
    }
    if (pid == 0) {
        pthread_t thread;
        if (pthread_create(&thread, NULL, worker, NULL) != 0) {
            _exit(2);
        }
        pthread_join(thread, NULL);
        _exit(0);
    }
    int status = 0;
    if (waitpid(pid, &status, 0) != pid) {
        perror("waitpid");
        return 1;
    }
    if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
        fprintf(stderr, "child status=%d\n", status);
        return 1;
    }
    printf("fork+thread ok\n");
    return 0;
}

static int do_dlopen(void) {
    void *handle = dlopen("libm.so.6", RTLD_NOW);
    if (handle == NULL) {
        fprintf(stderr, "dlopen: %s\n", dlerror());
        return 1;
    }
    double (*cosine)(double) = (double (*)(double)) dlsym(handle, "cos");
    if (cosine == NULL) {
        fprintf(stderr, "dlsym: %s\n", dlerror());
        dlclose(handle);
        return 1;
    }
    printf("dlopen cos(0)=%.1f\n", cosine(0.0));
    dlclose(handle);
    return 0;
}

static int do_system(void) {
    if (access("/system/bin/sh", X_OK) != 0) {
        printf("system skipped: /system/bin/sh missing\n");
        return 0;
    }
    // glibc system() execs via libc-internal execve, which bypasses the
    // LD_PRELOAD shim intercept (proven on host glibc 2.36: preloaded
    // execve logger never fires for system()/execlp/posix_spawn, only
    // for direct execve). The bionic shell child would inherit the
    // glibc preload and fail to link (libc.so.6 not found). Clear it
    // for the duration of the call; this fixture runs one test per
    // process, so save/restore is race-free here.
    const char *saved_preload = getenv("LD_PRELOAD");
    char *preload_copy = saved_preload != NULL ? strdup(saved_preload) : NULL;
    unsetenv("LD_PRELOAD");
    int rc = system("/system/bin/echo matrix-system");
    if (preload_copy != NULL) {
        setenv("LD_PRELOAD", preload_copy, 1);
        free(preload_copy);
    }
    if (rc != 0) {
        fprintf(stderr, "system rc=%d\n", rc);
        return 1;
    }
    printf("system ok\n");
    return 0;
}

static int do_stress(void) {
    pthread_t threads[100];
    int i;
    for (i = 0; i < 100; i++) {
        if (pthread_create(&threads[i], NULL, worker, NULL) != 0) {
            fprintf(stderr, "pthread_create failed at %d\n", i);
            return 1;
        }
    }
    for (i = 0; i < 100; i++) {
        pthread_join(threads[i], NULL);
    }
    printf("stress ok (100 threads)\n");
    return 0;
}

struct align_state {
    unsigned long minimum;
    unsigned long objects;
};

static int align_callback(struct dl_phdr_info *info, size_t size, void *data) {
    struct align_state *state = (struct align_state *) data;
    (void) size;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, "vdso") != NULL) {
        return 0;
    }
    state->objects++;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *phdr = &info->dlpi_phdr[i];
        if (phdr->p_type == PT_LOAD && phdr->p_align != 0
                && phdr->p_align < state->minimum) {
            state->minimum = phdr->p_align;
        }
    }
    return 0;
}

static int do_align(void) {
    static const char *libraries[] = {
        "libm.so.6", "libpthread.so.0", "libresolv.so.2",
        "librt.so.1", "libdl.so.2", NULL
    };
    struct align_state state;
    int i;
    for (i = 0; libraries[i] != NULL; i++) {
        if (dlopen(libraries[i], RTLD_NOW | RTLD_GLOBAL) == NULL) {
            fprintf(stderr, "dlopen %s: %s\n", libraries[i], dlerror());
            return 1;
        }
    }
    state.minimum = ~0UL;
    state.objects = 0;
    dl_iterate_phdr(align_callback, &state);
    printf("objects=%lu min_p_align=0x%lx\n", state.objects, state.minimum);
    if (state.minimum < 0x4000UL) {
        fprintf(stderr, "p_align below 16 KB\n");
        return 1;
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: matrix <pthread|fork|dlopen|system|stress|align>\n");
        return 2;
    }
    if (strcmp(argv[1], "pthread") == 0) {
        return do_thread();
    }
    if (strcmp(argv[1], "fork") == 0) {
        return do_fork();
    }
    if (strcmp(argv[1], "dlopen") == 0) {
        return do_dlopen();
    }
    if (strcmp(argv[1], "system") == 0) {
        return do_system();
    }
    if (strcmp(argv[1], "stress") == 0) {
        return do_stress();
    }
    if (strcmp(argv[1], "align") == 0) {
        return do_align();
    }
    fprintf(stderr, "unknown mode: %s\n", argv[1]);
    return 2;
}
