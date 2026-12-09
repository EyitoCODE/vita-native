package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class HostedSavesTest {
    private static final String TITLE = "PCSE00240";
    private static final String SAVE = "NinPri_PSV.dat";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("vita-saves-test-");
        try {
            HostedSaves saves = new HostedSaves(root.toFile(), TITLE);
            Path location = saves.location();
            expectFailure(saves::backup);
            Files.createDirectories(location);
            Files.writeString(location.resolve(SAVE), "original");
            Files.writeString(location.resolve(".slot0"), "slot metadata");
            String backup = saves.backup();
            try (var game = saves.openSession()) {
                expectFailure(saves::backup);
                expectFailure(saves::delete);
            }
            saves.importSaves(zip(Map.of("fs/savedata0/" + SAVE, "imported")));
            check(Files.readString(location.resolve(SAVE)).equals("imported"), "raw import");
            check(!Files.exists(location.resolve(".slot0")), "import replaces the entire save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-import_")), "import backup");

            int backupsBeforeRejection = saves.backups().size();
            expectFailure(() -> saves.importSaves(zip(Map.of("vita-native-title.txt", "PCSE99999",
                    "savedata0/" + SAVE, "wrong game"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("savedata0/" + SAVE, "untrusted",
                    "savedata0/../escape", "outside save"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("other-game.dat", "wrong game"))));
            expectFailure(() -> saves.importSaves(new ByteArrayInputStream(new byte[]{1, 2, 3})));
            check(Files.readString(location.resolve(SAVE)).equals("imported"), "rejected imports preserve the current save");
            check(saves.backups().size() == backupsBeforeRejection, "rejected imports create no backup");

            Files.move(location, location.resolveSibling(".savedata-recovery"));
            try (var game = saves.openSession()) {
                check(Files.readString(location.resolve(SAVE)).equals("imported"), "recover interrupted replacement");
            }
            saves.restore(backup);
            check(Files.readString(location.resolve(".slot0")).equals("slot metadata"), "dotfile round trip");
            check(Files.readString(location.resolve(SAVE)).equals("original"), "restore original save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-restore_")), "restore backup");
            saves.delete();
            check(!Files.exists(location), "delete current save");
            String beforeDelete = saves.backups().stream().filter(name -> name.contains("_before-delete_"))
                    .findFirst().orElseThrow();
            saves.restore(beforeDelete);
            check(Files.readString(location.resolve(SAVE)).equals("original"), "restore after deletion");

            HostedSaves secondTitle = new HostedSaves(root.toFile(), "PCSF00024");
            secondTitle.importSaves(zip(Map.of("savedata/PCSF00024/.slot0", "second title")));
            expectFailure(() -> secondTitle.importSaves(zip(Map.of("savedata/PCSE00240/.slot0", "different title"))));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "title-scoped import preserves the second title's save");
            check(Files.readString(location.resolve(SAVE)).equals("original"), "title-scoped import preserves Muramasa");

            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {}));
            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {
                Files.writeString(stage.resolve(".slot0"), "partial");
                throw new IOException("Source disconnected");
            }));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "failed folder imports preserve the current save");
            secondTitle.importFolder((stage, bytes, entries) ->
                    Files.writeString(stage.resolve(".slot0"), "copied Vita3K save"));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("copied Vita3K save"),
                    "folder import copies the selected save");
            String previous = secondTitle.backups().stream().filter(name -> name.contains("_before-import_"))
                    .findFirst().orElseThrow();
            secondTitle.restore(previous);
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "folder import backs up the previous save");
            System.out.println("Hosted save tests passed.");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static ByteArrayInputStream zip(Map<String, String> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }

    private static void expectFailure(SaveOperation work) throws Exception {
        try {
            work.run();
            throw new AssertionError("Expected the save operation to fail");
        } catch (IOException expected) {
            // An invalid archive or a locked save must fail before it touches the current save.
        }
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }

    private interface SaveOperation {
        void run() throws Exception;
    }
}
