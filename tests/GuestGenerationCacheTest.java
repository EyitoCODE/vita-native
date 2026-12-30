package dev.vitanative.library;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class GuestGenerationCacheTest {
    private static final List<String> OUTPUTS = List.of("game.c", "game.h", "game_part1.c", "rt.h",
            "game.img", "libc.img", "libfios2.img", "libgxm_es4.img", "libgpu_es4.img");
    private static final GuestGenerationCache.Checkpoint CONTINUE = () -> {};
    private static final GuestGenerationCache.Checkpoint CANCEL = () -> { throw new IOException("Cancelled"); };

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("vn-generation-test-");
        try {
            verify(work);
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.deleteIfExists(path);
            }
        }
    }

    private static void verify(Path work) throws Exception {
        Path cacheRoot = work.resolve("cache");
        var cache = new GuestGenerationCache(cacheRoot);
        Path published = cacheRoot.resolve("stock-v1.bin");
        Path pending = cacheRoot.resolve("stock-v1.pending");
        Path out = work.resolve("out");
        Path input = Files.createDirectory(work.resolve("input"));
        for (String name : OUTPUTS) FixtureFiles.write(input.resolve(name), "fixture bytes for " + name);
        FixtureFiles.write(input.resolve(".recompile_inputs"), "generator-internal");
        Path eboot = FixtureFiles.write(work.resolve("eboot"), "abc");
        Path runner = FixtureFiles.write(work.resolve("runner"), "runner v1");
        Path firmware = Files.createDirectory(work.resolve("firmware"));
        for (String name : List.of("libc", "libfios2", "libgxm_es4", "libgpu_es4"))
            FixtureFiles.write(firmware.resolve(name + ".suprx.elf"), name);
        byte[] kit = new byte[32];
        String expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        byte[] key = GuestGenerationCache.key("TEST", expected, "build", kit, runner, eboot, firmware, CONTINUE);
        check(key != null, "matching executable and toolkit");
        check(!cache.restore(key, out, CONTINUE), "no entry");
        check(cache.store(key, input, CONTINUE), "publish");
        byte[] original = Files.readAllBytes(published);
        check(cache.restore(key, out, CONTINUE), "restore");
        for (String name : OUTPUTS) check(FixtureFiles.same(out.resolve(name), input.resolve(name)), name);
        check(!Files.exists(out.resolve(".recompile_inputs")), "generator stamp excluded");
        check(!cache.restore(key, out, CONTINUE), "pre-existing sources are not replaced");

        Path miss = work.resolve("miss");
        FixtureFiles.write(firmware.resolve("libgpu_es4.suprx.elf"), "changed");
        byte[] changed = GuestGenerationCache.key("TEST", expected, "build", kit, runner, eboot, firmware, CONTINUE);
        check(!Arrays.equals(key, changed) && !cache.restore(changed, miss, CONTINUE), "firmware change");
        kit[0] = 1;
        byte[] changedKit = GuestGenerationCache.key("TEST", expected, "build", kit, runner, eboot, firmware, CONTINUE);
        check(!Arrays.equals(changed, changedKit), "toolkit change");
        FixtureFiles.write(runner, "runner v2");
        byte[] changedRunner = GuestGenerationCache.key("TEST", expected, "build", kit, runner, eboot, firmware, CONTINUE);
        check(!Arrays.equals(changedKit, changedRunner), "runner change");
        byte[] changedOs = GuestGenerationCache.key("TEST", expected, "other OS", kit, runner, eboot, firmware, CONTINUE);
        check(!Arrays.equals(changedRunner, changedOs), "OS change");
        FixtureFiles.write(eboot, "abd");
        check(GuestGenerationCache.key("TEST", expected, "build", kit, runner, eboot, firmware, CONTINUE) == null,
                "wrong executable");

        Files.write(published, Arrays.copyOf(original, original.length - 1));
        check(!cache.restore(key, miss, CONTINUE), "truncated cache");
        byte[] corrupt = original.clone();
        corrupt[corrupt.length - 35] ^= 1;
        Files.write(published, corrupt);
        check(!cache.restore(key, miss, CONTINUE), "damaged cache");
        byte[] withTrail = Arrays.copyOf(original, original.length + 1);
        Files.write(published, withTrail);
        check(!cache.restore(key, miss, CONTINUE), "trailing data");
        Files.write(published, original);
        check(!cache.restore(key, miss, CANCEL), "cancel during restore");
        try (var files = Files.newDirectoryStream(work, "recomp-restore-*")) {
            check(!files.iterator().hasNext(), "cancel cleans staging");
        }
        check(!Files.exists(miss), "failed restores never publish a directory");
        check(!cache.store(key, input, CANCEL), "cancel during store");
        check(!Files.exists(pending) && Arrays.equals(original, Files.readAllBytes(published)),
                "old entry survives failed store");
        FixtureFiles.write(pending, "incomplete");
        check(cache.restore(key, work.resolve("after-crash"), CONTINUE) && !Files.exists(pending),
                "unpublished temporary file is ignored and cleaned");
        try (var oversize = new RandomAccessFile(input.resolve("game_part2.c").toFile(), "rw")) {
            oversize.setLength(128L * 1024 * 1024 + 1);
        }
        check(!cache.store(key, input, CONTINUE) && !Files.exists(pending), "bounded archive");
        Files.delete(input.resolve("game_part2.c"));
        Files.delete(input.resolve("game.h"));
        check(!cache.store(key, input, CONTINUE), "required output missing");
    }
}
