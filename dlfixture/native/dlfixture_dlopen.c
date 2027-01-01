/* Synthetic Android dynamic-linking probe. No ROM libraries are used.
 * Tries dlopen(SONAME) in the current namespace, then the sibling path derived
 * from the executable's own location as a diagnostic fallback.
 */
#include <dlfcn.h>
#include <limits.h>
#include <stdio.h>
#include <string.h>
#ifdef __APPLE__
#include <mach-o/dyld.h>
#include <stdlib.h>
#else
#include <unistd.h>
#endif

static int call_dep(void *handle, const char *tag) {
    dlerror();
    int (*value_fn)(void) = (int (*)(void))dlsym(handle, "dlfixture_dep_value");
    const char *(*name_fn)(void) = (const char *(*)(void))dlsym(handle, "dlfixture_dep_name");
    const char *error = dlerror();
    if (error || !value_fn || !name_fn) {
        printf("%s_SYMBOL_FAIL error=%s\n", tag, error ? error : "missing symbol");
        return 0;
    }
    int value = value_fn();
    const char *name = name_fn();
    printf("%s_RESULT name=%s value=0x%08x\n", tag, name, (unsigned)value);
    return value == 0x584c4446;
}

static int self_path(char *out, size_t size) {
#ifdef __APPLE__
    char raw[PATH_MAX];
    uint32_t length = sizeof raw;
    if (_NSGetExecutablePath(raw, &length) != 0 || !realpath(raw, out)) return -1;
    if (strlen(out) + 1 > size) return -1;
    return 0;
#else
    ssize_t length = readlink("/proc/self/exe", out, size - 1);
    if (length <= 0 || (size_t)length >= size) return -1;
    out[length] = 0;
    return 0;
#endif
}

int main(int argc, char **argv) {
    if (argc > 2) {
        fprintf(stderr, "usage: dlfixture_dlopen [LIBRARY_NAME]\n");
        return 2;
    }
    const char *library = argc == 2 ? argv[1] : "libdlfixture_dep.so";
    setvbuf(stdout, NULL, _IONBF, 0);
    printf("DLFIXTURE_DLOPEN READY library=%s\n", library);
    dlerror();
    void *handle = dlopen(library, RTLD_NOW | RTLD_LOCAL);
    if (handle) {
        printf("DLFIXTURE_DLOPEN_NAME_OK\n");
        int ok = call_dep(handle, "DLFIXTURE_NAME");
        dlclose(handle);
        if (!ok) return 4;
        printf("DLFIXTURE_DLOPEN_OK mode=name\n");
        return 0;
    }
    const char *error = dlerror();
    printf("DLFIXTURE_DLOPEN_NAME_FAIL error=%s\n", error ? error : "unknown");

    char executable[PATH_MAX];
    if (self_path(executable, sizeof executable) != 0) {
        printf("DLFIXTURE_DLOPEN_SELF_FAIL unable to determine executable path\n");
        return 3;
    }
    char *slash = strrchr(executable, '/');
    if (!slash) return 3;
    *slash = 0;
    char path[PATH_MAX + 512];
    int length = snprintf(path, sizeof path, "%s/%s", executable, library);
    if (length <= 0 || (size_t)length >= sizeof path) {
        printf("DLFIXTURE_DLOPEN_PATH_TOO_LONG\n");
        return 3;
    }
    printf("DLFIXTURE_DLOPEN_ABS_TRY path=%s\n", path);
    dlerror();
    handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        error = dlerror();
        printf("DLFIXTURE_DLOPEN_ABS_FAIL error=%s\n", error ? error : "unknown");
        return 3;
    }
    printf("DLFIXTURE_DLOPEN_ABS_OK\n");
    int ok = call_dep(handle, "DLFIXTURE_ABS");
    dlclose(handle);
    if (!ok) return 4;
    printf("DLFIXTURE_DLOPEN_OK mode=absolute\n");
    return 0;
}
