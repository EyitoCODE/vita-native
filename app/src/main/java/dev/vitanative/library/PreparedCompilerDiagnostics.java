package dev.vitanative.library;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Only known compiler messages and bounded technical identifiers leave private
 * scratch. Never persist raw subprocess output, user paths, commands or input data. */
final class PreparedCompilerDiagnostics {
    private static final int MAX_EVENTS = 8;
    private static final List<String> KNOWN = List.of(
            "This generator only accepts self-contained inputs without external imports.",
            "The analyzer did not find a supported main entry.",
            "The analyzer returned an unresolved non-import function entry.",
            "Invalid declared Vita import stub.",
            "Invalid declared Vita variable import.",
            "Invalid Vita imported-variable image range.",
            "Too many imported variables for the runtime.",
            "Too many declared Vita function imports.",
            "Conflicting declared Vita imports.",
            "Unreviewed Vita NID name database.",
            "ELF load segments exceed the generator limits.",
            "ELF contains an invalid load segment.",
            "ELF module information is outside its program header.",
            "ELF module information is outside its initialized segment.",
            "Expected an already-unprotected 32-bit little-endian ARM ELF.",
            "Unsupported Vita ELF program header.",
            "Combined prepared inputs exceed the generator limit.",
            "Combined analyzed image segments exceed the generator limit.",
            "The analyzer returned an invalid block range.",
            "The recompiler did not confirm zero unsupported instructions",
            "The generator did not create its expected complete source bundle.",
            "The generated launch descriptor does not match the selected inputs.",
            "The compiler did not produce an AArch64 shared library.",
            "The prepared generator differs from the reviewed source.",
            "Unexpected files in the prepared build output.",
            "Invalid prepared input identity or compiler limits.",
            "Invalid input digest, title, version, or part count.",
            "The ELF differs from the selected input digest",
            "Overlapping generated image ranges",
            "No space left on device",
            "out of memory",
            "undefined symbol",
            "use of undeclared identifier",
            "invalid operand");
    private static final List<String> TOOLS = List.of(
            "generate_prepared_guest.py", "build_prepared_guest.py",
            "compile_guest.py", "analyze.py", "recomp.py", "imports.py", "mkimage.py", "subprocess.py");
    private static final Set<String> EXCEPTIONS = Set.of("ValueError", "KeyError", "TypeError",
            "RuntimeError", "AssertionError", "IndexError", "AttributeError", "NameError",
            "OverflowError", "MemoryError", "OSError", "FileNotFoundError", "PermissionError",
            "ImportError", "ModuleNotFoundError", "CalledProcessError", "TimeoutExpired", "CsError");
    private static final Pattern FRAME = Pattern.compile("File \"([^\"]+)\", line ([0-9]{1,6})(?:, in .*)?");
    private static final Pattern EXCEPTION = Pattern.compile("^(?:[A-Za-z0-9_.]{1,80}\\.)?([A-Za-z][A-Za-z0-9]{0,45})(?::|$)");
    private static final Pattern EXIT = Pattern.compile("returned non-zero exit status ([0-9]{1,3})");
    private static final Pattern SUMMARY = Pattern.compile("^([0-9]{1,8}) functions, ([0-9]{1,8}) imports, ([0-9]{1,9}) instructions, ([0-9]{1,8}) unsupported(?: -> .*)?$");
    private static final Pattern RELOCATION = Pattern.compile("relocation format ([0-9]{1,9}) not handled");
    private static final Pattern IMPORT_SIZE = Pattern.compile("import entry of size (0x[0-9A-Fa-f]{1,8}) at (0x[0-9A-Fa-f]{1,8})");
    private final LinkedHashSet<String> reasons = new LinkedHashSet<>();
    private final ArrayDeque<String> context = new ArrayDeque<>();

    private void reason(String message) {
        if (reasons.size() < MAX_EVENTS) reasons.add(message);
    }
    private void detail(String message) {
        if (context.contains(message)) return;
        if (context.size() == MAX_EVENTS) context.removeFirst();
        context.addLast(message);
    }

    void accept(String raw) {
        if (raw == null || raw.length() > 16384) return;
        String line = raw.strip();
        for (String message : KNOWN) {
            if (line.contains(message)) reason(message);
        }
        var frame = FRAME.matcher(line);
        if (frame.matches()) {
            String path = frame.group(1).replace('\\', '/');
            String leaf = path.substring(path.lastIndexOf('/') + 1);
            if (TOOLS.contains(leaf)) detail("Frame: " + leaf + ":" + frame.group(2));
        }
        var ex = EXCEPTION.matcher(line);
        if (ex.find() && EXCEPTIONS.contains(ex.group(1))) detail("Exception: " + ex.group(1));
        var exit = EXIT.matcher(line);
        if (exit.find()) {
            // Only the reviewed tool basename and numeric exit status, not argv.
            String tool = "compiler subprocess";
            for (String name : TOOLS) if (line.contains(name)) { tool = name; break; }
            detail("Child: " + tool + " exited " + exit.group(1));
        }
        if (line.contains("timed out after")) reason("Compiler subprocess timed out.");
        var summary = SUMMARY.matcher(line);
        if (summary.matches()) detail("Analysis: " + summary.group(1) + " functions, "
                + summary.group(2) + " imports, " + summary.group(3) + " instructions, "
                + summary.group(4) + " unsupported");
        var relocation = RELOCATION.matcher(line);
        if (relocation.find()) reason("Unhandled relocation format " + relocation.group(1));
        var imp = IMPORT_SIZE.matcher(line);
        if (imp.find()) reason("Unsupported import record size " + imp.group(1) + " at ELF offset " + imp.group(2));
    }

    String report() {
        if (reasons.isEmpty() && context.isEmpty()) return "Compiler returned no recognized diagnostic.";
        var result = new StringBuilder();
        for (String reason : reasons) {
            if (result.length() > 0) result.append("\n");
            result.append(reason);
        }
        for (String line : context) {
            if (result.length() > 0) result.append("\n");
            result.append(line);
        }
        return result.toString();
    }
}
