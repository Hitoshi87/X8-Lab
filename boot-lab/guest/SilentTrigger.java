package org.x8lab.guest;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;
import java.lang.reflect.Field;
import java.util.HashMap;

/** Implements the framework test endpoint with zero models and no capture. */
final class SilentTrigger extends Binder {
    static final String API="android.hardware.soundtrigger3.ISoundTriggerHw";
    private final HashMap<Integer,String> ops=new HashMap<>();
    private final Parcelable properties;
    private final Class<?> api;
    private IBinder callback;

    SilentTrigger() throws ReflectiveOperationException {
        attachInterface(null,API);
        api=Class.forName(API);
        for (Field f:Class.forName(API+"$Stub").getDeclaredFields()) {
            if (!f.getName().startsWith("TRANSACTION_")) continue;
            f.setAccessible(true);
            ops.put(f.getInt(null),f.getName().substring(12));
        }
        Class<?> type=Class.forName("android.media.soundtrigger.Properties");
        properties=(Parcelable)type.getConstructor().newInstance();
        type.getField("implementor").set(properties,"X8 Lab");
        type.getField("description").set(properties,"Offline test device");
        type.getField("uuid").set(properties,"4b95fec1-c178-46d8-9f39-26c628723095");
        type.getField("supportedModelArch").set(properties,"");
    }

    @Override protected boolean onTransact(int code,Parcel in,Parcel out,int flags) throws RemoteException {
        String op=ops.get(code);
        if (op==null || out==null) return super.onTransact(code,in,out,flags);
        in.enforceInterface(API);
        Log.i("X8Trigger",op);
        try {
            switch (op) {
                case "getInterfaceVersion":
                    int version=api.getField("VERSION").getInt(null);
                    out.writeNoException(); out.writeInt(version); return true;
                case "getInterfaceHash":
                    String hash=(String)api.getField("HASH").get(null);
                    out.writeNoException(); out.writeString(hash); return true;
                case "registerGlobalCallback":
                    callback=in.readStrongBinder();
                    out.writeNoException(); return true;
                case "getProperties":
                    out.writeNoException(); out.writeTypedObject(properties,0); return true;
                default: return false;
            }
        } catch (ReflectiveOperationException e) {
            Log.e("X8Trigger","Interface metadata unavailable",e);
            return false;
        }
    }
}
