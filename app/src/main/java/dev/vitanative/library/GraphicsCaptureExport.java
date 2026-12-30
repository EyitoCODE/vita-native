package dev.vitanative.library;

import java.io.*;
import java.util.*;

/** Local-only raw graphics snapshots. Unlike diagnostics reports, these contain guest memory. */
final class GraphicsCaptureExport {
    private static final long MAX_RECORD = 128L << 20;
    private static final int MAX_RECORDS = 4_000_000;
    record Capture(String title, File file, long size, long modified, int frames) {
        String label() { return file.getName() + " · " + frames + " frame(s) · "
                + String.format(Locale.ROOT, "%.1f MiB", size / 1048576.0) + " · " + new Date(modified); }
        String name() { return "vita-native-" + title + "-" + file.getName(); }
    }
    private static File titleDir(File files, String title) throws IOException {
        if (title == null || !title.matches("PCS[A-I][0-9]{5}")) throw new IOException("Invalid title.");
        File games = new File(files.getCanonicalFile(), "games");
        File directory = new File(games, title);
        if (!directory.getCanonicalFile().equals(directory)) throw new IOException("Invalid title path.");
        return directory;
    }
    private static long u32(RandomAccessFile f) throws IOException {
        return Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()));
    }
    /** Validate the VFCP v1 record envelope without inflating or reading guest memory. */
    static int validate(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            long end = f.length();
            if (end < 16) throw new IOException("Invalid capture header.");
            int magic = f.readInt();
            boolean metadata = magic == 0x5646434d; // VFCM
            if ((!metadata && magic != 0x56464350) || u32(f) != 1
                    || metadata != file.getName().endsWith(".vfm")) throw new IOException("Invalid capture header.");
            int frames = 0, count = 0;
            while (f.getFilePointer() <= end - 8 && ++count <= MAX_RECORDS) {
                int tag = f.readInt();
                long len = u32(f), pos = f.getFilePointer();
                if (len > MAX_RECORD || len > end - pos) throw new IOException("Invalid capture record.");
                switch (tag) {
                    case 0x4d454d50: if (metadata || len < 9) throw new IOException("Invalid memory record."); break; // MEMP
                    case 0x5343454e: case 0x44524157: if (len == 0) throw new IOException("Empty graphics command."); break;
                    case 0x454e4453: if (len != 0) throw new IOException("Invalid scene boundary."); break;
                    case 0x50524553: if (len != 20) throw new IOException("Invalid presentation."); frames++; break;
                    case 0x444f4e45:
                        if (len != 0 || pos != end || frames == 0) throw new IOException("Incomplete capture.");
                        return frames;
                    default: throw new IOException("Unknown capture record.");
                }
                f.seek(pos + len);
            }
            throw new IOException("Incomplete capture.");
        }
    }
    static List<Capture> find(File files, String title) throws IOException {
        File root = titleDir(files, title);
        List<Capture> captures = new ArrayList<>();
        for (int sub = 0; sub < 2; sub++) {
            File directory = sub == 0 ? root : new File(root, "captures");
            if (!directory.getCanonicalFile().equals(directory)) continue;
            File[] list = directory.listFiles();
            if (list == null) continue;
            for (File file : list) {
                if (!file.getName().matches(sub == 0 ? "(?:capture_[0-9]+\\.vfc|capture_state_[0-9]+_[0-9]+\\.vfm)" : "frame_[0-9]+\\.vfc")
                        || !file.isFile() || !file.getCanonicalFile().equals(file)) continue;
                long size = file.length(), modified = file.lastModified();
                try {
                    int frames = validate(file);
                    if (file.length() == size && file.lastModified() == modified)
                        captures.add(new Capture(title, file, size, modified, frames));
                } catch (IOException incomplete) { /* incomplete/unsupported raw files stay private and untouched */ }
            }
        }
        captures.sort(Comparator.comparingLong(Capture::modified).reversed().thenComparing(c -> c.file().getName()));
        return captures;
    }
    static void verify(File files, Capture c) throws IOException {
        File root = titleDir(files, c.title());
        File parent = c.file().getParentFile();
        boolean direct = root.equals(parent) && c.file().getName().matches("(?:capture_[0-9]+\\.vfc|capture_state_[0-9]+_[0-9]+\\.vfm)");
        boolean nested = new File(root,"captures").equals(parent) && c.file().getName().matches("frame_[0-9]+\\.vfc");
        if ((!direct && !nested) || !c.file().getCanonicalFile().equals(c.file()) || !c.file().isFile()
                || c.file().length() != c.size() || c.file().lastModified() != c.modified())
            throw new IOException("Capture changed; select it again.");
        if (validate(c.file()) != c.frames()) throw new IOException("Capture changed; select it again.");
    }
    static void copy(File files, Capture c, OutputStream out) throws IOException {
        verify(files, c);
        try (InputStream in = new BufferedInputStream(new FileInputStream(c.file()))) {
            byte[] buf = new byte[1 << 20];
            long total = 0;
            for (int n; (n = in.read(buf)) != -1;) {
                total += n;
                if (total > c.size()) throw new IOException("Capture grew during export.");
                out.write(buf, 0, n);
            }
            if (total != c.size() || c.file().lastModified() != c.modified()) throw new IOException("Capture changed during export.");
            out.flush();
        }
    }
}
