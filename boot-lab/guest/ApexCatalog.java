package org.x8lab.guest;

import android.os.Binder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.LinkedHashMap;

/** Read-only metadata for the two factory packages staged in this profile.
 * Does not install, activate, update or modify any APEX on the host. */
final class ApexCatalog extends Binder {
    private static final String NAME="android.apex.IApexService";
    private final HashMap<Integer,String> methods=new HashMap<>();
    private final LinkedHashMap<String,Parcelable> packages=new LinkedHashMap<>();

    ApexCatalog() throws ReflectiveOperationException {
        attachInterface(null,NAME);
        for (Field f:Class.forName(NAME+"$Stub").getDeclaredFields()) {
            if (!f.getName().startsWith("TRANSACTION_")) continue;
            f.setAccessible(true);
            methods.put(f.getInt(null),f.getName().substring("TRANSACTION_".length()));
        }
        Class<?> info=Class.forName("android.apex.ApexInfo");
        for (String n:new String[]{"com.android.tethering","com.android.wifi"}) {
            String path="/system/apex/"+n+".apex";
            if (!new File(path).isFile() || !new File("/apex/"+n+"/priv-app").isDirectory())
                throw new IllegalStateException("Missing module "+n);
            Parcelable item=(Parcelable)info.getConstructor().newInstance();
            info.getField("moduleName").set(item,n);
            info.getField("modulePath").set(item,path);
            info.getField("preinstalledModulePath").set(item,path);
            info.getField("versionCode").setLong(item,352090000L);
            info.getField("versionName").set(item,"");
            info.getField("isFactory").setBoolean(item,true);
            info.getField("isActive").setBoolean(item,true);
            packages.put(n,item);
        }
    }

    @Override protected boolean onTransact(int code,Parcel in,Parcel out,int flags)
            throws RemoteException {
        String operation=methods.get(code);
        if (out==null || operation==null) return super.onTransact(code,in,out,flags);
        in.enforceInterface(NAME);
        Log.i("X8Apex",operation);
        switch (operation) {
            case "getActivePackages": case "getAllPackages":
                out.writeNoException();
                out.writeTypedArray(packages.values().toArray(new Parcelable[0]),0);
                return true;
            case "getActivePackage":
                out.writeNoException();
                out.writeTypedObject(packages.get(in.readString()),0);
                return true;
            case "getSessions":
                out.writeNoException();
                out.writeInt(0);
                return true;
            case "markBootCompleted":
                // There are no staged installs or checkpoints to commit.
                out.writeNoException();
                return true;
            default:
                out.writeException(new UnsupportedOperationException("Read-only APEX catalog: "+operation));
                return true;
        }
    }
}
