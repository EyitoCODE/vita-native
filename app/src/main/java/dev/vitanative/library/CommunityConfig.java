package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** The portable document contains only an edition, a display name, and bounded choices. */
record CommunityConfig(String title, String version, String name, Map<String, Integer> settings) {
    static final int MAX_BYTES = 4096;
    private static final Set<String> FIELDS = Set.of("type", "schema", "title", "version", "name", "settings");
    private static final String TYPE = "vita-native-community-config";

    enum Option {
        RENDER_SCALE("render_scale", "Render scale", "1×", "2×", "3×", "4×", "5×", "6×"),
        POST_AA("post_aa", "Anti-aliasing", "Off", "FXAA"),
        SHADER_BUILD("shader_build", "Build-time shaders", "Fast build", "Balanced", "Maximum precompilation"),
        SHADER_WARMUP("shader_warmup", "Shader warm-up", "Light", "Balanced", "Aggressive"),
        PIPELINES("pipelines", "Vulkan pipeline precompilation", "On demand", "Recorded pipelines", "Recorded + predicted");

        final String key, label;
        private final String[] choices;

        Option(String key, String label, String... choices) {
            this.key = key;
            this.label = label;
            this.choices = choices;
        }

        boolean accepts(int value) { return value >= 1 && value <= choices.length; }

        String describe(int value) { return accepts(value) ? choices[value - 1] : "Unknown (" + value + ")"; }

        static Option forKey(String key) {
            for (Option option : values()) if (option.key.equals(key)) return option;
            return null;
        }
    }

    CommunityConfig {
        if (!validEdition(title, version)) throw new IllegalArgumentException("Invalid title ID or game version.");
        if (name == null || !name.matches("[\\p{L}\\p{M}\\p{N} .,_()+!'’-]{1,64}") || name.trim().isEmpty())
            throw new IllegalArgumentException("Use 1–64 letters, numbers, spaces or common punctuation for the name.");
        name = name.trim();
        if (settings == null || settings.isEmpty())
            throw new IllegalArgumentException("The config contains no settings.");
        for (var entry : settings.entrySet()) {
            Option option = Option.forKey(entry.getKey());
            Integer value = entry.getValue();
            if (option == null || value == null || !option.accepts(value))
                throw new IllegalArgumentException("The config contains an unsupported setting or value.");
        }
        settings = Map.copyOf(settings);
    }

    static boolean validEdition(String title, String version) {
        return title != null && title.matches("PCS[A-I][0-9]{5}")
                && version != null && version.matches("[0-9]{1,4}\\.[0-9]{1,2}");
    }

    boolean matches(String expectedTitle, String expectedVersion) {
        return title.equals(expectedTitle) && version.equals(expectedVersion);
    }

    static CommunityConfig read(InputStream input, String title, String version) throws IOException {
        if (input == null) throw new IOException("Could not open the config file.");
        byte[] bytes = StreamReads.read(input, MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new IOException("Config files can be up to 4 KB.");
        final Object parsed;
        try {
            parsed = PatchJson.parse(bytes);
        } catch (IOException malformed) {
            throw new IOException("Choose a valid Vita Native community config JSON file.", malformed);
        }
        if (!(parsed instanceof Map<?, ?> doc) || !doc.keySet().equals(FIELDS)
                || !TYPE.equals(doc.get("type")) || !Integer.valueOf(1).equals(doc.get("schema"))
                || !(doc.get("title") instanceof String id) || !(doc.get("version") instanceof String revision)
                || !(doc.get("name") instanceof String name) || !(doc.get("settings") instanceof Map<?, ?> values))
            throw new IOException("Unsupported Vita Native community config format.");
        if (!id.equals(title) || !revision.equals(version))
            throw new IOException("This config belongs to a different title or game version.");
        var settings = new LinkedHashMap<String, Integer>();
        for (var entry : values.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof Integer value))
                throw new IOException("Config settings must use integer choices.");
            settings.put(key, value);
        }
        try {
            return new CommunityConfig(id, revision, name, settings);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid.getMessage(), invalid);
        }
    }

    String encode() {
        var choices = new StringJoiner(",\n", "{\n", "\n  }");
        for (Option option : Option.values()) {
            Integer value = settings.get(option.key);
            if (value != null) choices.add("    \"" + option.key + "\": " + value);
        }
        // Edition and name validation excludes quotes, backslashes and control characters.
        return "{\n  \"type\": \"" + TYPE + "\",\n  \"schema\": 1,\n  \"title\": \"" + title
                + "\",\n  \"version\": \"" + version + "\",\n  \"name\": \"" + name
                + "\",\n  \"settings\": " + choices + "\n}\n";
    }
}
