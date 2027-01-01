package org.x8lab.boot;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.LocalServerSocket;
import java.io.*;
import java.net.InetAddress;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Private guest socket. Only the host Android resolver chooses upstream DNS. */
final class GuestDns implements Closeable {
    private final LocalSocket owner = new LocalSocket();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12));
    private final AtomicInteger replies = new AtomicInteger();
    private volatile boolean closed;

    void start(File socket) throws IOException {
        owner.bind(new LocalSocketAddress(socket.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
        LocalServerSocket server = new LocalServerSocket(owner.getFileDescriptor());
        new Thread(() -> {
            try {
                while (!closed) {
                    LocalSocket client=server.accept();
                    try { pool.execute(() -> serve(client)); }
                    catch (RejectedExecutionException busy) { client.close(); }
                }
            } catch (IOException ignored) {
                if (!closed) android.util.Log.w("X8Dns","Guest DNS listener stopped");
            }
        },"x8-dns").start();
    }
    private void serve(LocalSocket client) {
        try (LocalSocket socket=client) {
            socket.setSoTimeout(2000);
            InputStream in=socket.getInputStream();
            StringBuilder line=new StringBuilder();
            for (;;) {
                int c=in.read();
                if (c==0) break;
                if (c<32 || c>126 || line.length()>=512) return;
                line.append((char)c);
            }
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            boolean ok;
            try { ok=DnsReply.answer(line.toString(),out,InetAddress::getAllByName); }
            catch (java.net.UnknownHostException | NumberFormatException invalid) { ok=false; }
            if (!ok) { out.writeBytes("401\0"); out.writeInt(7); }
            out.flush();
            if (ok) replies.incrementAndGet();
        } catch (IOException ignored) { /* timed out or client closed */ }
    }
    int count() { return replies.get(); }
    public void close() {
        closed=true;
        try { owner.close(); } catch (IOException ignored) {}
        pool.shutdown();
    }
}
