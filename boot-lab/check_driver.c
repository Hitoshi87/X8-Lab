/* Diagnose the actual guest linker and driver names. No host GL calls. */
#include <dlfcn.h>
#include <stdio.h>
#include <unistd.h>
#include <stdlib.h>
#include <errno.h>

int main(void) {
    const char *files[] = {
        "/vendor/lib64/egl/libEGL_angle.so",
        "/vendor/lib64/egl/libGLESv2_angle.so",
        "/vendor/lib64/hw/vulkan.pastel.so",
        "/vendor/lib64/hw/gralloc.default.so",
        "/vendor/lib64/hw/hwcomposer.waydroid.so",
        "/vendor/lib64/hw/android.hardware.graphics.allocator@2.0-impl.so",
        "/vendor/lib64/hw/android.hardware.graphics.mapper@2.0-impl-2.1.so",
        NULL
    };
    setbuf(stdout,NULL);
    void *support = dlopen("libvndksupport.so", RTLD_NOW | RTLD_LOCAL);
    void *(*load)(const char *, int) = support ? dlsym(support,"android_load_sphal_library") : NULL;
    void *dl = dlopen("libdl_android.so", RTLD_NOW|RTLD_LOCAL);
    void *(*lookup)(const char *) = dl ? dlsym(dl,"android_get_exported_namespace") : NULL;
    char exe[256]={0};
    readlink("/proc/self/exe",exe,sizeof(exe)-1);
    char real[4096];
    printf("realpath exe=%s\n",realpath("/proc/self/exe",real) ? real:"(failed)");
    printf("realpath dir=%s\n",realpath("/system/bin",real) ? real:"(failed)");
    printf("linker exe=%s cfg=%d lookup=%d default=%d system=%d sphal=%d art=%d\n",exe,
           access("/linkerconfig/ld.config.txt",R_OK), !!lookup, lookup && lookup("default"),
           lookup && lookup("system"),lookup && lookup("sphal"),lookup && lookup("com_android_art"));
    int ok = 1;
    for (int i=0; files[i]; ++i) {
        dlerror();
        void *h=load ? load(files[i],RTLD_NOW|RTLD_LOCAL) : dlopen(files[i],RTLD_NOW|RTLD_LOCAL);
        const char *err=dlerror();
        printf("%s %s %s\n",files[i], h ? "OK":"FAIL",err ? err:"");
        ok &= h!=NULL;
    }
    return ok ? 0:1;
}
