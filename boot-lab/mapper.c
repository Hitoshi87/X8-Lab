/* Waydroid 13 HWC consumer of the Android 15 guest libui ABI.
 * Only the private guest compositor loads this shim. */
#include <dlfcn.h>
#include <errno.h>
#include <stddef.h>

typedef int (*lock_fn)(void *, const void *, unsigned, const void *, void **);
typedef int (*unlock_fn)(void *, const void *, void *);
static lock_fn lock15;
static unlock_fn unlock15;

__attribute__((constructor)) static void init_mapper(void) {
    void *ui = dlopen("libui.so", RTLD_NOW | RTLD_LOCAL);
    if (ui) {
        lock15 = (lock_fn)dlsym(ui, "_ZN7android19GraphicBufferMapper4lockEPK13native_handlejRKNS_4RectEPPv");
        unlock15 = (unlock_fn)dlsym(ui, "_ZN7android19GraphicBufferMapper6unlockEPK13native_handlePNS_4base14unique_fd_implINS4_13DefaultCloserEEE");
    }
}

int x8_lock(void *, const void *, unsigned, const void *, void **, int *, int *)
    __asm__("_ZN7android19GraphicBufferMapper4lockEPK13native_handlejRKNS_4RectEPPvPiS9_");
int x8_lock(void *self,const void *handle,unsigned usage,const void *rect,void **out,int *bpp,int *stride) {
    if (bpp) *bpp = -1;
    if (stride) *stride = -1;
    return lock15 ? lock15(self,handle,usage,rect,out) : -ENOSYS;
}

int x8_unlock(void *, const void *) __asm__("_ZN7android19GraphicBufferMapper6unlockEPK13native_handle");
int x8_unlock(void *self,const void *handle) {
    return unlock15 ? unlock15(self,handle,NULL) : -ENOSYS;
}

/* Waydroid's optional second (host) hwbinder does not exist in this guest.
 * Use the guest Android 15 constructors and its one ProcessState. */
_Bool x8_local(void *self) __asm__("_ZN7android8hardware7IBinder14isHostHwBinderEv");
_Bool x8_local(void *self) { (void)self; return 0; }
_Bool x8_interface(const void *iface) __asm__("_ZN7android8hardware10IInterface14isHostHwBinderEPKS1_");
_Bool x8_interface(const void *iface) { (void)iface; return 0; }
extern void guest_parcel(void *) __asm__("_ZN7android8hardware6ParcelC1Ev");
void x8_parcel(void *,_Bool) __asm__("_ZN7android8hardware6ParcelC1Eb");
void x8_parcel(void *p,_Bool host) { (void)host; guest_parcel(p); }
/* AArch64 C++ sp<T> has a hidden result pointer in x8. Tail-call the
 * guest implementation directly to preserve that pointer. */
__asm__(".text\n.p2align 2\n.global _ZN7android8hardware12ProcessState4selfEb\n"
        ".type _ZN7android8hardware12ProcessState4selfEb, %function\n"
        "_ZN7android8hardware12ProcessState4selfEb:\n"
        "b _ZN7android8hardware12ProcessState4selfEv\n");

/* The Waydroid display extension usually gets its metadata from a
 * patched SurfaceFlinger. A.90 does not provide that extension. Keep
 * the original handler and fill only missing fields on the full-size
 * RGBA framebuffer for this one software profile. The three callbacks
 * are defined in android_hardware_waydroid/hwcomposer/gralloc_handler.h. */
#include <stdint.h>
#include <stdlib.h>
struct meta { uint32_t height, width, stride, format; };
typedef struct meta (*meta_fn)(void *,void *,size_t);
struct gralloc_ops { meta_fn metadata; void (*create)(void); void (*update)(void); };
static meta_fn query;
static struct meta software_meta(void *d,void *layer,size_t position) {
    struct meta m = query(d,layer,position);
    if (m.width>=540 && m.height>=960) {
        if (!m.format) m.format=1; /* HAL_PIXEL_FORMAT_RGBA_8888 */
        if (!m.stride) m.stride=m.width;
    }
    return m;
}
void x8_gralloc(struct gralloc_ops *,void *) __asm__("_ZN15gralloc_handlerC1EP7display");
void x8_gralloc(struct gralloc_ops *ops,void *display) {
    void *hwc=dlopen("/vendor/lib64/hw/hwcomposer.waydroid.so", RTLD_NOW | RTLD_NOLOAD);
    void (*create)(struct gralloc_ops *,void *) = hwc ? dlsym(hwc,"_ZN15gralloc_handlerC2EP7display") : NULL;
    if (!create) abort();
    create(ops,display);
    if (!ops->metadata || ops->metadata==software_meta) abort();
    query=ops->metadata;
    ops->metadata=software_meta;
}
