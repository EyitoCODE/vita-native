package dev.vitanative.library;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import java.util.Arrays;
import java.util.Locale;

/** Game flips measure guest frame production. Posted frames are not panel refreshes. */
public final class GameHud extends View {
    static native long snapshot(long[] times);
    private static native long shaderCounts();
    private static native long pipelineCounts();
    private boolean pipelineTelemetry = true;
    private String pipelineColumns() {
        if (pipelineTelemetry) {
            try {
                long totals = pipelineCounts();
                return (totals >>> 32) + "," + (totals & 0xffffffffL);
            } catch (UnsatisfiedLinkError olderRuntime) {
                pipelineTelemetry = false;
            }
        }
        return ",";
    }
    private boolean shaderTelemetry = true;

    private String shaderColumns() {
        if (shaderTelemetry) {
            try {
                long counters = shaderCounts();
                long hits = counters >>> 32;
                return hits + "," + ((counters & 0xffffffffL) - hits);
            } catch (UnsatisfiedLinkError olderRuntime) {
                shaderTelemetry = false;
            }
        }
        return ",";
    }
    private static final String[] LABELS = {"GPU", "CPU clock", "Temp", "Power", "Battery", "Game", "RAM"};
    private final int[] rows = new int[12];
    private final int fullHeight;
    private final boolean showSensors;
    private static final int SUMMARY_SCHEMA = 2;
    private static final String SUMMARY_HEADER =
            "elapsed_ms,game_fps,generated_fps,posted_fps,frame_ms,low_1pct,low_0_1pct,hitches_50ms,engine,"
            + "spirv_hits_total,runtime_translations_total,pipelines_prepared_total,pipelines_live_total,"
            + "session_elapsed_ms,long_stalls_over_500ms,overwritten_intervals,schema_version";
    private final long sessionStart = SystemClock.elapsedRealtime();
    private final long[] times = new long[HudFrameSamples.RING_SIZE];
    private final HudFrameSamples frameSamples = new HudFrameSamples();
    private final java.util.function.LongConsumer acceptFrame = this::acceptFrame;
    private boolean foreground, sessionHeld, newTraceSegment;
    private final GuestFrameTrace guestTrace = new GuestFrameTrace();
    private long[] pendingGuestTrace;
    private final float[] history = new float[4096], sorted = new float[4096];
    private final java.util.ArrayDeque<String> recording = new java.util.ArrayDeque<>();
    private final HudSensors sensors = new HudSensors();
    private final java.util.concurrent.atomic.AtomicBoolean sampling = new java.util.concurrent.atomic.AtomicBoolean();
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path traces = new Path(), bolt = new Path();
    private final float scale;
    private final String driver;
    private final int background;
    private final Runnable tick = this::sample;
    private int cursor, count, level;
    private long last, generated, posted, nextResources;
    private String fps = "— → —", low = "—", frame = "—";
    private boolean slow;
    private final Activity activity;
    private static native void conserve(boolean enabled);
    private boolean saving;
    private int clearSamples;
    private final Runnable guard = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
            boolean limited = GraphicsPolicy.constrained(activity);
            if (limited) clearSamples = 0;
            else if (saving && ++clearSamples < 3) limited = true;
            saving = limited;
            FrameGeneration.setConserving(saving);
            try { conserve(saving); }
            catch (UnsatisfiedLinkError olderRuntime) { /* Frame generation still responds. */ }
            postDelayed(this, 5000);
        }
    };

    public GameHud(Activity activity) {
        super(activity);
        this.activity = activity;
        Intent intent = activity.getIntent();
        int mask = intent.getIntExtra("vita_hud_mask", 0) & 4095;
        showSensors = mask == 0 || (mask & 0x7f0) != 0;
        int y = 10;
        for (int i=0; i<rows.length; i++) {
            if (mask != 0 && (mask & (1 << i)) == 0) continue;
            y += i == 1 ? 40 : (i == 2 && rows[1] != 0) ? 47 : (i == 6 || i == 11) && y > 10 ? 50 : 36;
            rows[i] = y;
        }
        fullHeight = y + 25;
        var options = intent.getBundleExtra("dev.vitanative.graphics.v1");
        level = options == null ? 0 : Math.max(0, Math.min(2, options.getInt("fps_overlay", 1) - 1));
        int size = intent.getIntExtra("vita_hud_size", 2);
        var display = getResources().getDisplayMetrics();
        float desired = display.density * (size == 1 ? 0.33f : size == 3 ? 0.57f : 0.45f);
        scale = Math.min(desired, Math.min(display.widthPixels / 332f, display.heightPixels / 530f));
        int position = intent.getIntExtra("vita_hud_position", 1);
        int opacity = intent.getIntExtra("vita_hud_opacity", 2);
        background = opacity == 1 ? 140 : opacity == 3 ? 255 : 217;
        pen.setTypeface(android.graphics.Typeface.create("sans-serif", 0));
        pen.setTextSize(26);
        String name = intent.getStringExtra("vita_driver_name");
        driver = android.text.TextUtils.ellipsize(name == null || name.isEmpty() ? "System driver" : name,
                new android.text.TextPaint(pen), 284, android.text.TextUtils.TruncateAt.END).toString();
        for (int i = 0; i < 6; i++) {
            float x = 28 + i*28;
            traces.moveTo(x, 0);
            traces.lineTo(x, 172 - i*15);
            traces.lineTo(x+82, 254 - i*15);
            traces.lineTo(x+82, 318 - i*15);
            traces.lineTo(x+242, 478 - i*15);
            traces.lineTo(x+242, 520);
            traces.addCircle(x, 56 + i*9, 9, Path.Direction.CW);
        }
        bolt.moveTo(1,-12); bolt.lineTo(-8,2); bolt.lineTo(-1,2);
        bolt.lineTo(-3,12); bolt.lineTo(9,-3); bolt.lineTo(2,-3); bolt.close();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        activity.addContentView(this, new FrameLayout.LayoutParams((int)Math.ceil(332*scale),
                (int)Math.ceil(530*scale), (position > 2 ? Gravity.BOTTOM : Gravity.TOP)
                | (position % 2 == 0 ? Gravity.RIGHT : Gravity.LEFT)));
    }

    public void cycle() {
        boolean wasOff = level == 0;
        level = (level + 1) % 3;
        restart(wasOff || level == 0);
    }
    public void setForeground(boolean value) {
        if (foreground == value) return;
        foreground = value;
        restart(true);
    }
    public void setSessionHeld(boolean value) {
        if (sessionHeld == value) return;
        sessionHeld = value;
        restart(true);
    }
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (tick != null) restart(true);
    }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); restart(true); }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        removeCallbacks(guard);
        super.onDetachedFromWindow();
    }
    private void restart(boolean discontinuity) {
        removeCallbacks(tick);
        removeCallbacks(guard);
        if (activity != null && activity.getIntent().getIntExtra("vita_power_guard", 0) == 2
                && isAttachedToWindow() && getWindowVisibility() == VISIBLE) post(guard);
        if (getLayoutParams() != null) {
            int height = (int)Math.ceil(((level == 2 ? fullHeight : 104) + 20)*scale);
            if (getLayoutParams().height != height) {
                getLayoutParams().height = height;
                requestLayout();
            }
        }
        if (discontinuity) {
            frameSamples.discontinuity();
            newTraceSegment = true;
            last = 0;
            generated = -1;
        }
        invalidate();
        if (foreground && !sessionHeld && level > 0 && isAttachedToWindow()
                && getWindowVisibility() == VISIBLE) post(tick);
    }

    private void acceptFrame(long ns) {
        history[cursor] = ns / 1e6f;
        cursor = (cursor + 1) % history.length;
        count = Math.min(count + 1, history.length);
    }

    private void sample() {
        long flips;
        try { flips = snapshot(times); }
        catch (UnsatisfiedLinkError absent) {
            fps = "— → —";
            invalidate();
            return;
        }
        if (newTraceSegment) {
            guestTrace.reset();
            newTraceSegment = false;
        }
        guestTrace.sample(flips, times);
        long now = SystemClock.elapsedRealtime();
        frameSamples.sample(flips, times, acceptFrame);
        double rate = frameSamples.recentRate(times, System.nanoTime());
        if (last == 0 || now-last >= 950) {
            long[] fg = FrameGeneration.counters();
            boolean valid = fg != null && generated >= 0 && fg[0] >= generated && fg[1] >= posted && now > last;
            double extra = valid ? (fg[0]-generated)*1000.0/(now-last) : 0;
            double output = valid ? (fg[1]-posted)*1000.0/(now-last) : rate;
            posted = fg == null ? 0 : fg[1];
            generated = fg == null ? -1 : fg[0];
            fps = Math.round(rate) + " → " + (fg != null && !valid ? "—" : Long.toString(Math.round(output)));
            double ms = rate == 0 ? 0 : 1000/rate;
            frame = rate == 0 ? "—" : String.format(Locale.US, "%.1f ms", ms);
            System.arraycopy(history, 0, sorted, 0, count);
            Arrays.sort(sorted, 0, count);
            double one = HudPercentiles.lowRate(sorted, count, 100);
            low = Double.isFinite(one) ? Long.toString(Math.round(one)) : "—";
            slow = one > 0 && one < rate * 0.85;
            if (recording.size() == 1800) recording.removeFirst();
            recording.addLast(String.format(Locale.US, "%d,%.2f,%s,%s,%s,%s,%s,%d,%s,%s,%d,%d,%d,%d\n",
                    now, rate, valid ? Math.round(extra) : "", valid ? Math.round(output) : "",
                    rate == 0 ? "" : String.format(Locale.US, "%.2f", ms), HudPercentiles.csvValue(one),
                    HudPercentiles.csvValue(HudPercentiles.lowRate(sorted, count, 1000)),
                    frameSamples.hitches(), fg == null ? "Off" : FrameGeneration.engineName(),
                    shaderColumns() + "," + pipelineColumns(), now - sessionStart,
                    frameSamples.longStalls(), frameSamples.overwritten(), SUMMARY_SCHEMA));
            last = now;
        }
        if (level == 2 && showSensors && now >= nextResources && sampling.compareAndSet(false, true)) {
            nextResources = now + 2000;
            var context = activity.getApplicationContext();
            java.util.concurrent.ForkJoinPool.commonPool().execute(() -> {
                try { sensors.sample(context); }
                catch (RuntimeException unavailable) { android.util.Log.d("VitaHUD", "Counters unavailable", unavailable); }
                finally { sampling.set(false); }
            });
        }
        invalidate();
        postDelayed(tick, level == 2 ? 200 : 1000);
    }

    public void exportGuestFrames(int request) {
        long[] capture = guestTrace.snapshot();
        if (capture.length < 101) {
            message("Enable the FPS overlay and collect at least 100 continuous guest frames.");
            return;
        }
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "vita-native-guest-frame-times.csv");
        try {
            pendingGuestTrace = capture;
            activity.startActivityForResult(picker, request);
        } catch (android.content.ActivityNotFoundException unavailable) {
            pendingGuestTrace = null;
            message("File picker unavailable.");
        }
    }

    public void saveGuestFrames(android.net.Uri uri) {
        var capture = pendingGuestTrace;
        pendingGuestTrace = null;
        if (uri == null || capture == null) return;
        new Thread(() -> {
            try (var stream = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) throw new java.io.IOException("No output stream");
                var out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(stream,
                        java.nio.charset.StandardCharsets.UTF_8));
                out.write("elapsed_guest_ns,guest_frame_ns\n");
                for (int i = 1; i < capture.length; i++) {
                    out.write((capture[i] - capture[0]) + "," + (capture[i] - capture[i - 1]) + "\n");
                }
                out.flush();
                post(() -> message("Guest frame times exported."));
            } catch (Exception failure) {
                post(() -> message("Could not export guest frame times."));
            }
        }, "vita-guest-frame-export").start();
    }

    public void export(int request) {
        if (recording.isEmpty()) { message("Enable the FPS overlay to collect samples."); return; }
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "vita-native-performance.csv");
        try { activity.startActivityForResult(picker, request); }
        catch (android.content.ActivityNotFoundException e) { message("File picker unavailable."); }
    }

    private void message(String text) {
        android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_SHORT).show();
    }

    public void save(android.net.Uri uri) {
        var rows = new java.util.ArrayList<>(recording);
        new Thread(() -> {
            try (var out = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new java.io.IOException("No output stream");
                out.write((SUMMARY_HEADER + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for (String row : rows) out.write(row.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception failure) {
                post(() -> message("Could not export performance data."));
                return;
            }
            post(() -> message("Performance data exported."));
        }, "vita-hud-export").start();
    }

    private void row(Canvas c, String label, String value, int y, int color, int x) {
        pen.setTextAlign(Paint.Align.LEFT);
        pen.setColor(BrandColors.SUBTLE);
        c.drawText(label, x, y, pen);
        pen.setTextAlign(Paint.Align.RIGHT);
        pen.setColor(color);
        pen.setFakeBoldText(y == 46);
        float width = 294 - x - pen.measureText(label);
        pen.setTextScaleX(Math.min(1f, width / Math.max(1f, pen.measureText(value))));
        c.drawText(value, 299, y, pen);
        pen.setTextScaleX(1);
        pen.setFakeBoldText(false);
    }

    private void icon(Canvas c, int index, int y) {
        c.save();
        c.translate(22, y-10);
        pen.setColor(BrandColors.HIGHLIGHT);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(2.4f);
        if (index == 2) {
            c.drawRoundRect(-3,-11,3,5,3,3,pen);
            c.drawCircle(0,7,5,pen);
        } else if (index == 3) {
            pen.setStyle(Paint.Style.FILL);
            c.drawPath(bolt, pen);
        } else if (index == 4) {
            c.drawRoundRect(-10,-6,9,6,2,2,pen);
            c.drawLine(12,-3,12,3,pen);
            pen.setStyle(Paint.Style.FILL);
            c.drawRect(-7,-3,3,3,pen);
        } else if (index == 5) {
            c.drawRoundRect(-11,-6,11,6,6,6,pen);
            c.drawLine(-8,0,-2,0,pen); c.drawLine(-5,-3,-5,3,pen);
            c.drawCircle(5,0,1,pen);
        } else {
            c.drawRoundRect(-11,-5,11,5,1,1,pen);
            for (int x=-7; x<=8; x+=5) { c.drawLine(x,-2,x,2,pen); c.drawLine(x,6,x,9,pen); }
        }
        pen.setStyle(Paint.Style.FILL);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        if (level == 0) return;
        c.scale(scale,scale);
        float bottom = level == 1 ? 104 : fullHeight;
        c.translate(4,10);
        pen.setColor(BrandColors.DEEP);
        pen.setAlpha(background);
        c.drawRoundRect(0,0,320,bottom,15,15,pen);
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(BrandColors.OUTLINE);
        pen.setStrokeWidth(1.6f);
        c.drawRoundRect(0,0,320,bottom,15,15,pen);
        c.save();
        c.clipRect(3,2,317,bottom-2);
        pen.setStrokeWidth(8);
        pen.setAlpha(42);
        c.drawPath(traces,pen);
        c.restore();
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(27);
        if (level == 1 || rows[0] != 0) row(c,"FPS",fps,46,BrandColors.TEXT,6);
        int graph = level == 1 ? 86 : rows[1];
        pen.setColor(BrandColors.HIGHLIGHT);
        for (int i=0; graph != 0 && i<Math.min(count,49); ++i) {
            float ms = history[(cursor+history.length-1-i)%history.length];
            float x = 293-i*6;
            c.drawRect(x,graph-Math.min(31,ms*0.85f),x+5,graph,pen);
        }
        if (level == 1) return;
        if (rows[2] != 0) row(c,"1% low",low,rows[2],slow ? 0xffff9877 : BrandColors.HIGHLIGHT,6);
        if (rows[3] != 0) row(c,"Frame",frame,rows[3],BrandColors.TEXT,6);
        String[] values = sensors.values;
        for (int i=0; i<LABELS.length; i++) {
            int bottomY = rows[i+4];
            if (bottomY == 0) continue;
            if (i>=2) icon(c,i,bottomY);
            String value = i == 0 ? values[i] + "  — ms" : values[i];
            row(c,LABELS[i],value,bottomY,BrandColors.TEXT,i>=2 ? 46 : 6);
        }
        pen.setColor(BrandColors.SUBTLE);
        pen.setTextSize(26);
        pen.setTextAlign(Paint.Align.CENTER);
        if (rows[11] != 0) c.drawText(driver,160,rows[11],pen);
    }
}
