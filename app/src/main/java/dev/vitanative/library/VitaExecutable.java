package dev.vitanative.library;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Checks only executable headers. The builder validates the full input again after copying. */
enum VitaExecutable {
    RAW_ELF("eboot.bin"), SIDECAR_ELF("eboot.bin.elf"), MISSING(null), SELF(null), PLAIN_SELF(null), ENCRYPTED_SELF(null), UNSUPPORTED_SELF(null), PFS(null), INVALID(null);

    final String fileName;

    VitaExecutable(String fileName) { this.fileName = fileName; }

    interface OpenFile {
        InputStream open(String name) throws IOException;
    }

    static VitaExecutable inspect(OpenFile files) throws IOException {
        byte[] main = header(files, RAW_ELF.fileName);
        if (main == null) return MISSING;
        if (armElf(header(files, SIDECAR_ELF.fileName))) return SIDECAR_ELF;
        if (armElf(main)) return RAW_ELF;
        if (main.length >= 4 && main[0] == 'S' && main[1] == 'C' && main[2] == 'E' && main[3] == 0) return SELF;
        return INVALID;
    }

    private static byte[] header(OpenFile files, String name) throws IOException {
        try (var input = files.open(name)) {
            return input == null ? null : StreamReads.read(input, 52);
        }
    }

    private static boolean armElf(byte[] header) {
        return header != null && header.length == 52
                && header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                && header[4] == 1 && header[5] == 1 && header[6] == 1
                && header[18] == 40 && header[19] == 0;
    }

    void requireUsable(Context context, boolean canPrepareSelf) throws IOException {
        if (fileName != null || this == SELF && canPrepareSelf) return;
        int message = switch (this) {
            case MISSING -> R.string.build_executable_missing;
            case SELF -> R.string.build_executable_self;
            case ENCRYPTED_SELF -> R.string.build_executable_self_encrypted;
            case UNSUPPORTED_SELF -> R.string.build_executable_self_layout;
            default -> R.string.build_executable_invalid;
        };
        throw new IOException(context.getString(message));
    }

    static Path requireElf(Context context, Path app0) throws IOException {
        VitaExecutable result = inspect(name -> {
            Path path = app0.resolve(name);
            return Files.isRegularFile(path) ? Files.newInputStream(path) : null;
        });
        result.requireUsable(context, false);
        return app0.resolve(result.fileName);
    }
}
