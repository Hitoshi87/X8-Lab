package org.x8lab.guest;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;

/** Guest test double. No sockets, interfaces, DNS requests or host network
 * operations. No active networks means no listener events will be generated. */
final class OfflineNetwork extends Binder {
    private final String descriptor;
    private final HashMap<Integer,String> ops=new HashMap<>();
    private final Class<?> api;
    private IBinder listener;
    private volatile int requestedFirewallType;

    private static boolean isOnline() {
        return new java.io.File("/run/user/1000/x8-net-online").isFile();
    }

    static void register(Method add,String name,String descriptor) {
        try {
            add.invoke(null,name,new OfflineNetwork(descriptor));
            Log.i("X8Offline",name+" registered");
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.e("X8Offline","Cannot load "+name,e);
        }
    }

    private OfflineNetwork(String descriptor) throws ReflectiveOperationException {
        this.descriptor=descriptor;
        attachInterface(null,descriptor);
        api=Class.forName(descriptor);
        for (Field f:Class.forName(descriptor+"$Stub").getDeclaredFields()) {
            if (!f.getName().startsWith("TRANSACTION_")) continue;
            f.setAccessible(true);
            ops.put(f.getInt(null),f.getName().substring("TRANSACTION_".length()));
        }
    }

    @Override protected boolean onTransact(int code,Parcel in,Parcel out,int flags)
            throws RemoteException {
        String op=ops.get(code);
        if (op==null || out==null) return super.onTransact(code,in,out,flags);
        in.enforceInterface(descriptor);
        Log.i("X8Offline",op);
        try {
            switch (op) {
                case "getInterfaceVersion":
                    int version=api.getField("VERSION").getInt(null);
                    out.writeNoException(); out.writeInt(version); return true;
                case "getInterfaceHash":
                    String hash=(String)api.getField("HASH").get(null);
                    out.writeNoException(); out.writeString(hash); return true;
                case "isAlive":
                    out.writeNoException(); out.writeInt(1); return true;
                case "interfaceGetList":
                    out.writeNoException();
                    out.writeStringArray(isOnline() ? new String[]{"eth0"} : new String[0]);
                    return true;
                case "tetherInterfaceList": case "tetherDnsList":
                    out.writeNoException(); out.writeStringArray(new String[0]); return true;
                case "networkGetDefault":
                    out.writeNoException(); out.writeInt(isOnline() ? 100 : 0); return true;
                case "firewallSetFirewallType":
                    // Record the framework request locally.
                    int type=in.readInt();
                    if (type!=0 && type!=1) return false;
                    requestedFirewallType=type;
                    Log.i("X8Offline","Firewall mode "+requestedFirewallType);
                    out.writeNoException(); return true;
                case "tetherIsEnabled": case "ipfwdEnabled": case "isUidNetworkingBlocked":
                    out.writeNoException();
                    out.writeInt(op.equals("isUidNetworkingBlocked") ? (isOnline() ? 0 : 1) : 0);
                    return true;
                case "registerUnsolicitedEventListener": case "registerEventListener":
                    listener=in.readStrongBinder();
                    out.writeNoException(); return true;
                case "networkCreatePhysical": case "networkCreate": case "networkDestroy":
                case "networkAddInterface": case "networkRemoveInterface":
                case "networkAddRoute": case "networkRemoveRoute":
                case "networkSetDefault": case "networkClearDefault":
                case "networkSetPermissionForUser": case "networkSetPermissionForNetwork":
                case "bandwidthSetGlobalAlert": case "bandwidthEnableDataSaver":
                case "interfaceSetCfg": case "interfaceSetEnableIPv6":
                case "setResolverConfiguration": case "flushNetworkCache":
                    if (isOnline()) {
                        out.writeNoException();
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        } catch (ReflectiveOperationException e) {
            Log.w("X8Offline","Missing interface metadata",e);
            return false;
        }
    }
}
