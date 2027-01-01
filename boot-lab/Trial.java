package org.x8lab.boot;

import android.content.Context;
import android.system.Os;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.*;

/** Disposable boot experiment, separate from the release app and its production gate. */
final class Trial {
    static final String PIN = "033f1f78e7d8179a6f20a5b4e6544d334639dff50108f2bc8e883bd614070b38";
    static final String FRAMEWORK = "46f2930ae277106d2c4c4107cb9e0df06da276829545badcc9bbd2d43ba47e6a";
    static final String SERVICES = "421366e826b204894318ce745a46f013828d35a7483de2e2f4f69de96ca8c603";
    static final String AUDIO = "0bf810d40a815734df3915804ed038625056c68c44a0d46a07bf752b99c743f7";

    static String matchBundleName(String sha256) {
        if (PIN.equals(sha256)) return "a90.zip";
        if (FRAMEWORK.equals(sha256)) return "framework.zip";
        if (SERVICES.equals(sha256)) return "services.zip";
        if (AUDIO.equals(sha256)) return "audio.zip";
        return null;
    }

    static String importBundle(Context ctx, InputStream src) throws Exception {
        File part = File.createTempFile("import-", ".part", ctx.getFilesDir());
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
            for (int n; (n = src.read(buf)) > 0; ) {
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        } catch (Throwable t) {
            part.delete();
            throw t;
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
        String digest = hex.toString();
        String targetName = matchBundleName(digest);
        if (targetName == null) {
            part.delete();
            throw new IOException("SHA-256 không khớp gói A.90 đã kiểm: " + digest.substring(0, 16) + "…");
        }
        File dest = new File(ctx.getFilesDir(), targetName);
        if (!part.renameTo(dest)) {
            part.delete();
            throw new IOException("Không thể lưu " + targetName);
        }
        return targetName;
    }

    String installApk(InputStream src) throws Exception {
        if (!interactive || dataDir == null) throw new IllegalStateException("ColorOS chưa sẵn sàng");
        File dest = new File(dataDir, "local/tmp/user-install.apk");
        Files.createDirectories(dest.getParentFile().toPath());
        byte[] buf = new byte[65536];
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(dest))) {
            for (int n; (n = src.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        Os.chmod(dest.getPath(), 0644);
        Process p = guest("apk-install", false, "/system/bin/cmd", "package", "install", "-r", "/data/local/tmp/user-install.apk");
        if (!p.waitFor(30000, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly();
            return "TIMEOUT";
        }
        dest.delete();
        String out = read("apk-install");
        log.accept("apk-install rc=" + p.exitValue() + "\n" + out);
        return out.isEmpty() ? ("rc=" + p.exitValue()) : out;
    }
    private static final String CONFIG =
        "dir.lab = /system/bin\ndir.lab = /vendor/bin/hw\ndir.lab = /system_ext/bin\n[lab]\n" +
        "additional.namespaces = sphal\n" +
        "namespace.sphal.visible = true\nnamespace.sphal.isolated = true\n" +
        "namespace.sphal.search.paths = /vendor/lib64:/vendor/lib64/egl:/vendor/lib64/hw\n" +
        "namespace.sphal.permitted.paths = /vendor/lib64\n" +
        "namespace.sphal.links = default\nnamespace.sphal.link.default.allow_all_shared_libs = true\n" +
        "namespace.default.isolated = true\n" +
        "namespace.default.search.paths = /system/lib64:/system_ext/lib64:/system/apex/com.android.os.statsd/lib64:/system/apex/com.android.i18n/lib64:/vendor/lib64:/vendor/lib64/egl:/vendor/lib64/hw:/system/apex/com.android.runtime/lib64/bionic\n" +
        "namespace.default.permitted.paths = /system/lib64:/system_ext/lib64:/vendor/lib64:/system/apex:/apex\n";

    final Context ctx;
    final Consumer<String> log;
    final Consumer<File> display;
    final File lib, work, ipc;
    File root, dataDir, devDir, runDir, tmpDir;
    final List<Process> processes = new ArrayList<>();
    private final java.util.concurrent.ArrayBlockingQueue<String[]> inputs =
            new java.util.concurrent.ArrayBlockingQueue<>(6);
    private final java.util.concurrent.ArrayBlockingQueue<String> directQueue =
            new java.util.concurrent.ArrayBlockingQueue<>(128);
    private volatile PrintWriter directInput;
    private volatile boolean interactive;
    private volatile boolean stopRequested;
    private volatile Runnable onReady;
    private int dispW = 540, dispH = 1080;
    private boolean setupWizard;
    private boolean liveNetwork;
    private GuestDns dns;
    private Thread audioWorker;
    private volatile long pcmBytes, nonzeroBytes, playedFrames;
    boolean probe;
    private volatile GuestCamera cameraBridge;
    boolean showCheck() {
        return interactive && inputs.offer(new String[]{"check"});
    }
    boolean showCamera(boolean front) {
        return interactive && cameraEnabled && inputs.offer(new String[]{"camera",front ? "front" : "rear"});
    }
    void closeCamera() {
        GuestCamera cam=cameraBridge;
        if (cam!=null) cam.stop();
    }
    private boolean cameraEnabled;
    void setCameraEnabled(boolean enabled) { cameraEnabled = enabled; }

    void setDisplaySize(int w, int h) {
        if (w >= 480 && w <= 1080 && h >= 960 && h <= 1440) {
            dispW = w & ~3;
            dispH = h & ~7;
        }
    }
    void setSetupWizard(boolean enable) { setupWizard = enable; }
    void setOnReady(Runnable callback) { onReady = callback; }
    void requestStop() {
        stopRequested = true;
        inputs.offer(new String[]{"__stop__"});
        directQueue.offer("__stop__");
    }

    boolean touchEvent(int action, int x, int y) {
        if (!interactive || directInput == null) return false;
        if (x < 0 || x >= dispW || y < 0 || y >= dispH) return false;
        directQueue.offer("T " + action + " " + x + " " + y);
        return true;
    }

    void gesture(int x,int y,int endX,int endY,long elapsed) {
        if (!interactive || x<0 || endX<0 || x>=dispW || endX>=dispW ||
                y<0 || endY<0 || y>=dispH || endY>=dispH) return;
        int ms = (int)Math.max(70,Math.min(1000,elapsed));
        String sx=Integer.toString(x), sy=Integer.toString(y);
        if (Math.abs(x-endX)+Math.abs(y-endY)<16 && ms<450)
            inputs.offer(new String[]{"tap",sx,sy});
        else inputs.offer(new String[]{"swipe",sx,sy,Integer.toString(endX),Integer.toString(endY),Integer.toString(ms)});
    }

    void keyevent(int keyCode) {
        if (!interactive) return;
        if (directInput != null) {
            directQueue.offer("K " + keyCode);
            return;
        }
        inputs.offer(new String[]{"keyevent",Integer.toString(keyCode)});
    }

    private void startDirectInput(File fifo) {
        if (!fifo.exists()) return;
        Thread t = new Thread(() -> {
            try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(fifo)))) {
                directInput = pw;
                while (!stopRequested) {
                    String line = directQueue.poll(250, TimeUnit.MILLISECONDS);
                    if (line == null) continue;
                    if ("__stop__".equals(line)) break;
                    pw.println(line);
                    pw.flush();
                }
            } catch (Exception ignored) {
            } finally {
                directInput = null;
            }
        }, "x8-input-tx");
        t.setDaemon(true);
        t.start();
    }

    private void dispatchInput(String[] args) throws Exception {
        if (args.length==0 || "__stop__".equals(args[0])) return;
        if ("check".equals(args[0])) {
            closeCamera();
            check("open-check","/system/bin/cmd","activity","start","-n","org.x8lab.camera/.Check");
            return;
        }
        if ("camera".equals(args[0])) {
            closeCamera();
            cameraBridge=new GuestCamera(ctx,new File(root,"run/user/1000/x8-cam0.shm"));
            if (cameraBridge.start("front".equals(args[1]))) check("open-camera","/system/bin/cmd","activity","start","-f","0x10008000","-n","org.x8lab.camera/.Preview");
            else log.accept("Camera unavailable");
            return;
        }
        // This command runs inside the guest's private Binder session.
        // No host InputManager, shell strings or host shell privileges.
        String[] cmd = new String[args.length+2];
        cmd[0]="/system/bin/cmd";
        cmd[1]="input";
        System.arraycopy(args,0,cmd,2,args.length);
        check("gesture",cmd);
    }

    Trial(Context context, Consumer<File> display, Consumer<String> log) throws IOException {
        ctx = context;
        this.display = display;
        this.log = log;
        lib = new File(ctx.getApplicationInfo().nativeLibraryDir);
        work = Files.createTempDirectory(ctx.getCacheDir().toPath(), "b").toFile();
        root = new File(work, "r");
        ipc = new File(work, "i");
        devDir = new File(work, "dev");
        runDir = new File(work, "run");
        tmpDir = new File(work, "tmp");
        dataDir = new File(work, "data");
    }

    private String expectedStamp() {
        long updated = 0;
        try {
            updated = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
        } catch (Exception ignored) {}
        return "v1|" + updated + "|" + PIN + "|" + FRAMEWORK + "|" + SERVICES + "|" + AUDIO;
    }

    static void resetPersistentData(Context ctx) throws IOException {
        File dir = new File(ctx.getFilesDir(), "guest-data");
        if (dir.exists()) deleteTree(dir);
    }

    private static void deleteTree(File path) throws IOException {
        if (Files.isDirectory(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            File[] children = path.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        Files.deleteIfExists(path.toPath());
    }

    private void ensureDataLayout(File data) throws Exception {
        for (String d : ("system misc/logd misc/audioserver misc/gatekeeper misc/keystore " +
                "misc/storaged misc/media vendor/audio dalvik-cache/arm64 resource-cache " +
                "user user_de/0 misc/profiles misc/apexdata/com.android.art/dalvik-cache/arm64 " +
                "system_ce/0 system_de/0 app local/tmp apex/sessions apex/active apex/decompressed " +
                "apex/backup apex/ota_reserved misc/installd misc/profiles/cur/0 misc/profiles/ref " +
                "app-private app-ephemeral media/0 data vendor_de/0 vendor_ce/0 misc/wifi " +
                "misc_ce/0/wifi misc/apexdata/com.android.wifi misc_ce/0/apexdata/com.android.wifi " +
                "app-staging misc_ce/0 misc_de/0 misc/user/0 storage_area").split(" "))
            Files.createDirectories(new File(data, d).toPath());
        Path user0 = new File(data, "user/0").toPath();
        if (!Files.exists(user0, LinkOption.NOFOLLOW_LINKS)) Os.symlink("/data/data", user0.toString());
        Files.deleteIfExists(new File(data, "local/tmp/x8-audio.pid").toPath());
        Files.deleteIfExists(new File(data, "local/tmp/audioserver.pid").toPath());
    }

    private void prepareEphemeral() throws Exception {
        File dev = new File(root, "dev");
        if (dev.exists()) deleteTree(dev);
        for (String d : "socket input pts binderfs ashmem-tmp zygote".split(" "))
            Files.createDirectories(new File(dev, d).toPath());
        for (String b : "binder vndbinder hwbinder".split(" "))
            Os.symlink("binderfs/" + b, new File(dev, b).getPath());
        for (String b : "kmsg null zero random urandom".split(" "))
            Files.createFile(new File(dev, b).toPath());
        File run = new File(root, "run");
        if (run.exists()) deleteTree(run);
        File runUser = new File(run, "user/1000");
        Files.createDirectories(runUser.toPath());
        try {
            Process mk = new ProcessBuilder("/system/bin/mkfifo", new File(runUser, "x8-input").getPath()).start();
            mk.waitFor(1000, TimeUnit.MILLISECONDS);
            Process mka = new ProcessBuilder("/system/bin/mkfifo", new File(runUser, "x8-audio-pcm").getPath()).start();
            mka.waitFor(1000, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {}
        Files.write(new File(root, "system/etc/resolv.conf").toPath(),
                "nameserver 8.8.8.8\nnameserver 1.1.1.1\n".getBytes("UTF-8"));
        File tmp = new File(root, "tmp");
        if (tmp.exists()) deleteTree(tmp);
        Files.createDirectories(tmp.toPath());
        File vprop = new File(root, "vendor/build.prop");
        if (vprop.isFile()) {
            String vp = new String(Files.readAllBytes(vprop.toPath()), "UTF-8")
                    .replaceAll("(?m)^waydroid\\.display_width=.*$", "waydroid.display_width=" + dispW)
                    .replaceAll("(?m)^waydroid\\.display_height=.*$", "waydroid.display_height=" + dispH);
            Files.write(vprop.toPath(), vp.getBytes("UTF-8"));
        }
        toggleOptionalPrivApp("x8-bootreg.apk", "OplusBootReg", "OplusBootReg.apk", setupWizard);
        toggleOptionalPrivApp("x8-findmyphone.apk", "FindMyPhone", "FindMyPhone.apk", setupWizard);
    }

    private void toggleOptionalPrivApp(String parkedName, String dirName, String apkName, boolean enable) throws IOException {
        File parked = new File(root, "system_ext/etc/" + parkedName);
        File activeDir = new File(root, "system_ext/priv-app/" + dirName);
        File activeApk = new File(activeDir, apkName);
        if (enable) {
            if (parked.isFile() && !activeApk.isFile()) {
                Files.createDirectories(activeDir.toPath());
                parked.renameTo(activeApk);
            }
        } else {
            if (activeApk.isFile() && !parked.isFile()) activeApk.renameTo(parked);
            if (activeDir.isDirectory()) deleteTree(activeDir);
        }
    }

    private final Properties env = new Properties();
    private final List<String> modules = new ArrayList<>();
    static boolean embedded(Context ctx) {
        try (android.content.res.AssetFileDescriptor fd=ctx.getAssets().openFd("rom/a90.zip")) {
            return fd.getLength()>0;
        } catch (IOException absent) { return false; }
    }
    private InputStream openBundle(String name) throws IOException {
        return embedded(ctx) ? ctx.getAssets().open("rom/"+name,android.content.res.AssetManager.ACCESS_STREAMING) :
                new FileInputStream(new File(ctx.getFilesDir(),name));
    }
    private void extract(String name,String pin) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (InputStream input = openBundle(name)) {
            for (int n; (n = input.read(buf)) > 0; ) hash.update(buf,0,n);
        }
        StringBuilder id = new StringBuilder();
        for (byte b : hash.digest()) id.append(String.format(Locale.ROOT,"%02x",b));
        if (!pin.contentEquals(id)) throw new IOException("Sai SHA-256 gói A.90");
        log.accept("PKB110 A.90  ·  "+name+" SHA-256 OK");
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(openBundle(name)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                // The private guest has no physical MediaTek power controller.
                if (e.getName().equals("vendor/etc/vintf/manifest/power-mediatek.xml")) continue;
                if (e.getName().startsWith("system/lib64/") && e.getName().endsWith("_angle.so")) continue;
                Path target = root.toPath().resolve(e.getName()).normalize();
                if (!target.startsWith(root.toPath()) || e.isDirectory()) throw new IOException("Invalid path");
                Files.createDirectories(target.getParent());
                if (name.equals("audio.zip") && e.getName().startsWith("vendor/etc/") && e.getName().endsWith(".xml"))
                    Files.copy(zip,target,StandardCopyOption.REPLACE_EXISTING);
                else Files.copy(zip, target);
                // Match the ROM's read-only code files. App UIDs must not
                // inherit writable JARs or APKs from the extraction process.
                String path=e.getName();
                boolean code=path.endsWith(".jar") || path.endsWith(".apk") ||
                        path.endsWith(".apex") || path.endsWith(".dex");
                Os.chmod(target.toString(),code ? 0444 : path.contains("/bin/") ? 0755 : 0644);
            }
        }
    }
    private void prepare(boolean graphics,boolean framework,boolean live) throws Exception {
        Files.createDirectory(ipc.toPath());
        Files.createDirectory(new File(work,"tawcroot").toPath());
        if (framework) {
            dataDir = live ? new File(ctx.getFilesDir(), "guest-data") : new File(work, "data");
            boolean existingData = live && new File(dataDir, "system/packages.xml").isFile();
            ensureDataLayout(dataDir);
            if (live) log.accept(existingData ? "Dùng dữ liệu khách đã lưu (persistent /data)." : "Khởi tạo dữ liệu khách mới.");
            File cachedRoot = new File(ctx.getFilesDir(), "rootfs-v1");
            File stampFile = new File(cachedRoot, ".stamp");
            String want = expectedStamp();
            if (stampFile.isFile() && want.equals(new String(Files.readAllBytes(stampFile.toPath()), "UTF-8").trim())) {
                root = cachedRoot;
                prepareEphemeral();
                log.accept("Dùng lại hệ thống PKB110 A.90 đã giải nén.");
                try (InputStream in = new FileInputStream(new File(root, "system/etc/x8-classpaths"))) {
                    env.load(in);
                }
                for (String a : Objects.requireNonNull(new File(root, "system/apex").list())) {
                    if (!a.endsWith(".apex")) modules.add(a);
                }
                return;
            }
            File part = new File(ctx.getFilesDir(), "rootfs-v1.part");
            if (part.exists()) deleteTree(part);
            root = part;
            Files.createDirectory(root.toPath());
        } else {
            Files.createDirectory(root.toPath());
        }
        extract("a90.zip",PIN);
        if (framework) {
            log.accept("Đang nạp ART và framework…");
            extract("framework.zip",FRAMEWORK);
            extract("services.zip",SERVICES);
            extract("audio.zip",AUDIO);
            for (String dir:new String[]{"product/app/SmartSideBar","system/priv-app/LocalTransport",
                    "product/app/SogouInput_U_Product","system_ext/priv-app/GlobalSearch",
                    "system_ext/app/WallpaperChooser"}) {
                File optional=new File(root,dir);
                if (optional.isDirectory()) deleteTree(optional);
            }
            // Product class loaders lack bionic links in this minimal rootfs.
            // Keep the original APKs together in the guest system app namespace.
            Path systemApps=Files.createDirectories(root.toPath().resolve("system/app"));
            for (String app:new String[]{"Browser","WebViewGoogle64CN","TrichromeLibrary64CN"}) {
                Files.move(root.toPath().resolve("product/app/"+app),systemApps.resolve(app));
            }
            // A.90 also searches system_ext and Bluetooth-specific policy variants.
            // Keep all lookups on the emulator's 48 kHz stereo PCM speaker.
            Path vendorEtc = root.toPath().resolve("vendor/etc");
            Path primary = vendorEtc.resolve("primary_audio_policy_configuration.xml");
            String policy = new String(Files.readAllBytes(primary), "UTF-8")
                    .replace("8000 11025 16000 32000 44100 48000","48000")
                    .replace("AUDIO_CHANNEL_OUT_MONO AUDIO_CHANNEL_OUT_STEREO","AUDIO_CHANNEL_OUT_STEREO");
            Files.write(primary,policy.getBytes("UTF-8"));
            for (String part : new String[]{"vendor","system_ext","system","odm"}) {
                Path dst=root.toPath().resolve(part+"/etc");
                if (!Files.isDirectory(dst)) continue;
                try (DirectoryStream<Path> paths=Files.newDirectoryStream(dst,"audio_policy_configuration*.xml")) {
                    for (Path path:paths) {
                        if (path.equals(vendorEtc.resolve("audio_policy_configuration.xml"))) continue;
                        Files.copy(vendorEtc.resolve("audio_policy_configuration.xml"),path,StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                if (!dst.equals(vendorEtc)) for (String n:new String[]{"primary_audio_policy_configuration.xml",
                        "r_submix_audio_policy_configuration.xml","bluetooth_audio_policy_configuration_7_0.xml",
                        "audio_policy_volumes.xml","default_volume_tables.xml"})
                    Files.copy(vendorEtc.resolve(n),dst.resolve(n),StandardCopyOption.REPLACE_EXISTING);
            }
            Path tinyalsa=new File(root,"vendor/lib64/libtinyalsav2.so").toPath();
            Files.copy(new File(lib,"libx8_tinyalsa.so").toPath(),tinyalsa,StandardCopyOption.REPLACE_EXISTING);
            Os.chmod(tinyalsa.toString(),0644);
            Files.createDirectories(new File(root,"data/misc/audioserver").toPath());
            Files.createDirectories(new File(root,"data/misc/gatekeeper").toPath());
            Files.createDirectories(new File(root,"data/misc/keystore").toPath());
            Files.createDirectories(new File(root,"data/misc/storaged").toPath());
            Files.createDirectories(new File(root,"data/misc/media").toPath());
            Files.createDirectories(new File(root,"data/vendor/audio").toPath());
            // A declared HAL makes waitForDeclaredService block until it
            // exists. Advertise only the devices provided by this guest.
            for (String part : new String[]{"vendor","odm"}) {
                Path v = new File(root,part+"/etc/vintf").toPath();
                if (!Files.isDirectory(v)) continue;
                for (String sub:new String[]{"","manifest"}) {
                    Path dir=v.resolve(sub);
                    if (!Files.isDirectory(dir)) continue;
                    try (DirectoryStream<Path> xml=Files.newDirectoryStream(dir,sub.isEmpty() ? "manifest*.xml":"*.xml")) {
                        for (Path item:xml) {
                            String n=item.getFileName().toString();
                            if (part.equals("vendor") && (n.equals("gralloc1.xml") ||
                                    n.equals("android.hardware.health-service.example.xml"))) continue;
                            Files.delete(item);
                        }
                    }
                }
            }
            Path hw = new File(root,"vendor/etc/vintf/manifest").toPath();
            Files.write(hw.resolveSibling("manifest.xml"),
                    "<manifest version=\"8.0\" type=\"device\" target-level=\"202404\"/>".getBytes("UTF-8"));
            try (InputStream in=ctx.getAssets().open("devices.xml")) {
                Files.copy(in,hw.resolve("x8-devices.xml"));
            }
            // Only private regular files. Never bind the host's /sys/power.
            Path power = new File(root,"sys/power").toPath();
            Files.createDirectories(power);
            for (String file:"wake_lock wake_unlock".split(" ")) Files.createFile(power.resolve(file));
            // Fixed emulator battery for the guest AIDL Health service. No
            // hardware power supply is exposed to the test processes.
            Path supply = new File(root,"sys/class/power_supply").toPath();
            Files.createDirectories(supply.resolve("battery"));
            Files.createDirectories(supply.resolve("usb"));
            for (String pair:("battery/type=Battery battery/status=Charging battery/health=Good " +
                    "battery/present=1 battery/capacity=75 battery/voltage_now=3900000 battery/temp=250 " +
                    "battery/technology=Li-ion usb/type=USB usb/online=1").split(" ")) {
                String[] kv=pair.split("=");
                Files.write(supply.resolve(kv[0]),(kv[1]+"\n").getBytes("UTF-8"));
            }
            try (InputStream in=new FileInputStream(new File(root,"system/etc/x8-classpaths"))) {
                env.load(in);
            }
            for (String d : ("data/dalvik-cache/arm64 data/resource-cache data/user data/user_de/0 data/misc/profiles " +
                    "data/misc/apexdata/com.android.art/dalvik-cache/arm64 data/system_ce/0 data/system_de/0 " +
                    "data/app data/local/tmp dev/ashmem-tmp dev/zygote external mnt/expand " +
                    "metadata/apex/sessions data/apex/sessions data/apex/active data/apex/decompressed " +
                    "data/apex/backup data/apex/ota_reserved data/misc/installd data/misc/profiles/cur/0 " +
                    "data/misc/profiles/ref data/app-private data/app-ephemeral data/media/0 data/data " +
                    "data_mirror/data_ce/null/0 data_mirror/data_de/null data_mirror/misc_ce/null data_mirror/misc_de/null " +
                    "data/storage_area data_mirror/storage_area data_mirror/cur_profiles data_mirror/ref_profiles " +
                    "data/vendor_de/0 data/vendor_ce/0 data/misc/wifi data/misc_ce/0/wifi " +
                    "data/misc/apexdata/com.android.wifi data/misc_ce/0/apexdata/com.android.wifi " +
                    "data/app-staging data/misc_ce/0 data/misc_de/0 data/misc/user/0 mnt/asec mnt/user/0").split(" "))
                Files.createDirectories(new File(root,d).toPath());
            link("/data/data","data/user/0");
            // Oplus TpdManager reads policy directories before ActivityManager
            // can start apps. A single virtual cluster, no real CPU controls.
            Path cpus=root.toPath().resolve("sys/devices/system/cpu");
            Files.createDirectories(cpus.resolve("cpufreq/policy0"));
            int count=Math.max(1, Runtime.getRuntime().availableProcessors());
            for (String entry:new String[]{"possible","present","online"})
                Files.write(cpus.resolve(entry),("0-"+(count-1)+"\n").getBytes("UTF-8"));
            // Keep ZygoteInitExtImpl's native registrations for app processes.
            // Let ART load classes on demand to keep the parent free of Binder FDs.
            Files.write(root.toPath().resolve("system/etc/preloaded-classes"),new byte[0]);
            Path libs = new File(root,"system/lib64").toPath();
            Files.createDirectory(libs.resolve("x8-real"));
            Path server = libs.resolve("libandroid_servers.so");
            Files.move(server, libs.resolve("x8-real/libandroid_servers.so"));
            Files.copy(new File(lib,"libx8_server.so").toPath(),server);
            // The disconnected profile never loads a CLAT daemon or host network maps.
            Path counters = new File(root,"apex/com.android.tethering/lib64/libservice-connectivity.so").toPath();
            Files.copy(new File(lib,"libx8_offline.so").toPath(),counters,StandardCopyOption.REPLACE_EXISTING);
            Files.copy(new File(lib,"libx8_maps.so").toPath(),counters.resolveSibling(
                    "libandroid_net_connectivity_com_android_net_module_util_jni.so"),StandardCopyOption.REPLACE_EXISTING);
            link("/system_ext/framework/mediatek-services.jar","system/framework/mediatek-services.jar");
            // This guest has a single 64-bit zygote. Do not advertise an
            // unavailable secondary zygote when Framework checks its ABI.
            for (String part : "system vendor product odm system_ext my_product".split(" ")) {
                for (String file : new String[]{"build.prop","etc/build.prop"}) {
                    Path prop = new File(root,part+"/"+file).toPath();
                    if (!Files.isRegularFile(prop)) continue;
                    String text = new String(Files.readAllBytes(prop),"UTF-8")
                            .replaceAll("(?m)^(ro[.][a-z._]*cpu[.]abilist32)=.*$", "$1=")
                            .replaceAll("(?m)^(ro[.][a-z._]*cpu[.]abilist)=.*$", "$1=arm64-v8a")
                            .replaceAll("(?m)^ro[.]sf[.]lcd_density=.*$", "ro.sf.lcd_density=216")
                            .replaceAll("(?m)^ro[.]oplus[.]density[.](fhd|qhd)_default=.*$", "ro.oplus.density.$1_default=216")
                            .replaceAll("(?m)^persist[.]oplus[.]display[.]defaultresolution_density=.*$", "persist.oplus.display.defaultresolution_density=216")
                            .replaceAll("(?m)^ro[.]product[.]locale=.*$", "ro.product.locale=en-US")
                            .replaceAll("(?m)^persist[.]sys[.]locale=.*$", "persist.sys.locale=en-US")
                            .replaceAll("(?m)^ro[.]zygote=.*$", "ro.zygote=zygote64")
                            // There is no second system slot to copy pre-optimized files from.
                            .replaceAll("(?m)^ro[.]cp_system_other_odex=.*$", "ro.cp_system_other_odex=0")
                            // No nested AVF or isolated compilation VM in this app.
                            .replaceAll("(?m)^ro[.]config[.]isolated_compilation_enabled=.*$", "ro.config.isolated_compilation_enabled=false")
                            // Preserve the first process-start exception in the guest's own logd.
                            .replaceAll("(?m)^(persist|ro)[.]logd[.]flowctrl[.]on=.*$", "$1.logd.flowctrl.on=0")
                            // The cache is discarded every time. Let ART use JIT instead.
                            .replaceAll("(?m)^pm[.]dexopt[.]first-boot=.*$", "pm.dexopt.first-boot=skip");
                    Files.write(prop,text.getBytes("UTF-8"));
                }
            }
            for (File f:Objects.requireNonNull(new File(root,"system/framework").listFiles())) {
                if (f.getName().startsWith("boot") && f.getName().endsWith(".vdex"))
                    link("../"+f.getName(),"system/framework/arm64/"+f.getName());
            }
            link("app_process64","system/bin/app_process");
            link("/product","system/product");
            link("/vendor","system/vendor");
            link("/odm","vendor/odm");
        }
        for (String d : ("run/user/1000 data/system data/misc/logd dev/socket dev/input dev/pts proc sys sys/fs/selinux mnt/vendor mnt/product " +
                "system/etc/init/hw system_ext/etc/init vendor/etc/init product/etc/init odm/etc/init " +
                "metadata linkerconfig storage acct config cache tmp dev/binderfs").split(" "))
            Files.createDirectories(new File(root,d).toPath());
        // second_stage creates tmpfs over /apex and /linkerconfig.
        // Root clients and init's children need matching runtime views.
        Files.move(new File(root,"apex").toPath(),new File(root,"system/apex").toPath());
        Files.createDirectory(new File(root,"apex").toPath());
        for (String a : Objects.requireNonNull(new File(root,"system/apex").list())) {
            link("/system/apex/"+a,"apex/"+a);
            if (framework) modules.add(a);
        }
        if (framework) try (InputStream in=ctx.getAssets().open("zygote.rc")) {
            for (String module : new String[]{"com.android.tethering.apex","com.android.wifi.apex"})
                Files.move(new File(root,"system/etc/x8-modules/"+module).toPath(),new File(root,"system/apex/"+module).toPath());
            Files.copy(in,new File(root,"system/etc/init/x8-zygote.rc").toPath());
            try (InputStream dex=ctx.getAssets().open("volumes.jar")) {
                Path jar = new File(root,"system/framework/x8-volumes.jar").toPath();
                Files.copy(dex,jar);
                Os.chmod(jar.toString(),0444);
            }
            try (InputStream ime=ctx.getAssets().open("x8-keyboard.apk")) {
                Path dest=root.toPath().resolve("system/app/X8Keyboard/X8Keyboard.apk");
                Files.createDirectories(dest.getParent());
                Files.copy(ime,dest);
                Os.chmod(dest.toString(),0444);
            }
            try (InputStream apk=ctx.getAssets().open("x8-camera.apk")) {
                Path camera=root.toPath().resolve("product/app/X8Camera/X8Camera.apk");
                Files.createDirectories(camera.getParent());
                Files.copy(apk,camera);
                Os.chmod(camera.toString(),0444);
            }
            // APEX directories are staged, with no device-mapper APEX mounts.
            // The empty registry still has to be a valid VINTF input document.
            Files.createDirectories(new File(root,"bootstrap-apex").toPath());
            // Match the framework's feature list to the virtual device.
            // Hardware-dependent system services check these before startup.
            StringBuilder disabled=new StringBuilder("<config>\n");
            disabled.append("<unavailable-feature name=\"android.software.virtualization_framework\"/>\n");
            for (String hw:("wifi.passpoint wifi.aware wifi.rtt bluetooth bluetooth_le " +
                    "telephony telephony.calling telephony.data telephony.gsm telephony.ims telephony.messaging " +
                    "telephony.radio.access telephony.subscription usb.accessory usb.host location.gps location.network " +
                    "camera.flash camera.level.full camera.concurrent " +
                    "camera.capability.raw camera.capability.manual_sensor camera.capability.manual_post_processing " +
                    "nfc nfc.hce nfc.hcef se.omapi.uicc biometrics.face fingerprint microphone audio.low_latency " +
                    "sensor.accelerometer sensor.barometer sensor.compass sensor.gyroscope sensor.light " +
                    "sensor.proximity sensor.stepcounter sensor.stepdetector sensor.hifi_sensors sensor.dynamic.head_tracker")
                    .split(" "))
                disabled.append("<unavailable-feature name=\"android.hardware.").append(hw).append("\"/>\n");
            Path sysconfig = new File(root,"system/etc/sysconfig").toPath();
            Files.createDirectories(sysconfig);
            Files.write(sysconfig.resolve("x8-lab.xml"),disabled.append("</config>\n").toString().getBytes("UTF-8"));
            Files.write(new File(root,"system/etc/x8-apex-info.xml").toPath(),
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<apex-info-list/>\n".getBytes("UTF-8"));
        }
        copyRuntime("bin/linker64","system/bin/linker64");
        for (String s : "libc.so libdl.so libm.so libdl_android.so".split(" "))
            copyRuntime("lib64/bionic/"+s,"system/lib64/"+s);
        for (String b : "binder vndbinder hwbinder".split(" ")) link("binderfs/"+b,"dev/"+b);
        for (String b : "getprop setprop".split(" ")) link("toolbox","system/bin/"+b);
        for (String b : "id cat ls".split(" ")) link("toybox","system/bin/"+b);
        for (String b : "kmsg null zero random urandom".split(" ")) Files.createFile(new File(root,"dev/"+b).toPath());
        Files.copy(new File(lib,"libdriver_check.so").toPath(),new File(root,"system/bin/x8-check").toPath());
        Os.chmod(new File(root,"system/bin/x8-check").getPath(),0755);
        Files.copy(new File(lib,"libx8_mapper.so").toPath(),new File(root,"system/lib64/libx8_mapper.so").toPath());
        for (String name : "libEGL_angle.so libGLESv1_CM_angle.so libGLESv2_angle.so".split(" "))
            Files.copy(new File(root,"vendor/lib64/egl/"+name).toPath(),new File(root,"system/lib64/"+name).toPath());
        Path alloc = new File(root,"vendor/etc/vintf/manifest/gralloc1.xml").toPath();
        String fragment = new String(Files.readAllBytes(alloc),"UTF-8").replace(" target-level=\"3\"","");
        Files.write(alloc,fragment.getBytes("UTF-8"));
        link("/system/bin","bin");
        link("/system/etc","etc");
        for (String part : "my_manifest my_product my_region my_stock".split(" "))
            link("/"+part,"mnt/vendor/"+part);
        Files.createDirectories(new File(root,"proc/sys/kernel").toPath());
        Files.write(new File(root,"proc/sys/kernel/kptr_restrict").toPath(),"2\n".getBytes("UTF-8"));
        Files.createDirectories(new File(root,"proc/sys/vm").toPath());
        Files.write(new File(root,"proc/sys/vm/mmap_rnd_bits").toPath(),"32\n".getBytes("UTF-8"));
        Files.write(new File(root,"proc/sys/vm/mmap_rnd_compat_bits").toPath(),"16\n".getBytes("UTF-8"));
        link("/system_ext","system/system_ext");
        // No v1 scheduler controllers on an app UID. Keep guest membership
        // on tawcroot's private cgroup2 tree and omit v1 tasks.
        Path etc = new File(root,"system/etc").toPath();
        org.json.JSONObject cg = new org.json.JSONObject(new String(Files.readAllBytes(etc.resolve("cgroups.json")),"UTF-8"));
        cg.put("Cgroups",new org.json.JSONArray());
        Files.write(etc.resolve("cgroups.json"),cg.toString().getBytes("UTF-8"));
        org.json.JSONObject profiles = new org.json.JSONObject(new String(Files.readAllBytes(etc.resolve("task_profiles.json")),"UTF-8"));
        org.json.JSONArray items = profiles.getJSONArray("Profiles");
        for (int i=0; i<items.length(); ++i) {
            org.json.JSONArray actions = items.getJSONObject(i).getJSONArray("Actions");
            for (int j=actions.length()-1; j>=0; --j) {
                String kind = actions.getJSONObject(j).getString("Name");
                if (kind.equals("JoinCgroup") || kind.equals("SetAttribute")) actions.remove(j);
            }
        }
        Files.write(etc.resolve("task_profiles.json"),profiles.toString().getBytes("UTF-8"));
        // The A.90 plat_sepolicy.cil classorder and permissions. This is
        // metadata for guest libselinux, separate from the host kernel.
        // security_check_context writes a candidate guest label to this node.
        Files.createFile(new File(root,"sys/fs/selinux/context").toPath());
        securityClass("service_manager",100,"add find list");
        securityClass("hwservice_manager",101,"add find list");
        if (framework) {
            securityClass("keystore2",103,"add_auth change_password change_user clear_ns clear_uid delete_all_keys early_boot_ended get_attestation_key get_auth_token get_last_auth_time get_state list lock pull_metrics report_off_body reset unlock");
            securityClass("keystore2_key",104,"convert_storage_key_to_ephemeral delete gen_unique_id get_info grant manage_blob rebind req_forced_op update use use_dev_id");
        }
        securityClass("property_service",99,"set");
        securityClass("file",6,"ioctl read write create getattr setattr lock relabelfrom relabelto append map unlink link rename execute quotaon mounton audit_access open execmod watch watch_mount watch_sb watch_with_perm watch_reads execute_no_trans entrypoint");
        for (String d : new String[] {"proc/self/attr", "proc/thread-self/attr"}) {
            Files.createDirectories(new File(root,d).toPath());
            for (String n : "current exec fscreate sockcreate".split(" "))
                Files.write(new File(root,d+"/"+n).toPath(),"u:r:init:s0".getBytes("UTF-8"));
        }
        String config = CONFIG;
        if (framework) {
            List<String> names = new ArrayList<>();
            names.add("system");
            for (String module:modules) names.add(module.replace('.','_'));
            config = "dir.lab = /proc\n" + CONFIG.replace("additional.namespaces = sphal","additional.namespaces = "+String.join(",",names))
                    .replace("namespace.default.isolated = true","namespace.default.visible = true\nnamespace.default.isolated = false");
            for (String ns : names) {
                String prefix="namespace."+ns+".";
                config+=prefix+"visible = true\n"+prefix+"isolated = false\n"+prefix+"links = default\n"+
                        prefix+"link.default.allow_all_shared_libs = true\n";
                if (!ns.equals("system"))
                    config+=prefix+"search.paths = /apex/"+ns.replace('_','.')+"/lib64\n";
            }
        }
        for (String path : new String[]{"linkerconfig/ld.config.txt","system/etc/ld.config.txt",
                "system/etc/ld.config.arm64.txt","system/etc/ld.x8.txt"})
            Files.write(new File(root,path).toPath(), config.getBytes("UTF-8"));
        try (InputStream in=ctx.getAssets().open("composer.xml")) {
            Files.copy(in,new File(root,"vendor/etc/vintf/manifest/composer.xml").toPath());
        }
        Path vendor = new File(root,"vendor/build.prop").toPath();
        String props = new String(Files.readAllBytes(vendor),"UTF-8")
                // This fresh virtual device has no block partitions. Never address the host's disks.
                .replaceAll("(?m)^[a-zA-Z0-9._-]+=/dev/block/.*$", "")
                // 540 px wide at 216 dpi gives SystemUI a 400 dp viewport.
                .replaceAll("(?m)^ro[.]sf[.]lcd_density=.*$", "ro.sf.lcd_density=216")
                .replaceAll("(?m)^ro[.]hardware[.](egl|gralloc|vulkan|hwcomposer)=.*$", "");
        props += "\nro.hardware.egl=angle\nro.hardware.vulkan=pastel\nro.hardware.gralloc=default\n" +
                 "ro.hardware.hwcomposer=waydroid\nsys.use_memfd=true\nwaydroid.xdg_runtime_dir=/run/user/1000\n" +
                 "waydroid.background_start=false\nwaydroid.display_width=540\nwaydroid.display_height=1080\n";
        // A.90's Wi-Fi framework chooses its callback class from the
        // bootloader platform name, even when the radio is unavailable.
        if (framework) props+="\nro.boot.hardware=mt6991\nro.boot.audio.tinyalsa.ignore_output=0\nro.hardware.audio.primary=default\n" +
                "ro.product.locale=en-US\npersist.sys.locale=en-US\nro.product.locale.language=en\nro.product.locale.region=US\n" +
                "net.dns1=8.8.8.8\nnet.dns2=1.1.1.1\n" +
                "ro.surface_flinger.supports_background_blur=0\npersist.sys.sf.disable_blurs=1\n" +
                "debug.sf.nobootanimation=1\n" +
                "dalvik.vm.dex2oat-threads=4\ndalvik.vm.boot-dex2oat-threads=4\n" +
                "debug.soundtrigger_middleware.use_mock_hal=3\n" +
                "persist.sys.usap_pool_enabled=false\n" +
                "persist.device_config.activity_manager.max_cached_processes=0\n" +
                "debug.hwui.renderer=skiagl\nro.zygote.disable_gl_preload=1\nro.logd.size=4M\nro.logd.size.system=8M\n";
        Files.write(vendor,props.getBytes("UTF-8"));
        try (InputStream in = ctx.getAssets().open("init.rc")) {
            Files.copy(in,new File(root,"system/etc/init/hw/init.rc").toPath());
        }
        if (graphics) try (InputStream in = ctx.getAssets().open("graphics.rc")) {
            Files.copy(in,new File(root,"system/etc/init/x8-graphics.rc").toPath());
        }
        if (framework) {
            Files.write(new File(root, ".stamp").toPath(), expectedStamp().getBytes("UTF-8"));
            File cachedRoot = new File(ctx.getFilesDir(), "rootfs-v1");
            if (cachedRoot.exists()) deleteTree(cachedRoot);
            if (!root.renameTo(cachedRoot)) throw new IOException("Không thể lưu bộ nhớ đệm rootfs-v1");
            root = cachedRoot;
            prepareEphemeral();
        }
    }
    private void copyRuntime(String from,String to) throws Exception {
        Files.copy(new File(root,"system/apex/com.android.runtime/"+from).toPath(),new File(root,to).toPath());
        Os.chmod(new File(root,to).getPath(),0755);
    }
    private void securityClass(String name,int n,String perms) throws Exception {
        Path cls = new File(root,"sys/fs/selinux/class/"+name).toPath();
        Files.createDirectories(cls.resolve("perms"));
        Files.write(cls.resolve("index"), Integer.toString(n).getBytes("UTF-8"));
        int i=0;
        for (String key:perms.split(" "))
            Files.write(cls.resolve("perms/"+key), Integer.toString(++i).getBytes("UTF-8"));
    }
    private void link(String from, String to) throws Exception { Os.symlink(from,new File(root,to).getPath()); }

    private Process start(String name,List<String> cmd) throws Exception {
        ProcessBuilder b = new ProcessBuilder(cmd).directory(root);
        b.environment().clear();
        b.environment().put("PATH","/system/bin:/system_ext/bin");
        b.environment().put("HOME","/");
        b.environment().put("ANDROID_ROOT","/system");
        b.environment().put("ANDROID_ART_ROOT","/apex/com.android.art");
        b.environment().put("ANDROID_STORAGE","/storage");
        b.environment().put("ASEC_MOUNTPOINT","/mnt/asec");
        b.environment().put("EXTERNAL_STORAGE","/storage/emulated/0");
        for (String k:env.stringPropertyNames()) b.environment().put(k,env.getProperty(k));
        b.environment().put("ANDROID_DATA","/data");
        b.environment().put("ANDROID_TZDATA_ROOT","/system/apex/com.android.tzdata");
        b.environment().put("ANDROID_I18N_ROOT","/apex/com.android.i18n");
        b.environment().put("ANDROID_RUNTIME_ROOT","/apex/com.android.runtime");
        if (name.equals("drivers")) {
            b.environment().put("LD_LIBRARY_PATH","/system/lib64:/system_ext/lib64:/system/apex/com.android.os.statsd/lib64:/system/apex/com.android.i18n/lib64:/vendor/lib64:/vendor/lib64/egl:/vendor/lib64/hw");
            b.environment().put("LD_PRELOAD","/system/lib64/libhidlbase.so:/system/lib64/libx8_mapper.so");
        }
        b.redirectErrorStream(true).redirectOutput(new File(work,name));
        Process p = b.start();
        processes.add(p);
        p.getOutputStream().close();
        return p;
    }
    private Process guest(String name, boolean init, String... argv) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(lib+"/libtawcroot.so","-r",root.getPath(),"--owners",
                "-b",ipc+":/dev/binderfs","-b","/proc:/proc:ro","-b",root+"/proc/sys:/proc/sys",
                "-b",root+"/proc/self/attr:/proc/self/attr","-b",root+"/proc/thread-self/attr:/proc/thread-self/attr"));
        if (!modules.isEmpty())
            Collections.addAll(cmd,"-b",dataDir.getPath()+":/data");
        for (String a:modules) Collections.addAll(cmd,"-b",root+"/system/apex/"+a+":/apex/"+a+":ro");
        if (!modules.isEmpty())
            Collections.addAll(cmd,"-b",root+"/system/etc/ld.x8.txt:/linkerconfig/ld.config.txt:ro",
                    "-b",root+"/system/etc/x8-config.gz:/proc/config.gz:ro",
                    "-b",root+"/system/etc/x8-apex-info.xml:/bootstrap-apex/apex-info-list.xml:ro",
                    "-b",root+"/system/etc/x8-apex-info.xml:/apex/apex-info-list.xml:ro");
        if (init) {
            Collections.addAll(cmd,"--init","--cgroup","--all-caps");
            if (liveNetwork) cmd.add("--fake-net");
        }
        for (String item : "null zero urandom random".split(" ")) Collections.addAll(cmd,"-b","/dev/"+item+":/dev/"+item);
        cmd.add("--");
        Collections.addAll(cmd,argv);
        return start(name,cmd);
    }
    private String readFileDirect(File f, int limit) throws IOException {
        if (!f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[limit];
            if (f.length()>data.length) in.getChannel().position(f.length()-data.length);
            int n = in.read(data);
            return new String(data,0,Math.max(n,0),"UTF-8").replace((char)0,' ').trim();
        }
    }
    private String read(String file) throws IOException {
        if (file.equals("dev/kmsg")) return readFileDirect(new File(root,"dev/kmsg"), 262144);
        File f = new File(work,file);
        if (!f.isFile()) return "";
        return readFileDirect(f, file.contains("kmsg") || file.equals("art") || file.equals("launcher-log") ? 262144 :
                file.equals("sys-errors") || file.equals("process-log") || file.equals("server-log") || file.equals("services") ||
                file.startsWith("windows") || file.startsWith("activities") || file.equals("app-events") ? 131072 :
                file.equals("logcat") ? 65536 : 12288);
    }
    private void dump(String file) throws IOException {
        String txt = read(file).replaceAll("(?m)^.*Multiple same specifications for .*\\n?", "");
        if (!txt.isEmpty()) log.accept(file+"\n"+txt);
    }
    private String check(String name,String... argv) throws Exception {
        Process p = guest(name,false,argv);
        if (!p.waitFor(4000,TimeUnit.MILLISECONDS)) {
            p.destroyForcibly().waitFor(500,TimeUnit.MILLISECONDS);
            log.accept(name+" TIMEOUT");
            dump(name);
            return "";
        }
        String txt = read(name);
        log.accept(name+" rc="+p.exitValue()+"\n"+txt);
        return p.exitValue()==0 ? txt : "";
    }
    private android.content.ServiceConnection runtime;
    private void startRuntime(File sock) throws Exception {
        android.os.Message start=android.os.Message.obtain();
        start.getData().putStringArray("display",new String[]{"vine_wl","--socket",sock.getPath(),
                "--vinefb",work+"/vinefb","--create",dispW+"x"+dispH,"--input",work+"/input"});
        start.getData().putStringArray("broker",new String[]{"binderd","--timeout","0",ipc.getPath()});
        android.content.ServiceConnection connection=new android.content.ServiceConnection() {
            boolean sent;
            public void onServiceConnected(android.content.ComponentName name,android.os.IBinder binder) {
                if (sent || stopRequested) return;
                sent=true;
                try { new android.os.Messenger(binder).send(start); }
                catch (android.os.RemoteException e) { requestStop(); }
            }
            public void onServiceDisconnected(android.content.ComponentName name) { requestStop(); }
        };
        if (!ctx.bindService(new android.content.Intent(ctx,RuntimeService.class),connection,Context.BIND_AUTO_CREATE))
            throw new IOException("Cannot bind display and broker");
        runtime=connection;
        File ready=new File(ipc,"ready");
        for (int i=0;i<200 && !stopRequested;i++) {
            if (ready.isFile() && sock.exists()) return;
            Thread.sleep(25);
        }
        throw new IOException("Runtime service unavailable");
    }
    private void stop() throws Exception {
        Collections.reverse(processes);
        for (Process p : processes) if (p.isAlive()) {
            p.destroy();
            if (!p.waitFor(300,TimeUnit.MILLISECONDS)) p.destroyForcibly().waitFor(600,TimeUnit.MILLISECONDS);
        }
        // Only our own installed guest interpreter, including init's forked children.
        String exe = new File(lib,"libtawcroot.so").getCanonicalPath();
        for (int pass=0; pass<3; pass++) {
            int count=0;
            for (File dir : Objects.requireNonNull(new File("/proc").listFiles())) {
                if (!dir.getName().matches("[0-9]+")) continue;
                try {
                    if (exe.equals(Os.readlink(dir+"/exe")) && Os.stat(dir.getPath()).st_uid==Os.getuid()) {
                        count++;
                        if (pass<2) Os.kill(Integer.parseInt(dir.getName()),9);
                    }
                } catch (android.system.ErrnoException ignored) {}
            }
            if (count==0) { log.accept("STOP · 0 guest"); return; }
            if (pass==2) throw new IOException("Guest còn chạy: "+count);
            Thread.sleep(160);
        }
    }
    private void dispose(File path) throws IOException {
        deleteTree(path);
    }
    private void startAudioBridge(File fifo) {
        if (!fifo.exists()) return;
        Thread t = new Thread(() -> {
            android.media.AudioTrack track = null;
            try {
                int minBuf = android.media.AudioTrack.getMinBufferSize(
                        48000, android.media.AudioFormat.CHANNEL_OUT_STEREO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT);
                track = new android.media.AudioTrack.Builder()
                        .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new android.media.AudioFormat.Builder()
                                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(48000)
                                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO)
                                .build())
                        .setBufferSizeInBytes(Math.max(minBuf, 16384))
                        .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                        .build();
                if (probe && track.setVolume(0)!=android.media.AudioTrack.SUCCESS) throw new IOException("Cannot mute probe");
                track.play();
                byte[] buf = new byte[4096];
                // O_RDWR avoids a blocking open when no guest has the output device open.
                java.io.FileDescriptor fd=Os.open(fifo.getPath(),android.system.OsConstants.O_RDWR |
                        android.system.OsConstants.O_NONBLOCK | android.system.OsConstants.O_CLOEXEC,0);
                try {
                    while (!stopRequested && !Thread.currentThread().isInterrupted()) {
                        playedFrames=track.getPlaybackHeadPosition() & 0xffffffffL;
                        int n;
                        try { n=Os.read(fd,buf,0,buf.length); }
                        catch (android.system.ErrnoException e) {
                            if (e.errno!=android.system.OsConstants.EAGAIN) throw e;
                            Thread.sleep(6);
                            continue;
                        }
                        for (int i=0;i<n;i++) if (buf[i]!=0) nonzeroBytes++;
                        for (int pos=0;pos<n;) {
                            int sent=track.write(buf,pos,n-pos);
                            if (sent<=0) throw new IOException("AudioTrack write: "+sent);
                            pos+=sent;
                            pcmBytes+=sent;
                        }
                    }
                } finally { Os.close(fd); }
            } catch (InterruptedException done) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                android.util.Log.w("X8Audio","PCM receiver stopped",e);
            } finally {
                if (track != null) {
                    try { track.stop(); track.release(); } catch (Throwable ignored) {}
                }
            }
        }, "x8-audio-rx");
        audioWorker=t;
        t.setDaemon(true);
        t.start();
    }

    void run(boolean graphics,boolean framework) throws Exception {
        run(graphics,framework,false);
    }
    void run(boolean graphics,boolean framework,boolean live) throws Exception {
        liveNetwork = live || probe;
        try {
            prepare(graphics,framework,live);
            if (liveNetwork) {
                dns=new GuestDns(ctx,new File(root,"run/user/1000/x8-net-online"));
                dns.start(new File(root,"dev/socket/dnsproxyd"));
                if (probe) Files.createFile(new File(root,"run/user/1000/probe").toPath());
                startAudioBridge(new File(root, "run/user/1000/x8-audio-pcm"));
            }
            if (graphics) {
                File sock = new File(root,"run/user/1000/wayland-0");
                if (live) startRuntime(sock);
                else {
                    Process wayland = start("wayland",Arrays.asList(lib+"/libvine_wl.so","--socket",sock.getPath(),
                            "--vinefb",work+"/vinefb","--create",dispW+"x"+dispH,"--input",work+"/input"));
                    for (int i=0; i<80 && wayland.isAlive() && !sock.exists(); i++) Thread.sleep(25);
                    if (!wayland.isAlive() || !sock.exists()) {
                        dump("wayland");
                        throw new IOException("Không tạo được socket Wayland");
                    }
                }
                log.accept("Wayland · " + dispW + " × " + dispH);
                display.accept(new File(work,"vinefb"));
            }
            if (!live) {
                Process broker=start("broker",Arrays.asList(lib+"/libbinderd.so","-v","--timeout","95",ipc.getPath()));
                for (int i=0; i<100 && broker.isAlive() && !new File(ipc,"ready").isFile(); i++) Thread.sleep(20);
                if (!broker.isAlive() || !new File(ipc,"ready").isFile()) {
                    dump("broker");
                    throw new IOException("binderd chưa sẵn sàng");
                }
            }
            log.accept("Binder · private ready");
            Process p = guest("init",true,"/system/bin/init","second_stage");
            if (framework) {
                // Zygote is oneshot. Preserve its failure before the guest log buffer rotates.
                long begin=android.os.SystemClock.elapsedRealtime();
                long deadline=live ? Long.MAX_VALUE : begin+60500;
                long poll=begin+6500;
                android.os.PowerManager hostPm = ctx.getSystemService(android.os.PowerManager.class);
                while (p.isAlive() && !stopRequested) {
                    long now=android.os.SystemClock.elapsedRealtime();
                    if (now>=deadline) break;
                    if (now>=poll) {
                        if (live && hostPm!=null &&
                                hostPm.getCurrentThermalStatus()>=android.os.PowerManager.THERMAL_STATUS_CRITICAL) {
                            log.accept("Nhiệt độ thiết bị cao, tự động dừng phiên ColorOS.");
                            break;
                        }
                        if (!interactive && "stopped".equals(check("zygote-state","/system/bin/getprop","init.svc.zygote"))) break;
                        if (!interactive && now-begin>15000 &&
                                "1".equals(check("boot-state","/system/bin/getprop","sys.boot_completed"))) {
                            String commonTunings =
                                    "cmd settings put system screen_off_timeout 1800000 && " +
                                    "echo timeout=$(cmd settings get system screen_off_timeout) && " +
                                    "cmd settings put global stay_on_while_plugged_in 3 && " +
                                    "cmd settings put global window_animation_scale 0.5 && " +
                                    "cmd settings put global transition_animation_scale 0.5 && " +
                                    "cmd settings put global animator_duration_scale 0.5 && " +
                                    "cmd settings put global disable_window_blurs 1 && " +
                                    "cmd settings put global activity_manager_constants max_cached_processes=0,max_empty_time_millis=2000 && " +
                                    "cmd input keyevent 224 && " +
                                    "cmd activity kill-all";
                            String setupCmd = setupWizard ? commonTunings :
                                    "cmd settings put global device_provisioned 1 && " +
                                    "cmd settings put secure user_setup_complete 1 && " +
                                    "cmd locksettings set-disabled true ; " +
                                    "cmd window dismiss-keyguard ; " + commonTunings;
                            check("guest-setup","/system/bin/sh","-c",setupCmd);
                            check("windows-ready","/system/bin/dumpsys","window","displays");
                            if (probe) Files.createFile(new File(root,"run/user/1000/probe-go").toPath());
                            interactive=true;
                            startDirectInput(new File(root, "run/user/1000/x8-input"));
                            Runnable cb = onReady;
                            if (cb!=null) cb.run();
                            log.accept("ColorOS đã khởi động. Có thể chạm hoặc vuốt trên màn hình ảo.");
                        } else if (!interactive && now-begin>18000) {
                            check("guest-trim","/system/bin/cmd","activity","kill-all");
                        }
                        poll=now+(interactive ? (live ? 5000 : 3500) : 4500);
                        continue;
                    }
                    long waitMs = Math.max(10, Math.min(poll,deadline)-now);
                    String[] event=inputs.poll(waitMs,TimeUnit.MILLISECONDS);
                    if (stopRequested) break;
                    if (interactive && event!=null) dispatchInput(event);
                }
                interactive=false;
            } else p.waitFor(graphics ? 9800 : 2300,TimeUnit.MILLISECONDS);
            log.accept("init"+(p.isAlive() ? " alive" : " rc="+p.exitValue()));
            if (live && stopRequested) {
                log.accept("User stopped live session");
                return; // Stop promptly instead of forking a series of diagnostic processes.
            }
            dump("init");
            String names="ro.product.model ro.build.version.sdk init.svc.servicemanager servicemanager.ready init.svc.logd init.svc.hwservicemanager";
            if (graphics) names+=" ro.hardware.egl ro.hardware.vulkan init.svc.x8-allocator init.svc.x8-composer init.svc.surfaceflinger init.svc.bootanim";
            if (framework) names+=" init.svc.zygote init.svc.x8-volumes init.svc.installd init.svc.system_suspend init.svc.x8-sensors init.svc.x8-health init.svc.x8-audio init.svc.audioserver init.svc.x8-gatekeeper init.svc.gatekeeperd init.svc.x8-keymint init.svc.keystore2 init.svc.media.swcodec ro.sf.lcd_density service.bootanim.exit ro.zygote sys.boot_completed";
            // One process for all properties. Only log the allowlisted keys.
            Process snapshot=guest("props",false,"/system/bin/getprop");
            if (snapshot.waitFor(4,TimeUnit.SECONDS) && snapshot.exitValue()==0) {
                String propsDump=readFileDirect(new File(work,"props"),1048576);
                for (String prop:names.split(" ")) {
                    String prefix="["+prop+"]: [";
                    for (String line:propsDump.split("\n")) if (line.startsWith(prefix) && line.endsWith("]")) {
                        log.accept(prop+" rc=0\n"+line.substring(prefix.length(),line.length()-1));
                        break;
                    }
                }
            } else snapshot.destroyForcibly();
            String result = check("services","/system/bin/service","list");
            if (framework) {
                check("audio-state","/system/bin/dumpsys","media.audio_flinger");
                String kernelLog=read("dev/kmsg");
                for (String service:new String[]{"x8-audio","audioserver"}) {
                    java.util.regex.Matcher audio=java.util.regex.Pattern.compile(
                            "started service '"+service+"' has pid (\\d+)").matcher(kernelLog);
                    String pid = audio.find() ? audio.group(1) : "";
                    if (pid.isEmpty()) {
                        File pf = new File(dataDir, "local/tmp/" + service + ".pid");
                        if (pf.isFile()) pid = new String(Files.readAllBytes(pf.toPath()), "UTF-8").trim();
                    }
                    if (pid.matches("[0-9]+")) check(service+"-log","/system/bin/logcat","-d","-b","all","-v","brief",
                            "--pid="+pid,"*:D","DEBUG:S");
                }
                java.util.regex.Matcher zm = java.util.regex.Pattern.compile(
                        "started service 'zygote' has pid (\\d+)").matcher(read("dev/kmsg"));
                if (zm.find()) check("zygote-log","/system/bin/logcat","-d","-b","all","-v","brief",
                        "--pid="+zm.group(1),"*:E","DEBUG:S");
                String art = check("art","/system/bin/logcat","-d","-b","all","-v","brief",
                    "zygote64:V","zygote:V","AndroidRuntime:V","Zygote:V","ZygoteInit:V","libc:F",
                    "art:V","linker:V","SystemServer:V","libprocessgroup:E","DEBUG:F",
                    "apexd:V","installd:V","X8JNI:V","X8Trigger:V","ServiceManagerCppClient:W","SystemSuspend:V",
                    "DisplayManagerService:V","PackageManager:I","X8Apex:V","X8Volumes:V","X8Offline:V","StorageManagerService:W",
                    "audioserver:V","AudioFlinger:W","AudioPolicyManager:W","DevicesFactoryHalHidl:W","*:S");
                java.util.regex.Matcher server = java.util.regex.Pattern.compile(
                        "System server process (\\d+) has been created").matcher(art);
                if (server.find()) check("server-log","/system/bin/logcat","-d","-b","all","-v","brief",
                        "--pid="+server.group(1),"*:D","DEBUG:S");
                String events=check("app-events","/system/bin/logcat","-d","-b","events","-v","brief",
                    "am_proc_start:I","am_proc_died:I","am_crash:I","wm_resume_activity:I","wm_activity_launch_time:I","*:S");
                java.util.regex.Matcher home=java.util.regex.Pattern.compile(
                        "am_proc_start\\( *\\d+\\): \\[0,(\\d+),\\d+,com\\.android\\.launcher,").matcher(events);
                if (home.find()) check("launcher-log","/system/bin/logcat","-d","-b","all","-v","brief",
                        "--pid="+home.group(1),"*:D","DEBUG:S");
                check("process-log","/system/bin/logcat","-d","-b","all","-v","brief",
                    "ActivityManager:V","ProcessList:V","ActivityTaskManager:I","ZygoteProcess:V","OplusUIFirst:V",
                    "SystemServer:W","SystemServiceManager:W","AndroidRuntime:E","DynamicFilterService:V","*:S");
                check("sys-errors","/system/bin/logcat","-d","-b","system","-v","brief",
                    "*:E","FingerprintUpdateActiveUserClient:S");
                if (result.contains("window: [android.view.IWindowManager]")) {
                    check("windows","/system/bin/dumpsys","window","displays");
                    check("activities","/system/bin/dumpsys","activity","activities");
                }
            }
            if (graphics) check("drivers","/system/bin/x8-check");
            check("logcat","/system/bin/logcat","-d","-t","350","-v","brief");
            if (graphics && result.contains("SurfaceFlinger:")) check("display","/system/bin/dumpsys","SurfaceFlinger","--display-id");
            dump("dev/kmsg");
            dump("broker");
            if (graphics) {
                dump("wayland");
                try (RandomAccessFile f=new RandomAccessFile(new File(work,"vinefb"),"r")) {
                    f.seek(36);
                    log.accept("Wayland frames="+Integer.reverseBytes(f.readInt()));
                }
            }
            log.accept(result.contains("manager: [android.os.IServiceManager]") ?
                    "PASS · IServiceManager" : "Chưa xác nhận được IServiceManager");
            log.accept(!p.isAlive() || read("dev/kmsg").contains("InitFatalReboot") ?
                    "FAIL · init" : "init còn chạy khi kết thúc phép thử");
        } finally {
            requestStop();
            if (dns!=null) { dns.close(); log.accept("DNS replies="+dns.count()); }
            if (audioWorker!=null) {
                audioWorker.interrupt();
                audioWorker.join(1200);
                log.accept("PCM bytes="+pcmBytes+" nonzero="+nonzeroBytes+" playedFrames="+playedFrames);
            }
            try {
                if (probe) log.accept("Guest probe "+readFileDirect(new File(root,"run/user/1000/probe-result"),256));
            } finally {
                closeCamera();
                try { stop(); } finally { if (runtime!=null) ctx.unbindService(runtime); }
                dispose(work);
            }
        }
    }
}
