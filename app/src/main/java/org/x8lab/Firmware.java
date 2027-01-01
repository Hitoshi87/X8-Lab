package org.x8lab;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.tukaani.xz.SingleXZInputStream;

/** The index and every expected hash come from the APK. The input supplies bytes only. */
public final class Firmware {
    private static final byte[] MAGIC = "X8LAB01\n".getBytes(StandardCharsets.US_ASCII);
    private final List<String[]> records = new ArrayList<>();
    private long compactSize = MAGIC.length;
    private final long zipSize;

    public Firmware(InputStream asset) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(asset, StandardCharsets.US_ASCII))) {
            zipSize = Long.parseLong(reader.readLine().split(" ")[1]);
            String line;
            while ((line = reader.readLine()) != null) {
                String[] r = line.split(" ");
                records.add(r);
                if (r[0].equals("chunk")) compactSize += number(r[3]);
            }
        }
    }

    private static int number(String s) { return Integer.parseInt(s); }
    private static void require(boolean ok, String message) throws IOException {
        if (!ok) throw new IOException(message);
    }

    private static byte[] read(FileChannel file, long at, int count) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(count);
        file.position(at);
        while (buf.hasRemaining()) require(file.read(buf) > 0, "Tệp bị thiếu dữ liệu.");
        return buf.array();
    }

    private static void verify(byte[] data, String hash, String label) throws IOException {
        try {
            byte[] actual = MessageDigest.getInstance("SHA-256").digest(data);
            for (int i = 0; i < actual.length; i++) {
                require((actual[i] & 255) == Integer.parseInt(hash.substring(i*2, i*2+2), 16),
                        "SHA-256 không khớp tại " + label + ". Hãy dùng đúng bản A.90.");
            }
        } catch (NoSuchAlgorithmException err) {
            throw new AssertionError(err);
        }
    }

    // Raw LZ4 blocks, EROFS zero padding at the front. The decompressed length
    // is pinned in the profile. No lengths or paths are trusted from the OTA.
    static void lz4(byte[] in, byte[] out, int start, int length) throws IOException {
        int p = 0, pos = start, end = start + length;
        while (p < in.length && in[p] == 0) p++;
        String error = "Khối EROFS/LZ4 không hợp lệ.";
        while (pos < end) {
            require(p < in.length, error);
            int token = in[p++] & 255;
            int count = token >>> 4;
            if (count == 15) {
                int b;
                do { require(p < in.length, error); b = in[p++] & 255; count += b; } while (b == 255);
            }
            require(count <= in.length - p && count <= end - pos, error);
            System.arraycopy(in, p, out, pos, count);
            p += count;
            pos += count;
            if (pos == end) break;
            require(p + 2 <= in.length, error);
            int back = (in[p] & 255) | ((in[p+1] & 255) << 8);
            p += 2;
            require(back != 0 && back <= pos - start, error);
            count = token & 15;
            if (count == 15) {
                int b;
                do { require(p < in.length, error); b = in[p++] & 255; count += b; } while (b == 255);
            }
            require(count + 4 <= end - pos, error);
            for (int i = 0; i < count + 4; i++, pos++) out[pos] = out[pos - back];
        }
    }

    private static byte[] span(TreeMap<Integer, byte[]> chunks, int start, int size) throws IOException {
        byte[] data = new byte[size];
        for (int i = 0; i < size; ) {
            Map.Entry<Integer,byte[]> entry = chunks.floorEntry(start+i);
            require(entry != null, "Thiếu khối OTA.");
            int offset = start + i - entry.getKey();
            int n = Math.min(entry.getValue().length - offset, size - i);
            require(n > 0, "Khoảng trống trong phân vùng.");
            System.arraycopy(entry.getValue(), offset, data, i, n);
            i += n;
        }
        return data;
    }

    private static byte[] decode(byte[] data, int length) throws IOException {
        byte[] raw = new byte[length];
        try (DataInputStream xz = new DataInputStream(
                new SingleXZInputStream(new ByteArrayInputStream(data), 32768))) {
            xz.readFully(raw);
            require(xz.read() == -1, "Kích thước XZ sai.");
        }
        return raw;
    }

    /** Materialize a new, empty staging directory. Commit only after success. */
    public void extract(FileChannel input, File root) throws IOException {
        boolean compact = input.size() == compactSize && Arrays.equals(read(input, 0, MAGIC.length), MAGIC);
        require(compact || (input.size() == zipSize && Arrays.equals(read(input, 0, 4),
                new byte[]{80,75,3,4})), "Cần ZIP gốc PKB110 A.90 hoặc gói thử .x8 tương ứng.");
        Files.createDirectory(root.toPath());
        long cursor = MAGIC.length;
        TreeMap<Integer, byte[]> chunks = new TreeMap<>();
        byte[] apex = null;
        Iterator<String[]> rows = records.iterator();
        while (rows.hasNext()) {
            String[] r = rows.next();
            if (r[0].equals("chunk")) {
                byte[] data = read(input, compact ? cursor : Long.parseLong(r[2]), number(r[3]));
                verify(data, r[5], "OTA " + r[2]);
                chunks.put(number(r[1]), decode(data, number(r[4])));
                cursor += data.length;
            } else if (r[0].equals("file")) {
                byte[] out = new byte[number(r[2])];
                while (true) {
                    String[] x = rows.next();
                    if (x[0].equals("end")) break;
                    int dst = number(x[1]);
                    if (x[0].equals("copy")) {
                        System.arraycopy(apex, number(x[2]), out, dst, number(x[3]));
                    } else {
                        int n = number(x[2]);
                        byte[] extent = span(chunks, number(x[3]), number(x[4]));
                        if (x[0].equals("lz4")) lz4(extent, out, dst, n);
                        else System.arraycopy(extent, 0, out, dst, n);
                    }
                }
                verify(out, r[3], r[1]);
                if (r[1].equals("@runtime")) {
                    apex = out;
                    chunks.clear();
                } else {
                    File dest = new File(root, r[1]);
                    Files.createDirectories(dest.getParentFile().toPath());
                    Files.write(dest.toPath(), out);
                    require(dest.setReadOnly(), "Không thể khóa tệp " + r[1]);
                }
            }
        }
    }

    public void validate(File root) throws IOException {
        for (String[] r : records) {
            if (!r[0].equals("file") || r[1].startsWith("@")) continue;
            File f = new File(root, r[1]);
            require(f.isFile() && f.length() == number(r[2]) && !Files.isSymbolicLink(f.toPath()),
                    "Thiếu hoặc sai tệp " + r[1]);
            verify(Files.readAllBytes(f.toPath()), r[3], r[1]);
        }
    }
}
