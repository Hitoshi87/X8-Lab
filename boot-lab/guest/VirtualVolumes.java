package org.x8lab.guest;

import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Method;
import java.util.HashMap;

/** Private Binder model for the one disposable guest volume.
 * Built as a separate guest-only classpath. It never opens a block device. */
public final class VirtualVolumes extends Binder {
    private static final String DESCRIPTOR = "android.os.IVold";
    private static final String TAG = "X8Volumes";
    private final HashMap<Integer,String> ops = new HashMap<>();
    private IBinder listener;
    private final GuestUser user = new GuestUser();
    private VirtualVolumes() throws Exception {
        attachInterface(null,DESCRIPTOR);
        for (java.lang.reflect.Field field : Class.forName(DESCRIPTOR+"$Stub").getDeclaredFields()) {
            if (!field.getName().startsWith("TRANSACTION_")) continue;
            field.setAccessible(true);
            ops.put(field.getInt(null),field.getName().substring("TRANSACTION_".length()));
        }
        if (!ops.containsValue("needsCheckpoint")) throw new IllegalStateException("Unexpected IVold");
    }
    @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags)
            throws RemoteException {
        String op = ops.get(code);
        if (op==null || out==null) return super.onTransact(code,in,out,flags);
        in.enforceInterface(DESCRIPTOR);
        Log.i(TAG, op);
        switch (op) {
            case "needsCheckpoint": case "isCheckpointing": case "supportsCheckpoint":
            case "supportsBlockCheckpoint": case "supportsFileCheckpoint":
            case "needsRollback":
                out.writeNoException();
                out.writeInt(0);
                return true;
            case "getStorageLifeTime": case "getWriteAmount":
                out.writeNoException();
                out.writeInt(-1);
                return true;
            case "getUnlockedUsers":
                out.writeNoException();
                out.writeIntArray(user.unlockedUsers());
                return true;
            case "commitChanges":
                // finishBooting calls this even when no checkpoint is in progress.
                // This disposable volume cannot start one. There is nothing to commit.
                if (Binder.getCallingUid()!=1000)
                    throw new SecurityException("Only guest system_server may finish boot");
                break;
            case "setCeStorageProtection": case "unlockCeStorage":
                user.update(Binder.getCallingUid(),in.readInt(),op.equals("setCeStorageProtection"),in.createByteArray());
                break;
            case "lockCeStorage":
                user.lock(Binder.getCallingUid(),in.readInt());
                break;
            case "setListener":
                listener=in.readStrongBinder();
                break;
            case "reset":
                listener=null;
                break;
            case "monitor": case "onUserAdded": case "onUserStarted": case "onUserStopped":
            case "onSecureKeyguardStateChanged": case "addAppIds": case "addSandboxIds":
                break;
            case "prepareUserStorage":
                // The only volume is the internal tree built before launching init.
                if (in.readString()!=null || in.readInt()!=0 || !new File("/data/user/0").isDirectory())
                    throw new UnsupportedOperationException("Only the internal test user exists");
                break;
            case "fstrim":
                // No physical sectors. Report EOPNOTSUPP via the asynchronous listener.
                in.readInt();
                IBinder cb=in.readStrongBinder();
                if (cb!=null) try {
                    Class<?> api=Class.forName("android.os.IVoldTaskListener");
                    Method as=Class.forName(api.getName()+"$Stub").getMethod("asInterface",IBinder.class);
                    api.getMethod("onFinished",int.class,android.os.PersistableBundle.class)
                            .invoke(as.invoke(null,cb),-95,new android.os.PersistableBundle());
                } catch (ReflectiveOperationException e) {
                    Log.w(TAG,"No maintenance callback",e);
                }
                break;
            default:
                out.writeException(new UnsupportedOperationException("No guest volume operation "+op));
                return true;
        }
        out.writeNoException();
        return true;
    }
    public static void main(String[] args) throws Exception {
        if (!new File("/system/etc/x8-apex-info.xml").isFile() ||
                !"private".equals(System.getenv("X8_GUEST_VOLUMES")))
            throw new IllegalStateException("Missing Boot Lab profile");
        MemoryHints.start();
        Looper.prepare();
        VirtualVolumes volumes = new VirtualVolumes();
        Method add=Class.forName("android.os.ServiceManager").getMethod("addService",String.class,IBinder.class);
        add.invoke(null,"vold",volumes);
        Log.i(TAG,"Disposable guest storage online");
        OfflineNetwork.register(add,"netd","android.net.INetd");
        OfflineNetwork.register(add,"dnsresolver","android.net.IDnsResolver");
        add.invoke(null,"apexservice",new ApexCatalog());
        Log.i("X8Apex","Serving staged resource modules");
        add.invoke(null,AppPowerHints.API+"/default",new AppPowerHints());
        try {
            add.invoke(null,SilentTrigger.API+"/mock",new SilentTrigger());
            Log.i("X8Trigger","Mock endpoint registered");
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.e("X8Trigger","Cannot register test HAL",e);
        }
        // Guest ActivityManager only. Ask it to release cached processes.
        new Thread(() -> {
            try {
                IBinder activity=(IBinder)Class.forName("android.os.ServiceManager")
                        .getMethod("waitForService",String.class).invoke(null,"activity");
                Object am=Class.forName("android.app.IActivityManager$Stub")
                        .getMethod("asInterface",IBinder.class).invoke(null,activity);
                Class<?> api=Class.forName("android.app.IActivityManager");
                Method trim=api.getMethod("killAllBackgroundProcesses");
                Log.i(TAG,"Guest cache trimming ready");
                while (activity.isBinderAlive()) {
                    android.os.SystemClock.sleep(6000);
                    trim.invoke(am);
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w(TAG,"Cannot trim the guest cache",e);
            }
        },"x8-cache").start();
        GuestInput.start();
        BridgeProbe.start();
        Looper.loop();
    }
}
