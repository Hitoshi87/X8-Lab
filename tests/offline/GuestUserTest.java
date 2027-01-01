package org.x8lab.guest;

import java.util.Arrays;

public final class GuestUserTest {
    private static void denied(Runnable action) {
        try { action.run(); }
        catch (SecurityException expected) { return; }
        throw new AssertionError("Unexpected guest storage transition");
    }

    public static void main(String[] args) {
        GuestUser user=new GuestUser();
        byte[] input=new byte[32];
        Arrays.fill(input,(byte)7);
        denied(() -> user.update(1000,0,false,input.clone()));
        denied(() -> user.update(1001,0,true,input.clone()));
        denied(() -> user.update(1000,1,true,input.clone()));
        denied(() -> user.update(1000,0,true,null));
        denied(() -> user.update(1000,0,true,new byte[0]));
        byte[] copy=input.clone();
        user.update(1000,0,true,copy);
        assert Arrays.equals(copy,new byte[32]);
        denied(() -> user.update(1000,0,true,input.clone()));
        denied(() -> user.update(1000,0,false,new byte[32]));
        assert user.unlockedUsers().length==0;
        user.update(1000,0,false,input.clone());
        assert Arrays.equals(user.unlockedUsers(),new int[]{0});
        denied(() -> user.lock(1001,0));
        user.lock(1000,0);
        assert user.unlockedUsers().length==0;
        denied(() -> new GuestUser().update(1000,0,false,input.clone()));
        System.out.println("Guest user lifecycle checks passed");
    }
}
