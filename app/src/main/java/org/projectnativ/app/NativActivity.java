/* The Activity of a game exported by vitarecomp export-apk (pipeline/apk.py): SDL's own (SDLActivity: the window, input,
 * sound, the libraries SDL3 and main), plus the game's start as `vitarecomp run` gives it -- read from the APK's
 * assets/nativ/launch.txt:
 *   arg <value>          one argument of the game's main (its image, entry, import budget)
 *   env <NAME>=<value>   one setting of its environment
 * "$FILES" in a value is where the game's images are (the app's own files folder: assets/nativ/ copied there once per
 * APK), "$DATA" its data folder (the app's external files folder, Android/data/<package>/files: fs/app0 pushed there,
 * its saves, settings and logs). NATIV_DATA names the data folder for the game (runtime/core/main.c changes into it). */
package org.projectnativ.app;

import android.content.Intent;
import android.content.res.AssetManager;
import android.os.Bundle;
import android.system.Os;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import org.libsdl.app.SDLActivity;
import dev.vitanative.library.R;
import dev.vitanative.library.FetchCopyTrial;
import dev.vitanative.library.GpuAttributionTrial;
import dev.vitanative.library.GpuAttributionCapability;
import dev.vitanative.library.SessionEndConfirmation;
import dev.vitanative.library.SettingsRebuildRequest;

public class NativActivity extends SDLActivity {
    private static final String TAG = "Nativ";
    private final ArrayList<String> args = new ArrayList<>();
    // Freeze the actual launch title for all in-game settings/diagnostics.
    // Readiness of a generated build can change while the game is running.
    private String vitaLaunchTitle;
    private dev.vitanative.library.OrientationPolicy.Mode vitaGameplayOrientation =
            dev.vitanative.library.OrientationPolicy.Mode.LANDSCAPE;

    private void initializeGameplayOrientation() {
        vitaGameplayOrientation = dev.vitanative.library.ActivityOrientation.gameplay(this, getIntent(), hostedTitle());
        getIntent().putExtra(dev.vitanative.library.ActivityOrientation.EXTRA_MODE, vitaGameplayOrientation.name());
        dev.vitanative.library.ActivityOrientation.apply(this, vitaGameplayOrientation);
    }

    // SDL calls this virtual hook from JNI during surface/window setup. A chosen
    // orientation belongs to this session; never let SDL hints silently override it.
    @Override public void setOrientationBis(int width, int height, boolean resizable, String hint) {
        if (width <= 1 || height <= 1) return;
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed())
                dev.vitanative.library.ActivityOrientation.apply(this, vitaGameplayOrientation);
        });
    }

    @Override
    protected void onCreate(Bundle state) {
        dev.vitanative.library.CrashEvidence.install(this);
        final boolean firstTrialActivity = FetchCopyTrial.enterGameProcess();
        final boolean[] trialArmingSafe = {true};
        GpuAttributionTrial.TrialEnv trialEnv = new GpuAttributionTrial.TrialEnv() {
            public boolean off(String key) {
                try { Os.unsetenv(key); return true; }
                catch (android.system.ErrnoException unavailable) {
                    trialArmingSafe[0]=false;
                    try { Os.setenv(key,"0",true); return true; }
                    catch (android.system.ErrnoException ignored) { return false; }
                }
            }
            public boolean on(String key) {
                try { Os.setenv(key,"1",true); return true; }
                catch (android.system.ErrnoException unavailable) { return false; }
            }
        };
        if (firstTrialActivity && !GpuAttributionTrial.clear(trialEnv)) {
            stopBeforeSDL = true;
            super.onCreate(state);
            Toast.makeText(this,"Could not safely clear trial environment. Reopen the game.",Toast.LENGTH_LONG).show();
            finish(); return;
        }
        if (this instanceof PatchedNativActivity) {
            patchedGame = dev.vitanative.library.PatchPlayActivity.take(getIntent().getStringExtra(
                    dev.vitanative.library.PatchPlayActivity.TICKET));
            try {
                if (patchedGame == null || dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this))
                    throw new java.io.IOException("Patched launch is unavailable in this profile");
                vitaLaunchTitle = patchedGame.title();
                dev.vitanative.library.DeviceReport.recordGameStage(this, vitaLaunchTitle, false);
                for (var entry : patchedGame.environment().entrySet())
                    if (!GpuAttributionTrial.reservedEnv(entry.getKey())) Os.setenv(entry.getKey(), entry.getValue(), true);
                configureVulkanBackend();
                Os.unsetenv("RECOMP_TEXTURE_PACK");
                Os.unsetenv("VITANATIVE_TEXTURE_DUMP_DIR");
                dev.vitanative.library.TextureFiltering.configure(this, new org.json.JSONObject());
                dev.vitanative.library.AntiAliasing.configure(this, null);
                dev.vitanative.library.ImageScaling.configureMode(this, null);
                Os.unsetenv("VITANATIVE_GRAPHICS_ACCURACY");
                try { gpuMemory = dev.vitanative.library.GpuMemory.configure(this); }
                catch (Exception e) { Log.w(TAG, "GPU memory budget unavailable", e); }
                try { dev.vitanative.library.CpuScheduling.configure(this); }
                catch (Exception e) { Log.w(TAG, "CPU scheduling unavailable", e); }
                try { dev.vitanative.library.WorkerPolicy.configure(this); }
                catch (Exception e) { Log.w(TAG, "Worker policy unavailable", e); }
                Os.setenv("RECOMP_OSD", "0", true);
                getIntent().putExtra("vita_profile", patchedGame.profile());
                dev.vitanative.library.ControllerProfiles.configure(this);
                dev.vitanative.library.TouchMotionOptions.configure(this);
                dev.vitanative.library.GameplayHotkeys.configure(this);
                menuActivation = dev.vitanative.library.QuickMenuActivation.configure(this);
                performanceLog = dev.vitanative.library.PerformanceLog.configure(this,patchedGame.title(),patchedGame.profile());
                args.addAll(patchedGame.arguments());
            } catch (Exception invalid) {
                stopBeforeSDL = true;
            }
            if (!stopBeforeSDL) initializeGameplayOrientation();
            super.onCreate(state);
            if (stopBeforeSDL) {
                Toast.makeText(this, "Patch launch expired or could not start. Choose Play patched again.",
                        Toast.LENGTH_LONG).show();
                finish();
            } else if (!isFinishing()) {
                gameHud = new dev.vitanative.library.GameHud(this,performanceLog);
                installMenuActivation();
            }
            return;
        }
        if (getIntent().getStringExtra("vita_profile") == null) {
            getIntent().putExtra("vita_profile", dev.vitanative.library.UserProfiles.activeId(this));
        }
        String requestedTitle = getIntent().getStringExtra("experimental_title");
        boolean preparedOnly = dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this);
        if (!dev.vitanative.library.HostedBuild.canEnterHostedAcknowledged(this, requestedTitle, getIntent().getStringExtra("vita_profile"))
                || preparedOnly && getIntent().hasExtra(dev.vitanative.library.GameExecRoute.EXTRA)) {
            stopBeforeSDL = true;
            super.onCreate(state);
            Toast.makeText(this, "Selected game is unavailable. Reopen from the library.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (preparedOnly) getIntent().putExtra("prepared_build", true);
        vitaLaunchTitle = requestedTitle == null ? "PCSE00240" : requestedTitle;
        dev.vitanative.library.DeviceReport.recordGameStage(this, vitaLaunchTitle, false);
        initializeGameplayOrientation();
        if (getIntent().hasExtra(dev.vitanative.library.GameExecRoute.EXTRA)) {
            try {
                if (state != null) throw new java.io.IOException("Expired engine launch");
                if (!dev.vitanative.library.GameExecRoute.TITLE.equals(hostedTitle()))
                    throw new java.io.IOException("Final Fantasy's stock build is unavailable");
                // Recovery must complete under the lock before the ticket and
                // engine identity are validated against the selected generation.
                saveSession = new dev.vitanative.library.HostedSaves(getFilesDir(), hostedTitle(), getIntent().getStringExtra("vita_profile")).openSession();
                var next = dev.vitanative.library.GameExecRoute.consume(this,
                        getIntent().getBundleExtra(dev.vitanative.library.GameExecRoute.EXTRA));
                getIntent().removeExtra(dev.vitanative.library.GameExecRoute.EXTRA);
                for (var entry : next.environment().entrySet())
                    if (!GpuAttributionTrial.reservedEnv(entry.getKey())) Os.setenv(entry.getKey(), entry.getValue(), true);
                Os.setenv("VITANATIVE_EXEC_ARGS_V1", next.startupHex(), true);
                Os.setenv("VITA_NATIVE_EXEC_ENGINE", "1", true);
                args.addAll(java.util.Arrays.asList(next.arguments()));
                vitaSecondaryEngine = true;
            } catch (Exception | LinkageError unavailable) {
                Log.w(TAG, "Private engine launch expired or failed", unavailable);
                if (saveSession != null) {
                    try { saveSession.close(); }
                    catch (java.io.IOException error) { Log.w(TAG, "Could not close the save session", error); }
                    saveSession = null;
                }
                stopBeforeSDL = true;
                super.onCreate(state);
                Toast.makeText(this, "The Final Fantasy engine could not start. Reopen from the library.",
                        Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }
        try { if (!vitaSecondaryEngine) prepare(); } catch (Exception e) { Log.e(TAG, "the game's start could not be prepared", e);
            if (preparedOnly || requestedTitle != null || getIntent().getBooleanExtra("prepared_build", false)) {
                stopBeforeSDL = true;
                super.onCreate(state);
                Toast.makeText(this, "Selected build is unavailable.", Toast.LENGTH_LONG).show();
                finish();
                return;
            } }
        try { applyVitaNativeGraphics(); } catch (Exception e) {
            Log.w(TAG, "Could not apply Vita Native graphics", e);
        }
        try {
            dev.vitanative.library.TextureFiltering.configure(this, new org.json.JSONObject());
            applyVitaNativeOptions();
        } catch (Exception e) { Log.w(TAG, "Vita Native options unavailable", e); }
        // Apply independently of cache availability before loading SDL.
        try { dev.vitanative.library.ScreenFit.configure(this); }
        catch (Exception e) { Log.w(TAG, "Vita Native picture settings unavailable", e); }
        try { dev.vitanative.library.PresentationSettings.configure(this); }
        catch (Exception e) { Log.w(TAG, "Vita Native presentation settings unavailable", e); }
        try { dev.vitanative.library.GraphicsAccuracy.configure(this); }
        catch (Exception e) { Log.w(TAG, "Vita Native accuracy settings unavailable", e); }
        try { gpuMemory = dev.vitanative.library.GpuMemory.configure(this); }
        catch (Exception e) { Log.w(TAG, "GPU memory budget unavailable", e); }
        try { dev.vitanative.library.CpuScheduling.configure(this); }
        catch (Exception e) { Log.w(TAG, "CPU scheduling unavailable", e); }
        try { dev.vitanative.library.GameFrameRates.apply(this, rateVariant); }
        catch (Exception error) {
            Log.w(TAG, "Could not apply the game frame rate", error);
            if (rateVariant != null) {
                stopBeforeSDL = true;
                super.onCreate(state);
                Toast.makeText(this, dev.vitanative.library.R.string.frame_variant_unavailable, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }
        configureProjectMenu();
        try {
            configureVulkanBackend();
        } catch (android.system.ErrnoException error) {
            Log.w(TAG, "Could not configure Vulkan-only rendering", error);
            stopBeforeSDL = true;
            super.onCreate(state);
            Toast.makeText(this, dev.vitanative.library.R.string.graphics_vulkan_start_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        final boolean trialSystemDriver = getIntent().getStringExtra(DriverStore.EXTRA_DRIVER) == null && !getIntent().getBooleanExtra("vita_driver_fallback_notice",false);
        if (!prepareDriver()) {
            stopBeforeSDL = true;
            super.onCreate(state);
            if (driverRetryWithSystem && getIntent().getStringExtra("vita_profile") != null
                    && getIntent().getStringExtra("vita_profile").equals(dev.vitanative.library.UserProfiles.activeId(this))) {
                var restart = new Intent().setClassName(getPackageName(), "dev.vitanative.library.GameRestartActivity")
                        .putExtra("title_id", hostedTitle()).putExtra("old_pid", android.os.Process.myPid())
                        .putExtra("origin", ":game").putExtra("driver_recovery_retry", true)
                        .putExtra("profile", getIntent().getStringExtra("vita_profile"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                attachLibraryReturnIdentity(restart);
                Toast.makeText(this, dev.vitanative.library.R.string.driver_retry_system, Toast.LENGTH_LONG).show();
                startActivity(restart);
            } else Toast.makeText(this, dev.vitanative.library.R.string.driver_retry_manual, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        GpuAttributionTrial.Mode selectedTrial = GpuAttributionTrial.Mode.NONE;
        // Fresh process only, after system-driver selection, before SDL. Both
        // tickets are consumed once; any conflict selects neither experiment.
        if (firstTrialActivity && trialArmingSafe[0] && state == null && !vitaSecondaryEngine
                && requestedTitle != null && getIntent().getBundleExtra("dev.vitanative.graphics.v1") != null
                && trialSystemDriver && "system".equals(getIntent().getStringExtra("vita_cache_driver"))) {
            String profile = getIntent().getStringExtra("vita_profile");
            if (profile != null && profile.equals(dev.vitanative.library.UserProfiles.activeId(this))) {
                boolean capable = getIntent().getBooleanExtra("prepared_build",false)
                        && GpuAttributionCapability.available(this,profile);
                selectedTrial=GpuAttributionTrial.select(getCacheDir().toPath(),profile,requestedTitle,
                        getIntent().getStringExtra("vita_cache_version"),System.currentTimeMillis(),true,true,capable,
                        GpuAttributionCapability.startupLoggerOff(getIntent().getBundleExtra("dev.vitanative.graphics.v1")));
                if (selectedTrial!=GpuAttributionTrial.Mode.ATTRIBUTION && !GpuAttributionTrial.activate(trialEnv,selectedTrial,false)) {
                    stopBeforeSDL=true; super.onCreate(state);
                    Toast.makeText(this,"Could not safely clear trial environment. Reopen the game.",Toast.LENGTH_LONG).show();
                    finish(); return;
                }
            }
        }
        if ("PCSE00293".equals(hostedTitle()) && Log.isLoggable("VitaFfxAudio", Log.DEBUG)) {
            try { Os.setenv("RECOMP_AUDIO_STATS", "1", true); }
            catch (android.system.ErrnoException error) { Log.w(TAG, "Audio diagnostics unavailable", error); }
        }
        if ("PCSA00011".equals(hostedTitle()) && Log.isLoggable("VitaGravityTexture", Log.DEBUG)) {
            try { Os.setenv("VITANATIVE_GRAVITY_TEXTURE_TRACE", "1", true); }
            catch (android.system.ErrnoException error) { Log.w(TAG, "Texture diagnostics unavailable", error); }
        }
        if (Log.isLoggable("VitaPace", Log.DEBUG)) {
            try { Os.setenv("VITA_PACE_LOG", "1", true); }
            catch (android.system.ErrnoException error) { Log.w(TAG, "Timing log unavailable", error); }
        }
        try { dev.vitanative.library.TexturePacks.configure(this, hostedTitle()); }
        catch (Exception unavailable) {
            Log.w(TAG, "Optional texture packs unavailable; use original textures", unavailable);
            if (!(unavailable instanceof IllegalArgumentException))
                Toast.makeText(this, dev.vitanative.library.R.string.texture_pack_launch_fallback, Toast.LENGTH_LONG).show();
        }
        dev.vitanative.library.ShaderCache.configure(this, hostedTitle());
        // Worker limits are independent of cache/driver setup. Apply last
        // so the predicted-build lane cannot undo the chosen compile cap.
        try { dev.vitanative.library.WorkerPolicy.configure(this); }
        catch (Exception e) { Log.w(TAG, "Worker policy unavailable", e); }
        dev.vitanative.library.ControllerProfiles.configure(this);
                dev.vitanative.library.TouchMotionOptions.configure(this);
                dev.vitanative.library.GameplayHotkeys.configure(this);
                menuActivation = dev.vitanative.library.QuickMenuActivation.configure(this);
        if (selectedTrial==GpuAttributionTrial.Mode.ATTRIBUTION) {
            performanceLog = dev.vitanative.library.PerformanceLog.configureQaNativeOnly(this,hostedTitle(),getIntent().getStringExtra("vita_profile"));
            if (!GpuAttributionTrial.activate(trialEnv,selectedTrial,performanceLog!=null)) {
                stopBeforeSDL=true;super.onCreate(state);
                Toast.makeText(this,"Could not safely clear trial environment. Reopen the game.",Toast.LENGTH_LONG).show();
                finish();return;
            }
            if (performanceLog==null || !"1".equals(Os.getenv(GpuAttributionTrial.ENV)))
                Toast.makeText(this,"QA GPU timing observation unavailable; game will run normally.",Toast.LENGTH_LONG).show();
            else vitaQaObservation=new GpuAttributionTrial.Observation(android.os.SystemClock.elapsedRealtime());
        } else performanceLog = dev.vitanative.library.PerformanceLog.configure(this,hostedTitle(),getIntent().getStringExtra("vita_profile"));
        hostedPlayLock = dev.vitanative.library.GameplayBuildLock.acquire(getFilesDir().toPath());
        super.onCreate(state);
        if (!isFinishing()) {
            gameHud = new dev.vitanative.library.GameHud(this,performanceLog);
                installMenuActivation();
            dev.vitanative.library.DriverLaunchRecovery.observeFirstFrame(this, driverAttempt);
            if (!vitaSecondaryEngine && getIntent().getBooleanExtra("prepared_build", false))
                dev.vitanative.library.PreparedPlay.observeLaunch(this, hostedTitle(), saveSession);
        }
    }

    // Apply after all title/profile/engine environment options and before SDL
    // loads libraries. Only prepareDriver may set the custom Vulkan-loader path.
    private void configureVulkanBackend() throws android.system.ErrnoException {
        Os.setenv("RECOMP_GFX", "gpu", true);
        Os.setenv("SDL_GPU_DRIVER", "vulkan", true);
        Os.unsetenv("NATIV_CUSTOM_VULKAN");
        Os.unsetenv("SDL_VULKAN_LIBRARY");
    }

    /** Called by the rebuilt native runtime before guest entry on device/swapchain
     * failure. Preserve the exact startup latch instead of switching drivers
     * in a process whose loader may already have changed Vulkan hooks. */
    public void onVitaVulkanStartupFailure(int stage) {
        if (stage < 1 || stage > 3) return;
        Log.e(TAG, "Vulkan-only startup stopped at stage " + stage);
        boolean latched = dev.vitanative.library.DriverLaunchRecovery.nativeStartupFailed(this, driverAttempt);
        int message = latched ? dev.vitanative.library.R.string.graphics_vulkan_custom_failed
                : dev.vitanative.library.R.string.graphics_vulkan_start_failed;
        runOnUiThread(() -> Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show());
    }

    /** Actual SDL startup result, reported before guest entry by the rebuilt native renderer. */
    public void onVitaPresentationConfigured(int requested, int active, int requestedFrames, int activeFrames, int supportMask) {
        dev.vitanative.library.PresentationSettings.report(this, requested, active, requestedFrames, activeFrames, supportMask);
    }

    /** Native selected-device fallback, before guest entry. */
    public void onVitaGraphicsAccuracyResolved(int requested, int active, int reason) {
        dev.vitanative.library.GraphicsAccuracy.report(this, requested, active, reason);
    }

    private void applyVitaNativeGraphics() throws android.system.ErrnoException {
        Bundle options = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        dev.vitanative.library.AntiAliasing.configure(this, options);
        dev.vitanative.library.ImageScaling.configureMode(this, options);
        if (options == null) return;
        applyChoice(options, "touch_controls", "RECOMP_OSB", "auto", "on", "off");
        applyChoice(options, "render_scale", "RECOMP_RENDER_SCALE", "1", "2", "3", "4", "5", "6");
        applyChoice(options, "sharpen", "RECOMP_SHARPEN", "0", "0.35", "0.75");
        Os.setenv("RECOMP_OSD", "0", true);
    }

    private void applyChoice(Bundle options, String key, String variable, String... values)
            throws android.system.ErrnoException {
        int choice = options.getInt(key, 0);
        if (choice < 1 || choice > values.length) return;
        String value = values[choice - 1];
        Os.setenv(variable, value, true);
        Log.i(TAG, "Vita Native graphics: " + key + "=" + value);
    }


    private void applyVitaNativeOptions() throws Exception {
        Bundle launch = getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (launch == null) return;
        String supplied = launch.getString("runtime_settings", "{}");
        if (supplied.length() > 32768) throw new IllegalArgumentException("Settings too large");
        org.json.JSONObject choices = new org.json.JSONObject(supplied);
        dev.vitanative.library.ImageScaling.configureSharpen(choices, launch.getInt("sharpen", 0));
        boolean enhancedTextures = dev.vitanative.library.TextureFiltering.available(this);
        dev.vitanative.library.TextureFiltering.configure(this, choices);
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
            if (!dev.vitanative.library.PostProcessingPolicy.approvedOption(option)) continue;
            String key = option.getString("key");
            // Frame timing is validated against the actual launched profile,
            // exact compiled variant and physical display by GameFrameRates.
            if ("frame_rate".equals(key) || "sharpen".equals(key) || "aspect".equals(key) || "aspect_ratio".equals(key)
                    || "present_mode".equals(key) || "frames_in_flight".equals(key) || "texture_lod_bias".equals(key)
                    || enhancedTextures && "anisotropy".equals(key) || !choices.has(key)) continue;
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
        dev.vitanative.library.AudioSettings.configure(this,choices);
    }

    private dev.vitanative.library.GameFrameRates.Variant rateVariant;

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

    private dev.vitanative.library.GameHud gameHud;
    private dev.vitanative.library.DriverLaunchRecovery.Attempt driverAttempt;
    private boolean driverRetryWithSystem;
    private void useSystemDriver() {
        getIntent().removeExtra(DriverStore.EXTRA_DRIVER);
        getIntent().putExtra("vita_cache_driver", "system").putExtra("vita_driver_name", "System driver");
    }

    private boolean prepareDriver() {
        String id = getIntent().getStringExtra(DriverStore.EXTRA_DRIVER);
        if (id == null) {
            Log.i(TAG, "Using the system Vulkan driver");
            if (getIntent().getBooleanExtra("vita_driver_fallback_notice", false))
                Toast.makeText(this, dev.vitanative.library.R.string.driver_fallback_system, Toast.LENGTH_LONG).show();
            return true;
        }
        String revision = getIntent().getStringExtra(dev.vitanative.library.DriverLaunchRecovery.REVISION);
        if (!dev.vitanative.library.DriverLaunchRecovery.loaderAvailable(this)
                || dev.vitanative.library.DriverLaunchRecovery.blocked(this, hostedTitle(), revision)) {
            useSystemDriver();
            Toast.makeText(this, dev.vitanative.library.R.string.driver_fallback_system, Toast.LENGTH_LONG).show();
            return true;
        }
        DriverStore.Driver driver = new DriverStore(this).find(id);
        if (driver == null) {
            dev.vitanative.library.DriverLaunchRecovery.failed(this, hostedTitle(), revision, "import");
            useSystemDriver();
            Toast.makeText(this, dev.vitanative.library.R.string.driver_fallback_system, Toast.LENGTH_LONG).show();
            return true;
        }
        if (revision != null) {
            driverAttempt = dev.vitanative.library.DriverLaunchRecovery.begin(this, hostedTitle(), revision);
            if (driverAttempt == null) {
                useSystemDriver();
                Toast.makeText(this, dev.vitanative.library.R.string.driver_fallback_system, Toast.LENGTH_LONG).show();
                return true;
            }
        }
        try {
            String hooks = getApplicationInfo().nativeLibraryDir + File.separator;
            System.loadLibrary("nativ_vulkan");
            if (DriverStore.activate(hooks, driver.directory.getAbsolutePath() + File.separator,
                                     driver.library, driver.family)) {
                Os.setenv("SDL_VULKAN_LIBRARY", hooks + DriverStore.LOADER, true);
                Os.setenv("NATIV_CUSTOM_VULKAN", "1", true);
                return true;
            }
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "Could not start the selected Vulkan driver", e);
        }
        // A failed custom loader may have changed process-local Vulkan hooks.
        // Never try system Vulkan inside that potentially contaminated process.
        driverRetryWithSystem = dev.vitanative.library.DriverLaunchRecovery.failed(this, hostedTitle(), revision, "activate");
        if (revision == null) new DriverStore(this).select(null); // legacy setup selection only
        useSystemDriver();
        return false;
    }

    private dev.vitanative.library.PatchPlayActivity.Prepared patchedGame;
    private boolean stopBeforeSDL;
    private dev.vitanative.library.GpuMemory gpuMemory;
    private dev.vitanative.library.ThermalWarnings thermalWarnings;
    private dev.vitanative.library.BatteryWarnings batteryWarnings;
    private dev.vitanative.library.PerformanceLog performanceLog;
    @Override protected boolean vitaStopBeforeSDL() { return stopBeforeSDL; }

    private java.nio.channels.FileChannel saveSession;
    private dev.vitanative.library.HostedPlaytime playtime;

    private String hostedTitle() {
        if (vitaLaunchTitle != null) return vitaLaunchTitle;
        if (patchedGame != null) return patchedGame.title();
        // Only pre-launch/failed-launch code reaches this fallback.
        return "PCSE00240";
    }

    @Override protected boolean vitaKeepImmersive() { return true; }

    private void vitaRestoreImmersiveGame() {
        if (!hasWindowFocus() || isFinishing()) return;
        android.view.WindowInsetsController bars = getWindow().getInsetsController();
        if (bars == null) return;
        bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(android.view.WindowInsets.Type.systemBars());
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        if(!focused)cancelMenuInput();
        super.onWindowFocusChanged(focused);
        // Focus changes alone do not imply backgrounding (our own dialogs
        // also take focus). Recheck the actual device sleep/keyguard state.
        vitaUpdateForeground();
        if (focused) {
            vitaRestoreImmersiveGame();
            vitaShowBackgroundResume();
        }
    }

    private boolean vitaScreenReceiverRegistered, vitaScreenOffSignal;
    private final android.content.BroadcastReceiver vitaScreenReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (!vitaScreenReceiverRegistered || stopBeforeSDL || isFinishing() || isDestroyed()) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                vitaScreenOffSignal = true;
                // The explicit system event latches the hold even if a rapid
                // wake/unlock has already advanced the sampled device state.
                vitaLeaveForeground();
                // If delivery was late, re-evaluate active/unlocked state
                // now; the background Resume latch still prevents playback.
                if (vitaDeviceAllowsPlay()) vitaUpdateForeground();
            } else if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                vitaScreenOffSignal = false;
                vitaUpdateForeground();
            }
        }
    };

    private boolean vitaDeviceAllowsPlay() {
        boolean interactive = !vitaScreenOffSignal;
        try {
            var power = getSystemService(android.os.PowerManager.class);
            if (power != null) interactive = power.isInteractive();
        } catch (RuntimeException unavailable) {
            // The protected screen broadcasts and lifecycle remain fallback.
        }
        if (!interactive) return false;
        try {
            var keyguard = getSystemService(android.app.KeyguardManager.class);
            // Treat even a swipe-only keyguard as locked. Screen on is not
            // equivalent to unlock, and we never request keyguard dismissal.
            if (keyguard != null && keyguard.isKeyguardLocked()) return false;
        } catch (RuntimeException unavailable) { /* Activity lifecycle remains the fallback. */ }
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (stopBeforeSDL || vitaScreenReceiverRegistered || isFinishing() || isDestroyed()) return;
        var filter = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33)
                registerReceiver(vitaScreenReceiver,filter,android.content.Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(vitaScreenReceiver,filter);
            vitaScreenReceiverRegistered = true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG,"Screen-event receiver unavailable; using lifecycle and device state",unavailable);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        vitaActivityResumed = true;
        vitaUpdateForeground();
    }

    @Override
    public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        // Android 10+ can keep several activities resumed in split-screen
        // or on separate displays. Only the top-resumed game is active.
        vitaTopResumed = top;
        vitaUpdateForeground();
    }

    private dev.vitanative.library.GameplayAudioFocus gameplayAudioFocus;
    private void vitaUpdateForeground() {
        if (stopBeforeSDL || isFinishing() || isDestroyed()) return;
        if (!vitaActivityResumed || !vitaTopResumed || !vitaDeviceAllowsPlay()) {
            vitaLeaveForeground();
            return;
        }
        if (vitaForeground) return;
        vitaForeground = true;
        if(gameplayAudioFocus!=null)gameplayAudioFocus.resume();
        // Clear only the lifecycle gate. A background-visit/manual hold
        // stays latched until the player explicitly selects Resume.
        vitaLifecycleHold = false;
        vitaApplyHold();
        if (vitaLegacyLifecyclePaused) {
            vitaLegacyLifecyclePaused = false;
            resumeNativeThread();
        }
        if (!stopBeforeSDL && gpuMemory != null) gpuMemory.resume();
        if (deviceMotion == null) deviceMotion = new dev.vitanative.library.DeviceMotionBridge(this);
        deviceMotion.resume();
        if (!stopBeforeSDL && !isFinishing()) {
            if (thermalWarnings == null) thermalWarnings = new dev.vitanative.library.ThermalWarnings(this);
            thermalWarnings.resume();
            if (batteryWarnings == null) batteryWarnings = new dev.vitanative.library.BatteryWarnings(this);
            batteryWarnings.resume();
        }
        vitaRestoreImmersiveGame();
        if (gameHud != null) gameHud.setForeground(true);
        if (saveSession != null || patchedGame != null) {
            if (playtime == null) playtime = new dev.vitanative.library.HostedPlaytime(this, hostedTitle());
        }
        vitaPauseChanged(vitaNativeHoldApplied);
        vitaShowBackgroundResume();
        vitaStartHostedExitPolling();
    }

    private void vitaLeaveForeground() {
        boolean wasForeground = vitaForeground;
        if (wasForeground) vitaQaEnd();
        vitaForeground = false;
        vitaLifecycleHold = true;
        // Acquire both guest clock and private SDL audio hold before other
        // lifecycle work. A menu dismissal cannot clear this owner.
        vitaApplyHold();
        if(gameplayAudioFocus!=null)gameplayAudioFocus.pause();
        if (wasForeground && vitaHostedPauseEnabled() && vitaHoldBridgeAvailable) {
            vitaBackgroundResumeRequired = true;
            vitaHoldGame(true);
            if (!vitaHoldBridgeAvailable || !vitaSessionHeld) vitaBackgroundResumeRequired = false;
        }
        vitaDismissBackgroundResume();
        if (!vitaHoldBridgeAvailable && !stopBeforeSDL && !isFinishing() && !isDestroyed()) {
            // Archived native lacks the guest hold JNI. Preserve SDL's own
            // best-effort lifecycle pause even for multi-resume top loss.
            pauseNativeThread();
            vitaLegacyLifecyclePaused = true;
        }
        if (!wasForeground) return;
        getWindow().getDecorView().removeCallbacks(vitaHostedExitPoll);
        cancelMenuInput();
        if (batteryWarnings != null) batteryWarnings.pause();
        if (thermalWarnings != null) thermalWarnings.pause();
        if (gpuMemory != null) gpuMemory.pause();
        if (deviceMotion != null) deviceMotion.pause();
        cancelGameplayVibration();
        if (gameHud != null) gameHud.setForeground(false);
        if (vitaCapture != null) vitaCapture.pause();
        if (playtime != null) playtime.pause();
    }

    @Override
    public void onPause() {
        vitaActivityResumed = false;
        vitaLeaveForeground();
        super.onPause();
    }

    @Override
    protected void onStop() {
        // Idempotent fallback for activity visibility/lifecycle changes.
        vitaActivityResumed = false;
        vitaLeaveForeground();
        super.onStop();
    }

    @Override
    public void loadLibraries() {
        dev.vitanative.library.NativeNoticeSettings.configureNative(this, getIntent().getStringExtra("vita_profile"));
        dev.vitanative.library.NativeRenderSettings.configure(this);
        if (this instanceof PatchedNativActivity) {
            if (patchedGame == null || stopBeforeSDL) throw new IllegalStateException("No isolated patch session.");
            dev.vitanative.library.DeviceReport.recordGameStage(this, hostedTitle(), false);
            super.loadLibraries();
            dev.vitanative.library.DeviceReport.recordGameStage(this, hostedTitle(), true);
            vitaPrimePauseBridge();
            return;
        }
        try {
            var saves = new dev.vitanative.library.HostedSaves(getFilesDir(), hostedTitle(), getIntent().getStringExtra("vita_profile"));
            if (saveSession == null) saveSession = saves.openSession();
            saves.mountForPlay();
            dev.vitanative.library.TrophyProgress.mount(this, hostedTitle(), getIntent().getStringExtra("vita_profile"));
            dev.vitanative.library.AchievementChime.configureNative(this, getIntent().getStringExtra("vita_profile"));
            if (getIntent().getBooleanExtra("vita_backup", false)) {
                try { saves.requestAutomaticBackup(); }
                catch (java.io.IOException unavailable) { Log.w(TAG, "Could not queue backup", unavailable); }
            }
            dev.vitanative.library.DeviceReport.recordGameStage(this, hostedTitle(), false);
        } catch (java.io.IOException error) {
            if (saveSession != null) try { saveSession.close(); } catch (java.io.IOException ignored) {}
            throw new IllegalStateException(error.getMessage(), error);
        }
        String runtimeLaunch = null;
        try {
            runtimeLaunch = dev.vitanative.library.RuntimeFirstStop.begin(getFilesDir(), hostedTitle());
        } catch (java.io.IOException | RuntimeException ignored) {
            Log.w(TAG, "Could not start runtime launch evidence");
        }
        try {
            if (runtimeLaunch == null) Os.unsetenv("VITANATIVE_RUNTIME_LAUNCH");
            else Os.setenv("VITANATIVE_RUNTIME_LAUNCH", runtimeLaunch, true);
        } catch (android.system.ErrnoException ignored) { Log.w(TAG, "Runtime launch evidence unavailable"); }
        super.loadLibraries();
        dev.vitanative.library.DeviceReport.recordGameStage(this, hostedTitle(), true);
        vitaPrimePauseBridge();
    }

    private dev.vitanative.library.GameplayBuildLock hostedPlayLock;

    @Override
    protected void onDestroy() {
        vitaQaEnd();
        if (hostedPlayLock != null) hostedPlayLock.close();
        if(gameplayAudioFocus!=null)gameplayAudioFocus.pause();
        if (controllerInputManager != null) {
            try{controllerInputManager.unregisterInputDeviceListener(controllerDeviceListener);}
            catch(RuntimeException unavailable){Log.w(TAG,"Controller listener already detached",unavailable);}
            controllerInputManager = null;
        }
        if(menuChord!=null)menuChord.cancelAll();
        if (vitaScreenReceiverRegistered) {
            vitaScreenReceiverRegistered = false;
            try { unregisterReceiver(vitaScreenReceiver); }
            catch (RuntimeException unavailable) { /* already detached */ }
        }
        vitaDismissBackgroundResume();
        getWindow().getDecorView().removeCallbacks(vitaHostedExitPoll);
        // SDL nativeSendQuit is mandatory lifecycle teardown, not a user
        // close-menu request. Permit it before SDLActivity joins the thread.
        if (vitaHostExitBridgeEnabled) {
            try { vitaAllowLifecycleTeardown(); }
            catch (UnsatisfiedLinkError unavailable) { Log.w(TAG,"Partial hosted exit bridge",unavailable); }
        }
        if (deviceMotion != null) deviceMotion.pause();
        cancelGameplayVibration();
        if (performanceLog != null) performanceLog.close();
        if (batteryWarnings != null) batteryWarnings.pause();
        if (thermalWarnings != null) thermalWarnings.pause();
        if (gpuMemory != null) gpuMemory.pause();
        super.onDestroy();
        if (vitaCapture != null) vitaCapture.close();
        if (patchedGame != null) {
            try { patchedGame.close(); }
            catch (java.io.IOException error) { Log.w(TAG, "Could not close patched session", error); }
        }
        if (saveSession != null) {
            try { saveSession.close(); }
            catch (java.io.IOException error) { Log.w(TAG, "Could not close the save session", error); }
        }
        // Vulkan loader and driver globals are scoped to :game. Restart that process for the next Play.
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    protected String[] getArguments() { return args.toArray(new String[0]); }

    private static String read(InputStream in) throws Exception {
        StringBuilder s = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
        }
        return s.toString();
    }

    private void prepare() throws Exception {
        AssetManager am = getAssets();
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)
                && getIntent().getStringExtra("experimental_title") == null)
            throw new java.io.IOException("A verified prepared build is required.");
        // Hold the title lock from descriptor selection through SDL teardown. Otherwise
        // a switch or removal can race the reads before loadLibraries acquires it.
        if (getIntent().getStringExtra("experimental_title") != null && saveSession == null)
            saveSession = new dev.vitanative.library.HostedSaves(getFilesDir(), hostedTitle(),
                    getIntent().getStringExtra("vita_profile")).openSession();
        if ((dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this)
                || getIntent().getBooleanExtra("prepared_build", false))
                && !dev.vitanative.library.HostedBuild.canLaunchPreparedAcknowledged(this, getIntent().getStringExtra("experimental_title"), getIntent().getStringExtra("vita_profile")))
            throw new java.io.IOException("Prepared build is unavailable.");
        if (dev.vitanative.library.HostedBuild.requiresPreparedLaunch(this))
            dev.vitanative.library.HostedBuild.verifyPriorPreparedLaunchLocked(this,
                    getIntent().getStringExtra("experimental_title"), getIntent().getStringExtra("vita_profile"));
        if (getIntent().getStringExtra("experimental_title") != null) {
            if (!dev.vitanative.library.HostedBuild.canLaunchGenerated(this, hostedTitle()))
                throw new java.io.IOException("Selected generated build is unavailable.");
            File data = new File(getFilesDir(), "games/" + hostedTitle());
            File images = dev.vitanative.library.HostedBuild.generatedModules(this, hostedTitle());
            rateVariant = getIntent().getBooleanExtra("prepared_build", false)
                    ? null : dev.vitanative.library.GameFrameRates.variant(this, hostedTitle());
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
        File data = new File(getFilesDir(), "games/PCSE00240");
        File files = new File(data, "nativ");
        new File(data, "fs").mkdirs();
        // the images once per APK: assets/nativ/stamp.txt names its build
        String stamp = read(am.open("nativ/stamp.txt"));
        File have = new File(files, "stamp.txt");
        if (!have.isFile() || !read(new java.io.FileInputStream(have)).equals(stamp)) {
            files.mkdirs();
            byte[] buf = new byte[1 << 20];
            for (String n : am.list("nativ")) {
                if (n.equals("stamp.txt")) continue;
                try (InputStream in = am.open("nativ/" + n); OutputStream out = new FileOutputStream(new File(files, n + ".part"))) {
                    for (int k; (k = in.read(buf)) > 0; ) out.write(buf, 0, k);
                }
                if (!new File(files, n + ".part").renameTo(new File(files, n))) throw new Exception("can't place " + n);
            }
            try (OutputStream out = new FileOutputStream(have)) { out.write(stamp.getBytes(StandardCharsets.UTF_8)); }
            Log.i(TAG, "the game's images copied to " + files);
        }
        Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);
        File moduleDir = new File(data, "modules");
        File module = new File(moduleDir, "libvitanative_muramasa.so");
        boolean built = module.isFile();
        for (String image : new String[]{"game.img", "libc.img", "libfios2.img", "libgpu_es4.img", "libgxm_es4.img"}) {
            built &= new File(moduleDir, image).isFile();
        }
        if (built) Os.setenv("VITANATIVE_GAME_MODULE", module.getAbsolutePath(), true);
        else Os.unsetenv("VITANATIVE_GAME_MODULE");
        File imageDir = built ? moduleDir : files;

        readLaunch(am.open("nativ/launch.txt"), imageDir, data);
    }

    private void readLaunch(InputStream launch, File imageDir, File data) throws Exception {
        for (String l : read(launch).split("\n")) {
            String v = l.length() > 4 ? l.substring(4).replace("$FILES", imageDir.getAbsolutePath()).replace("$DATA", data.getAbsolutePath()) : "";
            if (l.startsWith("arg ")) args.add(v);
            else if (l.startsWith("env ") && v.indexOf('=') > 0) {
                String key=v.substring(0,v.indexOf('='));
                if(!GpuAttributionTrial.reservedEnv(key)) Os.setenv(key,v.substring(v.indexOf('=')+1),true);
            }
        }
        Log.i(TAG, "data folder " + data + ", " + args.size() + " arguments");
    }

    private int vitaEdge;
    private float vitaEdgeX, vitaEdgeY;
    private long vitaEdgeStart;
    private dev.vitanative.library.QuickMenuActivation.Config menuActivation = dev.vitanative.library.QuickMenuActivation.defaults();
    private dev.vitanative.library.QuickMenuActivation.Chord menuChord;
    private dev.vitanative.library.GameplayHotkeys.Dispatch gameplayHotkeys;
    private native boolean vitaToggleDirectTouchPanel();
    private native void vitaRequestCaptureFrame();

    private boolean hotkeyAllowed(dev.vitanative.library.GameplayHotkeys.Action action) {
        if(!vitaForeground||vitaBackgroundResumeRequired||vitaPanel||vitaQuickDialog||vitaNativeMenuPending
                ||vitaExitPending||vitaExitConfirm||vitaLanguagePrompt||vitaQuickOpen()||isFinishing()||isDestroyed())return false;
        return !vitaSessionHeld||action==dev.vitanative.library.GameplayHotkeys.Action.PAUSE_RESUME
                ||action==dev.vitanative.library.GameplayHotkeys.Action.QUICK_MENU
                ||action==dev.vitanative.library.GameplayHotkeys.Action.RESTART||action==dev.vitanative.library.GameplayHotkeys.Action.EXIT;
    }
    private void runHotkey(dev.vitanative.library.GameplayHotkeys.Action action) {
        if(!hotkeyAllowed(action))return;
        switch(action){
            case QUICK_MENU -> activateQuickMenu();
            case PAUSE_RESUME -> {
                if(vitaHoldBridgeAvailable)vitaHoldGame(!vitaSessionHeld);
                else Toast.makeText(this,R.string.menu_pause_unavailable,Toast.LENGTH_SHORT).show();
            }
            case SCREENSHOT -> captureTools().capture(false);
            case CLIP -> captureTools().capture(true);
            case OVERLAY -> {if(gameHud!=null)gameHud.toggleOverlay();}
            case FRAME_GENERATION -> vitaOpenHostedSettings("Performance"); // engine changes require Save/restart
            case FPS_LIMIT -> {if(!dev.vitanative.library.LiveGraphics.cycleHotkey(this,true))vitaOpenHostedSettings("Performance");}
            case RESOLUTION -> {if(!dev.vitanative.library.LiveGraphics.cycleHotkey(this,false))vitaOpenHostedSettings("Display");}
            case RECENTER -> dev.vitanative.library.DeviceMotionBridge.recenterNow(this);
            case TOUCH_MODE -> {
                try{boolean rear=vitaToggleDirectTouchPanel();Toast.makeText(this,rear?"Rear touch":"Front touch",Toast.LENGTH_SHORT).show();}
                catch(UnsatisfiedLinkError older){Toast.makeText(this,"Touch-panel switching requires the updated native runtime.",Toast.LENGTH_SHORT).show();}
            }
            case RESTART -> vitaConfirmSessionEnd(true);
            case EXIT -> vitaConfirmSessionEnd(false);
        }
    }
    private android.hardware.input.InputManager controllerInputManager;
    private final android.hardware.input.InputManager.InputDeviceListener controllerDeviceListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id) { /* SDL chooses on fresh input. */ }
                @Override public void onInputDeviceRemoved(int id) { cancelControllerInput(id); }
                @Override public void onInputDeviceChanged(int id) { cancelControllerInput(id); }
            };
    private void cancelControllerInput(int id) {
        if(menuChord!=null)menuChord.cancelDevice(id);
        if(gameplayHotkeys!=null)gameplayHotkeys.removeDevice(id);
        if(menuKeyboardDevice==id){menuKeyboardDevice=-1;menuKeyboardCode=0;}
        // Disconnect is input cleanup only: never take a gameplay hold or open a menu.
    }
    private android.widget.Button floatingMenu;
    private int menuKeyboardDevice=-1,menuKeyboardCode;
    private boolean vitaPanel, vitaSwipeConsumed;
    private boolean vitaQuickStateAvailable = true;
    // Manual/background pause and transient menu pause are independent owners.
    private boolean vitaSessionHeld, vitaMenuHeld, vitaNativeHoldApplied, vitaForeground;
    private boolean vitaActivityResumed, vitaTopResumed, vitaLegacyLifecyclePaused;
    // Gate startup and all inactive lifecycle intervals independently of
    // the latched Resume button and temporary menu holds.
    private boolean vitaLifecycleHold = true;
    private boolean vitaHoldBridgeAvailable = true, vitaResumeKeyDown, vitaExitConfirm;
    private android.widget.FrameLayout vitaResumeOverlay;
    private android.app.Dialog vitaBackgroundResumeDialog;
    private boolean vitaBackgroundResumeRequired;

    private boolean vitaResumeScreenReady() {
        return vitaForeground && vitaActivityResumed && vitaTopResumed && vitaDeviceAllowsPlay() && !vitaLifecycleHold
                && vitaSessionHeld && vitaBackgroundResumeRequired && !vitaExitPending
                && !isFinishing() && !isDestroyed();
    }

    private void vitaDismissBackgroundResume() {
        android.app.Dialog existing = vitaBackgroundResumeDialog;
        vitaBackgroundResumeDialog = null;
        if (existing != null) existing.dismiss();
    }

    private void vitaShowBackgroundResume() {
        if (!vitaResumeScreenReady() || (vitaBackgroundResumeDialog != null && vitaBackgroundResumeDialog.isShowing())) return;
        // One modal control above any previously open settings/confirmation
        // windows. Do not discard edits or implicitly confirm a restart.
        var dialog = new android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        var cover = new android.widget.FrameLayout(this);
        var visuals=dev.vitanative.library.HostedMenuVisuals.read(this);
        cover.setBackgroundColor((visuals.panel()&0x00ffffff)|0xe8000000);
        cover.setClickable(true);
        cover.setAccessibilityPaneTitle(getString(R.string.quick_menu_resume));
        var button = new android.widget.Button(this);
        button.setText(R.string.quick_menu_resume);
        visuals.styleButton(button,true);
        button.setTextSize(visuals.sp(22));
        button.setMinHeight(Math.round(64 * getResources().getDisplayMetrics().density));
        int width = Math.round(176 * getResources().getDisplayMetrics().density);
        button.setContentDescription(getString(R.string.quick_menu_resume));
        cover.addView(button,new android.widget.FrameLayout.LayoutParams(width,-2,android.view.Gravity.CENTER));
        dialog.setContentView(cover);
        button.setOnClickListener(v -> {
            if (!vitaResumeScreenReady() || vitaBackgroundResumeDialog != dialog || !dialog.isShowing()) {
                vitaUpdateForeground();
                return;
            }
            vitaBackgroundResumeRequired = false;
            vitaHoldGame(false);
            if (vitaSessionHeld) {
                // Device may have locked between button validation and the
                // final hold-release validation. Keep explicit Resume armed.
                vitaBackgroundResumeRequired = true;
                vitaUpdateForeground();
                return;
            }
            vitaDismissBackgroundResume();
            vitaStartHostedExitPolling();
            vitaSyncQuickMenu();
        });
        // Do not accept a held key from before the app switch, a different
        // controller/key's release, or a canceled gesture as Resume.
        int[] pressed = {-1, -1};
        long[] downTime = {-1};
        dialog.setOnKeyListener((d,key,event) -> {
            if (key == android.view.KeyEvent.KEYCODE_VOLUME_UP || key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                    || key == android.view.KeyEvent.KEYCODE_VOLUME_MUTE) return false;
            boolean select = key == android.view.KeyEvent.KEYCODE_BUTTON_A || key == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || key == android.view.KeyEvent.KEYCODE_ENTER || key == android.view.KeyEvent.KEYCODE_SPACE;
            if (select && event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                pressed[0]=event.getDeviceId(); pressed[1]=key; downTime[0]=event.getDownTime();
            } else if (event.getAction()==android.view.KeyEvent.ACTION_UP) {
                boolean match=select&&pressed[0]==event.getDeviceId()&&pressed[1]==key&&downTime[0]==event.getDownTime();
                pressed[0]=pressed[1]=-1;downTime[0]=-1;
                if (match && !event.isCanceled()) button.performClick();
            }
            return true;
        });
        dialog.setOnDismissListener(d -> {
            if (vitaBackgroundResumeDialog == dialog) vitaBackgroundResumeDialog = null;
        });
        vitaBackgroundResumeDialog = dialog;
        try {
            dialog.show();
            var window=dialog.getWindow();
            if (window!=null) {
                window.setLayout(-1,-1);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                var bars=window.getInsetsController();
                if (bars!=null) {
                    bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(android.view.WindowInsets.Type.systemBars());
                }
            }
            button.requestFocus();
        } catch (android.view.WindowManager.BadTokenException detached) {
            vitaBackgroundResumeDialog = null;
            // Keep the hold latched. The next focus/foreground callback
            // retries presentation rather than silently resuming.
            Log.w(TAG,"Unable to attach background Resume",detached);
        }
    }
    private native void vitaSetSessionHold(boolean hold);
    private native void vitaSetNativeMenuTransition(boolean hold);
    private native boolean vitaNativeMenuTransitionPending();
    private boolean vitaNativeOwnsMenuHold, vitaNativeTransitionArmed;
    private boolean vitaNativeTransitionAvailable = true;

    // This activity hosts a scoped library or isolated patched game.
    // Standalone exports use the separate export host source.
    protected boolean vitaHostedPauseEnabled() {
        return saveSession != null || patchedGame != null;
    }
    protected void vitaPauseChanged(boolean held) {
        boolean paused = held || vitaNativeTransitionArmed || vitaProjectMenuTracked || !vitaForeground;
        if (gameHud != null) gameHud.setSessionHeld(paused);
        if (paused && vitaCapture != null) vitaCapture.pause();
        if (playtime != null) {
            if (paused) playtime.pause();
            else playtime.resume();
        }
    }
    protected boolean vitaSessionHolding() { return vitaNativeHoldApplied || vitaNativeTransitionArmed || vitaProjectMenuTracked; }

    private dev.vitanative.library.DeviceMotionBridge deviceMotion;
    private android.os.Vibrator gameplayVibrator;
    private boolean gameplayVibrationActive;
    private volatile long gameplayVibrationGeneration;

    /** Called on the native SDL window thread only when controller rumble
     * could not be sent and a device fallback was explicitly enabled. */
    public void onVitaGameplayVibration(int level,int duration) {vibrateGameplay(level,duration,false);}
    public void onVitaTrophyVibration(){vibrateGameplay(96,100,true);}
    private void vibrateGameplay(int level,int duration,boolean trophy){
        long generation=gameplayVibrationGeneration;
        runOnUiThread(() -> {
            if(generation!=gameplayVibrationGeneration)return;
            if(level<=0||duration<=0){cancelGameplayVibration();return;}
            if(!vitaForeground||vitaSessionHolding()||vitaExitPending||isFinishing()||isDestroyed()
                    ||!(trophy?dev.vitanative.library.TrophyNotificationSettings.vibrates(this,getIntent().getStringExtra("vita_profile"))
                            :dev.vitanative.library.TouchMotionOptions.handsetHaptics(this)))return;
            try {
                if(gameplayVibrator==null) {
                    if(android.os.Build.VERSION.SDK_INT>=31) {
                        var manager=getSystemService(android.os.VibratorManager.class);
                        if(manager!=null)gameplayVibrator=manager.getDefaultVibrator();
                    }else gameplayVibrator=getSystemService(android.os.Vibrator.class);
                }
                if(gameplayVibrator==null||!gameplayVibrator.hasVibrator())return;
                int amplitude=gameplayVibrator.hasAmplitudeControl()?Math.min(255,Math.max(1,level)):android.os.VibrationEffect.DEFAULT_AMPLITUDE;
                gameplayVibrator.vibrate(android.os.VibrationEffect.createOneShot(Math.min(250,duration),amplitude));
                gameplayVibrationActive=true;
            }catch(RuntimeException unavailable){Log.w(TAG,"Device vibration unavailable",unavailable);}
        });
    }
    private void cancelGameplayVibration(){
        gameplayVibrationGeneration++;
        if(gameplayVibrationActive&&gameplayVibrator!=null)try{gameplayVibrator.cancel();}catch(RuntimeException ignored){}
        gameplayVibrationActive=false;
    }

    private void vitaApplyHold() {
        boolean desired = vitaLifecycleHold || vitaSessionHeld || (vitaMenuHeld && !vitaNativeOwnsMenuHold)
                || vitaExitPending || vitaExitConfirm || vitaLanguagePrompt;
        if(desired||!vitaForeground)cancelGameplayVibration();
        if (vitaHostedPauseEnabled() && vitaHoldBridgeAvailable && desired != vitaNativeHoldApplied
                && !isFinishing() && !isDestroyed()) {
            try {
                vitaSetSessionHold(desired);
                vitaNativeHoldApplied = desired;
            } catch (UnsatisfiedLinkError missing) {
                vitaHoldBridgeAvailable = false;
                Log.w(TAG, "Runtime does not provide the session hold bridge", missing);
            }
        }
        vitaPauseChanged(vitaNativeHoldApplied);
        if (vitaResumeOverlay != null)
            vitaResumeOverlay.setVisibility(vitaMenuHeld || vitaBackgroundResumeRequired || !vitaForeground
                    ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private void vitaClearNativeTransition() {
        if (!vitaNativeTransitionArmed) return;
        vitaNativeTransitionArmed = false;
        try { vitaSetNativeMenuTransition(false); }
        catch (UnsatisfiedLinkError partial) { vitaNativeTransitionAvailable = false; }
    }

    private void vitaBeginMenu() {
        if (vitaQaObservation!=null && (vitaQaObservation.pending() || vitaQaObservation.attempted())) vitaQaEnd();
        cancelMenuInput();
        vitaMenuHeld = true;
        // Acquire the Java hold before retiring a native-opening hold.
        vitaNativeOwnsMenuHold = false;
        vitaApplyHold();
        vitaClearNativeTransition();
    }

    private void vitaTransferNativeMenuHold(boolean open) {
        if (vitaPanel || vitaQuickDialog || vitaLanguagePrompt || vitaExitConfirm || vitaExitPending) return;
        if (!open) {
            if (!vitaNativeTransitionAvailable || !vitaHoldBridgeAvailable) return;
            try {
                // Probe both entry points before yielding the existing hold.
                vitaNativeMenuTransitionPending();
                vitaSetNativeMenuTransition(true);
                vitaNativeTransitionArmed = true;
            } catch (UnsatisfiedLinkError oldRuntime) {
                vitaNativeTransitionAvailable = false;
                return;
            }
        }
        // Native open (or its explicit transition hold) owns gameplay/audio.
        // Keep the Java menu flag for input/UI ownership, not clock/audio.
        vitaNativeOwnsMenuHold = true;
        vitaApplyHold();
        if (open) vitaClearNativeTransition();
    }

    private void vitaEndMenuWhenIdle() {
        if (isFinishing() || isDestroyed()) return;
        if (vitaPanel || vitaQuickDialog || vitaNativeMenuPending || vitaProjectMenuTracked
                || vitaLanguagePrompt || vitaExitConfirm || vitaExitPending) return;
        vitaMenuHeld = false;
        vitaNativeOwnsMenuHold = false;
        vitaClearNativeTransition();
        vitaApplyHold();
        vitaRestoreImmersiveGame();
    }

    protected void vitaPrimePauseBridge() {
        if(gameplayAudioFocus==null)gameplayAudioFocus=new dev.vitanative.library.GameplayAudioFocus(this);
        if (!vitaHostedPauseEnabled()) return;
        // loadLibraries runs before SDL starts the guest. A background or
        // non-top activity must not start running until it becomes active.
        vitaNativeHoldApplied = false;
        try {
            vitaSetSessionHold(vitaLifecycleHold);
            vitaNativeHoldApplied = vitaLifecycleHold;
        } catch (UnsatisfiedLinkError olderRuntime) { vitaHoldBridgeAvailable = false; }
        try {
            vitaHostExitBridgeEnabled = vitaEnableHostedExitConfirmation();
            vitaHostExitPollingAvailable = vitaHostExitBridgeEnabled;
        } catch (UnsatisfiedLinkError olderRuntime) {
            vitaHostExitBridgeEnabled = false;
            vitaHostExitPollingAvailable = false;
        }
    }

    protected void vitaHoldGame(boolean hold) {
        if (!vitaHostedPauseEnabled() || !vitaHoldBridgeAvailable || vitaSessionHeld == hold
                || isFinishing() || isDestroyed() || (!hold && (!vitaForeground || !vitaDeviceAllowsPlay() || vitaBackgroundResumeRequired))) return;
        vitaSessionHeld = hold;
        vitaResumeKeyDown = false;
        vitaApplyHold();
        if (!vitaHoldBridgeAvailable && hold) {
            vitaSessionHeld = false;
            return;
        }
        if (!hold) {
            if (vitaResumeOverlay != null) {
                android.view.ViewParent owner = vitaResumeOverlay.getParent();
                if (owner instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) owner).removeView(vitaResumeOverlay);
                }
                vitaResumeOverlay = null;
            }
            return;
        }
        vitaEdge = 0;
        vitaSwipeConsumed = false;
        android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        overlay.setBackgroundColor(0x70000000);
        overlay.setClickable(true);  // Do not send taps outside Resume to the game.
        int side = Math.round(152 * getResources().getDisplayMetrics().density);
        var visuals=dev.vitanative.library.HostedMenuVisuals.read(this);
        android.widget.Button resume = new android.widget.Button(this);
        resume.setText(R.string.quick_menu_resume);
        visuals.styleButton(resume,true);
        resume.setTextSize(visuals.sp(20));
        resume.setContentDescription(getString(R.string.quick_menu_resume));
        resume.setOnClickListener(view -> vitaHoldGame(false));
        android.widget.FrameLayout.LayoutParams center = new android.widget.FrameLayout.LayoutParams(
                side, -2, android.view.Gravity.CENTER);
        resume.setMinHeight(Math.round(64 * getResources().getDisplayMetrics().density));
        overlay.addView(resume, center);
        vitaResumeOverlay = overlay;
        addContentView(overlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        overlay.setVisibility(vitaMenuHeld || vitaBackgroundResumeRequired || !vitaForeground
                ? android.view.View.GONE : android.view.View.VISIBLE);
        if (overlay.getVisibility()==android.view.View.VISIBLE) resume.requestFocus();
    }

    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (vitaSessionHeld || (vitaMenuHeld && !vitaQuickOpen())) return true;
        return super.dispatchGenericMotionEvent(event);
    }
    private native boolean vitaQuickSettingsOpen();
    private native boolean vitaCancelPendingNativeMenu();

    private boolean vitaQuickOpen() {
        if (!vitaQuickStateAvailable) return false;
        try { return vitaQuickSettingsOpen(); }
        catch (UnsatisfiedLinkError olderBuild) { vitaQuickStateAvailable = false; return false; }
    }

    private boolean menuActiveGameplay() {
        return vitaForeground&&gameHud!=null&&!vitaSessionHolding()&&!vitaPanel&&!vitaQuickDialog&&!vitaQuickOpen()
                &&!vitaExitPending&&!isFinishing()&&!isDestroyed()&&hasWindowFocus();
    }
    private void installMenuActivation(){
        menuChord=new dev.vitanative.library.QuickMenuActivation.Chord(menuActivation,
                e->super.dispatchKeyEvent(e),this::activateQuickMenu,this::menuActiveGameplay);
        gameplayHotkeys=new dev.vitanative.library.GameplayHotkeys.Dispatch(this,menuActivation,this::hotkeyAllowed,this::runHotkey);
        if(controllerInputManager==null){
            controllerInputManager=getSystemService(android.hardware.input.InputManager.class);
            if(controllerInputManager!=null)try{controllerInputManager.registerInputDeviceListener(controllerDeviceListener,
                    new android.os.Handler(android.os.Looper.getMainLooper()));}
            catch(RuntimeException unavailable){controllerInputManager=null;Log.w(TAG,"Controller listener unavailable",unavailable);}
        }
        if(!menuActivation.has(dev.vitanative.library.QuickMenuActivation.FLOAT)||floatingMenu!=null)return;
        float density=getResources().getDisplayMetrics().density;
        int size=Math.round(48*density),margin=Math.round(16*density);
        android.widget.Button button=new android.widget.Button(this);
        button.setText("☰");button.setTextSize(21);button.setAllCaps(false);
        var visuals=dev.vitanative.library.HostedMenuVisuals.read(this);
        button.setTextColor(visuals.text());
        button.setContentDescription(getString(dev.vitanative.library.R.string.menu_floating_label));
        button.setFocusable(false);button.setPadding(0,0,0,0);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(size/2f);bg.setColor((visuals.panel()&0x00ffffff)|0xcc000000);bg.setStroke(Math.max(1,Math.round(density)),visuals.focus());
        button.setBackground(bg);button.setElevation(4*density);
        button.setOnClickListener(v->activateQuickMenu());
        var lp=new android.widget.FrameLayout.LayoutParams(size,size,android.view.Gravity.TOP|android.view.Gravity.RIGHT);
        lp.topMargin=margin;lp.rightMargin=margin;
        floatingMenu=button;
        addContentView(button,lp);
        button.setOnApplyWindowInsetsListener((v,insets)->{
            var safe=insets.getInsets(android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.systemBars());
            var p=(android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
            int top=margin+safe.top,right=margin+safe.right;
            if(p.topMargin!=top||p.rightMargin!=right){p.topMargin=top;p.rightMargin=right;v.setLayoutParams(p);}
            return insets;
        });
        button.requestApplyInsets();
    }
    private boolean floatingTouch(android.view.MotionEvent event){
        if(floatingMenu==null||!floatingMenu.isShown())return false;
        int[] xy=new int[2];floatingMenu.getLocationOnScreen(xy);
        float x=event.getRawX()-xy[0],y=event.getRawY()-xy[1];
        return x>=0&&x<floatingMenu.getWidth()&&y>=0&&y<floatingMenu.getHeight();
    }
    private void cancelMenuInput(){
        if(menuChord!=null)menuChord.cancelAll();
        if(gameplayHotkeys!=null)gameplayHotkeys.cancel();
        vitaEdge=0;menuKeyboardDevice=-1;menuKeyboardCode=0;
    }
    private void activateQuickMenu(){
        if(!vitaForeground||vitaBackgroundResumeRequired||gameHud==null||vitaPanel||vitaQuickDialog||vitaNativeMenuPending||vitaExitConfirm
                ||vitaExitPending||isFinishing()||isDestroyed())return;
        cancelMenuInput();
        if(vitaQuickOpen())vitaOpenQuickSettings();
        else showVitaPanel();
    }
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (vitaBackgroundResumeRequired) return true;
        int action=event.getActionMasked();
        if(action==android.view.MotionEvent.ACTION_DOWN)vitaSwipeConsumed=false;
        if(vitaSwipeConsumed){
            if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)vitaSwipeConsumed=false;
            return true;
        }
        if(vitaSessionHeld)return super.dispatchTouchEvent(event);
        float edge=24*getResources().getDisplayMetrics().density;
        if(action==android.view.MotionEvent.ACTION_DOWN){
            vitaEdge=0;vitaEdgeX=event.getX();vitaEdgeY=event.getY();vitaEdgeStart=event.getEventTime();
            int width=getWindow().getDecorView().getWidth();
            if(menuActiveGameplay()&&event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)
                    &&event.getPointerCount()==1&&!vitaOverlayTouch(event)&&!floatingTouch(event)){
                if(menuActivation.has(dev.vitanative.library.QuickMenuActivation.LEFT)&&vitaEdgeX<edge)vitaEdge=1;
                else if(menuActivation.has(dev.vitanative.library.QuickMenuActivation.RIGHT)&&vitaEdgeX>width-edge)vitaEdge=-1;
            }
        }
        if(action==android.view.MotionEvent.ACTION_POINTER_DOWN||event.getPointerCount()>1)vitaEdge=0;
        if(vitaEdge!=0&&action==android.view.MotionEvent.ACTION_MOVE){
            float dx=(event.getX()-vitaEdgeX)*vitaEdge,dy=Math.abs(event.getY()-vitaEdgeY);
            if(event.getEventTime()-vitaEdgeStart>650||dy>edge*2||dx<-edge)vitaEdge=0;
            else if(dx>=edge*3&&dx>dy*1.6f&&menuActiveGameplay()){
                vitaEdge=0;vitaSwipeConsumed=true;
                android.view.MotionEvent cancel=android.view.MotionEvent.obtain(event);
                cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);cancel.recycle();
                activateQuickMenu();
                return true;
            }
        }
        if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)vitaEdge=0;
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed(){
        // Some Android Back gestures arrive here rather than as KeyEvents.
        if(menuActivation.has(dev.vitanative.library.QuickMenuActivation.BACK)||vitaQuickOpen()||vitaSessionHeld)activateQuickMenu();
        // Disabled Back must not fall through to SDL's native menu or abrupt exit.
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int code=event.getKeyCode(),action=event.getAction();
        boolean up=action==android.view.KeyEvent.ACTION_UP;
        if (vitaBackgroundResumeRequired) {
            // Only the modal button may release the background latch.
            if (code==android.view.KeyEvent.KEYCODE_VOLUME_UP||code==android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                    ||code==android.view.KeyEvent.KEYCODE_VOLUME_MUTE)return super.dispatchKeyEvent(event);
            return true;
        }
        if(gameplayHotkeys!=null&&gameplayHotkeys.handle(event))return true;
        if(menuChord!=null&&menuChord.handle(event))return true;
        if(code==android.view.KeyEvent.KEYCODE_F10||code==android.view.KeyEvent.KEYCODE_F11){
            boolean chosen=menuActivation.has(dev.vitanative.library.QuickMenuActivation.KEYBOARD)&&code==menuActivation.keyboard()
                    &&event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD);
            if(chosen&&action==android.view.KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&event.hasNoModifiers()){
                menuKeyboardCode=code;menuKeyboardDevice=event.getDeviceId();return true;
            }
            if(menuKeyboardCode==code&&menuKeyboardDevice==event.getDeviceId()){
                if(up){
                    menuKeyboardDevice=-1;menuKeyboardCode=0;
                    if(!event.isCanceled())activateQuickMenu();
                }
                return true;
            }
            // F10 is the legacy SDL menu key: don't leak it to the archive
            // when keyboard activation is disabled or a modifier changed.
            if(code==android.view.KeyEvent.KEYCODE_F10)return true;
        }
        // Archived SDL still has fixed debug/render shortcuts. Never leak
        // unassigned function-key presses to that legacy path.
        if(code>=android.view.KeyEvent.KEYCODE_F1&&code<=android.view.KeyEvent.KEYCODE_F12)return true;
        if(vitaSessionHeld && !vitaMenuHeld){
            if(code==android.view.KeyEvent.KEYCODE_BUTTON_A||code==android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    ||code==android.view.KeyEvent.KEYCODE_ENTER||code==android.view.KeyEvent.KEYCODE_BUTTON_START){
                if(action==android.view.KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)vitaResumeKeyDown=true;
                else if(up&&vitaResumeKeyDown&&!event.isCanceled())vitaHoldGame(false);
                return true;
            }
            if(code==android.view.KeyEvent.KEYCODE_BACK||code==android.view.KeyEvent.KEYCODE_BUTTON_MODE){
                if(up)activateQuickMenu();
                return true;
            }
            if(code!=android.view.KeyEvent.KEYCODE_VOLUME_UP&&code!=android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                    &&code!=android.view.KeyEvent.KEYCODE_VOLUME_MUTE)return true;
        }
        if(code==android.view.KeyEvent.KEYCODE_BACK){
            // Physical long Back is a recovery path even if ordinary Back
            // was disabled (e.g. a disconnected controller is the only choice).
            if(up&&!event.isCanceled()&&(menuActivation.has(dev.vitanative.library.QuickMenuActivation.BACK)
                    ||event.getEventTime()-event.getDownTime()>=1000||vitaQuickOpen()))activateQuickMenu();
            return true;
        }
        if(code==android.view.KeyEvent.KEYCODE_BUTTON_MODE){
            if(up&&(!menuActivation.nativeOwned()||vitaQuickOpen()))activateQuickMenu();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean vitaQuickDialog, vitaNativeMenuPending, vitaRestartPending;
    private boolean vitaHostExitBridgeEnabled, vitaHostExitPollingAvailable;
    private native boolean vitaEnableHostedExitConfirmation();
    private native boolean vitaConsumeHostedExitRequest();
    private native void vitaAllowLifecycleTeardown();
    private final Runnable vitaHostedExitPoll = this::vitaPollHostedExit;

    private void vitaStartHostedExitPolling() {
        if (!vitaHostExitPollingAvailable || !vitaForeground || vitaBackgroundResumeRequired || isFinishing() || isDestroyed()) return;
        var decor = getWindow().getDecorView();
        decor.removeCallbacks(vitaHostedExitPoll);
        decor.postDelayed(vitaHostedExitPoll,120);
    }

    private void vitaPollHostedExit() {
        if (!vitaHostExitPollingAvailable || !vitaForeground || vitaBackgroundResumeRequired || isFinishing() || isDestroyed()) return;
        try {
            if (vitaExitConfirm || vitaExitPending) {
                // A second click or close event never confirms an open prompt.
                vitaConsumeHostedExitRequest();
            } else if (gameHud != null && !vitaPanel && !vitaQuickDialog && !vitaLanguagePrompt
                    && !vitaNativeMenuPending && vitaConsumeHostedExitRequest()) {
                if (vitaQuickOpen()) {
                    vitaProjectMenuTracked = true;
                    int generation = ++vitaProjectMenuWatch;
                    getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation,60),60);
                }
                vitaConfirmSessionEnd(false);
            }
        } catch (UnsatisfiedLinkError partialRuntime) {
            vitaHostExitPollingAvailable = false;
            Log.w(TAG,"Native exit requests unavailable; use Android quick menu",partialRuntime);
        }
        vitaStartHostedExitPolling();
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
        if (vitaLanguageSaved && vitaForeground && !vitaBackgroundResumeRequired && !vitaHudSaving && !vitaLanguagePrompt
                && !vitaExitConfirm && !vitaPanel && !vitaQuickDialog && !vitaExitPending) {
            vitaLanguageSaved = false;
            vitaLanguagePrompt = true;
            vitaBeginMenu();
            try {
                SessionEndConfirmation.show(this,SessionEndConfirmation.Kind.APPLY_LANGUAGE,
                        () -> vitaCommitConfirmedSessionEnd(true),null,() -> {
                            vitaLanguagePrompt = false;
                            vitaEndMenuWhenIdle();
                        });
            } catch (android.view.WindowManager.BadTokenException detached) {
                vitaLanguagePrompt = false;
                vitaEndMenuWhenIdle();
                Log.w(TAG,"Unable to attach language restart confirmation",detached);
            }
        }
    }

    // Host calls this only from the affirmative button of a shared dialog.
    // Guest-driven engine continuation and pre-guest driver recovery are
    // separate internal paths, not a user request to discard/restart a game.
    private void vitaCommitConfirmedSessionEnd(boolean restart) {
        vitaQaEnd();
        if (!vitaForeground || vitaBackgroundResumeRequired || vitaExitPending || isFinishing() || isDestroyed()) return;
        vitaRestartPending = restart;
        vitaExitPending = true;
        vitaApplyHold();
        vitaExitWhenIdle(android.os.SystemClock.uptimeMillis() + 3000);
    }

    private void watchProjectMenu(int generation, int remaining) {
        if (generation != vitaProjectMenuWatch || vitaExitPending || isFinishing() || isDestroyed()) return;
        boolean open = vitaQuickOpen();
        boolean wasOpen = vitaProjectMenuTracked;
        // A menu can open and close entirely between two UI observations.
        // The native transition flag clears exactly on successful open.
        boolean completedBetweenPolls = false;
        if (!open && vitaNativeMenuPending && vitaNativeTransitionArmed) {
            try {
                completedBetweenPolls = !vitaNativeMenuTransitionPending();
                // Opening may have happened between the two JNI reads.
                if (completedBetweenPolls && (open = vitaQuickOpen())) completedBetweenPolls = false;
            } catch (UnsatisfiedLinkError partial) { vitaNativeTransitionAvailable = false; }
        }
        vitaProjectMenuTracked = open;
        vitaSyncQuickMenu();
        if (open) {
            vitaNativeMenuPending = false;
            vitaTransferNativeMenuHold(true);
            if (!wasOpen) vitaPauseChanged(vitaNativeHoldApplied);
        } else if (wasOpen || completedBetweenPolls || remaining <= 0 || !vitaQuickStateAvailable) {
            boolean failedToOpen = vitaNativeMenuPending && !wasOpen && !completedBetweenPolls;
            if (failedToOpen && menuActivation.nativeOwned() && vitaQuickStateAvailable) {
                try {
                    if (!vitaCancelPendingNativeMenu() || vitaQuickOpen()) {
                        getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation,12),60);
                        return;
                    }
                } catch (UnsatisfiedLinkError oldBridge) {
                    // No reliable cancel handshake on a partial runtime.
                    // Don't stack the hosted drawer over a late native open.
                    failedToOpen = false;
                    Toast.makeText(this,dev.vitanative.library.R.string.menu_pause_native_busy,Toast.LENGTH_SHORT).show();
                }
            }
            vitaNativeMenuPending = false;
            if (failedToOpen && vitaForeground && !vitaBackgroundResumeRequired && !vitaExitPending && !vitaLanguagePrompt) {
                vitaOpenHostedSettings();
                return;
            }
            vitaEndMenuWhenIdle();
            return;
        }
        int nextPoll = open ? 60 : remaining - 1;
        getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation, nextPoll), 60);
    }

    private void vitaOpenQuickSettings() {
        if (gameHud == null || vitaQuickDialog || vitaExitPending || isFinishing() || isDestroyed()) return;
        // Only enter the native menu if its open/close state is observable;
        // the archived binary lacks this JNI and must use the hosted drawer.
        boolean open = vitaQuickOpen();
        if (vitaQuickStateAvailable && (open || (menuActivation.nativeOwned()
                && "1".equals(Os.getenv("VITA_NATIVE_PROJECT_MENU"))))) {
            vitaBeginMenu();
            vitaProjectMenuTracked = open;
            if (open || menuActivation.nativeOwned()) vitaTransferNativeMenuHold(open);
            if (!menuActivation.nativeOwned() || menuActivation.toggleNative()) {
                if(!menuActivation.nativeOwned()) vitaKey(android.view.KeyEvent.KEYCODE_F10);
                vitaNativeMenuPending = !open;
                vitaProjectMenuTracked = open;
                vitaPauseChanged(vitaNativeHoldApplied);
                int generation = ++vitaProjectMenuWatch;
                getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation, 60), 60);
                return;
            }
            if(open) {
                // Keep hold while the already-open native menu can close itself.
                vitaProjectMenuTracked = true;
                vitaPauseChanged(vitaNativeHoldApplied);
                int generation = ++vitaProjectMenuWatch;
                getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation, 60), 60);
                return;
            }
        }
        vitaOpenHostedSettings();
    }

    private void vitaOpenHostedSettings() { vitaOpenHostedSettings("Display"); }

    private void vitaOpenHostedSettings(String initialTab) {
        if (gameHud == null || vitaQuickDialog || vitaExitPending || isFinishing() || isDestroyed()) return;
        vitaQuickDialog = true;
        vitaBeginMenu();
        // The hosted drawer is always the primary Settings entry so the
        // Decision 123 live graphics controls remain reachable. The separate
        // upstream settings screen is a secondary, capability-gated tool.
        boolean nativeAvailable = menuActivation.nativeOwned()
                && "1".equals(Os.getenv("VITA_NATIVE_PROJECT_MENU"))
                && !vitaQuickOpen() && vitaQuickStateAvailable;
        try {
            dev.vitanative.library.GameQuickSettings.show(this, gameHud, hostedTitle(), vitaNativeHoldApplied,
                    vitaHostExitBridgeEnabled && vitaHostExitPollingAvailable, initialTab,
                    () -> vitaCommitConfirmedSessionEnd(true),this::vitaCommitConfirmedRebuild,
                    next -> {
                        vitaQuickDialog = false;
                        try {
                            if (next != null && vitaForeground && !vitaBackgroundResumeRequired && !isFinishing() && !isDestroyed()) next.run();
                        } finally {
                            // No timer or posted resume. A secondary view must
                            // take ownership first; otherwise release now.
                            vitaEndMenuWhenIdle();
                        }
                    }, () -> showVitaPanel(true),
                    nativeAvailable ? this::vitaOpenQuickSettings : null,
                    vitaHoldBridgeAvailable && vitaHostedPauseEnabled() && !vitaSessionHeld
                            ? () -> { vitaHoldGame(true); vitaEndMenuWhenIdle(); } : null,
                    () -> vitaForeground && !vitaBackgroundResumeRequired && !isFinishing() && !isDestroyed());

        } catch (android.view.WindowManager.BadTokenException detached) {
            vitaQuickDialog = false;
            vitaEndMenuWhenIdle();
            Log.w(TAG,"Unable to attach Quick Settings",detached);
        }
    }

    private boolean vitaOverlayTouch(android.view.MotionEvent event) { return gameHud != null && gameHud.containsTouch(event); }

    private void vitaKey(int key) {
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        super.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
    }

    // Only these five actions belong to the top-level quick menu.
    private enum VitaMenuAction {
        RESUME(R.string.quick_menu_resume),
        SETTINGS(R.string.quick_menu_settings),
        PERFORMANCE_OVERLAY(R.string.quick_menu_performance_overlay),
        RESTART(R.string.quick_menu_restart),
        EXIT(R.string.quick_menu_exit),
        BACK_TO_SETTINGS(R.string.quick_menu_back_settings),
        CAPTURE_FRAME(R.string.quick_menu_capture_frame),
        SCREENSHOT(R.string.quick_menu_screenshot),
        CLIP(R.string.quick_menu_clip),
        SESSION_LOGS(R.string.quick_menu_session_logs),
        PERFORMANCE_REPORT(R.string.quick_menu_performance_report),
        GUEST_FRAME_TIMES(R.string.quick_menu_guest_frame_times),
        QA_OBSERVE(R.string.quick_menu_qa_observe);

        final int label;
        VitaMenuAction(int label) { this.label=label; }
    }
    private static final VitaMenuAction[] TOP_MENU = {
            VitaMenuAction.RESUME, VitaMenuAction.SETTINGS, VitaMenuAction.PERFORMANCE_OVERLAY,
            VitaMenuAction.RESTART, VitaMenuAction.EXIT
    };

    private VitaMenuAction[] vitaDiagnosticActions() {
        var actions = new ArrayList<VitaMenuAction>();
        actions.add(VitaMenuAction.BACK_TO_SETTINGS);
        actions.add(VitaMenuAction.CAPTURE_FRAME);
        actions.add(VitaMenuAction.SCREENSHOT);
        actions.add(VitaMenuAction.CLIP);
        if (saveSession != null) actions.add(VitaMenuAction.SESSION_LOGS);
        if (vitaQaObservation!=null && vitaQaObservation.ready(android.os.SystemClock.elapsedRealtime())
                && vitaHoldBridgeAvailable && !vitaSessionHeld) actions.add(VitaMenuAction.QA_OBSERVE);
        if (performanceLog != null) {
            actions.add(VitaMenuAction.PERFORMANCE_REPORT);
            actions.add(VitaMenuAction.GUEST_FRAME_TIMES);
        }
        return actions.toArray(new VitaMenuAction[0]);
    }

    private void showVitaPanel() { showVitaPanel(false); }

    private void showVitaPanel(boolean diagnostics) {
        if (vitaPanel || isFinishing() || isDestroyed()) return;
        vitaPanel = true;
        vitaBeginMenu();
        android.app.Dialog panel = new android.app.Dialog(this);
        panel.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        var appearance = dev.vitanative.library.QuickMenuAppearance.read(this);
        var visuals=dev.vitanative.library.HostedMenuVisuals.read(this);
        // Android dispatches onDismiss after the click. Open a sibling panel only
        // after that notification clears vitaPanel, or it will reject the request.
        VitaMenuAction[] nextPanel = {null};
        String game = android.system.Os.getenv("RECOMP_GAME_NAME");
        if (game == null || game.trim().isEmpty()) game = android.system.Os.getenv("RECOMP_TITLE");
        VitaMenuAction[] actions = diagnostics ? vitaDiagnosticActions() : TOP_MENU;
        int[] labels = new int[actions.length];
        for (int i = 0; i < actions.length; i++) labels[i] = actions[i].label;
        var drawer = visuals.drawer(diagnostics, vitaHoldBridgeAvailable, game, labels);
        var box = drawer.root();
        int pad = drawer.padding();
        android.widget.Button resume = null;
        for (int i = 0; i < actions.length; i++) {
            final VitaMenuAction action = actions[i];
            var button = drawer.actions()[i];
            if (action == VitaMenuAction.PERFORMANCE_OVERLAY && gameHud != null)
                button.setStateDescription(getString(gameHud.overlayEnabled()?R.string.quick_overlay_on:R.string.quick_overlay_off));
            if (i == 0) resume = button;
            button.setOnClickListener(view -> {
                nextPanel[0] = action;
                panel.dismiss();
            });
        }
        panel.setContentView(box);
        panel.setCanceledOnTouchOutside(true);
        android.view.View owner = getWindow().getDecorView();
        android.view.Window window = panel.getWindow();
        android.view.View.OnLayoutChangeListener resize = (view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (window != null && panel.isShowing() && (r-l != oldR-oldL || b-t != oldB-oldT))
                appearance.resize(this, window, box);
        };
        panel.setOnDismissListener(dialog -> {
            owner.removeOnLayoutChangeListener(resize);
            vitaPanel = false;
            if (isFinishing() || isDestroyed()) return;
            vitaAfterPanel(nextPanel[0]);
        });
        if (diagnostics) panel.setOnCancelListener(dialog -> nextPanel[0] = VitaMenuAction.BACK_TO_SETTINGS);
        panel.setOnKeyListener((dialog, key, event) -> {
            if (key == android.view.KeyEvent.KEYCODE_BUTTON_B || key == android.view.KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP && !event.isCanceled()) {
                    if (diagnostics) nextPanel[0] = VitaMenuAction.BACK_TO_SETTINGS;
                    panel.dismiss();
                }
                return true;
            }
            android.view.View focus = panel.getCurrentFocus();
            if (key == android.view.KeyEvent.KEYCODE_BUTTON_A && focus instanceof android.widget.Button) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP && !event.isCanceled()) focus.performClick();
                return true;
            }
            return false;
        });
        if (window != null) appearance.configure(this, window, box, visuals.drawerColor(), pad, pad);
        try { panel.show(); }
        catch (android.view.WindowManager.BadTokenException detached) {
            vitaPanel = false;
            vitaEndMenuWhenIdle();
            Log.w(TAG,"Unable to attach quick menu",detached);
            return;
        }
        if (window != null) {
            owner.addOnLayoutChangeListener(resize);
            appearance.resize(this, window, box);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController bars = window.getInsetsController();
                if (bars != null) {
                    bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(android.view.WindowInsets.Type.systemBars());
                }
                box.requestApplyInsets();
            }
        }
        if (resume != null) resume.requestFocusFromTouch();
    }


    private GpuAttributionTrial.Observation vitaQaObservation;
    private native boolean vitaQaSetPerfLog(boolean start);
    private final Runnable vitaQaStartTask=this::vitaQaTryStart;
    private final Runnable vitaQaStopTask=this::vitaQaEnd;
    private void vitaQaEnd() {
        if(vitaQaObservation==null)return;
        getWindow().getDecorView().removeCallbacks(vitaQaStartTask);
        getWindow().getDecorView().removeCallbacks(vitaQaStopTask);
        boolean attempted=vitaQaObservation.attempted();
        vitaQaObservation.end();
        if(attempted)try{vitaQaSetPerfLog(false);}catch(UnsatisfiedLinkError unavailable){Log.w(TAG,"QA logger bridge unavailable",unavailable);}
    }
    private void vitaQaTryStart() {
        long now=android.os.SystemClock.elapsedRealtime();
        if(vitaQaObservation==null||!vitaQaObservation.pending())return;
        if(!vitaQaObservation.waiting(now)||!vitaForeground||!vitaActivityResumed||!vitaTopResumed||!vitaDeviceAllowsPlay()
                ||!vitaHoldBridgeAvailable||vitaSessionHeld||vitaMenuHeld||vitaSessionHolding()||vitaBackgroundResumeRequired
                ||vitaPanel||vitaQuickDialog||vitaNativeMenuPending||vitaLanguagePrompt||vitaExitConfirm||vitaExitPending
                ||isFinishing()||isDestroyed()||vitaQuickOpen()) {vitaQaEnd();return;}
        if(!hasWindowFocus()) {getWindow().getDecorView().postDelayed(vitaQaStartTask,50);return;}
        if(!vitaQaObservation.take(now)){vitaQaEnd();return;}
        try {
            if(vitaQaSetPerfLog(true)) {
                // Native attribution ends by 30s/900 presents; allow final CSV emission.
                getWindow().getDecorView().postDelayed(vitaQaStopTask,32_000);
                return;
            }
        } catch(UnsatisfiedLinkError unavailable){Log.w(TAG,"QA logger bridge unavailable",unavailable);}
        vitaQaEnd();
        Toast.makeText(this,"QA observation unavailable; reopen and arm again.",Toast.LENGTH_SHORT).show();
    }
    private void vitaAfterPanel(VitaMenuAction action) {
        if (action == null || !vitaForeground || vitaBackgroundResumeRequired) {
            vitaEndMenuWhenIdle();
            return;
        }
        switch (action) {
            case BACK_TO_SETTINGS -> { vitaOpenHostedSettings("Help"); return; }
            case SETTINGS -> { vitaOpenHostedSettings(); return; }
            case RESTART -> { vitaConfirmSessionEnd(true); return; }
            case EXIT -> { vitaConfirmSessionEnd(false); return; }
            case RESUME -> { if (vitaSessionHeld) vitaHoldGame(false); }
            default -> { }
        }
        vitaEndMenuWhenIdle();
        switch (action) {
            case QA_OBSERVE -> {
                if(vitaQaObservation!=null&&vitaQaObservation.request(android.os.SystemClock.elapsedRealtime()))
                    getWindow().getDecorView().post(vitaQaStartTask);
            }
            case PERFORMANCE_OVERLAY -> { if (gameHud != null) gameHud.toggleOverlay(); }
            case CAPTURE_FRAME -> {
                try{vitaRequestCaptureFrame();}catch(UnsatisfiedLinkError old){captureTools().capture(false);}
            }
            case SESSION_LOGS -> exportSessionLogs();
            case PERFORMANCE_REPORT -> { if (gameHud != null) gameHud.export(EXPORT_HUD); }
            case GUEST_FRAME_TIMES -> { if (gameHud != null) gameHud.exportGuestFrames(EXPORT_GUEST_FRAMES); }
            case SCREENSHOT, CLIP -> captureTools().capture(action == VitaMenuAction.CLIP);
            default -> { }
        }
    }

    /** Both explicit actions use the existing guarded exit/restart handoff.
     * Keep the menu's temporary hold while the confirmation is visible. */
    private void vitaConfirmSessionEnd(boolean restart) {
        if (!vitaForeground || vitaExitPending || vitaExitConfirm || vitaLanguagePrompt
                || isFinishing() || isDestroyed()) {
            vitaEndMenuWhenIdle();
            return;
        }
        vitaExitConfirm = true;
        vitaBeginMenu();
        try {
            SessionEndConfirmation.show(this,restart?SessionEndConfirmation.Kind.RESTART:SessionEndConfirmation.Kind.EXIT,
                    () -> vitaCommitConfirmedSessionEnd(restart),null,() -> {
                        vitaExitConfirm = false;
                        // Do not let a close event queued while this prompt
                        // was visible immediately reopen it after Cancel.
                        if (vitaHostExitPollingAvailable) {
                            try { vitaConsumeHostedExitRequest(); }
                            catch (UnsatisfiedLinkError partial) { vitaHostExitPollingAvailable = false; }
                        }
                        vitaEndMenuWhenIdle();
                    });
        } catch (android.view.WindowManager.BadTokenException detached) {
            vitaExitConfirm = false;
            vitaEndMenuWhenIdle();
            Log.w(TAG,"Unable to attach session confirmation",detached);
        }
    }

    private static final int EXPORT_SESSION_LOGS = 201;
    private static final int EXPORT_HUD = 202;
    private static final int EXPORT_GUEST_FRAMES = 203;
    private dev.vitanative.library.GameCapture vitaCapture;
    private dev.vitanative.library.GameCapture captureTools() {
        if (vitaCapture == null) vitaCapture = new dev.vitanative.library.GameCapture(this);
        return vitaCapture;
    }

    private String reviewedSessionDiagnostics;

    private void exportSessionLogs() {
        if (this instanceof PatchedNativActivity) return;
        File data = new File(getFilesDir(), "games/" + hostedTitle());
        if (!DiagnosticsExport.hasLogs(data)) {
            Toast.makeText(this, "No session logs available.", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            String preview = DiagnosticsExport.preview(getApplicationContext(), data, false);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                var visuals=dev.vitanative.library.HostedMenuVisuals.read(this);
                var content=new android.widget.LinearLayout(this);
                content.setOrientation(android.widget.LinearLayout.VERTICAL);
                int padding=Math.round(16*getResources().getDisplayMetrics().density);
                content.setPadding(padding,padding,padding,padding);
                content.setBackgroundColor(visuals.panel());
                var privacy=new android.widget.TextView(this);
                privacy.setText("Review the redacted report. Android's chosen export destination may be cloud-backed.");
                visuals.label(privacy,14,true);
                privacy.setPadding(0,0,0,padding/2);
                content.addView(privacy);
                var exactReport=new android.widget.TextView(this);
                exactReport.setText(preview);
                exactReport.setTextIsSelectable(true);
                visuals.label(exactReport,16,false);
                content.addView(exactReport);
                var scroll=new android.widget.ScrollView(this);
                scroll.addView(content,new android.widget.ScrollView.LayoutParams(-1,-2));
                new dev.vitanative.library.ReviewSheet.Builder(this).setTitle("Redacted session diagnostics").setView(scroll)
                        .setNegativeButton("Close", null).setPositiveButton("Export", (dialog, which) -> {
                            reviewedSessionDiagnostics = preview;
                            Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("application/zip")
                                    .putExtra(Intent.EXTRA_TITLE, "vita-native-" + hostedTitle() + "-session-logs.zip");
                            try { startActivityForResult(picker, EXPORT_SESSION_LOGS); }
                            catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                                reviewedSessionDiagnostics = null;
                                Toast.makeText(this, "Android's file picker is unavailable.", Toast.LENGTH_LONG).show();
                            }
                        }).show();
            });
        }, "vita-native-redacted-preview").start();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == EXPORT_GUEST_FRAMES) {
            if (gameHud != null) gameHud.saveGuestFrames(result == RESULT_OK && intent != null ? intent.getData() : null);
            return;
        }
        if (request == EXPORT_HUD) {
            if (result == RESULT_OK && intent != null && intent.getData() != null && gameHud != null) gameHud.save(intent.getData());
            return;
        }
        if (this instanceof PatchedNativActivity) return;
        if (request != EXPORT_SESSION_LOGS) return;
        String reviewed = reviewedSessionDiagnostics;
        reviewedSessionDiagnostics = null;
        if (result != RESULT_OK || intent == null || intent.getData() == null) return;
        if (reviewed == null) {
            Toast.makeText(this, "Preview expired. Open diagnostics again.", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            String message;
            try {
                DiagnosticsExport.save(getApplicationContext(), intent.getData(), reviewed);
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

    private static native boolean vitaParkWindow(boolean cancel);
    private boolean vitaExitPending;
    private Bundle vitaRebuildPending;
    private boolean vitaSecondaryEngine;
    private void vitaCommitConfirmedRebuild(Bundle request){
        String profile=getIntent().getStringExtra("vita_profile");
        if(profile==null)profile="default";
        if(!vitaForeground||vitaBackgroundResumeRequired||vitaExitPending||patchedGame!=null||vitaSecondaryEngine
                ||!SettingsRebuildRequest.matchesRoute(request,hostedTitle(),profile))return;
        vitaRebuildPending=new Bundle(request);
        vitaCommitConfirmedSessionEnd(true);
    }
    private volatile Bundle vitaExec;
    private final java.util.concurrent.atomic.AtomicBoolean vitaExecBusy =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static native void vitaAbortExec();

    private void vitaCancelEngineRequest() {
        if (!vitaExecBusy.compareAndSet(true, false)) return;
        try {
            vitaAbortExec();
        } catch (UnsatisfiedLinkError unavailable) {
            Log.w(TAG, "Runtime has no engine cancellation bridge");
        }
    }

    // Called only from the Android runtime's guest thread.
    public boolean vitaRequestEngine(String program, int count, byte[] bytes) {
        if (vitaSecondaryEngine || this instanceof PatchedNativActivity
                || !vitaExecBusy.compareAndSet(false, true)) return false;
        try {
            Bundle request = dev.vitanative.library.GameExecRoute.create(
                    this, getIntent(), hostedTitle(), program, count, bytes);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || vitaExitPending) {
                    vitaCancelEngineRequest();
                    return;
                }
                vitaExec = request;
                vitaRestartPending = true;
                vitaExitPending = true;
                vitaExitWhenIdle(android.os.SystemClock.uptimeMillis() + 3000);
            });
            return true;
        } catch (Exception | LinkageError refused) {
            Log.w(TAG, "Cannot prepare Final Fantasy engine", refused);
            vitaExecBusy.set(false);
            return false;
        }
    }

    private void vitaRestartIdentity(android.content.Intent restart) {
        if (patchedGame == null) return;
        restart.putExtra("origin", ":patchgame")
               .putExtra("profile", patchedGame.profile())
               .putExtra("selection", patchedGame.selection());
    }

    private void vitaExitWhenIdle(long deadline) {
        if (!vitaExitPending || isFinishing() || isDestroyed()) return;
        boolean timeout = android.os.SystemClock.uptimeMillis() >= deadline;
        try {
            if (!vitaParkWindow(timeout)) {
                if (timeout) {
                    vitaExitPending = false;
                    vitaRestartPending = false;
                    vitaRebuildPending = null;
                    vitaProjectMenuTracked = vitaQuickOpen();
                    if (vitaProjectMenuTracked || vitaNativeMenuPending) {
                        int generation = ++vitaProjectMenuWatch;
                        getWindow().getDecorView().postDelayed(() -> watchProjectMenu(generation,60),60);
                    } else vitaEndMenuWhenIdle();
                    if (vitaExec != null) {
                        vitaExec = null;
                        vitaCancelEngineRequest();
                    }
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
            attachLibraryReturnIdentity(restart);
            restart.putExtra(dev.vitanative.library.ActivityOrientation.EXTRA_MODE, vitaGameplayOrientation.name());
            if (vitaRebuildPending != null) {
                restart.putExtra(SettingsRebuildRequest.EXTRA,vitaRebuildPending);
                restart.putExtra("profile",vitaRebuildPending.getString("profile"));
            }
            if (vitaExec != null) {
                restart.putExtra(dev.vitanative.library.GameExecRoute.EXTRA, vitaExec);
                restart.putExtra("previous_launch", new android.content.Intent(getIntent()));
            }
            try {
                startActivity(restart);
            } catch (RuntimeException refused) {
                if (vitaExec == null) throw refused;
                // Parking is one-way. Never wake the old guest after the renderer has stopped.
                Log.w(TAG, "Cannot start the private engine after exit", refused);
                Toast.makeText(this, "Unable to restart. Reopen from the library.", Toast.LENGTH_LONG).show();
            }
            if (vitaExec != null) finishExitedGameTask();
            else finish();
            return;
        }
        android.content.Intent library = new android.content.Intent("dev.vitanative.library.RETURN_TO_LIBRARY")
                                    .setClassName(getPackageName(), "dev.vitanative.library.LibraryActivity")
                                    .putExtra("title_id", hostedTitle())
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        attachLibraryReturnIdentity(library);
        startActivity(library);
        finishExitedGameTask();
    }

    private void attachLibraryReturnIdentity(android.content.Intent destination) {
        destination.putExtra(dev.vitanative.library.LibraryReturn.EXTRA_TOKEN,
                getIntent().getStringExtra(dev.vitanative.library.LibraryReturn.EXTRA_TOKEN));
        destination.putExtra(dev.vitanative.library.LibraryReturn.EXTRA_PROFILE,
                getIntent().getStringExtra("vita_profile"));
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
