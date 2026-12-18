"""Connect the app's runtime setting schema to native game startup."""
import argparse
from pathlib import Path
import shutil

JAVA = r'''
    private void applyVitaNativeOptions() throws Exception {
        Bundle launch = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (launch == null) return;
        String supplied = launch.getString("runtime_settings", "{}");
        if (supplied.length() > 32768) throw new IllegalArgumentException("Settings too large");
        org.json.JSONObject choices = new org.json.JSONObject(supplied);
        org.json.JSONArray definitions;
        org.json.JSONObject shared;
        try (InputStream input = getAssets().open("nativ/runtime-options.json")) {
            org.json.JSONObject schema = new org.json.JSONObject(read(input));
            definitions = schema.getJSONArray("options");
            shared = schema.getJSONObject("choices");
        }
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < definitions.length(); i++) {
            org.json.JSONObject option = definitions.getJSONObject(i);
            String key = option.getString("key");
            if (!choices.has(key)) continue;
            String value = choices.getString(key);
            boolean valid = false;
            org.json.JSONArray values = option.optJSONArray("values");
            if (option.has("choices")) values = shared.getJSONObject(option.getString("choices")).getJSONArray("values");
            if (values != null) {
                for (int j = 0; j < values.length(); j++) if (value.equals(values.getString(j))) valid = true;
            } else {
                double number = Double.parseDouble(value);
                valid = Double.isFinite(number) && number >= option.getDouble("min") && number <= option.getDouble("max");
                if (option.optDouble("step") == 1 && number != Math.rint(number)) valid = false;
                if (valid && option.optDouble("step") == 1) value = Long.toString(Math.round(number));
            }
            if (!valid) continue;
            String feature = option.optString("requires");
            if (!feature.isEmpty()) {
                String capabilities = getPackageManager().getActivityInfo(
                        new android.content.ComponentName(this, SetupActivity.class),
                        android.content.pm.PackageManager.GET_META_DATA).metaData.getString("dev.vitanative.features", "");
                if (!java.util.Arrays.asList(capabilities.split(",")).contains(feature)) continue;
            }
            String environment = option.optString("environment");
            if (!environment.isEmpty()) Os.unsetenv(environment);
            lines.append(key).append('=').append(value).append('\n');
            Log.i(TAG, "Vita Native option: " + key + "=" + value);
        }
        Os.setenv("VITA_NATIVE_SETTINGS", lines.toString(), true);
    }
'''

C_APPLY = r'''
    /* Startup overrides from the validated Vita Native schema. Clean entries stay
     * in memory until the player explicitly edits them in the runtime menu. */
    const char *launch = getenv("VITA_NATIVE_SETTINGS");
    if (launch && strlen(launch) <= 32768) {
        char *copy = strdup(launch);
        if (copy) {
            char *state = NULL;
            for (char *line = strtok_r(copy, "\n", &state); line; line = strtok_r(NULL, "\n", &state)) {
                char *eq = strchr(line, '=');
                if (!eq) continue;
                *eq = 0;
                /* An explicit choice saved in the native game menu belongs to
                 * this profile/title. The launcher seeds any remaining options. */
                if (strlen(line) < 32 && strlen(eq + 1) < 96 &&
                        (!getenv("VITA_NATIVE_PROJECT_MENU") || find(line, GAME) < 0))
                    put(line, eq + 1, GAME, 0);
            }
            free(copy);
        }
    }
'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exporter", type=Path)
    root = parser.parse_args().exporter
    android = root / "runtime/platform/android"
    schema = Path(__file__).resolve().parents[1] / "app/src/main/assets/runtime-options.json"
    # Package the same schema for the launcher and the receiving native activity.
    shutil.copyfile(schema, android / "runtime-options.json")
    activity = android / "NativActivity.java"
    text = activity.read_text()
    if "private void applyVitaNativeOptions()" in text:
        start = text.index("    private void applyVitaNativeOptions()")
        end = text.index("    private void prepareDriver()", start)
        text = text[:start] + JAVA + "\n" + text[end:]
    if "private void applyVitaNativeOptions()" not in text:
        text = text.replace("        prepareDriver();",
                            '        try { applyVitaNativeOptions(); } catch (Exception e) { Log.w(TAG, "Vita Native options unavailable", e); }\n        prepareDriver();')
        text = text.replace("    private void prepareDriver() {", JAVA + "\n    private void prepareDriver() {")
    text = text.replace('"RECOMP_RENDER_SCALE", "1", "2", "3");',
                        '"RECOMP_RENDER_SCALE", "1", "2", "3", "4", "5", "6");')
    text = text.replace('"RECOMP_OSD", "0", "1");', '"RECOMP_OSD", "0", "1", "2");')
    activity.write_text(text)
    setup = android / "SetupActivity.java"
    text = setup.read_text()
    if 'options.putString("runtime_settings"' not in text:
        text = text.replace('                game.putExtra("dev.vitanative.graphics.v1", options);',
                            '                options.putString("runtime_settings", graphics.getString("runtime_settings", "{}"));\n'
                            '                game.putExtra("dev.vitanative.graphics.v1", options);')
    setup.write_text(text)
    settings = root / "runtime/core/settings.c"
    text = settings.read_text()
    if 'getenv("VITA_NATIVE_SETTINGS")' not in text:
        needle = 'read_file(file[GAME], load_into, (void *)(intptr_t)GAME);'
        if text.count(needle) != 1:
            raise ValueError("Unsupported native settings loader")
        text = text.replace(needle, needle + "\n" + C_APPLY)
    settings.write_text(text)
    pipeline = root / "pipeline/apk.py"
    text = pipeline.read_text()
    if 'dev.vitanative.settings.v3' not in text:
        needle = '            <meta-data android:name="dev.vitanative.runtime.v2" android:value="true" />'
        text = text.replace(needle, needle + '\n            <meta-data android:name="dev.vitanative.settings.v3" android:value="true" />')
    if 'vita_native_features =' in text:
        begin = text.index('            vita_native_features =')
        end = text.index('            f.write(vita_manifest.replace(vita_marker, vita_marker + vita_capabilities))', begin)
        end += len('            f.write(vita_manifest.replace(vita_marker, vita_marker + vita_capabilities))')
        text = text[:begin] + '            f.write(manifest_text(package, label, version_code, version_name))' + text[end:]
    if 'vita_native_features =' not in text:
        needle = '            f.write(manifest_text(package, label, version_code, version_name))'
        replacement = '''            vita_native_features = ["frame_rate", "frame_rate_30", "frame_rate_60"]
            for vita_src, vita_name in assets:
                if vita_name != "launch.txt": continue
                with open(vita_src, encoding="utf-8") as vita_file:
                    vita_launch = vita_file.read()
                for vita_line in vita_launch.splitlines():
                    if vita_line.startswith("env RECOMP_GAME_OPTIONS="):
                        vita_native_features.extend(vita_line.split("=", 1)[1].split(","))
                    if vita_line.startswith("env RECOMP_ASPECT_HOOK=1"): vita_native_features.append("aspect")
                    if vita_line.startswith("env RECOMP_FRAME_RATES="):
                        vita_native_features = [x for x in vita_native_features if not x.startswith("frame_rate_")]
                        vita_native_features.append("frame_rate_30")
                        vita_native_features.extend("frame_rate_" + x for x in vita_line.split("=", 1)[1].replace(" ", ",").split(",") if x in ("30", "60", "120"))
                    if vita_line.startswith("env RECOMP_SSAO="): vita_native_features.append("ssao")
                    if vita_line.startswith("env RECOMP_FSR_SUPPORTED="): vita_native_features.append("fsr")
            vita_manifest = manifest_text(package, label, version_code, version_name)
            vita_marker = '<meta-data android:name="dev.vitanative.settings.v3" android:value="true" />'
            vita_capabilities = '<meta-data android:name="dev.vitanative.features" android:value="' + escape(",".join(vita_native_features)) + '" />'
            f.write(vita_manifest.replace(vita_marker, vita_marker + vita_capabilities))'''
        if text.count(needle) != 1:
            raise ValueError("Unsupported APK manifest writer")
        text = text.replace(needle, replacement)
        # The runtime's asset reader also needs the same validation schema.
        needle = '        run([t["aapt2"], "compile",'
        if 'shutil.copyfile(os.path.join(platform_src, "runtime-options.json")' not in text:
            text = text.replace(needle, '        shutil.copyfile(os.path.join(platform_src, "runtime-options.json"), os.path.join(w, "assets", "nativ", "runtime-options.json"))\n' + needle)
    pipeline.write_text(text)
    print("Connected the Vita Native runtime option schema.")


if __name__ == "__main__":
    main()
