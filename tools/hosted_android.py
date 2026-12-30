"""Stage the shared Android runtime, title metadata, and hosted activities."""

from pathlib import Path, PurePosixPath
import hashlib
import mmap
import re
import shutil
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET


NS = '{http://schemas.android.com/apk/res/android}'
SETUP = 'org.projectnativ.app.SetupActivity'
GAME = 'org.projectnativ.app.NativActivity'
JAVA = ('SetupActivity.java', 'NativActivity.java', 'DriverStore.java', 'DriverPackage.java',
        'DiagnosticsExport.java')
LIBS = ('libSDL3.so', 'libmain.so', 'libnativ_vulkan.so', 'libmain_hook.so', 'libhook_impl.so')
BUILDER_MARKERS = ('firmware-pup.txt', 'game-license.txt', 'experimental-builder.txt')


REFERENCE_EXPORTER = "93bf3631a779ec239e2b83d6b92bc3b54a9053b6"
SDL_VERSION = "3.4.16"
SDL_JAVA_PREFIX = f"SDL3-{SDL_VERSION}/android-project/app/src/main/java/org/libsdl/app/"


class RewriteTrace:
    def __init__(self):
        self.steps = {}
        self.source_file = ""

    def expect(self, name, matches, count=1):
        if matches != count:
            wanted = "one anchor" if count == 1 else f"{count} anchors"
            raise ValueError(f"Android runtime rewrite '{name}' in {self.source_file}: "
                             f"expected {wanted}, found {matches}. Compare with the documented exporter/SDL sources.")
        if name in self.steps:
            raise ValueError(f"Duplicate Android runtime rewrite name: {name}")
        self.steps[name] = {"file": self.source_file, "matches": matches}

    def replace(self, name, source, old, new, count=1):
        self.expect(name, source.count(old), count)
        return source.replace(old, new, count)

    def position(self, name, source, anchor, start=0, end=None):
        limit = len(source) if end is None else end
        self.expect(name, source.count(anchor, start, limit))
        return source.index(anchor, start, limit)


def replace(source, old, new):
    """Replace a single legacy native-runtime anchor, failing closed on drift."""
    if source.count(old) != 1:
        raise ValueError(f"Unsupported Android exporter source: {old.strip()}")
    return source.replace(old, new, 1)


def text_fingerprint(path):
    # Normalize line endings so the same source has the same identity on Windows and Linux.
    return hashlib.sha256(path.read_text(encoding="utf-8").encode("utf-8")).hexdigest()


def exporter_revision(exporter):
    try:
        git = subprocess.run(["git", "-C", str(exporter), "rev-parse", "--show-toplevel", "HEAD"],
                             check=True, capture_output=True, text=True, encoding="utf-8", timeout=10)
        top, revision = git.stdout.splitlines()
        if Path(top).resolve() == exporter.resolve() and re.fullmatch("[0-9a-f]{40}", revision):
            return revision
    except (OSError, ValueError, subprocess.SubprocessError):
        pass
    return None


def profile_module(info, *, release_unsigned=False):
    title = info['title_id']
    # The production stock profile's module is an on-device filename contract.
    # Test profiles and experimental per-title builds can still use a title-ID name.
    expected = 'libvitanative_muramasa.so' if release_unsigned and title == 'PCSE00240' else None
    module = info.get('module', expected or f'libvitanative_{title.lower()}.so')
    if expected and module != expected:
        raise ValueError(f'Production hosted profile {title} must keep module {expected} for in-place upgrades; '
                         f'the supplied profile uses {module}.')
    return module


def stage_builder(staging, runtime, toolkit, profile, *, release_unsigned=False):
    """Assemble a shared runtime and tool bundle without copying any compiled game module."""
    import json
    info = json.loads((profile / 'title.json').read_text(encoding='utf-8'))
    title = info['title_id']
    label = info['label']
    module = profile_module(info, release_unsigned=release_unsigned)
    features = info['features']
    if (not re.fullmatch(r'PCS[A-I][0-9]{5}', title)
            or not re.fullmatch(r'libvitanative_[a-z0-9_]+\.so', module)
            or not label.strip() or not re.fullmatch(r'[\w,]+', features)):
        raise ValueError('Invalid hosted title profile')
    assets = staging / 'host-assets'
    nativ = assets / 'nativ'
    nativ.mkdir(parents=True)
    data = (profile / 'data.txt').read_text(encoding='utf-8')
    if (not re.search(r'^id\s+[a-f0-9]{32}$', data, re.M)
            or not re.search(r'^bytes\s+[1-9][0-9]*$', data, re.M)
            or not re.search(r'^eboot_sha256\s+[a-f0-9]{64}$', data, re.M)
            or re.search(r'^module\s', data, re.M)):
        raise ValueError('Hosted data.txt needs id, bytes and eboot_sha256')
    data = data.rstrip() + f'\nmodule {module}\n'
    (nativ / 'data.txt').write_text(data, encoding='utf-8')
    (nativ / f'{title}.txt').write_text(data, encoding='utf-8')
    for name in ('launch.txt', 'stamp.txt'):
        shutil.copyfile(profile / name, nativ / name)
    if (runtime / 'licenses').is_dir():
        shutil.copytree(runtime / 'licenses', assets / 'licenses')
    native = staging / 'arm64'
    native.mkdir()
    for name in LIBS:
        shutil.copyfile(runtime / name, native / name)
    if (runtime / 'liblsfg-android.so').is_file():
        shutil.copyfile(runtime / 'liblsfg-android.so', native / 'liblsfg-android.so')
        with (native / 'liblsfg-android.so').open('rb') as stream:
            with mmap.mmap(stream.fileno(), 0, access=mmap.ACCESS_READ) as image:
                if image.find(b'Java_com_lsfg_android_session_NativeBridge_initZero') >= 0:
                    (nativ / 'zerofg.txt').write_text('1\n', encoding='ascii')
                if all(image.find(symbol) >= 0 for symbol in (
                        b'Java_com_lsfg_android_session_NativeBridge_setOutputFpsLimit',
                        b'Java_com_lsfg_android_session_NativeBridge_getGeneratedPostedFrameCount')):
                    (nativ / 'fg-output-cap-v1.txt').write_text('VITANATIVE_FG_OUTPUT_CAP_V1\n', encoding='ascii')
    with (native / "libmain.so").open("rb") as stream:
        with mmap.mmap(stream.fileno(), 0, access=mmap.ACCESS_READ) as runtime_image:
            if runtime_image.find(b"VITA_NATIVE_FPS_CONTROL") >= 0:
                (nativ / "fps-control.txt").write_text("1\n", encoding="ascii")
            if runtime_image.find(b"VITA_NATIVE_TOUCH_INPUT_V1") >= 0:
                (nativ / "touch-input.txt").write_text("1\n", encoding="ascii")
    for name in ('libvita_python.so', 'libvita_zig.so'):
        shutil.copyfile(toolkit / name, native / name)
    shutil.copyfile(toolkit / 'builder.zip', assets / 'builder.zip')
    for name in BUILDER_MARKERS:
        if (toolkit / name).is_file():
            shutil.copyfile(toolkit / name, assets / name)
    return assets, native, features, title, label, module


def stage_java(exporter, sdl, staging, *, title, module, split=False, audit=None):
    # Integrate a temporary copy. The source checkout and the standalone export stay usable.
    source = staging / 'exporter'
    android = source / 'runtime/platform/android'
    android.mkdir(parents=True)
    trace = RewriteTrace()
    inputs = {}
    relative_files = [f"runtime/platform/android/{name}" for name in JAVA]
    relative_files += ["pipeline/apk.py", "runtime/core/settings.c", "runtime/ui/ui_theme.h"]
    for relative in relative_files:
        target = source / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        try:
            shutil.copyfile(exporter / relative, target)
            if audit is not None:
                inputs[relative] = text_fingerprint(target)
        except (OSError, UnicodeError) as missing:
            raise ValueError(f"Android runtime input '{relative}' could not be staged.") from missing
    try:
        subprocess.run([sys.executable, str(Path(__file__).with_name("integrate_runtime.py")), str(source),
                        "--prebuilt-runtime"], check=True)
    except subprocess.CalledProcessError as rejected:
        raise ValueError("Android runtime exporter integration failed (integrate_runtime.py); see the preceding step.") from rejected

    trace.source_file = "SetupActivity.java"
    setup = android / 'SetupActivity.java'
    java = trace.replace("setup-private-data", setup.read_text(encoding='utf-8'),
                   '        File ext = getExternalFilesDir(null);\n        fs = new File(ext != null ? ext : getFilesDir(), "fs");',
                   f'        fs = new File(getFilesDir(), "games/{title}/fs");')
    if split:
        java = trace.replace("setup-experimental-data", java, f'        fs = new File(getFilesDir(), "games/{title}/fs");', f'''        String titleId = getIntent().getStringExtra("experimental_title");
        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this, titleId)) {{
            fs = new File(getFilesDir(), "games/" + titleId + "/fs");
            setTitle(getIntent().getStringExtra("game_name"));
        }} else {{
            fs = new File(getFilesDir(), "games/{title}/fs");
        }}''')
        java = trace.replace("setup-installed-check", java, '    private boolean installed() {', '''    private boolean installed() {
        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this,
                getIntent().getStringExtra("experimental_title"))) return true;''')
        java = trace.replace("setup-launch-extras", java, '        Intent game = new Intent(this, NativActivity.class);', f'''        Intent game = new Intent(this, NativActivity.class);
        game.putExtra("experimental_title", getIntent().getStringExtra("experimental_title"));
        game.putExtra("game_name", getIntent().getStringExtra("game_name"));
        game.putExtra("hosted_title", getIntent().getStringExtra("experimental_title") == null
                ? "{title}" : getIntent().getStringExtra("experimental_title"));''')
    java = trace.replace("setup-play-entry", java, '        playButton.setOnClickListener(v -> play());', '''        playButton.setOnClickListener(v -> {
            if (getIntent().hasExtra("dev.vitanative.graphics.v1")) vitaNativeStart();
            else play();
        });''')
    java = trace.replace("setup-forward-preferences", java, '        startActivity(game);', '''        game.putExtra("vita_profile", getIntent().getStringExtra("vita_profile"));
        game.putExtra("vita_backup", getIntent().getBooleanExtra("vita_backup", false));
        game.putExtra("vita_lsfg", getIntent().getBooleanExtra("vita_lsfg", false));
        game.putExtra("vita_zerofg", getIntent().getBooleanExtra("vita_zerofg", false));
        game.putExtra("vita_cache_driver", getIntent().getStringExtra("vita_cache_driver"));
        game.putExtra("vita_driver_name", getIntent().getStringExtra("vita_driver_name"));
        game.putExtra("vita_cache_version", getIntent().getStringExtra("vita_cache_version"));
        game.putExtra("vita_warmup", getIntent().getIntExtra("vita_warmup", 2));
        game.putExtra("vita_dynamic_scale", getIntent().getIntExtra("vita_dynamic_scale", 1));
        game.putExtra("vita_cpu_hint", getIntent().getIntExtra("vita_cpu_hint", 1));
        game.putExtra("vita_zero_scale", getIntent().getIntExtra("vita_zero_scale", 1));
        for (String name : new String[] { "output_w", "output_h", "ratio_w", "ratio_h", "fsr_input",
                "fsr_sharp", "hud_mask", "protect_text", "power_guard", "rear_speed", "rear_axis", "gyro_calibrate" })
            game.putExtra("vita_" + name, getIntent().getIntExtra("vita_" + name, 0));
        game.putExtra("vita_pipelines", getIntent().getIntExtra("vita_pipelines", 2));
        game.putExtra("vita_adaptive_fg", getIntent().getBooleanExtra("vita_adaptive_fg", true));
        game.putExtra("vita_fg_multiplier", getIntent().getIntExtra("vita_fg_multiplier", 2));
        game.putExtra("vita_fg_quality", getIntent().getBooleanExtra("vita_fg_quality", false));
        game.putExtra("vita_fg_flow", getIntent().getIntExtra("vita_fg_flow", 1));
        game.putExtra("vita_fg_cuts", getIntent().getBooleanExtra("vita_fg_cuts", false));
        for (String option : new String[]{"vita_hud_position", "vita_hud_size", "vita_hud_opacity"})
            game.putExtra(option, getIntent().getIntExtra(option, option.equals("vita_hud_position") ? 1 : 2));
        Bundle graphicsRequest = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        Bundle forwarded = game.getBundleExtra("dev.vitanative.graphics.v1");
        if (graphicsRequest != null && forwarded != null) {
            forwarded.putBoolean("exact_half", graphicsRequest.getBoolean("exact_half", false));
            forwarded.putBoolean("trial60", graphicsRequest.getBoolean("trial60", false));
            game.putExtra("dev.vitanative.graphics.v1", forwarded);
        }
        startActivity(game);
        finish();''')
    java = trace.replace("setup-hosted-title-label", java,
                         "getApplicationInfo().loadLabel(getPackageManager())", "getTitle()", count=2)
    java = trace.replace("setup-picker-label", java, 'pick.setText("Choose the game\'s data file");', 'pick.setText("Choose game ZIP");')
    java = trace.replace("setup-missing-data-copy", java, r'''            text.setText(title + "\n\nThe game's files are not here yet. Copy " + info.get("file")
                    + " (made with this APK) to this device, then choose it here -- or open it with this app from your file manager.");''',
                   r'''            text.setText(title + "\n\nChoose the matching decrypted game data ZIP.");''')
    java = trace.replace("setup-import-entry", java, '            unpack(null, parseLong(info.get("bytes")));', '            unpack(null);')
    start = trace.position('setup-import-body', java, '    private void fromUri(Uri u) {')
    end = trace.position('setup-import-tail', java, '    private static void delete(File f) {', start)
    fail_start = trace.position('setup-retain-import-error', java, '    private void fail(String why) {', start, end)
    fail_end = trace.position('setup-replace-legacy-zip-import', java, '    /* the zip', fail_start, end)
    fail_method = java[fail_start:fail_end]
    java = java[:start] + '''    private void fromUri(Uri u) {
        if (busy) return;
        pick.setEnabled(false);
        bar.setProgress(0);
        bar.setVisibility(android.view.View.VISIBLE);
        text.setText("Checking and importing game files…");
        unpack(u);
    }

''' + fail_method + f'''    private void unpack(Uri uri) {{
        busy = true;
        settings.setEnabled(false);
        new Thread(() -> {{
            java.nio.file.Path staging = null;
            File stamp = new File(fs, "app0.id");
            File newStamp = new File(fs, ".app0.id.import");
            try (var session = new dev.vitanative.library.HostedSaves(getFilesDir(), "{title}").openSession()) {{
                long limit = parseLong(info.get("bytes"));
                if (limit <= 0) throw new java.io.IOException("The build is missing its game data metadata.");
                staging = dev.vitanative.library.GameDataStorage.stageApp(this, "{title}", fs.toPath());
                if (staging.toFile().getUsableSpace() < limit + (64L << 20)) {{
                    throw new java.io.IOException("The game's files need " + (limit >> 20) + " MB of free space.");
                }}
                int[] lastProgress = {{0}};
                InputStream input = uri == null ? getAssets().open("nativ-data/app0.zip")
                        : getContentResolver().openInputStream(uri);
                dev.vitanative.library.VitaDump.extract(input, staging, "{title}", info.get("id"), limit, size -> {{
                    int progress = (int) (size * 1000 / limit);
                    if (progress >= lastProgress[0] + 5) {{
                        lastProgress[0] = progress;
                        runOnUiThread(() -> bar.setProgress(progress));
                    }}
                }});
                java.nio.file.Files.write(newStamp.toPath(), (info.get("id") + "\\n").getBytes(StandardCharsets.UTF_8));
                dev.vitanative.library.GameDataStorage.installApp(this, "{title}", staging);
                moveData(newStamp, stamp);
                runOnUiThread(this::ready);
            }} catch (Exception error) {{
                Log.e(TAG, "Importing game files", error);
                fail("Could not import game files. " + error.getMessage());
            }} finally {{
                if (staging != null) delete(staging.toFile());
                delete(newStamp);
            }}
        }}, "vita-game-import").start();
    }}

    private static void moveData(File source, File destination) throws java.io.IOException {{
        java.nio.file.Files.move(source.toPath(), destination.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }}

''' + java[end:]
    setup.write_text(java, encoding='utf-8')

    trace.source_file = 'NativActivity.java'
    activity = android / 'NativActivity.java'
    java = trace.replace("game-private-data", activity.read_text(encoding='utf-8'),
                   '        File files = new File(getFilesDir(), "nativ");\n        File ext = getExternalFilesDir(null);\n'
                   '        File data = ext != null ? ext : getFilesDir();',
                   f'        File data = new File(getFilesDir(), "games/{title}");\n'
                   '        File files = new File(data, "nativ");')
    if split:
        java = trace.replace("game-experimental-load", java, f'        File data = new File(getFilesDir(), "games/{title}");', '''        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this,
                getIntent().getStringExtra("experimental_title"))) {
            File data = new File(getFilesDir(), "games/" + hostedTitle());
            File images = new File(data, "modules");
            rateVariant = dev.vitanative.library.GameFrameRates.variant(this, hostedTitle());
            String prefix = rateVariant == null ? "" : rateVariant.prefix();
            String moduleName = prefix + "libvitanative_" + hostedTitle().toLowerCase(java.util.Locale.ROOT) + ".so";
            android.system.Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);
            Os.setenv("VITANATIVE_GAME_MODULE", new File(images, moduleName).getAbsolutePath(), true);
            String label = getIntent().getStringExtra("game_name");
            if (label != null) {
                setTitle(label);
                Os.setenv("RECOMP_GAME_NAME", label, true);
            }
            readLaunch(new java.io.FileInputStream(new File(images, prefix + "launch.txt")), images, data);
            return;
        }
''' + f'        File data = new File(getFilesDir(), "games/{title}");')
        java = trace.replace("game-split-module", java, '        Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);',
                       f'''        Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);
        File moduleDir = new File(data, "modules");
        File module = new File(moduleDir, "{module}");
        boolean built = module.isFile();
        for (String image : new String[]{{"game.img", "libc.img", "libfios2.img", "libgpu_es4.img", "libgxm_es4.img"}}) {{
            built &= new File(moduleDir, image).isFile();
        }}
        if (built) Os.setenv("VITANATIVE_GAME_MODULE", module.getAbsolutePath(), true);
        else Os.unsetenv("VITANATIVE_GAME_MODULE");
        File imageDir = built ? moduleDir : files;''')
        java = trace.replace("game-image-root", java, '.replace("$FILES", files.getAbsolutePath())',
                       '.replace("$FILES", imageDir.getAbsolutePath())')
        java = trace.replace("game-launch-reader", java, '        for (String l : read(am.open("nativ/launch.txt")).split("\\n")) {', '''
        readLaunch(am.open("nativ/launch.txt"), imageDir, data);
    }

    private void readLaunch(InputStream launch, File imageDir, File data) throws Exception {
        for (String l : read(launch).split("\\n")) {''')
    java = trace.replace("game-session-lifecycle", java, '    @Override\n    protected void onDestroy() {', f'''    private java.nio.channels.FileChannel saveSession;
    private dev.vitanative.library.HostedPlaytime playtime;

    private String hostedTitle() {{
        String requested = getIntent().getStringExtra("experimental_title");
        return dev.vitanative.library.HostedBuild.canLaunchExperimental(this, requested) ? requested : "{title}";
    }}

    private void vitaRestoreImmersiveGame() {{
        if (!hasWindowFocus() || isFinishing()) return;
        android.view.WindowInsetsController bars = getWindow().getInsetsController();
        if (bars == null) return;
        bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(android.view.WindowInsets.Type.systemBars());
    }}

    @Override
    public void onWindowFocusChanged(boolean focused) {{
        super.onWindowFocusChanged(focused);
        if (focused) vitaRestoreImmersiveGame();
    }}

    @Override
    public void onResume() {{
        super.onResume();
        vitaRestoreImmersiveGame();
        if (gameHud != null) gameHud.setForeground(true);
        if (saveSession != null) {{
            if (playtime == null) playtime = new dev.vitanative.library.HostedPlaytime(this, hostedTitle());
            if (!vitaSessionHolding() && !vitaProjectMenuTracked) playtime.resume();
        }}
    }}

    @Override
    public void onPause() {{
        if (gameHud != null) gameHud.setForeground(false);
        vitaQuickResume = false;
        vitaHoldGame(true);
        if (vitaCapture != null) vitaCapture.pause();
        if (playtime != null) playtime.pause();
        super.onPause();
    }}

    @Override
    public void loadLibraries() {{
        try {{
            var saves = new dev.vitanative.library.HostedSaves(getFilesDir(), hostedTitle());
            saveSession = saves.openSession();
            dev.vitanative.library.TrophyProgress.mount(this, hostedTitle(), getIntent().getStringExtra("vita_profile"));
            dev.vitanative.library.AchievementChime.configureNative(this, getIntent().getStringExtra("vita_profile"));
            if (getIntent().getBooleanExtra("vita_backup", false)) {{
                try {{ saves.requestAutomaticBackup(); }}
                catch (java.io.IOException unavailable) {{ Log.w(TAG, "Could not queue backup", unavailable); }}
            }}
            try {{
                getSystemService(android.app.ActivityManager.class).setProcessStateSummary(
                        hostedTitle().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }} catch (RuntimeException ignored) {{ Log.w(TAG, "Exit history unavailable"); }}
        }} catch (java.io.IOException error) {{
            if (saveSession != null) try {{ saveSession.close(); }} catch (java.io.IOException ignored) {{}}
            throw new IllegalStateException(error.getMessage(), error);
        }}
        super.loadLibraries();
        vitaPrimePauseBridge();
    }}

    @Override
    protected void onDestroy() {{''')
    java = trace.replace("game-session-destroy", java, '        super.onDestroy();', '''        super.onDestroy();
        if (vitaCapture != null) vitaCapture.close();
        if (saveSession != null) {
            try { saveSession.close(); }
            catch (java.io.IOException error) { Log.w(TAG, "Could not close the save session", error); }
        }''')
    java = trace.replace("game-intent-import", java, 'import android.content.res.AssetManager;',
                   'import android.content.Intent;\nimport android.content.res.AssetManager;')
    # Standalone and hosted builds both generate NativActivity, not a subclass.
    java = trace.replace("game-pause-support", java, 'protected boolean vitaHostedPauseEnabled() { return false; }',
                   'protected boolean vitaHostedPauseEnabled() { return saveSession != null; }')
    java = trace.replace("game-pause-callback", java, 'protected void vitaPauseChanged(boolean held) {}', """protected void vitaPauseChanged(boolean held) {
        boolean paused = held || vitaProjectMenuTracked;
        if (gameHud != null) gameHud.setSessionHeld(paused);
        if (paused && vitaCapture != null) vitaCapture.pause();
        if (playtime != null) {
            if (paused) playtime.pause();
            else playtime.resume();
        }
    }""")
    java = trace.replace("game-sidebar-actions", java, '"Pause game"};',
                   '"Pause game", "Export session logs", "Export performance CSV", '
                   '"Screenshot to gallery", "Start / stop silent clip (5 min)", "Export guest frame times", '
                   '"Capture & diagnostics", "Back to game session"};')
    java = trace.replace("game-sidebar-with-pause", java, 'new int[]{0, 5, 1, 2, 3, 4}', 'new int[]{0, 5, 1, 2, 11, 4}')
    java = trace.replace("game-sidebar-without-pause", java, 'new int[]{0, 1, 2, 3, 4}', 'new int[]{0, 1, 2, 11, 4}')
    java = trace.replace("game-sidebar-diagnostics", java, 'int[] actions = vitaHostedPauseEnabled()',
                         'int[] actions = diagnostics ? (saveSession == null ? new int[]{12, 3, 8, 9} : new int[]{12, 3, 8, 9, 6, 7, 10}) : vitaHostedPauseEnabled()')
    java = trace.replace("game-export-actions", java, '                else if (action == 4) new android.app.AlertDialog.Builder(this)',
                   '                else if (action == 6) exportSessionLogs();\n'
                   '                else if (action == 7 && gameHud != null) gameHud.export(EXPORT_HUD);\n'
                   '                else if (action == 10 && gameHud != null) gameHud.exportGuestFrames(EXPORT_GUEST_FRAMES);\n'
                   '                else if (action == 8 || action == 9) captureTools().capture(action == 9);\n'
                   '                else if (action == 4) new android.app.AlertDialog.Builder(this)')
    java = java.rstrip()[:-1] + '''
    private static final int EXPORT_SESSION_LOGS = 201;
    private static final int EXPORT_HUD = 202;
    private static final int EXPORT_GUEST_FRAMES = 203;
    private dev.vitanative.library.GameCapture vitaCapture;
    private dev.vitanative.library.GameCapture captureTools() {
        if (vitaCapture == null) vitaCapture = new dev.vitanative.library.GameCapture(this);
        return vitaCapture;
    }

    private void exportSessionLogs() {
        File data = new File(getFilesDir(), "games/" + hostedTitle());
        if (!DiagnosticsExport.hasLogs(data)) {
            Toast.makeText(this, "No session logs available.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "vita-native-" + hostedTitle() + "-session-logs.zip");
        try {
            startActivityForResult(picker, EXPORT_SESSION_LOGS);
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "Android's file picker is unavailable.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == EXPORT_GUEST_FRAMES) {
            if (gameHud != null) gameHud.saveGuestFrames(result == RESULT_OK && intent != null ? intent.getData() : null);
            return;
        }
        if (request == EXPORT_HUD && result == RESULT_OK && intent != null && intent.getData() != null && gameHud != null) {
            gameHud.save(intent.getData());
            return;
        }
        if (request != EXPORT_SESSION_LOGS || result != RESULT_OK || intent == null || intent.getData() == null) return;
        File data = new File(getFilesDir(), "games/" + hostedTitle());
        new Thread(() -> {
            String message;
            try {
                DiagnosticsExport.save(getApplicationContext(), data, intent.getData(), false);
                message = "Session logs exported.";
            } catch (Exception error) {
                Log.w(TAG, "Could not export session logs", error);
                message = "Could not export session logs.";
            }
            final String status = message;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) Toast.makeText(this, status, Toast.LENGTH_LONG).show();
            });
        }, "vita-native-session-export").start();
    }
}
'''
    # A restored game task may have no library task underneath it.
    java = trace.replace("game-quick-settings", java, """    private void vitaOpenQuickSettings() {
        vitaKey(android.view.KeyEvent.KEYCODE_F10);
    }""", """    private boolean vitaQuickDialog, vitaQuickResume, vitaRestartPending;
    private int vitaMenuPadHeld, vitaMenuPadConsumed, vitaMenuPadDevice = -1;

    // Preserve the separate game buttons; intercept only the same-controller chord.
    private boolean vitaQuickMenuPad(android.view.KeyEvent event) {
        int gamepad = android.view.InputDevice.SOURCE_GAMEPAD;
        if ((event.getSource() & gamepad) != gamepad) return false;
        int code = event.getKeyCode(), bit = code == android.view.KeyEvent.KEYCODE_BUTTON_SELECT ? 1
                : code == android.view.KeyEvent.KEYCODE_BUTTON_START ? 2 : 0;
        if (bit == 0) return false;
        int device = event.getDeviceId();
        if (device != vitaMenuPadDevice) {
            if (vitaMenuPadHeld != 0 || vitaMenuPadConsumed != 0) return false;
            vitaMenuPadDevice = device;
        }
        if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
            boolean skip = (vitaMenuPadConsumed & bit) != 0;
            vitaMenuPadConsumed &= ~bit;
            vitaMenuPadHeld &= ~bit;
            return skip;
        }
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
        if ((vitaMenuPadConsumed & bit) != 0) return true;
        if (event.getRepeatCount() != 0 || vitaSessionHolding() || vitaQuickDialog || gameHud == null) return false;
        int first = vitaMenuPadHeld & ~bit;
        if (first == 0) { vitaMenuPadHeld |= bit; return false; }
        int firstKey = first == 1 ? android.view.KeyEvent.KEYCODE_BUTTON_SELECT : android.view.KeyEvent.KEYCODE_BUTTON_START;
        super.dispatchKeyEvent(new android.view.KeyEvent(event.getDownTime(), event.getEventTime(),
                android.view.KeyEvent.ACTION_UP, firstKey, 0, event.getMetaState(), device, 0,
                android.view.KeyEvent.FLAG_CANCELED, event.getSource()));
        vitaMenuPadConsumed |= first | bit;
        vitaMenuPadHeld = 0;
        vitaOpenQuickSettings();
        return true;
    }

    private int vitaProjectMenuWatch;
    private boolean vitaProjectMenuTracked;
    private native int vitaMenuSaveExchange(int hudSetting, boolean acknowledged, boolean saved);
    private boolean vitaMenuBridge = true, vitaHudSaving, vitaLanguagePrompt, vitaLanguageSaved;
    private boolean vitaHudReport, vitaHudSucceeded;
    private int vitaHudPending;

    private void vitaSyncQuickMenu() {
        if (!vitaMenuBridge || gameHud == null) return;
        int request;
        try {
            request = vitaMenuSaveExchange(gameHud.overlaySetting(), vitaHudReport, vitaHudSucceeded);
            vitaHudReport = false;
        } catch (UnsatisfiedLinkError olderBuild) { vitaMenuBridge = false; return; }
        if ((request & 0x100) != 0) vitaLanguageSaved = true;
        int hud = request & 255;
        if (hud >= 1 && hud <= 4) vitaHudPending = hud;
        if (!vitaHudSaving && vitaHudPending != 0) {
            int selected = vitaHudPending;
            vitaHudPending = 0;
            if (selected != gameHud.overlaySetting()) {
                vitaHudSaving = true;
                String title = hostedTitle();
                new Thread(() -> {
                    boolean success;
                    try {
                        dev.vitanative.library.GameQuickSettings.saveOverlay(this, title, selected);
                        success = true;
                    } catch (RuntimeException unavailable) {
                        Log.w(TAG, "Could not save HUD setting", unavailable);
                        success = false;
                    }
                    boolean saved = success;
                    runOnUiThread(() -> {
                        vitaHudSaving = false;
                        if (isFinishing() || isDestroyed() || vitaExitPending) return;
                        if (saved) gameHud.setOverlaySetting(selected);
                        else Toast.makeText(this, "Couldn't save on-screen stats. Tap Save to retry.", Toast.LENGTH_SHORT).show();
                        vitaHudReport = true;
                        vitaHudSucceeded = saved;
                        vitaSyncQuickMenu();
                    });
                }, "vita-native-menu-hud").start();
            } else {
                vitaHudReport = true;
                vitaHudSucceeded = true;
                vitaSyncQuickMenu();
            }
        }
        if (vitaLanguageSaved && !vitaHudSaving && !vitaLanguagePrompt && !vitaExitPending) {
            vitaLanguageSaved = false;
            vitaLanguagePrompt = true;
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Restart game to apply language?")
                    .setMessage("Your language choice is saved. Restart now only if you've saved your progress in the game.")
                    .setNegativeButton("Restart later", null)
                    .setPositiveButton("Restart now", (dialog, which) -> vitaRequestQuickRestart())
                    .setOnDismissListener(dialog -> vitaLanguagePrompt = false).show();
        }
    }

    private void vitaRequestQuickRestart() {
        if (vitaExitPending || isFinishing() || isDestroyed()) return;
        vitaRestartPending = true;
        vitaExitPending = true;
        vitaExitWhenIdle(android.os.SystemClock.uptimeMillis() + 3000);
    }

    private void watchProjectMenu(int generation, int remaining) {
        if (generation != vitaProjectMenuWatch || vitaExitPending || isFinishing() || isDestroyed()) return;
        boolean open = vitaQuickOpen();
        vitaSyncQuickMenu();
        if (!open && !vitaProjectMenuTracked && remaining <= 0) return;
        if (vitaProjectMenuTracked != open) {
            vitaProjectMenuTracked = open;
            vitaPauseChanged(open || vitaSessionHolding() || !hasWindowFocus());
            if (!open) return;
        }
        getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation, remaining - 1), 60);
    }

    private void vitaOpenQuickSettings() {
        if (gameHud == null || vitaQuickDialog || vitaExitPending || isFinishing() || isDestroyed()) return;
        if ("1".equals(Os.getenv("VITA_NATIVE_PROJECT_MENU"))) {
            // The upstream menu handles its own pause and controller focus.
            vitaKey(android.view.KeyEvent.KEYCODE_F10);
            int generation = ++vitaProjectMenuWatch;
            getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation, 12), 60);
            return;
        }
        // The isolated patch route must keep its verified launch settings.
        vitaQuickDialog = true;
        vitaQuickResume = !vitaSessionHolding();
        vitaHoldGame(true);
        dev.vitanative.library.GameQuickSettings.show(this, gameHud, hostedTitle(), this::vitaRequestQuickRestart, () -> {
            vitaQuickDialog = false;
            vitaMenuPadHeld = vitaMenuPadConsumed = 0;
            getWindow().getDecorView().post(() -> {
                if (vitaQuickResume && !vitaQuickDialog && !vitaExitPending && !isFinishing()) vitaHoldGame(false);
                vitaQuickResume = false;
            });
        });
    }""")
    java = trace.replace("game-exit-to-library", java, '''                            android.content.Intent library = getPackageManager()
                                    .getLaunchIntentForPackage("dev.vitanative.library");
                            if (library != null) startActivity(library);
                            finish();
''', '''                            if (!vitaExitPending) {
                                vitaExitPending = true;
                                vitaExitWhenIdle(android.os.SystemClock.uptimeMillis() + 3000);
                            }
''')
    java = java.rstrip()[:-1] + '''
    private static native boolean vitaParkWindow(boolean cancel);
    private boolean vitaExitPending;

    private void vitaRestartIdentity(android.content.Intent restart) {}

    private void vitaExitWhenIdle(long deadline) {
        if (isFinishing() || isDestroyed()) return;
        boolean timeout = android.os.SystemClock.uptimeMillis() >= deadline;
        try {
            if (!vitaParkWindow(timeout)) {
                if (timeout) {
                    vitaExitPending = false;
                    vitaRestartPending = false;
                    Log.w(TAG, "Window thread did not acknowledge exit");
                    Toast.makeText(this, "Game is busy. Try exiting again.", Toast.LENGTH_SHORT).show();
                } else {
                    getWindow().getDecorView().postDelayed(() -> vitaExitWhenIdle(deadline), 16);
                }
                return;
            }
            Log.i(TAG, "Renderer parked before exit");
        } catch (UnsatisfiedLinkError legacy) {
            Log.w(TAG, "Older runtime lacks the window exit handshake");
        }
        if (vitaRestartPending) {
            android.content.Intent restart = new android.content.Intent()
                    .setClassName(getPackageName(), "dev.vitanative.library.GameRestartActivity")
                    .putExtra("title_id", hostedTitle()).putExtra("old_pid", android.os.Process.myPid())
                    .putExtra("origin", ":game")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            vitaRestartIdentity(restart);
            startActivity(restart);
            finish();
            return;
        }
        android.content.Intent library = new android.content.Intent("dev.vitanative.library.RETURN_TO_LIBRARY")
                                    .setClassName(getPackageName(), "dev.vitanative.library.LibraryActivity")
                                    .putExtra("title_id", hostedTitle())
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(library);
        finishExitedGameTask();
    }

    private void finishExitedGameTask() {
        // A hosted game can also be launched in a shared task (e.g. patched Play).
        // Remove only this exact task and only if it was rooted in hosted gameplay.
        int gameTaskId = getTaskId();
        try {
            android.app.ActivityManager manager = getSystemService(android.app.ActivityManager.class);
            if (manager != null) for (android.app.ActivityManager.AppTask task : manager.getAppTasks()) {
                android.app.ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info.taskId != gameTaskId || info.baseIntent == null) continue;
                android.content.ComponentName root = info.baseIntent.getComponent();
                if (root != null && getPackageName().equals(root.getPackageName())
                        && ("org.projectnativ.app.SetupActivity".equals(root.getClassName())
                            || "org.projectnativ.app.NativActivity".equals(root.getClassName()))) {
                    task.finishAndRemoveTask();
                    return;
                }
                break;
            }
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not remove closed game task from Recents", unavailable);
        }
        finish();
    }
}
'''
    java = trace.replace("game-rendering-setup", java, '        prepareDriver();', '''        try { dev.vitanative.library.GameFrameRates.apply(this, rateVariant); }
        catch (Exception error) { Log.w(TAG, "Could not apply the game frame rate", error); }
        configureProjectMenu();
        prepareDriver();
        if (Log.isLoggable("VitaPace", Log.DEBUG)) {
            try { Os.setenv("VITA_PACE_LOG", "1", true); }
            catch (android.system.ErrnoException error) { Log.w(TAG, "Timing log unavailable", error); }
        }
        dev.vitanative.library.ShaderCache.configure(this, hostedTitle());''')
    java = trace.replace("game-frame-rate-field", java, '    private void prepareDriver() {', '''    private dev.vitanative.library.GameFrameRates.Variant rateVariant;

    private void configureProjectMenu() {
        if (getIntent().hasExtra(dev.vitanative.library.PatchPlayActivity.TICKET)) return;
        try {
            String profile = getIntent().getStringExtra("vita_profile");
            if (profile == null) profile = "default";
            if (!profile.matches("default|[a-f0-9-]{36}") || !hostedTitle().matches("PCS[A-I][0-9]{5}"))
                throw new java.io.IOException("Missing settings identity");
            File directory = "default".equals(profile) ? new File(getFilesDir(), "games/" + hostedTitle())
                    : new File(getFilesDir(), "nativ-menu/" + profile);
            if (!directory.isDirectory() && !directory.mkdirs())
                throw new java.io.IOException("Could not create game settings folder");
            String config = "default".equals(profile) ? "settings.ini" : hostedTitle() + ".ini";
            Os.setenv("RECOMP_SETTINGS", new File(directory, config).getAbsolutePath(), true);
            Os.setenv("VITA_NATIVE_PROJECT_MENU", "1", true);
        } catch (Exception unavailable) {
            Log.w(TAG, "Project Nativ menu preferences unavailable", unavailable);
        }
    }

    private void prepareDriver() {''')
    java = trace.replace("game-hud-create", java, '        super.onCreate(state);', '''        super.onCreate(state);
        if (!isFinishing()) gameHud = new dev.vitanative.library.GameHud(this);''')
    java = trace.replace("game-hud-field", java, '    private void prepareDriver() {', '''    private dev.vitanative.library.GameHud gameHud;
    private void prepareDriver() {''')
    java = trace.replace("game-hud-toggle", java, 'else if (action == 2) vitaKey(android.view.KeyEvent.KEYCODE_F1);',
                   'else if (action == 2 && gameHud != null) gameHud.cycle();')
    java = trace.replace("game-touch-hud", java,
                   'private boolean vitaOverlayTouch(android.view.MotionEvent event) { return false; }',
                   'private boolean vitaOverlayTouch(android.view.MotionEvent event) { return gameHud != null && gameHud.containsTouch(event); }')
    java = trace.replace("game-disable-native-overlay", java, 'applyChoice(options, "fps_overlay", "RECOMP_OSD", "0", "1", "2");',
                   'Os.setenv("RECOMP_OSD", "0", true);')
    import re as capture_re
    dispatch = capture_re.search(r'public\s+boolean\s+dispatchKeyEvent\(\s*(?:android\.view\.)?KeyEvent\s+(\w+)\s*\)\s*\{', java)
    if dispatch:
        at = dispatch.end()
        event = dispatch.group(1)
        java = java[:at] + f'''
        if (({event}.getKeyCode() == android.view.KeyEvent.KEYCODE_F9 || {event}.getKeyCode() == android.view.KeyEvent.KEYCODE_F10)
                && captureTools().key({event})) return true;
        if (vitaQuickMenuPad({event})) return true;
        if ({event}.getKeyCode() == android.view.KeyEvent.KEYCODE_F10
                || {event}.getKeyCode() == android.view.KeyEvent.KEYCODE_F1) {{
            if ({event}.getAction() == android.view.KeyEvent.ACTION_UP) {{
                if ({event}.getKeyCode() == android.view.KeyEvent.KEYCODE_F10) vitaOpenQuickSettings();
                else if (gameHud != null) gameHud.cycle();
            }}
            return true;
        }}
''' + java[at:]
    else:
        java = java.rstrip()[:-1] + '''
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if ((event.getKeyCode() == android.view.KeyEvent.KEYCODE_F9 || event.getKeyCode() == android.view.KeyEvent.KEYCODE_F10)
                && captureTools().key(event)) return true;
        return super.dispatchKeyEvent(event);
    }
}'''
    if split:
        java = trace.replace("patch-quick-hold", java, "return saveSession != null;",
                             "return saveSession != null || patchedGame != null;")
        java = trace.replace("patch-restart-identity", java, "private void vitaRestartIdentity(android.content.Intent restart) {}",
                             """private void vitaRestartIdentity(android.content.Intent restart) {
        if (patchedGame == null) return;
        restart.putExtra("origin", ":patchgame")
               .putExtra("profile", patchedGame.profile())
               .putExtra("selection", patchedGame.selection());
    }""")
        java = trace.replace("patch-ticket-before-native", java, '        try { prepare(); } catch (Exception e)', '''        if (this instanceof PatchedNativActivity) {
            patchedGame = dev.vitanative.library.PatchPlayActivity.take(getIntent().getStringExtra(
                    dev.vitanative.library.PatchPlayActivity.TICKET));
            try {
                if (patchedGame == null) throw new java.io.IOException("Patched launch expired");
                for (var entry : patchedGame.environment().entrySet())
                    Os.setenv(entry.getKey(), entry.getValue(), true);
                Os.setenv("RECOMP_OSD", "0", true);
                getIntent().putExtra("vita_profile", patchedGame.profile());
                args.addAll(patchedGame.arguments());
            } catch (Exception invalid) {
                stopBeforeSDL = true;
            }
            super.onCreate(state);
            if (stopBeforeSDL) {
                Toast.makeText(this, "Patch launch expired or could not start. Choose Play patched again.",
                        Toast.LENGTH_LONG).show();
                finish();
            } else if (!isFinishing()) {
                gameHud = new dev.vitanative.library.GameHud(this);
            }
            return;
        }
        try { prepare(); } catch (Exception e)''')
        java = trace.replace("patch-fields", java, '    private java.nio.channels.FileChannel saveSession;', '''    private dev.vitanative.library.PatchPlayActivity.Prepared patchedGame;
    private boolean stopBeforeSDL;
    @Override protected boolean vitaStopBeforeSDL() { return stopBeforeSDL; }

    private java.nio.channels.FileChannel saveSession;''')
        java = trace.replace("patch-hosted-title", java, '    private String hostedTitle() {', '''    private String hostedTitle() {
        if (patchedGame != null) return patchedGame.title();''')
        java = trace.replace("patch-library-loader", java, '    public void loadLibraries() {', '''    public void loadLibraries() {
        if (this instanceof PatchedNativActivity) {
            if (patchedGame == null || stopBeforeSDL) throw new IllegalStateException("No isolated patch session.");
            super.loadLibraries();
            vitaPrimePauseBridge();
            return;
        }''')
        java = trace.replace("patch-route-close", java, '        if (vitaCapture != null) vitaCapture.close();', '''        if (vitaCapture != null) vitaCapture.close();
        if (patchedGame != null) {
            try { patchedGame.close(); }
            catch (java.io.IOException error) { Log.w(TAG, "Could not close patched session", error); }
        }''')
        java = trace.replace("patch-log-export-guard", java, '    private void exportSessionLogs() {', '''    private void exportSessionLogs() {
        if (this instanceof PatchedNativActivity) return;''')
        java = trace.replace("patch-result-guard", java, '        if (request == EXPORT_HUD &&', '''        if (this instanceof PatchedNativActivity) return;
        if (request == EXPORT_HUD &&''')
        (android / 'PatchedNativActivity.java').write_text(
            'package org.projectnativ.app;\npublic final class PatchedNativActivity extends NativActivity {}\n',
            encoding='utf-8')
    activity.write_text(java, encoding='utf-8')

    sdl_java = staging / 'sdl-java'
    sdl_java.mkdir()
    try:
        with tarfile.open(sdl) as archive:
            for member in archive:
                if not member.isfile() or not member.name.startswith(SDL_JAVA_PREFIX) or not member.name.endswith(".java"):
                    continue
                name = PurePosixPath(member.name).name
                if member.name != SDL_JAVA_PREFIX + name or not 0 < member.size <= 2 * 1024 * 1024:
                    raise ValueError(f"Unexpected SDL Android source entry: {name}")
                target = sdl_java / name
                if target.exists():
                    raise ValueError(f"Duplicate SDL Android source entry: {name}")
                with archive.extractfile(member) as contents, target.open("xb") as output:
                    shutil.copyfileobj(contents, output)
                if audit is not None:
                    inputs[f"sdl/{name}"] = text_fingerprint(target)
    except (OSError, tarfile.TarError, UnicodeError) as unavailable:
        raise ValueError(f"Could not stage SDL {SDL_VERSION} Android Java sources.") from unavailable
    for required in ("SDLActivity.java", "SDLSurface.java"):
        if not (sdl_java / required).is_file():
            raise ValueError(f"SDL {SDL_VERSION} archive does not contain {required} in its Android source tree.")
    if split:
        trace.source_file = 'SDLActivity.java'
        sdl_activity = sdl_java / 'SDLActivity.java'
        code = trace.replace("sdl-hold-hook", sdl_activity.read_text(encoding='utf-8'),
                       '    @Override\n    protected void onCreate(Bundle savedInstanceState) {', '''    protected boolean vitaStopBeforeSDL() { return false; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {''')
        code = trace.replace("sdl-stop-before-native", code, '        super.onCreate(savedInstanceState);', '''        super.onCreate(savedInstanceState);
        if (vitaStopBeforeSDL()) {
            mBrokenLibraries = true;
            return;
        }''')
        sdl_activity.write_text(code, encoding='utf-8')
    trace.source_file = 'SDLSurface.java'
    surface = sdl_java / 'SDLSurface.java'
    code = trace.replace("sdl-frame-surface", surface.read_text(encoding='utf-8'), 'return getHolder().getSurface();',
                   'return dev.vitanative.library.FrameGeneration.input(this, getHolder().getSurface());')
    code = trace.replace("sdl-surface-release", code, 'SDLActivity.onNativeSurfaceDestroyed();',
                   'SDLActivity.onNativeSurfaceDestroyed(); dev.vitanative.library.FrameGeneration.stop(this);')
    trace.expect('sdl-surface-class-end', 1 if code.rstrip().endswith('}') else 0)
    at = len(code.rstrip()) - 1
    code = code[:at] + '''
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        dev.vitanative.library.GraphicsPolicy.surface(this);
    }
''' + code[at:]
    surface.write_text(code, encoding='utf-8')
    java_sources = sorted(android.glob("*.java")) + sorted(sdl_java.glob("*.java"))
    schema = android / "runtime-options.json"
    if audit is not None:
        with sdl.open("rb") as archive:
            archive_hash = hashlib.file_digest(archive, "sha256").hexdigest()
        generated = {("sdl/" if file.parent == sdl_java else "exporter/") + file.name:
                     text_fingerprint(file) for file in java_sources + [schema]}
        audit.update({"schema": 1, "reference_exporter_revision": REFERENCE_EXPORTER,
                      "exporter_git_head": exporter_revision(exporter), "sdl_version": SDL_VERSION,
                      "sdl_archive_sha256": archive_hash, "split_runtime": split,
                      "input_sha256": inputs, "generated_sha256": generated,
                      "android_rewrites": trace.steps})
    return java_sources, schema


def add_activities(manifest, features, *, title, label, builder=False, debuggable=True):
    """Register hosted game components and the optional on-device build service."""
    ET.SubElement(manifest, 'uses-permission', {NS + 'name': 'android.permission.VIBRATE'})
    app = manifest.find('application')
    app.set(NS + 'debuggable', 'true' if debuggable else 'false')
    app.set(NS + 'extractNativeLibs', 'true')  # AdrenoTools needs a filesystem path for its hooks.
    ET.SubElement(app, 'activity', {NS + 'name': 'dev.vitanative.library.GameRestartActivity', NS + 'exported': 'false',
                                   NS + 'excludeFromRecents': 'true'})
    common = {'exported': 'false', 'process': ':game', 'screenOrientation': 'sensorLandscape',
              'theme': '@style/VitaNativeFullscreen',
              'taskAffinity': manifest.attrib['package'] + '.' + title.lower()}
    # Keep the separate gameplay task in Recents so Home does not strand a paused session.
    setup = ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=SETUP, label=label, launchMode='singleTop',
        configChanges='orientation|screenSize|keyboardHidden').items()})
    for name, value in (('dev.vitanative.graphics.v1', 'true'), ('dev.vitanative.features', features)):
        ET.SubElement(setup, 'meta-data', {NS + 'name': name, NS + 'value': value})
    ET.SubElement(setup, 'meta-data', {NS + 'name': 'dev.vitanative.hosted_title', NS + 'value': title})
    if builder:
        for permission in ('FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC', 'WAKE_LOCK'):
            ET.SubElement(manifest, 'uses-permission', {NS + 'name': 'android.permission.' + permission})
        ET.SubElement(app, 'activity', {NS + 'name': '.AndroidBuildActivity', NS + 'exported': 'false'})
        ET.SubElement(app, 'activity', {NS + 'name': '.PatchPlayActivity', NS + 'exported': 'false',
                                      NS + 'process': ':patchgame'})
        ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
            name='org.projectnativ.app.PatchedNativActivity', label=label, process=':patchgame',
            configChanges='layoutDirection|locale|grammaticalGender|fontScale|fontWeightAdjustment|orientation|'
                          'uiMode|screenLayout|screenSize|smallestScreenSize|keyboard|keyboardHidden|navigation').items()})
        ET.SubElement(app, 'service', {NS + 'name': '.AndroidBuildService', NS + 'exported': 'false',
                                      NS + 'foregroundServiceType': 'dataSync'})
    ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=GAME, label=label, launchMode='singleTop', preferMinimalPostProcessing='true',
        configChanges='layoutDirection|locale|grammaticalGender|fontScale|fontWeightAdjustment|orientation|'
                      'uiMode|screenLayout|screenSize|smallestScreenSize|keyboard|keyboardHidden|navigation').items()})
