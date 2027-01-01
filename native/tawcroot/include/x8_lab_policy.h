/* Private, volatile A.90 guest only. No host contexts or kernel access.
 * Subset of system/etc/selinux/plat_sepolicy.cil for Android's first boot.
 * Keep the bit positions in sync with the class metadata in Trial.java. */
#pragma once
#include <string.h>

static inline unsigned x8_lab_permissions(const char *source, const char *target, unsigned cls)
{
    if (strcmp(source, "u:r:system_server:s0")) return 0;
    if (cls == 104) {
        /* delete, get_info, rebind, update, use */
        unsigned keys = (1u<<1)|(1u<<3)|(1u<<6)|(1u<<8)|(1u<<9);
        if (!strcmp(target, "u:object_r:locksettings_key:s0")) return keys;
        if (!strcmp(target, "u:r:keystore:s0"))
            return keys | (1u<<4) | (1u<<10); /* grant, use_dev_id */
    }
    if (cls == 103 && !strcmp(target, "u:r:keystore:s0")) {
        /* add_auth through delete_all_keys, get_last_auth_time, lock,
         * pull_metrics, reset, unlock */
        return 0x3fu | (1u<<9) | (1u<<12) | (1u<<13) | (1u<<15) | (1u<<16);
    }
    return 0;
}
