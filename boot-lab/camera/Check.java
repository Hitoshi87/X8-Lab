package org.x8lab.camera;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;

/** Explicit tests from an ordinary ColorOS app, through the guest network and audio stack. */
public final class Check extends Activity {
    private TextView status;
    private Button test;
    private volatile Thread worker;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(24,48,24,48);
        status=new TextView(this);
        status.setTextSize(17);
        status.setText("X8 Lab · Connection and sound\n\nSends a request to https://example.com and plays a short tone at media volume.\n");
        panel.addView(status);
        test=new Button(this);
        test.setText("Test HTTPS and sound");
        test.setOnClickListener(v -> {
            test.setEnabled(false);
            status.setText("Checking DNS and HTTPS…");
            worker=new Thread(this::runChecks,"x8-check");
            worker.start();
        });
        panel.addView(test);
        setContentView(panel);
    }

    @Override public void onPause() {
        Thread t=worker;
        worker=null;
        if (t!=null) { t.interrupt(); test.setEnabled(true); status.setText("Test stopped"); }
        super.onPause();
    }

    private void runChecks() {
        Thread current=Thread.currentThread();
        StringBuilder result=new StringBuilder();
        HttpsURLConnection c=null;
        try {
            result.append("DNS addresses: ").append(InetAddress.getAllByName("example.com").length).append('\n');
            c=(HttpsURLConnection)new URL("https://example.com/").openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            int code=c.getResponseCode();
            result.append("HTTPS: ").append(code).append('\n');
        } catch (Exception e) { result.append("Network: ").append(e.getClass().getSimpleName()).append('\n'); }
        finally { if (c!=null) c.disconnect(); }
        if (worker!=current) return;
        try {
            short[] pcm=new short[48000];
            for (int i=0;i<24000;i++) {
                double gain=Math.min(1.0,Math.min(i,23999-i)/480.0);
                pcm[2*i]=pcm[2*i+1]=(short)(gain*3000*Math.sin(i*Math.PI*880/48000));
            }
            AudioTrack track=new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setSampleRate(48000).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length*2).build();
            try {
                if (track.write(pcm,0,pcm.length)!=pcm.length) throw new IllegalStateException();
                if (worker!=current) return;
                track.play();
                Thread.sleep(700);
                result.append("Guest audio frames: ").append(track.getPlaybackHeadPosition()).append(" / 24000");
            } finally { track.release(); }
        } catch (Exception e) { result.append("Audio: ").append(e.getClass().getSimpleName()); }
        runOnUiThread(() -> {
            if (worker!=current) return;
            worker=null;
            status.setText(result.toString());
            test.setEnabled(true);
        });
    }
}
