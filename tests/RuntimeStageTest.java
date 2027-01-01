package org.x8lab;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;

/** Synthetic test for materializing the in-memory @runtime buffer as a real file. */
public final class RuntimeStageTest {
    private static final byte[] MAGIC = "X8LAB01\n".getBytes(StandardCharsets.US_ASCII);

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static String hex(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder text = new StringBuilder(digest.length * 2);
        for (byte b : digest) text.append(String.format("%02x", b & 255));
        return text.toString();
    }

    private static byte[] xz(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Preset 0 keeps the synthetic encoder well below the 96 MiB test heap.
        try (XZOutputStream stream = new XZOutputStream(out, new LZMA2Options(0))) {
            stream.write(raw);
        }
        return out.toByteArray();
    }

    private static byte[] compact(byte[] compressed) {
        byte[] result = Arrays.copyOf(MAGIC, MAGIC.length + compressed.length);
        System.arraycopy(compressed, 0, result, MAGIC.length, compressed.length);
        return result;
    }

    private static void removeTree(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(p);
        }
    }

    private static void realMapHasPhysicalRuntimeRecord() throws Exception {
        List<String> lines = Files.readAllLines(
                Path.of("app/src/main/assets/pkb110.map"), StandardCharsets.US_ASCII);
        String runtime = null, staged = null;
        int runtimeLine = -1, stagedLine = -1, stagedCount = 0;
        for (int i = 0; i < lines.size(); i++) {
            String[] row = lines.get(i).split(" ");
            if (row.length >= 4 && row[0].equals("file") && row[1].equals("@runtime")) {
                runtime = lines.get(i);
                runtimeLine = i;
            }
            if (row.length >= 4 && row[0].equals("file")
                    && row[1].equals("system/apex/com.android.runtime.apex")) {
                staged = lines.get(i);
                stagedLine = i;
                stagedCount++;
            }
        }
        check(stagedCount == 1, "expected exactly one physical runtime APEX record");
        check(runtime != null && runtimeLine >= 0, "missing @runtime record");
        check(stagedLine > runtimeLine, "physical APEX must follow @runtime");
        String[] r = runtime.split(" ");
        String[] s = staged.split(" ");
        check(r[2].equals(s[2]) && r[3].equals(s[3]), "size/hash differ from @runtime");
        check(lines.get(stagedLine + 1).equals("copy 0 0 " + s[2]), "APEX must copy whole @runtime");
        check(lines.get(stagedLine + 2).equals("end"), "malformed physical APEX record");
        System.out.println("PASS real map: physical runtime APEX record copies the same bytes as @runtime");
    }

    private static void syntheticCompactImport(Path temp) throws Exception {
        byte[] raw = new byte[257];
        for (int i = 0; i < raw.length; i++) raw[i] = (byte) (i * 31 + 7);
        byte[] compressed = xz(raw);
        String map = "ota 0\n" +
                "chunk 0 0 " + compressed.length + " " + raw.length + " " + hex(compressed) + "\n" +
                "file @runtime " + raw.length + " " + hex(raw) + "\n" +
                "raw 0 " + raw.length + " 0 " + raw.length + "\nend\n" +
                "file system/apex/com.android.runtime.apex " + raw.length + " " + hex(raw) + "\n" +
                "copy 0 0 " + raw.length + "\nend\n";
        Firmware index = new Firmware(new ByteArrayInputStream(map.getBytes(StandardCharsets.US_ASCII)));
        Path input = temp.resolve("synthetic.x8");
        Files.write(input, compact(compressed));
        File root = temp.resolve("root").toFile();
        try (FileInputStream in = new FileInputStream(input.toFile())) {
            index.extract(in.getChannel(), root);
        }
        index.validate(root);
        Path staged = root.toPath().resolve("system/apex/com.android.runtime.apex");
        check(Files.isRegularFile(staged), "physical runtime APEX not written");
        check(Arrays.equals(raw, Files.readAllBytes(staged)), "staged APEX differs from @runtime");
        check(!Files.exists(root.toPath().resolve("@runtime")), "@runtime must stay virtual");
        check(!staged.toFile().canWrite(), "staged APEX should inherit read-only output policy");
        System.out.println("PASS synthetic compact: @runtime copied to system/apex/com.android.runtime.apex, hash verified");

        byte[] damaged = compact(compressed);
        damaged[damaged.length - 1] ^= 1;
        Path badInput = temp.resolve("damaged.x8");
        Files.write(badInput, damaged);
        File badRoot = temp.resolve("bad-root").toFile();
        boolean rejected = false;
        try (FileInputStream in = new FileInputStream(badInput.toFile())) {
            index.extract(in.getChannel(), badRoot);
        } catch (IOException expected) {
            rejected = true;
        }
        check(rejected, "synthetic damaged input was accepted");
        check(!Files.exists(badRoot.toPath().resolve("system/apex/com.android.runtime.apex")),
                "damaged input wrote the staged APEX");
        System.out.println("PASS synthetic damage: rejected before physical APEX was written");
    }

    public static void main(String[] args) throws Exception {
        realMapHasPhysicalRuntimeRecord();
        Path temp = Files.createTempDirectory("x8lab-runtime-stage-");
        try {
            syntheticCompactImport(temp);
        } finally {
            removeTree(temp);
        }
        System.out.println("RuntimeStageTest: all checks passed");
    }
}
