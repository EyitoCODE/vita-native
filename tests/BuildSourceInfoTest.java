package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Synthetic metadata and ZIPs only. */
public final class BuildSourceInfoTest {
    private static final String SFO = "sce_sys/param.sfo";
    private static final byte[] BOOT = new byte[1];

    private static void legacyClassicRecognition() throws Exception {
        var games = Files.createTempDirectory("synthetic-classic");
        var root = games.resolve("PCSA00011");
        try {
            Files.createDirectories(root.resolve("fs/app0/sce_sys"));
            Files.createDirectories(root.resolve("modules"));
            Files.writeString(root.resolve("fs/app0.id"), "PCSA00011\n");
            Files.write(root.resolve("fs/app0/eboot.bin"), BOOT);
            Files.write(root.resolve("fs/app0/sce_sys/param.sfo"), sfo("PCSA00011", "Classic Fixture", "01.02"));
            require(!HostedBuild.classicLaunchProfileAllowed(true)
                    && HostedBuild.classicLaunchProfileAllowed(false), "prepared-only blocks both unqualified classic stock and generic; ordinary unchanged");
            var r = LegacyClassic.inspect(root, "PCSA00011");
            require(r.present() && r.dataAvailable() && !r.compiledFiles(), "classic data-only recognized");
            require(LegacyClassic.metadata(root, "PCSA00011").equals(new Game("PCSA00011","Classic Fixture","01.02")), "exact bounded old SFO");
            Files.write(root.resolve("modules/libvitanative_pcsa00011.so"), BOOT);
            Files.write(root.resolve("modules/game.img"), BOOT);
            Files.write(root.resolve("modules/launch.txt"), BOOT);
            r = LegacyClassic.inspect(root,"PCSA00011");
            require(r.present() && r.compiledFiles() && r.status().contains("review"), "old structure recognized, not Ready");
            Files.write(root.resolve("fs/app0/sce_sys/param.sfo"), sfo("PCSA00012", "Wrong", "01.02"));
            require(LegacyClassic.metadata(root,"PCSA00011") == null, "wrong installed metadata rejected");
            Files.write(root.resolve("fs/app0/sce_sys/param.sfo"), new byte[128*1024+1]);
            require(LegacyClassic.metadata(root,"PCSA00011") == null, "oversized installed metadata rejected");
            Files.writeString(root.resolve("fs/app0.id"), "PCSA00012");
            require(!LegacyClassic.inspect(root,"PCSA00011").present(), "wrong stamp rejected");
            Files.writeString(root.resolve("fs/app0.id"), "PCSA00011" + " ".repeat(100));
            require(!LegacyClassic.inspect(root,"PCSA00011").present(), "oversized stamp rejected");
            Files.writeString(root.resolve("fs/app0.id"), "PCSA00011");
            Files.delete(root.resolve("fs/app0/eboot.bin"));
            r = LegacyClassic.inspect(root,"PCSA00011");
            require(r.present() && !r.dataAvailable() && r.compiledFiles(), "old source missing remains visible");
            var stockRoot = games.resolve("PCSE00240");
            Files.createDirectories(stockRoot.resolve("fs/app0/sce_sys"));
            Files.createDirectories(stockRoot.resolve("modules"));
            Files.writeString(stockRoot.resolve("fs/app0.id"), "fixture-stock");
            Files.write(stockRoot.resolve("fs/app0/eboot.bin"), BOOT);
            Files.write(stockRoot.resolve("fs/app0/sce_sys/param.sfo"), sfo("PCSE00240", "Stock Fixture", "01.00"));
            Files.write(stockRoot.resolve("modules/libvitanative_muramasa.so"), BOOT);
            for (String image : HostedBuild.IMAGES) Files.write(stockRoot.resolve("modules").resolve(image), BOOT);
            var stock = LegacyClassic.inspectStock(stockRoot,"PCSE00240","fixture-stock","libvitanative_muramasa.so");
            require(stock.present() && stock.compiledFiles() && stock.dataAvailable(), "exact old packaged stamp and six files recognized but unqualified");
            require(!LegacyClassic.inspect(stockRoot,"PCSE00240").present(), "stock stamp not a generated title stamp");
            require(LegacyClassic.metadata(stockRoot,"PCSE00240",stock).version().equals("01.00"), "stock metadata display");
            try {
                var wrong = games.resolve("unrelated");
                Files.createDirectories(wrong.resolve("sce_sys"));
                Files.write(wrong.resolve("eboot.bin"), BOOT);
                Files.write(wrong.resolve("sce_sys/param.sfo"), sfo("PCSE00240", "Wrong Link", "01.00"));
                var app = stockRoot.resolve("fs/app0");
                Files.move(app, stockRoot.resolve("old-app0"));
                Files.createSymbolicLink(app,wrong.toAbsolutePath());
                stock = LegacyClassic.inspectStock(stockRoot,"PCSE00240","fixture-stock","libvitanative_muramasa.so");
                require(stock.present() && !stock.dataAvailable() && LegacyClassic.metadata(stockRoot,"PCSE00240",stock)==null,
                        "redirected stock data not read");
            } catch (UnsupportedOperationException | java.nio.file.FileSystemException symlinkUnavailable) {
                System.out.println("Classic symlink fixture unavailable on this host.");
            }
            Files.createDirectory(PreparedPlay.slot(root,false));
            require(!LegacyClassic.inspect(root,"PCSA00011").present(), "prepared slot ownership wins even if corrupt");
        } finally { BuildWorkspaceFiles.remove(games); }
        System.out.println("Classic storage recognition tests passed");
    }

    private static void zipTransportFallback() throws Exception {
        var root = Files.createTempDirectory("zip-transport-fixture");
        try {
            var cache = Files.createDirectory(root.resolve("cache"));
            var selected = Files.createDirectory(root.resolve("game-input"));
            var archive = new java.io.ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(archive)) {
                // Wrapped, explicitly empty directories and STORED data, as well as DEFLATE metadata.
                for (String name : java.util.List.of("app0/", "app0/sce_sys/")) {
                    var directory = new ZipEntry(name);
                    directory.setMethod(ZipEntry.STORED); directory.setSize(0); directory.setCompressedSize(0); directory.setCrc(0);
                    zip.putNextEntry(directory); zip.closeEntry();
                }
                byte[] main = BOOT_ELF();
                var crc = new java.util.zip.CRC32(); crc.update(main);
                var elf = new ZipEntry("app0/eboot.bin.elf");
                elf.setMethod(ZipEntry.STORED); elf.setSize(main.length); elf.setCompressedSize(main.length); elf.setCrc(crc.getValue());
                zip.putNextEntry(elf); zip.write(main); zip.closeEntry();
                zip.putNextEntry(new ZipEntry("app0/sce_sys/param.sfo"));
                zip.write(sfo("PCSE99998", "Synthetic", "01.00")); zip.closeEntry();
            }
            byte[] bytes = archive.toByteArray();
            long usable = 8L << 30;
            int[] directCount = {0}, freshCount = {0};
            String prefix = PlainGameInput.retryDirectZip(selected, () -> {
                directCount[0]++;
                Files.writeString(selected.resolve("partial"), "discard only private partial staging");
                throw new LibraryFiles.DirectZipReadFailure(new LibraryFiles.ZipEntryTransportFailure(
                        new IOException("synthetic provider read interrupted")));
            }, () -> LibraryFiles.readBuildZipSnapshot(cache, usable, bytes.length,
                    () -> { freshCount[0]++; return new java.io.ByteArrayInputStream(bytes); }, zip -> {
                        require(!Files.exists(selected.resolve("partial")), "transport retry restarts empty scratch");
                        var row = BuildSourceInfo.selectZipGame(zip, "PCSE99998", "01.00", "app0/");
                        PlainGameInput.stageZipRoot(zip, row.prefix(), selected, () -> {});
                        return row.prefix();
                    }, () -> {}));
            require(prefix.equals("app0/") && directCount[0] == 1 && freshCount[0] == 1, "one fresh URI snapshot after direct transport failure");
            var staged = PlainGameInput.validateCopied(selected, root, "PCSE99998", "01.00", prefix);
            require(java.util.Arrays.equals(Files.readAllBytes(staged.main()), BOOT_ELF()), "fresh snapshot exact original ELF");
            try (var list = Files.list(cache)) { require(list.count() == 0, "snapshot released"); }
            int[] readers = {0};
            rejects(() -> LibraryFiles.readBuildZipSnapshot(cache, usable, bytes.length,
                    () -> new java.io.ByteArrayInputStream(bytes), zip -> {
                        readers[0]++;
                        return BuildSourceInfo.selectZipGame(zip, "PCSE99998", "01.01", "app0/");
                    }, () -> {}));
            require(readers[0] == 1, "no semantic reader retry");
            var untouched = Files.createDirectory(root.resolve("other"));
            int[] fallback = {0};
            rejects(() -> PlainGameInput.retryDirectZip(untouched, () -> { throw new IOException("semantic"); },
                    () -> { fallback[0]++; return "bad"; }));
            require(fallback[0] == 0, "semantic direct failure never snapshots");
            // A probe-consumed descriptor is not reused: supplier opens the entire fresh stream.
            var exhausted = new java.io.ByteArrayInputStream(bytes);
            while (exhausted.read() != -1) {}
            require(LibraryFiles.readBuildZipSnapshot(cache, usable, bytes.length,
                    () -> new java.io.ByteArrayInputStream(bytes), ZipFile::size, () -> {}) == 4,
                    "fresh source independent of old descriptor position");
            rejects(() -> LibraryFiles.readBuildZipSnapshot(cache, usable, bytes.length + 1,
                    () -> new java.io.ByteArrayInputStream(bytes), ZipFile::size, () -> {}));
            rejects(() -> LibraryFiles.readBuildZipSnapshot(cache, usable, -1,
                    () -> new java.io.ByteArrayInputStream(new byte[]{1,2,3}), ZipFile::size, () -> {}));
            rejects(() -> LibraryFiles.readBuildZipSnapshot(cache, 512L << 20, bytes.length,
                    () -> { throw new AssertionError("out-of-space read"); }, ZipFile::size, () -> {}));
            try (var list = Files.list(cache)) { require(list.count() == 0, "failed snapshot cleanup"); }
            var ioFailure = new java.io.InputStream() {
                @Override public int read() throws IOException { throw new IOException("private provider path"); }
                @Override public int read(byte[] b,int off,int len) throws IOException { throw new IOException("private provider path"); }
            };
            try (var input = LibraryFiles.zipEntryTransport(ioFailure)) {
                try { input.read(new byte[8]); throw new AssertionError("expected typed transport"); }
                catch (LibraryFiles.ZipEntryTransportFailure expected) {
                    require(!expected.getMessage().contains("private provider path"), "fixed safe diagnostic");
                }
            }
            var malformed = new java.io.InputStream() {
                @Override public int read() throws IOException { throw new java.util.zip.ZipException("malformed"); }
                @Override public int read(byte[] b,int off,int len) throws IOException { throw new java.util.zip.ZipException("malformed"); }
            };
            try (var input = LibraryFiles.zipEntryTransport(malformed)) {
                try { input.read(new byte[8]); throw new AssertionError("expected semantic ZIP rejection"); }
                catch (java.util.zip.ZipException expected) { /* never typed retry */ }
            }
            System.out.println("ZIP transport retry, fresh snapshot, exact wrapped edition, semantic failures and cleanup passed");
        } finally { BuildWorkspaceFiles.remove(root); }
    }

    public static void main(String[] args) throws Exception {
        zipTransportFallback();
        byte[] title = sfo("PCSE00240", "Fixture Game", "01.02");
        Game want = new Game("PCSE00240", "Fixture Game", "01.02");
        require(BuildSourceInfo.identify(title).equals(want), "folder metadata");
        require(read(Map.of(SFO, title, "eboot.bin", BOOT)).equals(want), "flat ZIP");
        Map<String, byte[]> wrapped = new LinkedHashMap<>();
        wrapped.put("nativ-data.txt", new byte[1]);
        wrapped.put("app0/eboot.bin", BOOT);
        wrapped.put("app0/" + SFO, title);
        require(read(wrapped).equals(want), "Project Nativ-style ZIP");
        Game cleaned = BuildSourceInfo.identify(sfo("PCSE00240", "Fixture\n\u202EGame", "not-a-version"));
        require(cleaned.name().equals("Fixture  Game") && cleaned.version().isEmpty(), "clean UI metadata");
        rejects(() -> BuildSourceInfo.identify(sfo("INVALID", "Fixture", "1.00")));
        rejects(() -> BuildSourceInfo.identify(new byte[12]));
        rejects(() -> read(Map.of(SFO, title)));
        rejects(() -> read(Map.of(SFO, title, "app0/" + SFO, title, "eboot.bin", BOOT)));
        rejects(() -> read(Map.of("app0/" + SFO, title, "eboot.bin", BOOT)));
        rejects(() -> read(Map.of(SFO, title, "eboot.bin", BOOT, "app0/eboot.bin", BOOT)));
        rejects(() -> read(Map.of(SFO, new byte[128 * 1024 + 1], "eboot.bin", BOOT)));
        byte[] arm = BOOT_ELF();
        require(check(Map.of(SFO, title, "eboot.bin", arm), "PCSE00240", true) == VitaExecutable.RAW_ELF,
                "preflight accepts matching Vita ARM ELF");
        require(check(Map.of("eboot.bin", arm), "PCSE00240", false) == VitaExecutable.RAW_ELF,
                "fixed profiles can still use old exports without SFO metadata");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT, "eboot.bin.elf", arm),
                "PCSE00240", true) == VitaExecutable.SIDECAR_ELF, "recognize an ELF sidecar");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT, "sce_pfs/marker", BOOT),
                "PCSE00240", true) == VitaExecutable.PFS, "recognize encrypted PFS ZIP inputs");
        require(check(Map.of(SFO, title, "eboot.bin", BOOT), "PCSE00240", true) == VitaExecutable.INVALID,
                "reject malformed executable header");
        rejects(() -> check(Map.of(SFO, title, "eboot.bin", arm), "PCSA00011", true));
        rejects(() -> check(Map.of("eboot.bin", arm), "PCSE00240", true));
        var sample = Files.createTempFile("synthetic-header", ".elf");
        try {
            PreparedBuildRequest.validateStagedElf(Files.write(sample, arm));
            for (int[] change : new int[][]{{16, 0}, {20, 2}, {24, 1}, {24, 1 << 30}, {28, -1}, {44, 33},
                    {52, 0}, {56, -1}, {60, -1}, {68, 85}, {72, (128 << 20) + 1}}) {
                byte[] malformed = arm.clone();
                java.nio.ByteBuffer.wrap(malformed).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(change[0], change[1]);
                Files.write(sample, malformed);
                rejects(() -> PreparedBuildRequest.validateStagedElf(sample));
            }
            Files.write(sample, java.util.Arrays.copyOf(arm, arm.length - 1));
            rejects(() -> PreparedBuildRequest.validateStagedElf(sample));
        } finally { Files.deleteIfExists(sample); }
        basePackageMetadata();
        preparedCatalogMetadata();
        legacyClassicRecognition();
        multiGameZip();
        byte[] unknown = new byte[65536];
        PlainGameInput.requireRepeatable(new java.io.ByteArrayInputStream(unknown),
                new java.io.ByteArrayInputStream(unknown), () -> {});
        for (int count : new int[]{65535, 65536, 65537}) {
            byte[] changed = new byte[count];
            if (count == 65536) changed[count - 1] = 1;
            rejects(() -> PlainGameInput.requireRepeatable(new java.io.ByteArrayInputStream(unknown),
                    new java.io.ByteArrayInputStream(changed), () -> {}));
        }
        rejects(() -> PlainGameInput.requireRepeatable(new java.io.ByteArrayInputStream(unknown),
                new java.io.ByteArrayInputStream(unknown), () -> { throw new IOException("cancelled"); }));
        PlainGameInput.requireLength(-1, 100);
        PlainGameInput.requireLength(0, 0);
        rejects(() -> PlainGameInput.requireLength(100, 99));
        rejects(() -> PlainGameInput.requireLength(100, 101));
        rejects(() -> PlainGameInput.requireLength(-2, 0));
        zipCoverIcon();
        reviewGameUpdate();
        reviewedDlcData();
        reversibleDlcState();
        System.out.println("First-build source detection and ZIP preflight tests passed.");
    }

    private static void preparedCatalogMetadata() throws IOException {
        // Original bounded fake title and revision; no real game data.
        String id = "PCSE99996", version = "01.02";
        var root = Files.createTempDirectory("prepared-catalog-metadata");
        try {
            var fs = Files.createDirectory(root.resolve("fs"));
            var app = Files.createDirectory(fs.resolve("app0"));
            var sys = Files.createDirectory(app.resolve("sce_sys"));
            var path = sys.resolve("param.sfo");
            var slot = Files.createDirectory(root.resolve("prepared-play"));
            Files.writeString(slot.resolve("edition"), id + "\n" + version + "\n12345\n");
            Files.createFile(slot.resolve("requires-app0"));
            Files.write(path, sfo(id, "Synthetic Local Name", version, "gd", ""));
            var edition = PreparedPlay.recordedEdition(root, id);
            require(edition != null && edition.version().equals(version), "recorded exact prepared edition");
            Game placeholder = new Game(id, id, edition.version());
            // Original tiny synthetic PNG; only file/identity policy is tested on the host.
            byte[] icon = java.util.Base64.getDecoder().decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGMQqljwHwAD9AIqDQ/qfwAAAABJRU5ErkJggg==");
            var iconPath = Files.write(sys.resolve("icon0.png"), icon);
            require(java.util.Arrays.equals(icon, LibraryFiles.preparedCatalogIconBytes(placeholder, fs)),
                    "exact installed icon bytes");
            Game repaired = LibraryFiles.preparedCatalogName(placeholder, id, fs);
            require(repaired.equals(new Game(id, "Synthetic Local Name", version)),
                    "installed prepared PKG display name recovered, identity unchanged");
            require(LibraryFiles.preparedCatalogName(placeholder, "My chosen title", fs)
                    .equals(new Game(id, "My chosen title", version)), "cached/custom title preserved");
            Game scanned = new Game(id, "Reviewed linked title", version);
            require(LibraryFiles.preparedCatalogName(scanned, "Other cached title", fs) == scanned,
                    "non-placeholder scanned title unchanged");
            Files.write(path, sfo("PCSE99995", "Wrong title", version, "gd", ""));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder,
                    "different title rejected");
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null,
                    "icon cannot come from different title");
            Files.write(path, sfo(id, "Wrong revision", "01.03", "gd", ""));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder,
                    "different revision rejected");
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null,
                    "icon cannot come from different revision");
            Files.write(path, sfo(id, "Not base", version, "gp", ""));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "update rejected");
            Files.write(path, sfo(id, "Not base", version, "ac", ""));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "DLC rejected");
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null, "DLC icon rejected");
            Files.write(path, sfoFields(new String[]{"TITLE_ID", "TITLE", "TITLE_01", "APP_VER", "CATEGORY"},
                    new String[]{id, "", "Fixture \u65e5\u672c\u8a9e", version, "gd"}));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs)
                    .equals(new Game(id, "Fixture \u65e5\u672c\u8a9e", version)), "localized fallback preserved");
            Files.write(path, sfo(id, "Fixture\n\u202EName", version));
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs)
                    .equals(new Game(id, "Fixture  Name", version)), "control metadata sanitized");
            Files.write(iconPath, new byte[4 * 1024 * 1024 + 1]);
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null, "oversize icon rejected");
            Files.write(iconPath, new byte[]{1,2,3,4});
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null, "non-PNG icon rejected");
            Files.delete(iconPath);
            var redirectedIcon = Files.write(root.resolve("outside.png"), icon);
            try {
                Files.createSymbolicLink(iconPath, redirectedIcon);
                require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null, "symlink icon rejected");
                Files.delete(iconPath);
            } catch (IOException | UnsupportedOperationException | SecurityException unsupported) {
                System.out.println("Icon symlink fixture unavailable on this host.");
            }
            require(LibraryFiles.preparedCatalogIconBytes(placeholder, fs) == null, "missing icon rejected");

            Files.write(path, new byte[128 * 1024 + 1]);
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "oversize rejected");
            Files.write(path, new byte[12]);
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "malformed rejected");
            Files.delete(path);
            require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "missing metadata fallback");
            // Real POSIX symlink cases; Windows may restrict symlink creation.
            var outside = Files.write(root.resolve("outside.sfo"), sfo(id, "Redirected title", version));
            boolean symlinks = false;
            try { Files.createSymbolicLink(path, outside); symlinks = true; }
            catch (IOException | UnsupportedOperationException | SecurityException unsupported) {
                System.out.println("Metadata symlink fixtures unavailable on this host.");
            }
            if (symlinks) {
                require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "symlink SFO rejected");
                Files.delete(path);
                Files.delete(sys);
                var redirected = Files.createDirectory(root.resolve("outside-directory"));
                Files.write(redirected.resolve("param.sfo"), sfo(id, "Redirected title", version));
                Files.createSymbolicLink(sys, redirected);
                require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder, "symlink metadata directory rejected");
                Files.delete(sys);
                Files.delete(app);
                var unrelated = Files.createDirectory(root.resolve("unrelated"));
                Files.write(Files.createDirectory(unrelated.resolve("sce_sys")).resolve("param.sfo"),
                        sfo(id, "Unrelated matching SFO", version));
                Files.createSymbolicLink(app, unrelated);
                require(LibraryFiles.preparedCatalogName(placeholder, "", fs) == placeholder,
                        "unrelated mount rejected even with exact matching SFO");
                Files.delete(app);
                var mounted = Files.createDirectories(root.resolve("Game data").resolve(id).resolve("app0"));
                var mountedSystem = Files.createDirectory(mounted.resolve("sce_sys"));
                Files.write(mountedSystem.resolve("param.sfo"), sfo(id, "Mounted game", version));
                Files.write(mountedSystem.resolve("icon0.png"), icon);
                Files.createSymbolicLink(app, mounted);
                require(LibraryFiles.preparedCatalogName(placeholder, "", fs)
                        .equals(new Game(id, "Mounted game", version)), "normal app0 mount supported");
                require(java.util.Arrays.equals(icon, LibraryFiles.preparedCatalogIconBytes(placeholder, fs)),
                        "exact icon from canonical app0 mount");
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
        System.out.println("Prepared catalog display metadata tests passed.");
    }

    private static void basePackageMetadata() throws IOException {
        var file = Files.createTempFile("synthetic-pkg-metadata", ".pkg");
        try {
            var sfo = sfo("PCSE00240", "Fixture Game", "01.02", "gd", "QA0000-PCSE00240_00-VNPKGTEST0000000");
            byte[] bytes = packageMetadata(sfo, 0x15);
            Files.write(file, bytes);
            try (var input = new java.io.RandomAccessFile(file.toFile(), "r")) {
                var game = LibraryFiles.basePackageEdition(input);
                require(game.game().equals(new Game("PCSE00240", "Fixture Game", "01.02")), "PKG identity detection");
                require(game.contentId().contains("PCSE00240"), "PKG content identity");
            }
            pkgMetadataTransport(bytes);
            // A sparse file models the user's 2.20 GiB package without transferring its payload.
            try (var input = new java.io.RandomAccessFile(file.toFile(), "rw")) {
                input.setLength(2365746272L);
                require(LibraryFiles.basePackageEdition(input).game().version().equals("01.02"), "PKG above 2 GiB metadata accepted");
                input.setLength(LicensedPkgInput.MAX_PACKAGE_BYTES + 1);
                rejects(() -> LibraryFiles.basePackageEdition(input));
            }
            var sizes = PlainGameInput.pkgSizes(2365746272L);
            require(sizes.internalPlan(1, false) >= 2L * 2365746272L, "PKG plan reserves simultaneous copies");
            require(PlainGameInput.pkgSizes(-1).internalPlan(1, false) >= 2L * LicensedPkgInput.MAX_PACKAGE_BYTES,
                    "Unknown size uses conservative PKG limit");
            rejects(() -> PlainGameInput.pkgSizes(LicensedPkgInput.MAX_PACKAGE_BYTES + 1));
            for (byte[] invalid : new byte[][] {
                    packageMetadata(sfo, 0x16),
                    packageMetadata(sfo("PCSE00240", "Update", "01.02", "gp", ""), 0x15),
                    packageMetadata(sfo("PCSE00240", "Missing revision", "", "gd", ""), 0x15),
                    java.util.Arrays.copyOf(bytes, bytes.length - 1), new byte[20]}) {
                Files.write(file, invalid);
                rejects(() -> { try (var input = new java.io.RandomAccessFile(file.toFile(), "r")) {
                    LibraryFiles.basePackageEdition(input);
                }});
            }
        } finally { Files.deleteIfExists(file); }
    }

    private static void pkgMetadataTransport(byte[] bytes) throws IOException {
        var opens = new java.util.concurrent.atomic.AtomicInteger();
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var directFailure = (LibraryFiles.PackageMetadataProbe) () -> { throw new IOException("synthetic direct transport"); };
        var expected = new Game("PCSE00240", "Fixture Game", "01.02");
        var game = LibraryFiles.readBasePackageMetadata(directFailure, () -> 2365746272L, () -> {
            opens.incrementAndGet();
            return new java.io.FilterInputStream(new java.io.ByteArrayInputStream(bytes)) {
                @Override public int read(byte[] b,int off,int len) throws IOException {
                    int count=super.read(b,off,Math.min(3,len));if(count>0)reads.addAndGet(count);return count;
                }
            };
        });
        require(game.game().equals(expected) && game.contentId().contains("PCSE00240"), "fresh stream seek parity, above 2 GiB reported size");
        require(opens.get()==1 && reads.get()==bytes.length, "one fresh stream reads only required metadata bytes");
        var same = LibraryFiles.readBasePackageMetadata(() -> game, () -> -1, () -> {throw new AssertionError("successful direct read must not reopen");});
        require(same.equals(game),"direct successful path unchanged");
        try {
            LibraryFiles.readBasePackageMetadata(() -> {throw new LibraryFiles.PackageSelectionException("semantic marker");},
                    () -> bytes.length, () -> {throw new AssertionError("semantic rejection must not reopen");});
            throw new AssertionError("semantic failure accepted");
        } catch(LibraryFiles.PackageSelectionException invalid) {require(invalid.getMessage().equals("semantic marker"),"semantic refusal preserved");}
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> {throw new LibraryFiles.PackageSelectionException("size changed");},
                () -> {throw new AssertionError("changed size must fail before stream");}));
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> -1,
                () -> {throw new AssertionError("unknown size must fail before stream");}));
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> LicensedPkgInput.MAX_PACKAGE_BYTES+1,
                () -> {throw new AssertionError("oversize must fail before stream");}));
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> bytes.length,
                () -> new java.io.ByteArrayInputStream(java.util.Arrays.copyOf(bytes, bytes.length-1))));
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> bytes.length,
                () -> new java.io.InputStream(){public int read(){return 0;} public int read(byte[] b,int p,int n){return 0;}}));
        byte[] outside=bytes.clone();ByteBuffer.wrap(outside).order(ByteOrder.BIG_ENDIAN).putInt(280,9*1024*1024);
        rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> 2365746272L,
                () -> new java.io.ByteArrayInputStream(outside)));
        for(byte[] invalid:new byte[][]{packageMetadata(sfo("PCSE00240","Fixture", "01.02","gp",""),0x15),
                packageMetadata(sfo("PCSE00240","Fixture", "01.02","gd",""),0x16),new byte[300]}) {
            rejects(() -> LibraryFiles.readBasePackageMetadata(directFailure, () -> invalid.length,
                    () -> new java.io.ByteArrayInputStream(invalid)));
        }
        System.out.println("PKG metadata provider fallback: bounded short-read parity, direct semantic refusal, unknown/oversize/truncated/stalled/offset and wrong-type guards passed.");
    }

    private static byte[] packageMetadata(byte[] sfo, int contentType) {
        ByteBuffer bytes = ByteBuffer.allocate(288 + sfo.length).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(0, 0x7f504b47); bytes.putInt(8, 256); bytes.putInt(12, 2);
        bytes.position(256);
        bytes.putInt(2).putInt(8).putInt(contentType).putInt(0);
        bytes.putInt(14).putInt(8).putInt(288).putInt(sfo.length).put(sfo);
        return bytes.array();
    }

    private static void multiGameZip() throws IOException {
        var entries = new LinkedHashMap<String, byte[]>();
        entries.put("one/" + SFO, sfo("PCSE01234", "One", "01.02"));
        entries.put("one/eboot.bin", BOOT_ELF());
        entries.put("two/app0/" + SFO, sfo("PCSE04321", "Two", "02.00"));
        entries.put("two/app0/eboot.bin.elf", BOOT_ELF());
        entries.put("two/app0/other.bin", new byte[] {1});
        var found = withZip(entries, BuildSourceInfo::readZipGames);
        require(found.size() == 2 && found.get(0).prefix().equals("one/")
                && found.get(1).prefix().equals("two/app0/"), "discover each distinct root");
        require(withZip(entries, z -> BuildSourceInfo.selectZipGame(z, "PCSE04321", "02.00", "two/app0/"))
                .equals(found.get(1)), "select exact title, root and version");
        var ambiguous = new LinkedHashMap<>(entries);
        ambiguous.put("two/app0/eboot.bin", BOOT_ELF());
        rejects(() -> withZip(ambiguous, z -> { PlainGameInput.checkZipEntry(z, found.get(1)); return null; }));
        ambiguous.remove("two/app0/eboot.bin");
        ambiguous.put("two/app0/eboot.bin.elf", new byte[52]);
        rejects(() -> withZip(ambiguous, z -> { PlainGameInput.checkZipEntry(z, found.get(1)); return null; }));
        var scratch = Files.createTempDirectory("vita-selected-zip-fixture-");
        try {
            withZip(entries, z -> {
                var selected = BuildSourceInfo.selectZipGame(z, "PCSE04321", "02.00", "two/app0/");
                PlainGameInput.checkZipEntry(z, selected);
                var sizes = PlainGameInput.zipSizes(z, selected.prefix(), () -> {});
                require(sizes.retained() == entries.get("two/app0/" + SFO).length + 1
                        && sizes.input() == sizes.retained() + BOOT_ELF().length, "selected input and retained bytes");
                require(new PlainGameInput.Sizes(-1, -1).retainedPlan() == 2L << 30, "unknown removable space");
                require(sizes.retainedPlan() == sizes.retained(), "known removable space");
                require(sizes.internalPlan(1, false) == sizes.peak(0), "fast mode");
                require(sizes.internalPlan(2, true) == sizes.peak(0) + sizes.retained() + (48L << 20), "primary copy");
                require(sizes.internalPlan(3, false) == sizes.peak(0) + (192L << 20), "maximum shader budget");
                require(new PlainGameInput.Sizes(-1, -1, 4L << 30).internalPlan(1, false)
                        == PlainGameInput.STAGING_SPACE + (4L << 30), "streamed archive snapshot");
                require(new PlainGameInput.Sizes(-1, -1, Long.MAX_VALUE).internalPlan(3, true)
                        == Long.MAX_VALUE, "snapshot overflow");
                require(sizes.peak(0) == sizes.input() + BuildWorkspaceFiles.REQUIRED_SPACE_BYTES
                        && sizes.peak(Long.MAX_VALUE) == Long.MAX_VALUE
                        && new PlainGameInput.Sizes(-1, -1).peak(0) == -1, "bounded planning estimate");
                var reports = new java.util.ArrayList<Integer>();
                PlainGameInput.stageZipRoot(z, selected.prefix(), scratch, () -> {}, reports::add);
                require(reports.size() > 2 && reports.get(0) == 0
                        && reports.get(reports.size() - 1) == 1000, "selected extraction progress");
                for (int i = 1; i < reports.size(); i++)
                    require(reports.get(i) > reports.get(i-1), "strictly increasing progress");
                return null;
            });
            require(Files.isRegularFile(scratch.resolve("eboot.bin.elf"))
                    && !Files.exists(scratch.resolve("eboot.bin"))
                    && !Files.exists(scratch.resolve("one"))
                    && Files.readAllBytes(scratch.resolve("other.bin"))[0] == 1
                    && LibraryFiles.readSfoTitleId(Files.readAllBytes(scratch.resolve(SFO))).equals("PCSE04321"),
                    "selected root only, stripped wrapper, correct data and revision");
            rejects(() -> PlainGameInput.validateCopied(scratch, scratch, "PCSE04321", "01.00"));
            rejects(() -> PlainGameInput.validateCopied(scratch, scratch, "PCSA00001", "02.00"));
            var staged = PlainGameInput.validateCopied(scratch, scratch, "PCSE04321", "02.00");
            require(Files.isRegularFile(staged.main()) && staged.app0().equals(scratch), "exact game validated");
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
        rejects(() -> withZip(entries, z -> BuildSourceInfo.selectZipGame(z, "PCSE04321", "01.00", "two/app0/")));
        rejects(() -> withZip(entries, z -> BuildSourceInfo.selectZipGame(z, "PCSE04321", "02.00", "one/")));
        var duplicate = new LinkedHashMap<>(entries);
        duplicate.put("three/" + SFO, sfo("PCSE01234", "Copy", "02.00"));
        duplicate.put("three/eboot.bin", BOOT_ELF());
        rejects(() -> withZip(duplicate, BuildSourceInfo::readZipGames));
        var overlap = new LinkedHashMap<>(entries);
        overlap.put("one/nested/" + SFO, sfo("PCSE01111", "Nested", "01.00"));
        overlap.put("one/nested/eboot.bin", BOOT_ELF());
        rejects(() -> withZip(overlap, BuildSourceInfo::readZipGames));
        var traversal = new LinkedHashMap<>(entries);
        traversal.put("two/app0/../outside", BOOT);
        rejects(() -> withZip(traversal, BuildSourceInfo::readZipGames));
        var collision = new LinkedHashMap<>(entries);
        collision.put("One/extra", BOOT);
        rejects(() -> withZip(collision, BuildSourceInfo::readZipGames));
        require(withZip(Map.of(SFO, sfo("PCSE01234", "One", "01.02"),
                "eboot.bin", BOOT_ELF()), BuildSourceInfo::readZipGames).size() == 1, "single ZIP");
    }

    private static void zipCoverIcon() throws IOException {
        var entries = new LinkedHashMap<String, byte[]>();
        entries.put("one/" + SFO, sfo("PCSE01234", "One", "01.02"));
        entries.put("one/eboot.bin", BOOT);
        entries.put("one/sce_sys/icon0.png", new byte[]{1, 2});
        entries.put("two/" + SFO, sfo("PCSE04321", "Two", "02.00"));
        entries.put("two/eboot.bin", BOOT);
        entries.put("two/sce_sys/ICON0.PNG", new byte[]{3, 4});
        withZip(entries, z -> {
            var inventory = BuildSourceInfo.readZipGames(z);
            require(java.util.Arrays.equals(BuildSourceInfo.readZipIcon(z, inventory, inventory.get(0)), new byte[]{1, 2}),
                    "first exact root icon");
            require(java.util.Arrays.equals(BuildSourceInfo.readZipIcon(z, inventory, inventory.get(1)), new byte[]{3, 4}),
                    "second exact root case-insensitive icon");
            var stale = new BuildSourceInfo.ZipGame("two/", new Game("PCSE04321", "Two", "01.00"));
            var wrongRoot = new BuildSourceInfo.ZipGame("one/", inventory.get(1).game());
            require(BuildSourceInfo.readZipIcon(z, inventory, stale) == null
                    && BuildSourceInfo.readZipIcon(z, inventory, wrongRoot) == null, "never use a different root or revision");
            return null;
        });
        entries.remove("two/sce_sys/ICON0.PNG");
        withZip(entries, z -> {
            var inventory = BuildSourceInfo.readZipGames(z);
            require(BuildSourceInfo.readZipIcon(z, inventory, inventory.get(1)) == null,
                    "no icon in selected root: never borrow from sibling game");
            return null;
        });
        entries.put("two/sce_sys/icon0.png", new byte[CatalogIconCache.MAX_ENCODED + 1]);
        withZip(entries, z -> {
            var inventory = BuildSourceInfo.readZipGames(z);
            require(BuildSourceInfo.readZipIcon(z, inventory, inventory.get(1)) == null,
                    "oversized encoded thumbnail ignored");
            return null;
        });
    }

    private static void reviewGameUpdate() throws Exception {
        var root = Files.createTempDirectory("vita-update-metadata-fixture-");
        String id = "PCSE00240";
        String content = "FIXTURE-PCSE00240-00001";
        try {
            var absent = GameUpdateReview.installed(root, id, false);
            require(!absent.prepared() && !absent.recovering() && absent.revision() == null,
                    "unprepared title does not infer a version");
            var meta = root.resolve("fs/app0/sce_sys/param.sfo");
            Files.createDirectories(meta.getParent());
            Files.write(meta, sfo(id, "Fixture", "01.09", "gd", content));
            var installed = GameUpdateReview.installed(root, id, true);
            require(installed.revision().version().equals("01.09"), "read installed app revision from prepared metadata");
            var stock = PatchPlanPresentation.readStock(root.resolve("fs/app0"), id);
            require(stock != null && stock.version().equals("01.00") && stock.appVersion().equals("01.09"),
                    "patch preview distinguishes SFO version and app revision");
            require(PatchPlanPresentation.readStock(root.resolve("fs/app0"), "PCSF00016") == null,
                    "unknown patch source when prepared metadata is for another title");
            var next = GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gp", content));
            require(GameUpdateReview.compare(id, installed, next) == GameUpdateReview.Candidate.REVIEWED,
                    "newer matching title metadata");
            String approval = GameUpdateReview.approvalToken(id, installed, next);
            require(approval != null && approval.matches("[0-9a-f]{64}"), "approved exact edition/revision token");
            require(GameUpdateReview.approvalToken(id, installed,
                    GameUpdateReview.read(sfo(id, "Fixture", "01.11", "gp", content))) != null
                    && !approval.equals(GameUpdateReview.approvalToken(id, installed,
                            GameUpdateReview.read(sfo(id, "Fixture", "01.11", "gp", content)))),
                    "changed incoming revision requires new review");
            require(GameUpdateReview.approvalToken(id,
                    new GameUpdateReview.Installed(true, true, installed.revision()), next) == null,
                    "pending recovery blocks update approval");
            require(GameUpdateReview.approvalToken(id, new GameUpdateReview.Installed(true, false, null), next) == null,
                    "unverified installed revision blocks replacement");
            require(GameUpdateReview.approvalToken(id, installed,
                    GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gp", ""))) == null,
                    "unverified edition blocks replacement");
            byte[] stagedSfo = sfo(id, "Fixture", "01.10", "gp", content);
            var pkg = ByteBuffer.allocate(32 + stagedSfo.length).order(ByteOrder.BIG_ENDIAN);
            pkg.putInt(0, 0x7f504b47).putInt(8, 16).putInt(12, 1).putInt(16, 14)
                    .putInt(20, 8).putInt(24, 32).putInt(28, stagedSfo.length);
            ((java.nio.Buffer) pkg).position(32);
            pkg.put(stagedSfo);
            var archive = root.resolve("synthetic-update.pkg");
            Files.write(archive, pkg.array());
            require(approval.equals(GameUpdateReview.approvalToken(id, installed,
                    LibraryFiles.stagedUpdateMetadata(archive))), "staged package confirms approved revision");
            pkg.putInt(28, stagedSfo.length + 1);
            Files.write(archive, pkg.array());
            require(LibraryFiles.stagedUpdateMetadata(archive) == null, "truncated PKG metadata rejected");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.9", "gp", content)))
                    == GameUpdateReview.Candidate.NOT_NEWER, "compare revisions numerically");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gd", content)))
                    == GameUpdateReview.Candidate.NOT_UPDATE, "base-game package is not an update");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo("PCSF00016", "Fixture", "01.10", "gp", content)))
                    == GameUpdateReview.Candidate.WRONG_TITLE, "wrong regional title ID");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "01.10", "gp", "OTHER-EDITION")))
                    == GameUpdateReview.Candidate.WRONG_EDITION, "same title with a different content ID");
            require(GameUpdateReview.compare(id, installed, null) == GameUpdateReview.Candidate.UNVERIFIED,
                    "missing provider metadata remains unknown");
            require(GameUpdateReview.compare(id, installed, GameUpdateReview.read(sfo(id, "Fixture", "bogus", "gp", content)))
                    == GameUpdateReview.Candidate.UNVERIFIED, "unknown version is never treated as newer");
            Files.createDirectory(root.resolve(".update"));
            var recovering = GameUpdateReview.installed(root, id, true);
            require(recovering.recovering() && recovering.revision() == null, "do not report in-flight swap as installed");
            require(Files.isDirectory(root.resolve(".update")), "preview does not run recovery");
            Files.delete(root.resolve(".update"));
            Files.write(meta, sfo("PCSF00016", "Fixture", "01.10", "gd", content));
            require(GameUpdateReview.installed(root, id, true).revision() == null, "mismatched prepared metadata stays unavailable");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }

    private static void reviewedDlcData() throws IOException {
        String id = "PCSE00240";
        String content = "UP0000-PCSE00240_00-BONUS1";
        byte[] valid = sfo(id, "Bonus", "01.02", "ac", content);
        var addon = VitaAddons.metadata(valid);
        require(addon != null && addon.title().equals(id) && addon.id().equals("BONUS1")
                && addon.version().equals("01.02"), "exact title and DLC content metadata");
        require(VitaAddons.metadata(sfo("PCSF00024", "Bonus", "01.02", "ac", content)) == null,
                "title and content ID mismatch rejected");
        require(VitaAddons.metadata(sfo(id, "Update", "01.02", "gp", content)) == null, "update is not DLC");
        require(VitaAddons.matchingId(valid, "PCSF00024") == null, "other region does not match");
        var stage = Files.createTempDirectory("vita-reviewed-addon-fixture-");
        try {
            withZip(Map.of(SFO, valid, "data/bonus.bin", BOOT), zip -> {
                VitaAddons.stageZip(zip, stage);
                return null;
            });
            VitaAddons.requireDataOnly(stage);
            require(Files.isRegularFile(stage.resolve("data/bonus.bin")), "plain add-on data staged");
            Files.write(stage.resolve("data/hidden-code.bin"), BOOT_ELF());
            rejects(() -> VitaAddons.requireDataOnly(stage));
            Files.delete(stage.resolve("data/hidden-code.bin"));
            Files.write(stage.resolve("module.suprx"), BOOT);
            rejects(() -> VitaAddons.requireDataOnly(stage));
            rejects(() -> withZip(Map.of("../outside", BOOT), zip -> {
                VitaAddons.stageZip(zip, stage);
                return null;
            }));
        } finally {
            try (var paths = Files.walk(stage)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }

    private static void reversibleDlcState() throws IOException {
        var root = Files.createTempDirectory("vita-dlc-state-fixture-");
        try {
            var active = Files.createDirectory(root.resolve("addcont0"));
            var retained = Files.createDirectory(root.resolve("addcont-disabled"));
            FixtureFiles.write(Files.createDirectory(active.resolve("BONUS1")).resolve("payload.dat"), "original one");
            FixtureFiles.write(Files.createDirectory(active.resolve("BONUS2")).resolve("payload.dat"), "original two");
            var one = AddonState.find(active, retained, "BONUS1");
            require(one.state() == AddonState.State.ENABLED, "active add-on state");
            require(AddonState.setEnabled(active, retained, one, false), "disable by atomic move");
            require(!Files.exists(active.resolve("BONUS1"))
                    && FixtureFiles.read(retained.resolve("BONUS1/payload.dat")).equals("original one"),
                    "disabled DLC no longer exposed at runtime; bytes preserved");
            var disabled = AddonState.find(active, retained, "BONUS1");
            require(disabled.state() == AddonState.State.DISABLED, "disabled add-on remains inventoried");
            rejects(() -> AddonState.setEnabled(active, retained, one, true));
            require(AddonState.setEnabled(active, retained, disabled, true), "enable retained copy");
            require(FixtureFiles.read(active.resolve("BONUS1/payload.dat")).equals("original one")
                    && !Files.exists(retained.resolve("BONUS1")), "re-enable restores same bytes");
            // Exercise the same atomic operation used by bulk controls for two titles.
            for (var slot : AddonState.inventory(active, retained))
                require(AddonState.setEnabled(active, retained, slot, false), "bulk disable retains each root");
            require(AddonState.inventory(active, retained).size() == 2
                    && FixtureFiles.read(retained.resolve("BONUS2/payload.dat")).equals("original two"),
                    "all disabled add-ons are still installed");
            for (var slot : AddonState.inventory(active, retained))
                require(AddonState.setEnabled(active, retained, slot, true), "bulk enable restores each root");
            FixtureFiles.write(Files.createDirectory(retained.resolve("BONUS1")).resolve("payload.dat"), "conflicting copy");
            var conflict = AddonState.find(active, retained, "BONUS1");
            require(conflict.state() == AddonState.State.CONFLICT, "duplicate state is explicit");
            rejects(() -> AddonState.setEnabled(active, retained, conflict, false));
            require(FixtureFiles.read(active.resolve("BONUS1/payload.dat")).equals("original one")
                    && FixtureFiles.read(retained.resolve("BONUS1/payload.dat")).equals("conflicting copy"),
                    "conflicting copies never replaced");
            FixtureFiles.write(retained.resolve("BROKEN"), "not a directory");
            var broken = AddonState.find(active, retained, "BROKEN");
            require(broken.state() == AddonState.State.UNAVAILABLE, "non-directory content not activated");
            rejects(() -> AddonState.setEnabled(active, retained, broken, true));
            rejects(() -> AddonState.find(active, retained, "../escape"));
            require(AddonState.inventory(active, retained).size() == 3, "conflict and invalid IDs still prevent re-import");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }

    static byte[] sfo(String id, String name, String version) {
        return sfo(id, name, version, "", "");
    }

    private static byte[] sfo(String id, String name, String version, String category, String contentId) {
        String[] names = {"TITLE_ID", "TITLE", "VERSION", "APP_VER", "CATEGORY", "CONTENT_ID"};
        String[] values = {id, name, "01.00", version, category, contentId};
        return sfoFields(names, values);
    }

    private static byte[] sfoFields(String[] names, String[] values) {
        int keyStart = 20 + 16 * names.length;
        int valueStart = keyStart;
        for (String key : names) valueStart += key.length() + 1;
        ByteBuffer bytes = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(0, 0x46535000).putInt(8, keyStart).putInt(12, valueStart).putInt(16, names.length);
        int keyOffset = 0, valueOffset = 0;
        for (int i = 0; i < names.length; i++) {
            byte[] key = (names[i] + "\0").getBytes(StandardCharsets.US_ASCII);
            byte[] value = (values[i] + "\0").getBytes(StandardCharsets.UTF_8);
            int entry = 20 + i * 16;
            bytes.putShort(entry, (short) keyOffset).putInt(entry + 4, value.length).putInt(entry + 12, valueOffset);
            ((java.nio.Buffer) bytes).position(keyStart + keyOffset);
            bytes.put(key);
            ((java.nio.Buffer) bytes).position(valueStart + valueOffset);
            bytes.put(value);
            keyOffset += key.length;
            valueOffset += value.length;
        }
        return java.util.Arrays.copyOf(bytes.array(), valueStart + valueOffset);
    }

    private static byte[] BOOT_ELF() {
        byte[] bytes = new byte[52 + 32 + 0x54];
        byte[] prefix = {0x7f, 'E', 'L', 'F', 1, 1, 1};
        System.arraycopy(prefix, 0, bytes, 0, prefix.length);
        var b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putShort(16, (short) 0xfe04).putShort(18, (short) 40).putInt(20, 1).putInt(28, 52);
        b.putShort(40, (short) 52).putShort(42, (short) 32).putShort(44, (short) 1);
        b.putInt(52, 1).putInt(56, 84).putInt(68, 0x54).putInt(72, 0x54);
        return bytes;
    }

    private static Game read(Map<String, byte[]> entries) throws IOException {
        return withZip(entries, BuildSourceInfo::readZip);
    }

    private static VitaExecutable check(Map<String, byte[]> entries, String title, boolean requireMetadata)
            throws IOException {
        return withZip(entries, zip -> BuildSourceInfo.checkZip(zip, title, requireMetadata));
    }

    private interface ReadZip<T> { T run(ZipFile zip) throws IOException; }

    private static <T> T withZip(Map<String, byte[]> entries, ReadZip<T> read) throws IOException {
        var file = Files.createTempFile("vita-source-info-test-", ".zip");
        try {
            try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
                for (var entry : entries.entrySet()) {
                    out.putNextEntry(new ZipEntry(entry.getKey()));
                    out.write(entry.getValue());
                    out.closeEntry();
                }
            }
            try (ZipFile zip = new ZipFile(file.toFile())) {
                return read.run(zip);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private interface Checked { void run() throws IOException; }

    private static void rejects(Checked input) {
        try {
            input.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Invalid game input was accepted");
    }

    private static void require(boolean value, String caseName) {
        if (!value) throw new AssertionError(caseName);
    }
}
