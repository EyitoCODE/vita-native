package dev.vitanative.library;

/** Per-process parser for progress emitted by the prepared ELF compiler. */
final class PreparedCompilerProgress {
    enum Phase { ANALYZE, TRANSLATE, COMPILE, LINK }
    record Event(Phase phase, String label, int scale, boolean compileStarted) {}

    private int compiled;
    private int sourceCount;
    private boolean structuredCompile;
    private String workers = "";

    Event accept(String line) {
        if (line.startsWith("VN_FILE_PROGRESS ")) {
            var count = BuildFileProgress.parse(line);
            if (count == null) return null;
            return switch (count.phase()) {
                case "analyze" -> new Event(Phase.ANALYZE, count.label(), count.scale(), false);
                case "translate" -> new Event(Phase.TRANSLATE, count.label(), count.scale(), false);
                case "compile" -> {
                    structuredCompile = true;
                    yield new Event(Phase.COMPILE, withWorkers(count.label()), count.scale(), true);
                }
                default -> null;
            };
        }
        if (line.matches("Compiling [0-9]{1,7} native files")) {
            sourceCount = Integer.parseInt(line.split(" ")[1]);
            compiled = 0;
            String label = !structuredCompile && sourceCount > 0 ? "0/" + sourceCount + " files compiled" : null;
            return new Event(Phase.COMPILE, label, 0, true);
        }
        if (line.startsWith("Optimizing linked ARM64"))
            return new Event(Phase.LINK, "Optimizing ARM64 functions across files", -1, false);
        if (line.startsWith("ThinLTO "))
            return new Event(Phase.COMPILE, "Using standard compilation instead of ThinLTO", -1, false);
        if (line.startsWith("Compiler workers: ")) {
            workers = line.substring("Compiler workers: ".length());
            if (!structuredCompile) return new Event(Phase.COMPILE,
                    (sourceCount == 0 ? "" : compiled + "/" + sourceCount + " files compiled · ") + workers,
                    sourceCount == 0 ? -1 : scale(), false);
        } else if (!structuredCompile && compiled < sourceCount && line.startsWith("Compiled ")) {
            compiled++;
            return new Event(Phase.COMPILE, withWorkers(compiled + "/" + sourceCount + " files compiled"),
                    scale(), false);
        } else if (line.equals("Linking native module")) {
            return new Event(Phase.LINK, "Combining the compiled files into the Android library", -1, false);
        }
        return null;
    }

    private String withWorkers(String label) {
        return workers.isEmpty() ? label : label + " · " + workers;
    }

    private int scale() { return (int) (1000L * compiled / sourceCount); }
}
