package org.x8lab;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public class ImportTest {
    private static Firmware index;
    private static Path dir;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    private static void load(Path path, String destination) throws IOException {
        File root = dir.resolve(destination).toFile();
        try (FileInputStream in = new FileInputStream(path.toFile())) {
            index.extract(in.getChannel(), root);
        }
        index.validate(root);
        String info = Files.readString(root.toPath().resolve("my_manifest/build.prop"));
        check(info.contains("ro.build.display.id.show=PKB110_15.0.0.860(CN01)"));
        System.out.println("OK " + destination + " / guest build + all file hashes");
    }
    private static void reject(Path input, String name) throws Exception {
        try { load(input, name); throw new AssertionError("accepted " + name); }
        catch (IOException expected) { System.out.println("Rejected " + name + " / " + expected.getMessage()); }
    }
    public static void main(String[] args) throws Exception {
        index = new Firmware(new FileInputStream("app/src/main/assets/pkb110.map"));
        dir = Files.createTempDirectory("x8lab-test");
        try {
            byte[] dest = new byte[9];
            Firmware.lz4(new byte[]{0,0,0x13,65,1,0,0x10,66}, dest, 0, 9);
            check(Arrays.equals(dest, "AAAAAAAAB".getBytes()));
            try { Firmware.lz4(new byte[]{1,0,0}, dest, 0, 9); throw new AssertionError(); }
            catch (IOException expected) { /* invalid back-reference */ }
            load(Path.of(args[0]), "ota");
            Path pack = Path.of(args[1]);
            load(pack, "compact");
            byte[] bytes = Files.readAllBytes(pack);
            bytes[bytes.length - 8] ^= 1;
            Path fake = dir.resolve("changed.x8");
            reject(Files.write(fake, bytes), "mutated");
            reject(Files.write(fake, Arrays.copyOf(bytes, 64)), "truncated");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new)) {
                    Files.delete(p);
                }
            }
        }
    }
}
