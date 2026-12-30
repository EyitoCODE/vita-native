package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class StorageCopyTest {
    private static final String BACKUP = "build.zip";
    private enum Case { SUCCESS, FIRST_EXPORT, CANCELLED, DRIVE_MISSING, CORRUPT, REPLACE_FAILED, ROLLBACK_FAILED }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("vn-storage-copy-");
        try {
            Path modules = Files.createDirectory(root.resolve("modules"));
            Path module = modules.resolve(HostedBuild.MODULE);
            Path save = root.resolve("save-sentinel");
            FixtureFiles.write(module, "private build");
            for (String image : HostedBuild.IMAGES) FixtureFiles.write(modules.resolve(image), "memory image");
            FixtureFiles.write(save, "private save");
            for (Case scenario : Case.values()) {
                var provider = new Provider(scenario);
                try {
                    StorageCopy.replace(provider, BACKUP, output -> {
                        Files.copy(module, output);
                        if (scenario == Case.CANCELLED) throw new IOException("Cancelled");
                    });
                    if (scenario != Case.SUCCESS && scenario != Case.FIRST_EXPORT)
                        throw new AssertionError("Unexpected export success in " + scenario);
                    provider.expect(BACKUP, "private build");
                } catch (IOException failure) {
                    switch (scenario) {
                        case CANCELLED -> equal("Cancelled", failure.getMessage());
                        case DRIVE_MISSING -> equal("Drive unavailable", failure.getMessage());
                        case CORRUPT -> equal("The storage copy did not verify.", failure.getMessage());
                        case REPLACE_FAILED, ROLLBACK_FAILED -> equal("Replace failed", failure.getMessage());
                        default -> throw failure;
                    }
                    if (scenario == Case.ROLLBACK_FAILED) {
                        if (failure.getSuppressed().length != 1)
                            throw new AssertionError("Missing rollback diagnostic");
                        equal("Restore failed", failure.getSuppressed()[0].getMessage());
                        String prior = provider.files.keySet().stream().filter(k -> k.startsWith("previous-"))
                                .findFirst().orElseThrow();
                        provider.expect(prior, "previous backup");
                    } else provider.expect(BACKUP, "previous backup");
                }
                if (provider.files.size() != 1) throw new AssertionError("Temporary exports were not cleaned up");
                if (!HostedBuild.complete(modules)) throw new AssertionError("Local build disappeared after export");
                equal("private build", FixtureFiles.read(module));
                equal("private save", FixtureFiles.read(save));
            }
            Path previous=FixtureFiles.write(root.resolve("automatic-previous.zip"),"previous backup");
            var guarded=new Provider(Case.SUCCESS);
            try{
                StorageCopy.replaceAutomatic(guarded,BACKUP,module,java.util.List.of());
                throw new AssertionError("Unrecognized automatic destination must not be replaced");
            }catch(IOException expected){guarded.expect(BACKUP,"previous backup");}
            StorageCopy.replaceAutomatic(guarded,BACKUP,module,java.util.List.of(previous));
            guarded.expect(BACKUP,"private build");
            StorageCopy.replaceAutomatic(guarded,BACKUP,module,java.util.List.of());
            guarded.expect(BACKUP,"private build");
            System.out.println("Storage copy: provider and guarded automatic scenarios passed");
        } finally {
            HostedBuild.remove(root);
        }
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static final class Provider implements StorageCopy.Destination<String> {
        final Map<String, byte[]> files = new HashMap<>();
        final Case scenario;

        Provider(Case scenario) {
            this.scenario = scenario;
            if (scenario != Case.FIRST_EXPORT) files.put(BACKUP, "previous backup".getBytes(StandardCharsets.US_ASCII));
        }

        void expect(String path, String content) {
            byte[] bytes = files.get(path);
            if (bytes == null) throw new AssertionError("Expected verified backup was lost");
            equal(content, new String(bytes, StandardCharsets.US_ASCII));
        }

        public String create(String name) {
            files.put(name, new byte[0]);
            return name;
        }

        public OutputStream openWrite(String file) {
            return new ByteArrayOutputStream() {
                @Override public void close() {
                    files.put(file, toByteArray());
                }
            };
        }

        public InputStream openRead(String file) throws IOException {
            if (scenario == Case.DRIVE_MISSING) throw new IOException("Drive unavailable");
            return new ByteArrayInputStream(scenario == Case.CORRUPT ? new byte[]{1} : files.get(file));
        }

        public String find(String label) { return files.containsKey(label) ? label : null; }

        public String rename(String file, String label) throws IOException {
            if (BACKUP.equals(label) && file.startsWith("copy-")
                    && (scenario == Case.REPLACE_FAILED || scenario == Case.ROLLBACK_FAILED))
                throw new IOException("Replace failed");
            if (BACKUP.equals(label) && file.startsWith("previous-") && scenario == Case.ROLLBACK_FAILED)
                throw new IOException("Restore failed");
            if (!files.containsKey(file) || files.containsKey(label)) throw new IOException("Unexpected provider state");
            files.put(label, files.remove(file));
            return label;
        }

        public void discard(String file) { files.remove(file); }
    }
}
