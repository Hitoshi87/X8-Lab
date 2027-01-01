#include <stdint.h>

#define DLFIXTURE_MAGIC 0x584c4446

__attribute__((visibility("default"))) int dlfixture_dep_value(void) {
    return DLFIXTURE_MAGIC;
}

__attribute__((visibility("default"))) const char *dlfixture_dep_name(void) {
    return "x8lab-dlfixture-dep-1";
}
