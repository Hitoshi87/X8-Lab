package org.x8lab.guest;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** State for the one newly created user in this disposable trial. The
 * framework generates its own high-entropy storage secret. Never persist
 * it or accept a second enrollment. This does not implement kernel FBE. */
final class GuestUser {
    private final byte[] challenge = new byte[32];
    private byte[] proof;
    private boolean unlocked;

    GuestUser() { new SecureRandom().nextBytes(challenge); }

    synchronized void update(int caller, int user, boolean enroll, byte[] secret) {
        byte[] candidate = null;
        try {
            if (caller != 1000 || user != 0 || secret == null || secret.length < 32)
                throw new SecurityException("Invalid guest storage request");
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            candidate = mac.doFinal(challenge);
            if (enroll) {
                if (proof != null) throw new SecurityException("Guest user already enrolled");
                proof = candidate.clone();
            } else {
                if (proof == null || !MessageDigest.isEqual(proof,candidate))
                    throw new SecurityException("Guest storage secret mismatch");
                unlocked = true;
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Guest storage provider unavailable",e);
        } finally {
            if (secret != null) Arrays.fill(secret,(byte)0);
            if (candidate != null) Arrays.fill(candidate,(byte)0);
        }
    }

    synchronized void lock(int caller, int user) {
        if (caller != 1000 || user != 0) throw new SecurityException("Invalid guest storage request");
        unlocked = false;
    }

    synchronized int[] unlockedUsers() { return unlocked ? new int[]{0} : new int[0]; }
}
