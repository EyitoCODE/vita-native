"""Stage the local Muramasa Rebirth US 1.00 export for the private hosted APK."""

from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET
import zipfile


NS = '{http://schemas.android.com/apk/res/android}'
SETUP = 'org.projectnativ.app.SetupActivity'
GAME = 'org.projectnativ.app.NativActivity'
TITLE = 'PCSE00240'
JAVA = ('SetupActivity.java', 'NativActivity.java', 'DriverStore.java', 'DriverPackage.java',
        'DiagnosticsExport.java')
LIBS = ('libSDL3.so', 'libmain.so', 'libnativ_vulkan.so', 'libmain_hook.so', 'libhook_impl.so')
GUEST_LIB = 'libvitanative_muramasa.so'
BUILDER_MARKERS = ('firmware-pup.txt', 'game-license.txt', 'experimental-builder.txt')


def replace(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f'Unsupported Android exporter source: {old.strip()}')
    return source.replace(old, new)


def stage_export(export, aapt, staging, split=None, builder=None):
    manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(export), '--file',
                                        'AndroidManifest.xml'], text=True, encoding='utf-8')
    for marker in ('package="local.nativ.pcse00240"', 'versionName(0x0101021c)="1.00"',
                   'dev.vitanative.graphics.v1', 'dev.vitanative.runtime.v2', 'dev.vitanative.settings.v3'):
        if marker not in manifest:
            raise ValueError(f'Expected an integrated Muramasa US 1.00 export ({marker})')
    match = re.search(r'="dev\.vitanative\.features"[^\n]*\n[^\n]*:value\([^\n]*?="([\w,]+)"', manifest)
    if not match:
        raise ValueError('The Muramasa export has no runtime capability metadata')

    assets = staging / 'host-assets'
    native = staging / 'arm64'
    native.mkdir()
    with zipfile.ZipFile(export) as archive:
        data = archive.read('assets/nativ/data.txt').decode('utf-8')
        required = ('data.txt', 'stamp.txt', 'launch.txt', 'game.img')
        if not data.startswith('mode apart\n') or any('assets/nativ/' + name not in archive.namelist()
                                                       for name in required):
            raise ValueError('Export Muramasa with --abi arm64 --data apart')
        for item in archive.infolist():
            path = PurePosixPath(item.filename)
            if len(path.parts) == 3 and path.parts[:2] in (('assets', 'nativ'), ('assets', 'licenses')):
                if not item.is_dir() and re.fullmatch(r'[\w.-]+', path.name) and path.name not in (
                        '.', '..', 'runtime-options.json'):
                    if builder and path.parts[1] == 'nativ' and path.suffix == '.img':
                        continue
                    target = assets / path.parts[1] / path.name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(item) as source, target.open('wb') as output:
                        shutil.copyfileobj(source, output)
        for name in LIBS:
            if split and name == 'libmain.so':
                continue
            with archive.open(f'lib/arm64-v8a/{name}') as source, (native / name).open('wb') as output:
                shutil.copyfileobj(source, output)
    if split:
        for name in ('libmain.so',) if builder else ('libmain.so', GUEST_LIB):
            shutil.copyfile(split / name, native / name)
    if builder:
        for name in ('libvita_python.so', 'libvita_zig.so'):
            shutil.copyfile(builder / name, native / name)
        shutil.copyfile(builder / 'builder.zip', assets / 'builder.zip')
        for name in BUILDER_MARKERS:
            if (builder / name).is_file():
                shutil.copyfile(builder / name, assets / name)
    return assets, native, match.group(1)


def stage_builder(staging, runtime, toolkit, profile):
    import json
    info = json.loads((profile / 'title.json').read_text(encoding='utf-8'))
    title = info['title_id']
    label = info['label']
    module = info.get('module', f'libvitanative_{title.lower()}.so')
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
    for name in ('libvita_python.so', 'libvita_zig.so'):
        shutil.copyfile(toolkit / name, native / name)
    shutil.copyfile(toolkit / 'builder.zip', assets / 'builder.zip')
    for name in BUILDER_MARKERS:
        if (toolkit / name).is_file():
            shutil.copyfile(toolkit / name, assets / name)
    return assets, native, features, title, label, module


def stage_java(exporter, sdl, staging, split=False, title=TITLE, module=GUEST_LIB):
    # Integrate a temporary copy. The source checkout and the standalone export stay usable.
    source = staging / 'exporter'
    android = source / 'runtime/platform/android'
    android.mkdir(parents=True)
    for name in JAVA:
        shutil.copyfile(exporter / 'runtime/platform/android' / name, android / name)
    for relative in ('pipeline/apk.py', 'runtime/core/settings.c', 'runtime/ui/ui_theme.h'):
        target = source / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(exporter / relative, target)
    subprocess.run([sys.executable, str(Path(__file__).with_name('integrate_runtime.py')), str(source),
                    '--prebuilt-runtime'], check=True)

    setup = android / 'SetupActivity.java'
    java = replace(setup.read_text(encoding='utf-8'),
                   '        File ext = getExternalFilesDir(null);\n        fs = new File(ext != null ? ext : getFilesDir(), "fs");',
                   f'        fs = new File(getFilesDir(), "games/{title}/fs");')
    if split:
        java = replace(java, f'        fs = new File(getFilesDir(), "games/{title}/fs");', f'''        String titleId = getIntent().getStringExtra("experimental_title");
        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this, titleId)) {{
            fs = new File(getFilesDir(), "games/" + titleId + "/fs");
            setTitle(getIntent().getStringExtra("game_name"));
        }} else {{
            fs = new File(getFilesDir(), "games/{title}/fs");
        }}''')
        java = replace(java, '    private boolean installed() {', '''    private boolean installed() {
        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this,
                getIntent().getStringExtra("experimental_title"))) return true;''')
        java = replace(java, '        Intent game = new Intent(this, NativActivity.class);', f'''        Intent game = new Intent(this, NativActivity.class);
        game.putExtra("experimental_title", getIntent().getStringExtra("experimental_title"));
        game.putExtra("game_name", getIntent().getStringExtra("game_name"));
        game.putExtra("hosted_title", getIntent().getStringExtra("experimental_title") == null
                ? "{title}" : getIntent().getStringExtra("experimental_title"));''')
    java = replace(java, '        playButton.setOnClickListener(v -> play());', '''        playButton.setOnClickListener(v -> {
            if (getIntent().hasExtra("dev.vitanative.graphics.v1")) vitaNativeStart();
            else play();
        });''')
    java = replace(java, '        startActivity(game);', '        startActivity(game);\n        finish();')
    java = java.replace('getApplicationInfo().loadLabel(getPackageManager())', 'getTitle()')
    java = replace(java, 'pick.setText("Choose the game\'s data file");', 'pick.setText("Choose game ZIP");')
    java = replace(java, r'''            text.setText(title + "\n\nThe game's files are not here yet. Copy " + info.get("file")
                    + " (made with this APK) to this device, then choose it here -- or open it with this app from your file manager.");''',
                   r'''            text.setText(title + "\n\nChoose the matching decrypted game data ZIP.");''')
    java = replace(java, '            unpack(null, parseLong(info.get("bytes")));', '            unpack(null);')
    start = java.index('    private void fromUri(Uri u) {')
    end = java.index('    private static void delete(File f) {', start)
    fail_start = java.index('    private void fail(String why) {', start, end)
    fail_end = java.index('    /* the zip', fail_start, end)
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
            File staging = new File(fs, ".app0.import");
            File previous = new File(fs, ".app0.previous");
            File app0 = new File(fs, "app0");
            File stamp = new File(fs, "app0.id");
            File newStamp = new File(fs, ".app0.id.import");
            try {{
                long limit = parseLong(info.get("bytes"));
                if (limit <= 0) throw new java.io.IOException("The build is missing its game data metadata.");
                if (new StatFs(getFilesDir().getPath()).getAvailableBytes() < limit + (64L << 20)) {{
                    throw new java.io.IOException("The game's files need " + (limit >> 20) + " MB of free space.");
                }}
                delete(staging);
                java.nio.file.Files.createDirectories(staging.toPath());
                if (previous.exists() && !app0.exists()) moveData(previous, app0);
                int[] lastProgress = {{0}};
                InputStream input = uri == null ? getAssets().open("nativ-data/app0.zip")
                        : getContentResolver().openInputStream(uri);
                dev.vitanative.library.VitaDump.extract(input, staging.toPath(), "{title}", info.get("id"), limit, size -> {{
                    int progress = (int) (size * 1000 / limit);
                    if (progress >= lastProgress[0] + 5) {{
                        lastProgress[0] = progress;
                        runOnUiThread(() -> bar.setProgress(progress));
                    }}
                }});
                java.nio.file.Files.write(newStamp.toPath(), (info.get("id") + "\\n").getBytes(StandardCharsets.UTF_8));
                delete(previous);
                if (app0.exists()) moveData(app0, previous);
                try {{
                    moveData(staging, app0);
                    moveData(newStamp, stamp);
                }} catch (java.io.IOException error) {{
                    if (app0.exists()) delete(app0);
                    if (previous.exists()) moveData(previous, app0);
                    throw error;
                }}
                delete(previous);
                runOnUiThread(this::ready);
            }} catch (Exception error) {{
                Log.e(TAG, "Importing game files", error);
                fail("Could not import game files. " + error.getMessage());
            }} finally {{
                delete(staging);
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

    activity = android / 'NativActivity.java'
    java = replace(activity.read_text(encoding='utf-8'),
                   '        File files = new File(getFilesDir(), "nativ");\n        File ext = getExternalFilesDir(null);\n'
                   '        File data = ext != null ? ext : getFilesDir();',
                   f'        File data = new File(getFilesDir(), "games/{title}");\n'
                   '        File files = new File(data, "nativ");')
    if split:
        java = replace(java, f'        File data = new File(getFilesDir(), "games/{title}");', '''        if (dev.vitanative.library.HostedBuild.canLaunchExperimental(this,
                getIntent().getStringExtra("experimental_title"))) {
            File data = new File(getFilesDir(), "games/" + hostedTitle());
            File images = new File(data, "modules");
            String moduleName = "libvitanative_" + hostedTitle().toLowerCase(java.util.Locale.ROOT) + ".so";
            android.system.Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);
            Os.setenv("VITANATIVE_GAME_MODULE", new File(images, moduleName).getAbsolutePath(), true);
            String label = getIntent().getStringExtra("game_name");
            if (label != null) {
                setTitle(label);
                Os.setenv("RECOMP_GAME_NAME", label, true);
            }
            readLaunch(new java.io.FileInputStream(new File(images, "launch.txt")), images, data);
            return;
        }
''' + f'        File data = new File(getFilesDir(), "games/{title}");')
        java = replace(java, '        Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);',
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
        java = replace(java, '.replace("$FILES", files.getAbsolutePath())',
                       '.replace("$FILES", imageDir.getAbsolutePath())')
        java = replace(java, '        for (String l : read(am.open("nativ/launch.txt")).split("\\n")) {', '''
        readLaunch(am.open("nativ/launch.txt"), imageDir, data);
    }

    private void readLaunch(InputStream launch, File imageDir, File data) throws Exception {
        for (String l : read(launch).split("\\n")) {''')
    java = replace(java, '    @Override\n    protected void onDestroy() {', f'''    private java.nio.channels.FileChannel saveSession;
    private dev.vitanative.library.HostedPlaytime playtime;

    private String hostedTitle() {{
        String requested = getIntent().getStringExtra("experimental_title");
        return dev.vitanative.library.HostedBuild.canLaunchExperimental(this, requested) ? requested : "{title}";
    }}

    @Override
    public void onResume() {{
        super.onResume();
        if (saveSession != null) {{
            if (playtime == null) playtime = new dev.vitanative.library.HostedPlaytime(this, hostedTitle());
            playtime.resume();
        }}
    }}

    @Override
    public void onPause() {{
        if (playtime != null) playtime.pause();
        super.onPause();
    }}

    @Override
    public void loadLibraries() {{
        try {{
            saveSession = new dev.vitanative.library.HostedSaves(getFilesDir(), hostedTitle()).openSession();
        }} catch (java.io.IOException error) {{
            throw new IllegalStateException(error.getMessage(), error);
        }}
        super.loadLibraries();
    }}

    @Override
    protected void onDestroy() {{''')
    java = replace(java, '        super.onDestroy();', '''        super.onDestroy();
        if (saveSession != null) {
            try { saveSession.close(); }
            catch (java.io.IOException error) { Log.w(TAG, "Could not close the save session", error); }
        }''')
    java = replace(java, 'import android.content.res.AssetManager;',
                   'import android.content.Intent;\nimport android.content.res.AssetManager;')
    java = replace(java, '"Capture frame", "Exit to library"', '"Capture frame", "Export session logs", "Exit to library"')
    java = replace(java, '                else if (action == 4) new android.app.AlertDialog.Builder(this)',
                   '                else if (action == 4) exportSessionLogs();\n'
                   '                else if (action == 5) new android.app.AlertDialog.Builder(this)')
    java = java.rstrip()[:-1] + '''
    private static final int EXPORT_SESSION_LOGS = 201;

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
    # A game restored from the launcher or frontend may have no library task underneath it.
    java = replace(java, '''                            android.content.Intent library = getPackageManager()
                                    .getLaunchIntentForPackage("dev.vitanative.library");
                            if (library != null) startActivity(library);
''', '''                            android.content.Intent library = new android.content.Intent("dev.vitanative.library.RETURN_TO_LIBRARY")
                                    .setClassName(getPackageName(), "dev.vitanative.library.LibraryActivity")
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            startActivity(library);
''')
    activity.write_text(java, encoding='utf-8')

    sdl_java = staging / 'sdl-java'
    sdl_java.mkdir()
    with tarfile.open(sdl) as archive:
        prefix = 'SDL3-3.4.16/android-project/app/src/main/java/org/libsdl/app/'
        for member in archive:
            if member.isfile() and member.name.startswith(prefix) and member.name.endswith('.java'):
                target = sdl_java / PurePosixPath(member.name).name
                with archive.extractfile(member) as contents, target.open('wb') as output:
                    shutil.copyfileobj(contents, output)
    if not (sdl_java / 'SDLActivity.java').is_file():
        raise ValueError('Expected the SDL3-3.4.16 source archive used by nativ-SP')
    return sorted(android.glob('*.java')) + sorted(sdl_java.glob('*.java')), android / 'runtime-options.json'


def add_activities(manifest, features, builder=False, title=TITLE, label='Muramasa Rebirth'):
    ET.SubElement(manifest, 'uses-permission', {NS + 'name': 'android.permission.VIBRATE'})
    app = manifest.find('application')
    app.set(NS + 'debuggable', 'true')  # The private build supports copying a legacy save with run-as.
    app.set(NS + 'extractNativeLibs', 'true')  # AdrenoTools needs a filesystem path for its hooks.
    common = {'exported': 'false', 'process': ':game', 'screenOrientation': 'sensorLandscape',
              'theme': '@style/VitaNativeFullscreen',
              'taskAffinity': manifest.attrib['package'] + '.' + title.lower()}
    setup = ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=SETUP, label=label, launchMode='singleTop', excludeFromRecents='true',
        configChanges='orientation|screenSize|keyboardHidden').items()})
    for name, value in (('dev.vitanative.graphics.v1', 'true'), ('dev.vitanative.features', features)):
        ET.SubElement(setup, 'meta-data', {NS + 'name': name, NS + 'value': value})
    ET.SubElement(setup, 'meta-data', {NS + 'name': 'dev.vitanative.hosted_title', NS + 'value': title})
    if builder:
        for permission in ('FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC', 'WAKE_LOCK'):
            ET.SubElement(manifest, 'uses-permission', {NS + 'name': 'android.permission.' + permission})
        ET.SubElement(app, 'activity', {NS + 'name': '.AndroidBuildActivity', NS + 'exported': 'false'})
        ET.SubElement(app, 'service', {NS + 'name': '.AndroidBuildService', NS + 'exported': 'false',
                                      NS + 'foregroundServiceType': 'dataSync'})
    ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=GAME, label=label, launchMode='singleTop', preferMinimalPostProcessing='true',
        configChanges='layoutDirection|locale|grammaticalGender|fontScale|fontWeightAdjustment|orientation|'
                      'uiMode|screenLayout|screenSize|smallestScreenSize|keyboard|keyboardHidden|navigation').items()})
