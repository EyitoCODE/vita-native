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


def replace(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f'Unsupported Android exporter source: {old.strip()}')
    return source.replace(old, new)


def stage_export(export, aapt, staging):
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
                    target = assets / path.parts[1] / path.name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(item) as source, target.open('wb') as output:
                        shutil.copyfileobj(source, output)
        for name in LIBS:
            with archive.open(f'lib/arm64-v8a/{name}') as source, (native / name).open('wb') as output:
                shutil.copyfileobj(source, output)
    return assets, native, match.group(1)


def stage_java(exporter, sdl, staging):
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
    subprocess.run([sys.executable, str(Path(__file__).with_name('integrate_runtime.py')), str(source)], check=True)

    setup = android / 'SetupActivity.java'
    java = replace(setup.read_text(encoding='utf-8'),
                   '        File ext = getExternalFilesDir(null);\n        fs = new File(ext != null ? ext : getFilesDir(), "fs");',
                   f'        fs = new File(getFilesDir(), "games/{TITLE}/fs");')
    java = replace(java, '        playButton.setOnClickListener(v -> play());', '''        playButton.setOnClickListener(v -> {
            if (getIntent().hasExtra("dev.vitanative.graphics.v1")) vitaNativeStart();
            else play();
        });''')
    java = replace(java, '        startActivity(game);', '        startActivity(game);\n        finish();')
    java = java.replace('getApplicationInfo().loadLabel(getPackageManager())', 'getTitle()')
    java = replace(java, '                    + " (made with this APK) to this device, then choose it here -- or open it with this app from your file manager.");',
                   '                    + " from the Project Nativ export to this device, then choose it here.");')
    java = replace(java, 'new StatFs(fs.getParentFile().getPath())', 'new StatFs(getFilesDir().getPath())')
    java = replace(java, '''                id.delete(); delete(app0);
                String base = fs.getCanonicalPath() + File.separator;''', '''                File staging = new File(fs, "app0.import");
                delete(staging);
                String base = staging.getCanonicalPath() + File.separator;''')
    java = replace(java, 'if (!String.valueOf(info.get("id")).equals(d.get("id"))) {',
                   f'if (!"{TITLE}".equals(d.get("title")) || !String.valueOf(info.get("id")).equals(d.get("id"))) {{')
    java = replace(java, '''                        File f = new File(fs, n);
                        if (!f.getCanonicalPath().startsWith(base) || !n.startsWith("app0/")) { fail("The data file holds an unexpected entry: " + n); return; }''', '''                        if (e.isDirectory() && n.equals("app0/")) continue;
                        if (!n.startsWith("app0/")) throw new Exception("Unexpected data file entry");
                        File f = new File(staging, n.substring("app0/".length()));
                        if (!f.getCanonicalPath().startsWith(base)) throw new Exception("Unexpected data file path");''')
    java = replace(java, '                                out.write(buf, 0, k); done += k;',
                   '                                done += k;\n'
                   '                                if (done > need) throw new Exception("Too much game data");\n'
                   '                                out.write(buf, 0, k);')
    java = replace(java, '                if (!checked) { fail("The data file is empty."); return; }', '''                if (!checked || !new File(staging, "eboot.bin").isFile()) {
                    fail("The data file does not contain a complete game."); return;
                }
                id.delete(); delete(app0);
                if (!staging.renameTo(app0)) throw new Exception("Could not install game data");''')
    setup.write_text(java, encoding='utf-8')

    activity = android / 'NativActivity.java'
    java = replace(activity.read_text(encoding='utf-8'),
                   '        File files = new File(getFilesDir(), "nativ");\n        File ext = getExternalFilesDir(null);\n'
                   '        File data = ext != null ? ext : getFilesDir();',
                   f'        File data = new File(getFilesDir(), "games/{TITLE}");\n'
                   '        File files = new File(data, "nativ");')
    java = replace(java, '    @Override\n    protected void onDestroy() {', f'''    private java.nio.channels.FileChannel saveSession;

    @Override
    public void loadLibraries() {{
        try {{
            saveSession = new dev.vitanative.library.HostedSaves(getFilesDir(), "{TITLE}").openSession();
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


def add_activities(manifest, features):
    ET.SubElement(manifest, 'uses-permission', {NS + 'name': 'android.permission.VIBRATE'})
    app = manifest.find('application')
    app.set(NS + 'debuggable', 'true')  # The private build supports copying a legacy save with run-as.
    app.set(NS + 'extractNativeLibs', 'true')  # AdrenoTools needs a filesystem path for its hooks.
    common = {'exported': 'false', 'process': ':game', 'screenOrientation': 'sensorLandscape',
              'theme': '@style/VitaNativeFullscreen', 'taskAffinity': 'dev.vitanative.library.pcse00240'}
    setup = ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=SETUP, label='Muramasa Rebirth', launchMode='singleTop', excludeFromRecents='true',
        configChanges='orientation|screenSize|keyboardHidden').items()})
    for name, value in (('dev.vitanative.graphics.v1', 'true'), ('dev.vitanative.features', features)):
        ET.SubElement(setup, 'meta-data', {NS + 'name': name, NS + 'value': value})
    ET.SubElement(app, 'activity', {NS + key: value for key, value in dict(common,
        name=GAME, label='Muramasa Rebirth', launchMode='singleTop', preferMinimalPostProcessing='true',
        configChanges='layoutDirection|locale|grammaticalGender|fontScale|fontWeightAdjustment|orientation|'
                      'uiMode|screenLayout|screenSize|smallestScreenSize|keyboard|keyboardHidden|navigation').items()})
