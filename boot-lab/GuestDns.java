package org.x8lab.boot;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.LocalServerSocket;
import java.io.*;
import java.net.InetAddress;
import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Private guest socket. Only the host Android resolver chooses upstream DNS. */
final class GuestDns implements Closeable {
    private final LocalSocket owner = new LocalSocket();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12));
    private final AtomicInteger replies = new AtomicInteger();
    private volatile boolean closed;

    private final ConnectivityManager networks;
    private final File online;
    private boolean watching;
    private final ConnectivityManager.NetworkCallback events=new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities caps) {
            update(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        }
        @Override public void onLost(Network network) { update(false); }
    };

    GuestDns(android.content.Context ctx,File marker) {
        networks=ctx.getSystemService(ConnectivityManager.class);
        online=marker;
    }

    private synchronized void update(boolean connected) {
        if (closed) return;
        try {
            if (connected) online.createNewFile();
            else Files.deleteIfExists(online.toPath());
        } catch (IOException e) { android.util.Log.w("X8Dns","Guest link state unavailable",e); }
    }

    private InetAddress[] resolve(String name) throws IOException {
        Network current=networks.getActiveNetwork();
        if (current==null) throw new java.net.UnknownHostException(name);
        return current.getAllByName(name);
    }

    void start(File socket) throws IOException {
        NetworkCapabilities caps=networks.getNetworkCapabilities(networks.getActiveNetwork());
        update(caps!=null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        networks.registerDefaultNetworkCallback(events);
        watching=true;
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
            try { ok=DnsReply.answer(line.toString(),out,this::resolve); }
            catch (java.net.UnknownHostException | NumberFormatException invalid) { ok=false; }
            if (!ok) { out.writeBytes("401\0"); out.writeInt(7); }
            out.flush();
            if (ok) replies.incrementAndGet();
        } catch (IOException ignored) { /* timed out or client closed */ }
    }
    int count() { return replies.get(); }
    public void close() {
        closed=true;
        if (watching) {
            try { networks.unregisterNetworkCallback(events); }
            catch (RuntimeException e) { android.util.Log.w("X8Dns","Link callback already gone",e); }
        }
        try { owner.close(); } catch (IOException ignored) {}
        pool.shutdown();
    }
}
