#include <stdio.h>

extern int dlfixture_dep_value(void);
extern const char *dlfixture_dep_name(void);

int main(void) {
    setvbuf(stdout, NULL, _IONBF, 0);
    printf("DLFIXTURE_DIRECT READY\n");
    const int value = dlfixture_dep_value();
    const char *name = dlfixture_dep_name();
    printf("DLFIXTURE_DIRECT_DEP name=%s value=0x%08x\n", name, (unsigned)value);
    if (value != 0x584c4446) {
        printf("DLFIXTURE_DIRECT_MISMATCH\n");
        return 4;
    }
    printf("DLFIXTURE_DIRECT_OK\n");
    return 0;
}
