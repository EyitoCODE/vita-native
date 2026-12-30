package dev.vitanative.library;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.util.Arrays;
import java.util.Locale;

/** Game flips measure guest frame production. Posted frames are not panel refreshes. */
public final class GameHud extends View {
    static native long snapshot(long[] times);
    static native long shaderCounts();
    static native long pipelineCounts();
    static native long renderDimensions();
    private boolean renderTelemetry = true, frameTelemetry = true;
    private String renderBuffer = "-";
    private boolean pipelineTelemetry = true;
    private long priorShaderMiss=-1, priorLivePipeline=-1;
    private String shaderActivity="-", pipelineActivity="-";
    private static String activity(long previous,long total) {
        return previous >=0 && total>=previous ? "+"+(total-previous)+" / "+total : Long.toString(total);
    }
    private String pipelineColumns() {
        if (pipelineTelemetry) {
            try {
                long totals = pipelineCounts(), live = totals & 0xffffffffL;
                pipelineActivity = activity(priorLivePipeline, live);
                priorLivePipeline = live;
                return (totals >>> 32) + "," + live;
            } catch (UnsatisfiedLinkError olderRuntime) {
                pipelineTelemetry = false; pipelineActivity = "-";
            }
        }
        return ",";
    }
    private boolean shaderTelemetry = true;

    private String shaderColumns() {
        if (shaderTelemetry) {
            try {
                long counters = shaderCounts();
                long hits = counters >>> 32, misses = Math.max(0,(counters & 0xffffffffL) - hits);
                shaderActivity = activity(priorShaderMiss, misses);
                priorShaderMiss = misses;
                return hits + "," + misses;
            } catch (UnsatisfiedLinkError olderRuntime) {
                shaderTelemetry = false; shaderActivity = "-";
            }
        }
        return ",";
    }
    private final int[] rows = new int[HudMetrics.COUNT], columns = new int[HudMetrics.COUNT];
    private int fullHeight=64, fullWidth=320;
    private int metricMask; // UI-thread owned; sensor worker receives a snapshot
    private final HudMetrics.Theme theme;
    private final boolean showFgCounters;
    private final long[] times = new long[HudFrameSamples.RING_SIZE];
    private final HudFrameSamples frameSamples = new HudFrameSamples();
    private final java.util.function.LongConsumer acceptFrame = this::acceptFrame;
    private static final java.util.function.LongConsumer IGNORE_FRAME = ns -> {};
    private boolean foreground, sessionHeld;
    private final PerformanceLog performance;
    private final float[] history = new float[4096], sorted = new float[4096];
    private final HudSensors sensors = new HudSensors();
    private final java.util.concurrent.atomic.AtomicBoolean sampling = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile long sensorEpoch, completedSensorEpoch = -1;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final int WIDTH = 444, FPS_HEIGHT = 92, LINE = 54;
    private static final int BASIC_HEIGHT = FPS_HEIGHT + LINE * (HudMetrics.BASIC_SYSTEM.length + 2);
    private final android.graphics.Path trace = new android.graphics.Path();
    private final float desiredScale;
    private float scale;
    private final boolean right, bottom;
    private final SharedPreferences placement;
    private final String placementKey;
    private final int touchSlop;
    private float fractionX, fractionY, downX, downY, startX, startY;
    private int cardX, cardY, dragX, dragY;
    private boolean dragFramePosted;
    private final Runnable dragFrame = this::applyDragFrame;
    private int touchPointer = -1;
    private boolean dragging, tapEligible;
    private ViewGroup container;
    private final int[] location = new int[2];
    private final OnLayoutChangeListener containerLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
        if ((r - l) != (or - ol) || (b - t) != (ob - ot)) { cancelTouch(); layoutCard(); }
    };
    private final String driver;
    private final int background;
    private final Runnable tick = this::sample;
    private int cursor, count;
    private HudPresentation.Mode mode;
    private HudPresentation.Mode rememberedMode=HudPresentation.Mode.FPS_ONLY;
    record OverlayState(HudPresentation.Mode displayed,HudPresentation.Mode remembered) {}
    private long last, generated, posted, nextResources;
    private String fps = "-", low = "-", frame = "-", generatedFps = "-", postedFps = "-";
    private boolean generatedPostedCounter, previousGeneratedPosted;
    private long lastCounterSession = -1;
    private boolean slow;
    private final Activity activity;

    public GameHud(Activity activity, PerformanceLog performance) {
        super(activity);
        this.activity = activity;
        this.performance = performance;
        Intent intent = activity.getIntent();
        showFgCounters = intent.getBooleanExtra("vita_lsfg", false) || intent.getBooleanExtra("vita_zerofg", false);
        metricMask = HudMetrics.decode(intent.getIntExtra("vita_hud_mask", 0));
        int palette=intent.getIntExtra("vita_hud_color",1);
        theme=palette==1?new HudMetrics.Theme(0xff0b1326,0xff344660,0xfff1f5ff,0xffb5c4dc,0xff6af2cf)
                :HudMetrics.theme(palette);
        var options = intent.getBundleExtra("dev.vitanative.graphics.v1");
        mode = HudPresentation.fromSetting(options == null ? 1 : options.getInt("fps_overlay", 1));
        if (mode != HudPresentation.Mode.OFF) rememberedMode=mode;
        int size = intent.getIntExtra("vita_hud_size", 2);
        var display = getResources().getDisplayMetrics();
        desiredScale = display.density * (size == 1 ? 0.36f : size == 3 ? 0.62f : 0.5f);
        layoutMetrics(display.widthPixels, display.heightPixels);
        scale = fittedScale(display.widthPixels, display.heightPixels);
        int position = Math.max(1, Math.min(4, intent.getIntExtra("vita_hud_position", 1)));
        right = position % 2 == 0;
        bottom = position > 2;
        placement = activity.getSharedPreferences("vita.hud.position.v1", Activity.MODE_PRIVATE);
        String profile = intent.getStringExtra("vita_profile");
        placementKey = (profile == null ? "default" : profile) + "." + position;
        fractionX = placement.getFloat(placementKey + ".x", Float.NaN);
        fractionY = placement.getFloat(placementKey + ".y", Float.NaN);
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        int opacity = intent.getIntExtra("vita_hud_opacity", 2);
        background = opacity == 1 ? 140 : opacity == 3 ? 255 : 217;
        pen.setTypeface(android.graphics.Typeface.MONOSPACE);
        pen.setTextSize(26);
        String name = intent.getStringExtra("vita_driver_name");
        driver = android.text.TextUtils.ellipsize(name == null || name.isEmpty() ? "System driver" : name,
                new android.text.TextPaint(pen), 284, android.text.TextUtils.TruncateAt.END).toString();
        setClickable(true); // Tap cycles visible detail; drag retains existing placement.
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        updateModeView();
        activity.addContentView(this, new FrameLayout.LayoutParams(cardWidth(), cardHeight(),
                Gravity.TOP | Gravity.LEFT));
        trackContainer();
    }

    /** Matches the per-game graphics preference values, not cycle order. */
    public int overlaySetting() { return mode.setting; }

    public void setOverlaySetting(int setting) {
        HudPresentation.Mode next = HudPresentation.fromSetting(setting);
        if (next != HudPresentation.Mode.OFF) rememberedMode=next;
        if (next == mode) return;
        boolean discontinuity = mode == HudPresentation.Mode.OFF || next == HudPresentation.Mode.OFF;
        cancelTouch();
        boolean minimalTransition = mode == HudPresentation.Mode.FPS_ONLY || next == HudPresentation.Mode.FPS_ONLY;
        mode = next;
        sensorEpoch++;
        nextResources = 0;
        last = 0;
        lastCounterSession = -1;
        generatedFps = postedFps = "-";
        if (minimalTransition) { count = cursor = 0; low = frame = "-"; slow = false; }
        updateModeView();
        restart(discontinuity);
    }

    /** Session-only visibility toggle. Do not change prefs or metric choices. */
    public boolean toggleOverlay() {
        setOverlaySetting(mode==HudPresentation.Mode.OFF ? rememberedMode.setting : HudPresentation.Mode.OFF.setting);
        return mode != HudPresentation.Mode.OFF;
    }

    public boolean overlayEnabled(){return mode != HudPresentation.Mode.OFF;}

    OverlayState overlayState(){return new OverlayState(mode,rememberedMode);}
    void restoreOverlayState(OverlayState state) {
        setOverlaySetting(state.displayed().setting);
        rememberedMode=state.remembered();
    }

    int metricSetting(){return HudMetrics.encode(metricMask);}
    void setMetricSetting(int stored) {
        if (!HudMetrics.validStored(stored)) throw new IllegalArgumentException("Invalid overlay metrics");
        int selected=HudMetrics.decode(stored);
        if (selected==metricMask) return;
        cancelTouch();
        metricMask=selected;
        sensorEpoch++;
        nextResources=0;
        restart(false);
    }

    private void updateModeView() {
        setVisibility(mode == HudPresentation.Mode.OFF ? INVISIBLE : VISIBLE);
        String label = switch (mode) {
            case OFF -> "Off";
            case FPS_ONLY -> "FPS only";
            case BASIC -> "Basic";
            case FULL -> "Full";
        };
        setContentDescription(getResources().getString(R.string.quick_overlay_accessible,label));
    }

    private int heightUnits() {
        return switch (mode) {
            case BASIC -> BASIC_HEIGHT + (showFgCounters ? LINE*2 : 0);
            case FULL -> fullHeight;
            default -> FPS_HEIGHT;
        };
    }

    /** Full metrics are compact rows, split into two columns only when
     * landscape has enough width and the selected list is long. */
    private void layoutMetrics(int width,int height) {
        Arrays.fill(rows,0); Arrays.fill(columns,0);
        int selected=Integer.bitCount(metricMask);
        boolean dual=selected>=12 && width>height*1.25f;

        int[] y={2,2};
        int at=0;
        for(int metric: HudMetrics.ORDER){
            if(!HudMetrics.has(metricMask,metric))continue;
            int col=dual?at++%2:0;
            columns[metric]=col;
            y[col]+=LINE;
            rows[metric]=y[col];
        }
        fullWidth=dual?WIDTH*2:WIDTH;
        fullHeight=Math.max(FPS_HEIGHT,Math.max(y[0],y[1])+34);
    }
    private int widthUnits(){
        if(mode==HudPresentation.Mode.FULL)return fullWidth;
        return mode==HudPresentation.Mode.BASIC?366:258;
    }
    private float fittedScale(int width, int height) {
        float density=getResources().getDisplayMetrics().density;
        float scale=desiredScale*(height<450*density?.80f:height>width?.87f:1f);
        return Math.min(scale,Math.min(width/(widthUnits()+12f),height/(heightUnits()+12f)));
    }

    private int cardWidth() { return Math.max(1, (int)Math.ceil(widthUnits() * scale)); }
    private int cardHeight() { return Math.max(1, (int)Math.ceil(heightUnits() * scale)); }

    private void trackContainer() {
        if (container == null && getParent() instanceof ViewGroup parent) {
            container = parent;
            container.addOnLayoutChangeListener(containerLayout);
        }
        layoutCard();
    }

    private void layoutCard() {
        if (container == null || container.getWidth() == 0 || container.getHeight() == 0) return;
        int width = container.getWidth(), height = container.getHeight();
        layoutMetrics(width,height);
        scale = fittedScale(width, height);
        int cardW = cardWidth(), cardH = cardHeight();
        if (!dragging) {

            cardX = Math.round(HudPresentation.offset(fractionX, width, cardW, right, width*.02f));
            cardY = Math.round(HudPresentation.offset(fractionY, height, cardH, bottom, height*.03f));
        }
        positionCard(cardX, cardY, cardW, cardH);
        invalidate();
    }

    private void positionCard(int x, int y, int width, int height) {
        if (!(getLayoutParams() instanceof FrameLayout.LayoutParams params)) return;
        if (params.leftMargin == x && params.topMargin == y
                && params.width == width && params.height == height) return;
        // Android composites siblings over SDL's SurfaceView using actual
        // layout geometry. Translating a sibling after layout can clip it.
        params.leftMargin = x;
        params.topMargin = y;
        params.width = width;
        params.height = height;
        requestLayout();
    }

    private void applyDragFrame() {
        dragFramePosted = false;
        if (!dragging || container == null) return;
        cardX = Math.round(HudPresentation.clamp(dragX, container.getWidth(), cardWidth()));
        cardY = Math.round(HudPresentation.clamp(dragY, container.getHeight(), cardHeight()));
        positionCard(cardX, cardY, cardWidth(), cardHeight());
    }

    private void stopDragFrame() {
        removeCallbacks(dragFrame);
        dragFramePosted = false;
    }

    private boolean interactive() {
        return foreground && !sessionHeld && mode != HudPresentation.Mode.OFF
                && isShown() && getWindowVisibility() == VISIBLE;
    }

    private boolean inside(float x, float y) {
        return HudPresentation.insideCard(x, y, widthUnits(), heightUnits(), scale);
    }

    @Override public boolean performClick() {
        if (!interactive()) return false;
        super.performClick();
        setOverlaySetting(HudPresentation.next(mode, false).setting);
        return true;
    }

    private void cancelTouch() {
        boolean releaseIntercept = dragging;
        touchPointer = -1;
        tapEligible = false;
        dragging = false;
        stopDragFrame();
        if (releaseIntercept && container != null) container.requestDisallowInterceptTouchEvent(false);
    }

    /** Let the activity reserve its edge-swipe gesture only outside the visible HUD. */
    public boolean containsTouch(MotionEvent event) {
        if (!interactive()) return false;
        getLocationOnScreen(location);
        return inside(event.getRawX() - location[0], event.getRawY() - location[1]);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!interactive() || !inside(event.getX(), event.getY())) return false;
            touchPointer = event.getPointerId(0);
            downX = event.getRawX();
            downY = event.getRawY();
            startX = cardX;
            startY = cardY;
            dragging = false;
            tapEligible = true;
            return true;
        }
        if (touchPointer < 0) return false;
        int index = event.findPointerIndex(touchPointer);
        boolean pointerLifted = action == MotionEvent.ACTION_POINTER_UP
                && event.getPointerId(event.getActionIndex()) == touchPointer;
        if (!interactive() || action == MotionEvent.ACTION_CANCEL || index < 0 || pointerLifted) {
            cancelTouch();
            layoutCard();
            return true;
        }
        if (event.getPointerCount() != 1 || action == MotionEvent.ACTION_POINTER_DOWN)
            tapEligible = false;
        if (action == MotionEvent.ACTION_MOVE && container != null) {
            float dx = event.getRawX(index) - downX, dy = event.getRawY(index) - downY;
            if (!HudPresentation.withinTapSlop(dx, dy, touchSlop)) tapEligible = false;
            if (!dragging && !HudPresentation.withinTapSlop(dx, dy, touchSlop)) {
                dragging = true;
                container.requestDisallowInterceptTouchEvent(true);
            }
            if (dragging) {
                dragX = Math.round(startX + dx);
                dragY = Math.round(startY + dy);
                if (!dragFramePosted) {
                    dragFramePosted = true;
                    postOnAnimation(dragFrame);
                }
            }
        } else if (action == MotionEvent.ACTION_UP) {
            boolean tap = tapEligible && !dragging && event.getPointerCount() == 1
                    && HudPresentation.withinTapSlop(event.getRawX(index)-downX,
                            event.getRawY(index)-downY, touchSlop)
                    && inside(event.getX(index), event.getY(index));
            if (dragging && container != null
                    && container.getWidth() > 0 && container.getHeight() > 0) {
                // Include a last move even when UP arrives before the next
                // display frame, then save the final clamped placement.
                dragX = Math.round(startX + event.getRawX(index) - downX);
                dragY = Math.round(startY + event.getRawY(index) - downY);
                applyDragFrame();
                fractionX = (float) cardX / container.getWidth();
                fractionY = (float) cardY / container.getHeight();
                placement.edit().putFloat(placementKey + ".x", fractionX)
                        .putFloat(placementKey + ".y", fractionY).apply();
            }
            cancelTouch();
            if (tap) performClick();
            else layoutCard();
        }
        return true;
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
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        trackContainer();
        restart(true);
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        if(performance!=null)performance.pause();
        cancelTouch();
        if (container != null) {
            container.removeOnLayoutChangeListener(containerLayout);
            container = null;
        }
        super.onDetachedFromWindow();
    }
    private void restart(boolean discontinuity) {
        removeCallbacks(tick);
        if (discontinuity) {
            cancelTouch();
            sensorEpoch++;
            nextResources = 0;
        }
        layoutCard();
        if (discontinuity) {
            frameSamples.discontinuity();
            last = 0;
            generated = -1;
            posted = -1;
            lastCounterSession = -1;
            priorShaderMiss = priorLivePipeline = -1;
            shaderActivity = pipelineActivity = "-";
            count=cursor=0; low=frame="-";
            fps = generatedFps = postedFps = "-";
        }
        invalidate();
        boolean playing=foreground&&!sessionHeld&&isAttachedToWindow()&&getWindowVisibility()==VISIBLE;
        if (performance!=null) { if(playing)performance.resume();else performance.pause(); }
        if (playing && mode != HudPresentation.Mode.OFF) post(tick);
    }

    private void acceptFrame(long ns) {
        history[cursor] = ns / 1e6f;
        cursor = (cursor + 1) % history.length;
        count = Math.min(count + 1, history.length);
    }

    private void sample() {
        long flips=0;
        if (frameTelemetry) try { flips = snapshot(times); }
        catch (UnsatisfiedLinkError absent) {
            fps = low = frame = "-";
            frameTelemetry=false;
        }
        boolean framesAvailable=frameTelemetry;
        if (mode == HudPresentation.Mode.FULL && HudMetrics.has(metricMask,HudMetrics.RESOLUTION) && renderTelemetry) {
            try {
                var size = RenderResolution.unpack(renderDimensions());
                renderBuffer = size == null ? "-" : size.label();
            } catch (UnsatisfiedLinkError olderRuntime) {
                renderTelemetry = false; renderBuffer = "-";
            }
        }
        long now = SystemClock.elapsedRealtime();
        if(framesAvailable)frameSamples.sample(flips, times, mode == HudPresentation.Mode.FPS_ONLY ? IGNORE_FRAME : acceptFrame);
        double rate = framesAvailable?frameSamples.recentRate(times, System.nanoTime()):Double.NaN;
        if (last == 0 || now-last >= 950) {
            boolean needFg = mode == HudPresentation.Mode.BASIC && showFgCounters
                    || mode == HudPresentation.Mode.FULL && (HudMetrics.has(metricMask,HudMetrics.GENERATED)
                    || HudMetrics.has(metricMask,HudMetrics.POSTED));
            var fg = needFg ? FrameGeneration.counters() : null;
            boolean sameSession = fg != null && last > 0 && fg.session() == lastCounterSession;
            boolean comparable = sameSession && fg.generatedPosted() == previousGeneratedPosted;
            double extra = comparable ? HudPresentation.counterRate(generated, fg.generated(), now-last) : Double.NaN;
            double output = sameSession ? HudPresentation.counterRate(posted, fg.posted(), now-last) : Double.NaN;
            lastCounterSession = fg == null ? -1 : fg.session();
            generatedPostedCounter = fg != null && fg.generatedPosted();
            previousGeneratedPosted = generatedPostedCounter;
            generated = fg == null ? -1 : fg.generated();
            posted = fg == null ? -1 : fg.posted();
            fps = HudPresentation.rateText(rate);
            generatedFps = HudPresentation.rateText(extra);
            postedFps = HudPresentation.rateText(output);
            if (mode == HudPresentation.Mode.BASIC || mode == HudPresentation.Mode.FULL
                    && HudMetrics.has(metricMask,HudMetrics.FRAME)) {
                double ms = rate == 0 ? 0 : 1000/rate;
                frame = rate > 0 && Double.isFinite(rate) ? String.format(Locale.US, "%.1f ms", ms) : "-";
            }
            if (mode == HudPresentation.Mode.FULL && HudMetrics.has(metricMask,HudMetrics.LOW)) {
                System.arraycopy(history, 0, sorted, 0, count);
                Arrays.sort(sorted, 0, count);
                double one = HudPercentiles.lowRate(sorted, count, 100);
                low = Double.isFinite(one) ? Long.toString(Math.round(one)) : "-";
                slow = one > 0 && one < rate * 0.85;
            }
            if(mode==HudPresentation.Mode.FULL && HudMetrics.has(metricMask,HudMetrics.SHADERS))shaderColumns();
            if(mode==HudPresentation.Mode.FULL && HudMetrics.has(metricMask,HudMetrics.PIPELINES))pipelineColumns();
            last = now;
        }
        int requestedSensors = mode == HudPresentation.Mode.BASIC ? HudMetrics.BASIC_SENSORS
                : mode == HudPresentation.Mode.FULL ? metricMask & HudMetrics.SENSORS : 0;
        if (requestedSensors!=0 && now >= nextResources && sampling.compareAndSet(false, true)) {
            nextResources = now + 2000;
            var context = activity.getApplicationContext();
            long requestEpoch = sensorEpoch;
            java.util.concurrent.ForkJoinPool.commonPool().execute(() -> {
                try { sensors.sample(context, requestedSensors); completedSensorEpoch = requestEpoch; }
                catch (RuntimeException unavailable) { android.util.Log.d("VitaHUD", "Counters unavailable", unavailable); }
                finally { sampling.set(false); }
            });
        }
        invalidate();
        postDelayed(tick, mode == HudPresentation.Mode.FULL ? 200 : 500);
    }

    /** Exports use the explicit local logger, never the visual HUD window. */
    public void exportGuestFrames(int request) {
        if(performance!=null)performance.chooseGuestFrames(activity,request);
        else android.widget.Toast.makeText(activity,R.string.perf_enable_first,android.widget.Toast.LENGTH_LONG).show();
    }
    public void saveGuestFrames(android.net.Uri uri) {
        if(performance!=null)performance.saveGuestFrames(activity,uri);
    }
    public void export(int request) {
        if(performance!=null)performance.chooseExport(activity,request);
        else android.widget.Toast.makeText(activity,R.string.perf_enable_first,android.widget.Toast.LENGTH_LONG).show();
    }
    public void save(android.net.Uri uri) {
        if(performance!=null)performance.saveReport(activity,uri);
    }

    private void row(Canvas c,String label,String value,int y,int color,int x) {
        int right=(mode==HudPresentation.Mode.FULL?WIDTH:widthUnits())-25;
        pen.setTextAlign(Paint.Align.LEFT);
        pen.setColor(theme.text());
        if("-".equals(value))value="—";
        float available=right-x-16;
        float labelWidth=Math.min(available*.82f,Math.max(available*.38f,available-pen.measureText(value)));
        label=android.text.TextUtils.ellipsize(label,new android.text.TextPaint(pen),labelWidth,
                android.text.TextUtils.TruncateAt.END).toString();
        c.drawText(label,x,y,pen);
        pen.setTextAlign(Paint.Align.RIGHT);
        pen.setColor(color);
        pen.setFakeBoldText(true);
        float width=Math.max(30,available-pen.measureText(label));
        pen.setTextScaleX(Math.max(.72f,Math.min(1f,width/Math.max(1f,pen.measureText(value)))));
        value=android.text.TextUtils.ellipsize(value,new android.text.TextPaint(pen),width,
                android.text.TextUtils.TruncateAt.END).toString();
        c.drawText(value,right,y,pen);
        pen.setTextScaleX(1);
        pen.setFakeBoldText(false);
    }

    private void graph(Canvas c,int y) {
        // Only draw measured frame times. An unavailable counter leaves the graph empty.
        trace.rewind();
        for(int i=0;i<Math.min(count,49);i++){
            float ms=history[(cursor+history.length-1-i)%history.length];
            float x=338-i*6.35f,top=y-Math.min(36,ms*.85f);
            if(i==0)trace.moveTo(x,top);else trace.lineTo(x,top);
        }
        pen.setColor(theme.accent());
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(4);
        c.drawPath(trace,pen);
        pen.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDraw(Canvas c) {
        if(mode==HudPresentation.Mode.OFF)return;
        c.scale(scale,scale);
        float bottom=heightUnits(),width=widthUnits();
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(theme.panel());pen.setAlpha(background);
        c.drawRoundRect(1,1,width-1,bottom-1,28,28,pen);
        pen.setStyle(Paint.Style.STROKE);pen.setColor(theme.outline());pen.setStrokeWidth(1.6f);
        c.drawRoundRect(1,1,width-1,bottom-1,28,28,pen);
        c.save();
        c.clipRect(0,0,20,bottom);
        pen.setColor(theme.accent());pen.setStrokeWidth(8);
        c.drawRoundRect(4,4,width-4,bottom-4,24,24,pen);
        c.restore();
        pen.setStyle(Paint.Style.FILL);pen.setTextSize(27);
        if(mode!=HudPresentation.Mode.FULL){
            row(c,getResources().getString(R.string.fg_actual_fps),fps,56,theme.accent(),32);
            if(mode==HudPresentation.Mode.BASIC){
                int y=56;
                if(showFgCounters){
                    row(c,getResources().getString(generatedPostedCounter?R.string.fg_generated_fps:R.string.fg_engine_generated),generatedFps,y+=LINE,theme.accent(),32);
                    row(c,getResources().getString(R.string.fg_posted_fps),postedFps,y+=LINE,theme.accent(),32);
                }
                row(c,HudMetrics.label(activity,HudMetrics.FRAME),frame,y+=LINE,theme.accent(),32);
                boolean current=completedSensorEpoch==sensorEpoch;
                String[] values=sensors.values;
                for(int metric:HudMetrics.BASIC_SYSTEM)
                    row(c,HudMetrics.label(activity,metric),current?values[metric]:"-",y+=LINE,theme.accent(),32);
                graph(c,y+LINE);
            }
            return;
        }
        pen.setTextSize(27);
        boolean currentSensors=completedSensorEpoch==sensorEpoch;
        String[] values=sensors.values;
        for(int metric:HudMetrics.ORDER){
            if(rows[metric]==0)continue;
            c.save();c.translate(columns[metric]*WIDTH,0);
            int y=rows[metric];
            String label=HudMetrics.label(activity,metric), value;
            if(metric==HudMetrics.GRAPH){
                graph(c,y+6);
                c.restore();
                continue;
            }
            value=switch(metric){
                case HudMetrics.FPS->fps;
                case HudMetrics.GENERATED->generatedFps;
                case HudMetrics.POSTED->postedFps;
                case HudMetrics.LOW->low;
                case HudMetrics.FRAME->frame;
                case HudMetrics.DRIVER->driver;
                case HudMetrics.RESOLUTION->renderBuffer;
                case HudMetrics.SHADERS->shaderActivity;
                case HudMetrics.PIPELINES->pipelineActivity;
                default->currentSensors?values[metric]:"-";
            };
            if(metric==HudMetrics.GENERATED)
                label=getResources().getString(generatedPostedCounter?R.string.fg_generated_fps:R.string.fg_engine_generated);
            row(c,label,value,y,metric==HudMetrics.LOW&&slow?0xffff9877:theme.accent(),columns[metric]==0?32:22);
            c.restore();
        }
    }
}
