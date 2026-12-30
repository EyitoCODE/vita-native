package dev.vitanative.library;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Offline, source-controlled help. Search never sends queries or reads user files. */
final class HelpCatalog {
    record Article(String id, String group, String title, String keywords, String summary, String answer) {}
    private HelpCatalog() {}

    static List<Article> articles(boolean preparedOnly, boolean rawPup, boolean packages) {
        String firmware = rawPup
                ? "In Firmware setup, select your official PS Vita 3.74 PUP or choose the explicit download. The app verifies the pinned file before extraction. A compatible firmware ZIP can also be reviewed."
                : "This package does not report a raw PUP extractor. A supported verified 3.74 firmware ZIP or compatible linked Vita3K modules may be required for classic inputs. Prepared-only builds can work without firmware where the input is compatible. Downloading a PUP alone does not install it.";
        String build = preparedOnly
                ? "Tap + or a buildable title, then choose Build compatible game. Review the exact title ID and revision. Supply your already-unprotected ARM ELF executable with optional modules, or a compatible decrypted game folder or ZIP. A catalog entry or encrypted executable is not enough. Keep internal space available for the compiler and wait for the queue to finish."
                : "Tap + or a buildable title. Review the exact game edition and build checklist. Choose a compatible decrypted folder or ZIP containing sce_sys and eboot.bin, or an already-unprotected ELF for the prepared builder."
                        + (packages ? " Compatible classic PKGs may be reviewed with the matching license when requested." : " This package does not report classic license support.")
                        + " Review firmware and space requirements, then confirm the build.";
        return List.of(
            new Article("setup", "Getting started", "First-time setup", "quick advanced setup link folders vita3k vita3k plus new install",
                "Choose a setup route and link only the folders you need.",
                "Quick Setup takes you straight to storage. Advanced Setup lets you choose manual folders or link Vita3K/Vita3K Plus, review game titles and select compatible data categories. Imports are optional; linked emulator data remains read-only. Choose an active local profile. Return to Settings > App > Startup > Edit setup whenever needed."),
            new Article("requirements", "Getting started", "Device requirements", "android arm64 cpu ram gpu vulkan mali adreno snapdragon pc",
                "Check whether your Android device and runtime are suitable.",
                "Start with ARM64 Android 13 or newer and Vulkan 1.1 or later. Android 11/12, some GPU drivers and individual game editions require further compatibility verification. Keep internal space for compilation and active saves. Settings > Advanced > Diagnostics shows advertised hardware and readiness; it is not a gameplay test."),
            new Article("storage", "Getting started", "Internal storage and SD cards", "sd card external storage all files permission folder picker disk free space backup",
                "Choose a writable location without moving active saves by mistake.",
                "Use private internal storage or a dedicated Vita Native folder. The optional direct-file access permission permits supported extracted game data and DLC on a device drive. Active saves and compiled code still need private space. Folder links are not copies. Do not remove an active drive during a build or game. Advanced > Diagnostics > Storage diagnostics checks local grants and connection state."),
            new Article("firmware", "Getting started", "Prepare firmware", "pup zip sony 3.74 modules missing firmware extractor libc",
                "Learn which firmware formats this installed package supports.", firmware),
            new Article("build", "Building games", "Build your first game", "compile recompile build native elf self pkg zip decrypted title id revision",
                "Review compatible inputs and start an on-device build.", build),
            new Article("queue", "Building games", "Build queue and Build All", "pause resume cancel queued charger schedule build stage compiler",
                "Review multiple builds and follow their progress.",
                "Open Build Queue for progress, estimated time, waiting jobs and the latest result. Minimise it to keep browsing. After a failure, expand the local log, copy the error or choose Retry to review the input. After an interruption, review the previous queue. Valid compiler objects can be reused. Builds run in sequence and can wait for a scheduled start window. Charging is recommended because compilation can heat the device. Choose Pause, Resume or Cancel from the queue when available. Hosted gameplay pauses work at checkpoints unless you enable Continue builds during gameplay. Keep selected drives connected."),
            new Article("play", "Playing and graphics", "Play and open Quick Settings", "controls game settings menu back swipe pause resume controller exit",
                "Launch ready games and change compatible runtime settings.",
                "Tap a ready game to play. Long-press its cover for game settings. Compatible hosted runtimes expose the configured quick-menu gesture or button, including Android Back when enabled. Review the menu and use Save or Discard for pending changes. Restart-required settings apply at the next launch. Optional controls need the corresponding native runtime."),
            new Article("graphics", "Playing and graphics", "Graphics resolution and performance", "fps frame pacing frame generation dynamic resolution antialias aa fxaa fsr upscale sharpen shader cache lag stutter",
                "Start from stock timing; tune one setting at a time.",
                "Use the system driver and original resolution/timing first. Try a lower render scale if GPU-limited. Use a supported frame cap only when the game and runtime report it; a higher FPS counter or generated frames do not change guest timing by themselves. Extra AA, scaling, frame-generation and live controls depend on capability markers. Change one setting and compare the same scene."),
            new Article("drivers", "Playing and graphics", "GPU drivers and launch failures", "adreno turnip mali vulkan black screen crash driver system custom",
                "Recover from a custom driver that does not work for your device.",
                "Return to Graphics > Driver and select the system driver. A custom driver package needs a compatible GPU family and verified loader. A ZIP label alone does not prove the driver is safe or loaded. Try stock settings, disable optional frame generation and patches, then compare. Advanced > Diagnostics reports the requested driver and device-advertised Vulkan information."),
            new Article("input", "Playing and graphics", "Controller, touch and audio", "dualsense xbox gamepad mapping buttons stick motion gyro haptics bluetooth keyboard mouse volume sound latency",
                "Set the input layout and sound options for compatible runtime builds.",
                "Pair a controller in Android first. Use Controls to review mappings, layouts, sticks, touch, motion and assigned hotkeys. Unassigned host actions do nothing. Compatible runtime controls can choose audio gain and output; missing hardware or native capability may limit options. A controller preview only reports input Android actually exposes."),
            new Article("saves", "Saves and profiles", "Back up and restore saves", "save backup automatic latest export zip import restore recover corruption",
                "Keep a verified manual copy before changing a save.",
                "Quit the game and open its Saves page from the library. Back up saves to create a local restore point, then export a ZIP to a selected folder. Import a matching title ZIP or folder and review conflict choices. A replacement requires a verified safety copy where possible; damaged originals are retained for reviewed recovery. Automatic backups are separate from manual backups."),
            new Article("profiles", "Saves and profiles", "Profiles, Vita3K imports and trophies", "local profile users migration trophy platinum save state vita3k transfer",
                "Copy compatible data into the selected profile without live sync.",
                "Open Settings > Users or Edit setup to choose the Vita3K source user and data categories. Preview compatible saves, trophy sets and settings before importing. Vita3K files are not changed, and imports are not live sync. Trophy definitions must match. Save states remain research-only; emulator save states cannot be imported as native saves. Verify your active profile before transferring progress."),
            new Article("missing", "Troubleshooting", "Game missing from the library", "game missing cover empty unavailable folder reconnect permission filter",
                "Check the library filter, folder grant and exact edition.",
                "Clear restrictive library filters, check the selected profile and refresh. A disconnected folder or provider still loading is not an empty library. Relink the same folder if necessary; no move or deletion is needed. Missing artwork is separate from missing game files."),
            new Article("build-failure", "Troubleshooting", "Build failed or stopped", "compile error failed compiler insufficient storage firmware unsupported instruction missing call",
                "Use the stage and error message to identify what failed.",
                "Open Build Queue or the build screen and read the failure stage. Check the exact title/revision, supported input format, firmware requirements and free internal space. Reconnect storage if unavailable. Do not delete a playable build or save in an attempt to retry. If the inputs are supported, record the exact error and use Advanced > Diagnostics for a redacted report."),
            new Article("launch-failure", "Troubleshooting", "Game will not launch or runs poorly", "black screen crash freeze lag stutter slow launch audio gpu memory",
                "Return to a known baseline before reporting a launch issue.",
                "Confirm that the build is ready and the selected drive is mounted. Try the system driver and original graphics settings, without optional patches or interpolation. A successful compile does not guarantee gameplay. Open Advanced > Diagnostics > Recent crash report for redacted local evidence before sharing. Do not assume a crash is caused by a driver unless the report supports it."),
            new Article("faq-emulator", "Frequently asked questions", "Is this a PS Vita emulator?", "emulator vita3k native armv7 arm64 pc",
                "Understand the difference between native recompilation and emulation.",
                "Vita Native recompiles supported prepared game code for Android ARM64. It is not a general-purpose Vita emulator and does not bundle games or firmware. On-device builds require compatible inputs and a matching packaged compiler; linking a Vita3K folder does not make every title playable."),
            new Article("faq-update", "Frequently asked questions", "How do I update without losing saves?", "update apk github release install uninstall version backup",
                "Check manually and install only a signed upgrade.",
                "Export a verified save backup first. The regular installed app can check GitHub automatically while the library is idle and in the foreground. Settings > About > Updates also lets you check manually. Read the release notes, download the verified APK or open GitHub, then explicitly approve installation. Install over your existing copy rather than uninstalling. Verify existing games and saves afterwards."),
            new Article("faq-patch", "Frequently asked questions", "Why is patched progress different?", "patch mod dlc update separate stock saves original",
                "Check the launch type, title, revision and profile.",
                "Patched Play can keep a separate build and saves from stock Play. Check the active profile, exact edition and selected launch type before restoring data. Review an update or patch plan before building; do not assume every regional edition supports the same patch."),
            new Article("faq-report", "Frequently asked questions", "What should I include in a bug report?", "help support discord github logs privacy report diagnostic",
                "Share the smallest useful redacted report, not game files.",
                "Record the app version/build, Android/device model, title ID/revision, failed stage and reproduction steps. Advanced > Diagnostics provides local preview, copy and export. Review any device details or game IDs first. Never attach games, firmware, credentials, keys, licenses or saves. Open GitHub Issues or Discord only when you choose to seek help.")
        );
    }

    static String normalize(String input) {
        if (input == null) return "";
        return Normalizer.normalize(input, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    static List<Article> search(List<Article> all, String query) {
        String normalized = normalize(query == null ? "" : query.substring(0, Math.min(128, query.length())));
        if (normalized.isEmpty()) return List.copyOf(all);
        String[] terms = normalized.split(" +");
        record Match(Article article, int score) {}
        var matches = new ArrayList<Match>();
        for (Article article : all) {
            String title = normalize(article.title());
            String keys = normalize(article.group() + " " + article.keywords());
            String details = normalize(article.summary() + " " + article.answer());
            int score = 0;
            boolean found = true;
            for (String term : terms) {
                if (title.contains(term)) score += 8;
                else if (keys.contains(term)) score += 4;
                else if (details.contains(term)) score++;
                else { found = false; break; }
            }
            if (found) matches.add(new Match(article, score + (title.contains(normalized) ? 12 : 0)));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed());
        return matches.stream().map(Match::article).collect(StreamLists.immutable());
    }
}
