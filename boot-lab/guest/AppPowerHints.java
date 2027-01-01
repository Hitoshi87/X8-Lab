package org.x8lab.guest;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** The guest has no MediaTek power controller. Consume A.90's two one-way
 * foreground notifications locally, without retaining app names or PIDs. */
final class AppPowerHints extends Binder {
    static final String API="vendor.mediatek.hardware.mtkpower_applist.IMtkpower_applist";

    AppPowerHints() { attachInterface(null,API); }

    @Override protected boolean onTransact(int code,Parcel in,Parcel out,int flags) throws RemoteException {
        if (code!=FIRST_CALL_TRANSACTION && code!=FIRST_CALL_TRANSACTION+1)
            return super.onTransact(code,in,out,flags);
        if ((flags & IBinder.FLAG_ONEWAY)==0) return false;
        in.enforceInterface(API);
        // notifyAppState(package, activity, pid, state, uid)
        // notifyAppStateInfo carries one additional int.
        in.readString();
        in.readString();
        int ints=code==FIRST_CALL_TRANSACTION ? 3 : 4;
        if (in.dataAvail()!=ints*4) return false;
        for (int i=0; i<ints; ++i) in.readInt();
        return true;
    }
}
