package android.net.connectivity.com.android.net.module.util;

import java.util.Arrays;

/** JVM fixture for the in-memory guest table. No Android dependencies. */
public final class BpfMap {
    private static native int nativeBpfFdGet(String name,int flags,int ks,int vs);
    private static native boolean nativeFindMapEntry(int id,byte[] key,byte[] out);
    private static native void nativeWriteToMapEntry(int id,byte[] key,byte[] data,int mode);
    private static native boolean nativeGetNextMapKey(int id,byte[] key,byte[] out);
    private static native boolean nativeDeleteMapEntry(int id,byte[] key);
    private static native void nativeSynchronizeKernelRCU();

    public static void main(String[] args) {
        System.load(args[0]);
        int a=nativeBpfFdGet("test1",0,2,2);
        int b=nativeBpfFdGet("test2",0,2,2);
        assert a!=b && a==nativeBpfFdGet("test1",0,2,2);
        byte[] key={1,2}, other={3,4}, value={5,6}, out=new byte[2];
        assert !nativeGetNextMapKey(a,null,out);
        nativeWriteToMapEntry(a,key,value,1);
        assert !nativeFindMapEntry(b,key,out);
        assert nativeFindMapEntry(a,key,out) && Arrays.equals(value,out);
        nativeWriteToMapEntry(a,key,other,2);
        assert nativeFindMapEntry(a,key,out) && Arrays.equals(other,out);
        nativeWriteToMapEntry(a,other,value,0);
        nativeSynchronizeKernelRCU();
        assert nativeGetNextMapKey(a,null,out) && Arrays.equals(key,out);
        assert nativeGetNextMapKey(a,key,out) && Arrays.equals(other,out);
        assert !nativeGetNextMapKey(a,other,out);
        try {
            nativeFindMapEntry(a,key,new byte[1]);
            throw new AssertionError("short buffer accepted");
        } catch (IllegalStateException expected) { }
        assert nativeDeleteMapEntry(a,key) && !nativeDeleteMapEntry(a,key);
        assert !nativeFindMapEntry(a,key,out);
        System.out.println("Guest table checks passed");
    }
}
