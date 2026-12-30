package dev.vitanative.library;

import android.app.Activity;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Captures the game surface only. No microphone, screen projection or audio permissions. */
public final class GameCapture {
    private final Activity activity;
    private final HandlerThread thread = new HandlerThread("vita-capture");
    private final Handler worker;
    private final TextView indicator;
    private MediaRecorder recorder;
    private Surface output;
    private ParcelFileDescriptor descriptor;
    private Bitmap video;
    private Uri clip;
    private boolean recording, screenshot;
    private int frames;
    private long started;

    public GameCapture(Activity owner) {
        activity = owner;
        thread.start();
        worker = new Handler(thread.getLooper());
        indicator = new TextView(owner);
        var visuals=HostedMenuVisuals.read(owner);
        int density8=Math.round(8*owner.getResources().getDisplayMetrics().density);
        indicator.setText("REC  /  Stop");
        indicator.setTextColor(0xFFFFFFFF);
        indicator.setTextSize(visuals.sp(16));
        indicator.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        indicator.setGravity(Gravity.CENTER);
        indicator.setMinHeight(Math.round(48*owner.getResources().getDisplayMetrics().density));
        indicator.setPadding(2*density8,density8,2*density8,density8);
        indicator.setContentDescription("Recording silent game clip. Tap to stop.");
        indicator.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var background=new android.graphics.drawable.GradientDrawable();
        background.setColor(0xFF8D1B36);
        background.setCornerRadius(1.5f*density8);
        background.setStroke(Math.max(1,density8/4),0xFFFFC4C9);
        indicator.setBackground(background);
        indicator.setVisibility(View.GONE);
        indicator.setOnClickListener(v -> pause());
        owner.addContentView(indicator,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    }

    private static SurfaceView find(View view) {
        if (view instanceof SurfaceView surface && surface.getHolder().getSurface().isValid()) return surface;
        if (view instanceof ViewGroup group)
            for (int i=0; i<group.getChildCount(); i++) {
                var match = find(group.getChildAt(i));
                if (match != null) return match;
            }
        return null;
    }

    private void message(String text) {
        activity.runOnUiThread(() -> Toast.makeText(activity,text,Toast.LENGTH_SHORT).show());
    }

    public void capture(boolean movie) {
        if (movie && recording) { pause(); return; }
        SurfaceView view = find(activity.getWindow().getDecorView());
        if (view == null) { message("No active game surface"); return; }
        var frame = view.getHolder().getSurfaceFrame();
        int w = frame.width(), h = frame.height();
        if (w <= 0 || h <= 0) return;
        if (movie) {
            recording = true;
            indicator.setVisibility(View.VISIBLE);
            worker.post(() -> start(view,w,h));
        } else if (!screenshot) {
            screenshot = true;
            worker.post(() -> {
                try {
                    Bitmap image = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                    PixelCopy.request(view,image,result -> {
                        Uri item = null;
                        try {
                            if (result != PixelCopy.SUCCESS) throw new java.io.IOException();
                            item = create(false);
                            try (var stream = activity.getContentResolver().openOutputStream(item)) {
                                if (stream == null || !image.compress(Bitmap.CompressFormat.PNG,100,stream))
                                    throw new java.io.IOException();
                            }
                            publish(item);
                            message("Screenshot saved to Pictures/Vita Native");
                        } catch (Exception failed) { discard(item); message("Screenshot unavailable"); }
                        finally { image.recycle(); activity.runOnUiThread(() -> screenshot = false); }
                    },worker);
                } catch (RuntimeException failed) {
                    activity.runOnUiThread(() -> screenshot = false);
                    message("Screenshot unavailable");
                }
            });
        }
    }

    private Uri create(boolean movie) throws java.io.IOException {
        var values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,"Vita-"+System.currentTimeMillis()+(movie?".mp4":".png"));
        values.put(MediaStore.MediaColumns.MIME_TYPE,movie?"video/mp4":"image/png");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,(movie?"Movies":"Pictures")+"/Vita Native");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri = activity.getContentResolver().insert(movie ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if (uri == null) throw new java.io.IOException();
        return uri;
    }

    private void publish(Uri uri) throws java.io.IOException {
        var values = new ContentValues();
        values.put(MediaStore.MediaColumns.IS_PENDING,0);
        if (activity.getContentResolver().update(uri,values,null,null) != 1) throw new java.io.IOException();
    }

    private void discard(Uri uri) {
        if (uri != null) try { activity.getContentResolver().delete(uri,null,null); }
        catch (RuntimeException ignored) {}
    }

    private void start(SurfaceView view,int w,int h) {
        try {
            double scale = Math.min(1,Math.min(1280.0/w,720.0/h));
            int width = (int)(w*scale)&~1, height = (int)(h*scale)&~1;
            frames = 0;
            clip = create(true);
            descriptor = activity.getContentResolver().openFileDescriptor(clip,"rw");
            recorder = new MediaRecorder();
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setVideoSize(width,height);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(6000000);
            recorder.setOutputFile(descriptor.getFileDescriptor());
            recorder.prepare();
            output = recorder.getSurface();
            video = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            recorder.start();
            started = android.os.SystemClock.uptimeMillis();
            copy(view,recorder);
        } catch (Exception failed) { finish(false); }
    }

    private void copy(SurfaceView view, MediaRecorder session) {
        if (recorder != session) return;
        long next = android.os.SystemClock.uptimeMillis()+33;
        try {
            PixelCopy.request(view,video,result -> {
                if (recorder != session) return;
                if (result != PixelCopy.SUCCESS) { finish(true); return; }
                try {
                    var canvas = output.lockHardwareCanvas();
                    try { canvas.drawBitmap(video,null,new android.graphics.Rect(0,0,canvas.getWidth(),canvas.getHeight()),null); }
                    finally { output.unlockCanvasAndPost(canvas); }
                    frames++;
                    if (next-started >= 300000) finish(true);
                    else worker.postAtTime(() -> copy(view,session),next);
                } catch (RuntimeException failure) { finish(true); }
            },worker);
        } catch (RuntimeException failure) { finish(true); }
    }

    private void finish(boolean save) {
        if (recorder != null) {
            try { recorder.stop(); } catch (RuntimeException ignored) { save = false; }
            recorder.release();
            recorder = null;
        }
        if (output != null) output.release();
        output = null;
        video = null; // PixelCopy may still own the bitmap until its callback.
        if (descriptor != null) try { descriptor.close(); } catch (java.io.IOException ignored) {}
        descriptor = null;
        try {
            if (!save || frames == 0 || clip == null) throw new java.io.IOException();
            publish(clip);
            message("Clip saved to Movies/Vita Native");
        } catch (Exception failure) { discard(clip); message("Clip could not be saved"); }
        clip = null;
        activity.runOnUiThread(() -> { recording = false; indicator.setVisibility(View.GONE); });
    }

    public void pause() { worker.post(() -> { if (recorder != null) finish(true); }); }
    public void close() { pause(); thread.quitSafely(); }
}
