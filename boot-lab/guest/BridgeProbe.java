package org.x8lab.guest;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import java.io.File;
import java.net.*;
import java.nio.file.Files;

/** Explicit ADB diagnostic. Run in the guest, with the host audio endpoint muted. */
final class BridgeProbe {
    static void start() {
        File dir=new File("/run/user/1000");
        if (!new File(dir,"probe").isFile()) return;
        new Thread(() -> {
            StringBuilder result=new StringBuilder();
            try {
                for (int i=0;i<75 && !new File(dir,"probe-go").exists();i++) Thread.sleep(1000);
                if (!new File(dir,"probe-go").exists()) return;
                try (Socket socket=new Socket()) {
                    InetAddress[] addresses=InetAddress.getAllByName("example.com");
                    result.append("dns=").append(addresses.length);
                    for (InetAddress address:addresses) if (address instanceof Inet4Address) {
                        socket.connect(new InetSocketAddress(address,443),3000);
                        result.append(" tcp=connected");
                        break;
                    }
                } catch (Exception e) { result.append(" network=").append(e.getClass().getSimpleName()); }
                Files.write(new File(dir,"probe-result").toPath(),result.toString().getBytes("UTF-8"));
                try {
                    short[] samples=new short[48000];
                    for (int i=0;i<samples.length;i+=2)
                        samples[i]=samples[i+1]=(short)(1500*Math.sin(i*Math.PI*440/48000));
                    AudioTrack track=new AudioTrack(AudioManager.STREAM_MUSIC,48000,
                            AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT,
                            19200,AudioTrack.MODE_STREAM);
                    try {
                        track.play();
                        result.append(" samples=").append(track.write(samples,0,samples.length));
                        Thread.sleep(350);
                        result.append(" guestFrames=").append(track.getPlaybackHeadPosition());
                    } finally { track.release(); }
                } catch (Throwable e) { result.append(" audio=").append(e.getClass().getSimpleName()); }
                Files.write(new File(dir,"probe-result").toPath(),result.toString().getBytes("UTF-8"));
            } catch (Exception ignored) { /* A stopped trial has no result. */ }
        },"x8-probe").start();
    }
}
