package dev.vitanative.library;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Consumer;

/** Runs a prepared ELF compiler command and keeps its transcript in the job workspace. */
final class PreparedCompilerProcess {
    private PreparedCompilerProcess() {}

    interface Owner {
        void awaitReady() throws IOException, InterruptedException;
        void opened(Process process);
        void registerGroup(int group) throws IOException;
        void checkCancelled() throws IOException;
        /** Terminates a failed job's group, then removes this process from cancellation state. */
        void closed(boolean successful);
    }

    // The owner serializes jobs and makes cancellation visible before permitting subprocess work.
    static int run(ProcessBuilder command, Path log, Owner owner, Consumer<String> onLocalLine)
            throws IOException, InterruptedException {
        owner.awaitReady();
        Process process = command.start();
        boolean successful = false;
        try {
            owner.opened(process);
            try (var input = new BufferedReader(new InputStreamReader(process.getInputStream(),
                    StandardCharsets.UTF_8));
                 var output = Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                         StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                BuildProcessHandshake.start(input, process.getOutputStream(), owner::registerGroup,
                        owner::checkCancelled);
                for (String line; (line = input.readLine()) != null;) {
                    output.write(line);
                    output.newLine();
                    output.flush();
                    onLocalLine.accept(line);
                }
                owner.checkCancelled();
                int status = process.waitFor();
                owner.checkCancelled();
                successful = status == 0;
                return status;
            }
        } finally {
            try {
                owner.closed(successful);
            } finally {
                if (!successful) {
                    if (process.isAlive()) process.destroyForcibly();
                    process.waitFor();
                }
            }
        }
    }
}
