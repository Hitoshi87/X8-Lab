#include "x8_lab_policy.h"
#include <assert.h>

int main(void) {
    const char *server="u:r:system_server:s0", *target="u:object_r:locksettings_key:s0";
    assert(!x8_lab_permissions("u:r:untrusted_app:s0",target,104));
    assert(!x8_lab_permissions(server,"u:r:untrusted_app:s0",103));
    assert(!x8_lab_permissions(server,target,103));
    assert(!x8_lab_permissions(server,target,105));
    assert(x8_lab_permissions(server,target,104)==0x34a);
    assert(x8_lab_permissions(server,"u:r:keystore:s0",104)==0x75a);
    assert(x8_lab_permissions(server,"u:r:keystore:s0",103)==0x1b23f);
    return 0;
}
