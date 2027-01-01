package org.x8lab.guest;

import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.Log;
import java.io.FileDescriptor;
import java.nio.ByteBuffer;

/** Only the private lmkd socket inherited from guest init. Never signal a PID. */
final class MemoryHints {
    static void start() throws Exception {
        int fd=Integer.parseInt(System.getenv("ANDROID_SOCKET_lmkd"));
        if (fd<3) throw new IllegalStateException("Missing guest socket");
        ParcelFileDescriptor listener=ParcelFileDescriptor.adoptFd(fd);
        Os.listen(listener.getFileDescriptor(),2);
        new Thread(() -> {
            byte[] message=new byte[512];
            byte[] count=ByteBuffer.allocate(8).putInt(4).putInt(0).array();
            while (true) {
                try {
                    FileDescriptor client=Os.accept(listener.getFileDescriptor(),null);
                    try {
                        while (Os.read(client,message,0,message.length)>=4) {
                            if (ByteBuffer.wrap(message).getInt()==4) Os.write(client,count,0,count.length);
                        }
                    } finally { Os.close(client); }
                } catch (Exception e) {
                    Log.w("X8Memory","Guest memory hints disconnected",e);
                    android.os.SystemClock.sleep(250);
                }
            }
        },"x8-memory").start();
    }
}
