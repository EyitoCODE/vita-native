package dev.vitanative.library;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.util.Locale;

/** Vectors and procedurally drawn fallback illustrations from the local approved gallery. */
public final class ReviewIcons {
    private ReviewIcons() {}

    public static Drawable icon(Context c, String name, int color, int sizeDp) {
        int id = switch (name) {
            case "menu" -> R.drawable.review_menu;
            case "book" -> R.drawable.review_book;
            case "download" -> R.drawable.review_download;
            case "search" -> R.drawable.review_search;
            case "left" -> R.drawable.review_left;
            case "right" -> R.drawable.review_right;
            case "device" -> R.drawable.review_device;
            case "keep" -> R.drawable.review_keep;
            case "check" -> R.drawable.review_check;
            case "chat" -> R.drawable.review_chat;
            case "close" -> R.drawable.review_close;
            case "zoom" -> R.drawable.review_zoom;
            case "plus" -> R.drawable.review_plus;
            case "grid" -> R.drawable.review_grid;
            case "sort" -> R.drawable.review_sort;
            case "gear" -> R.drawable.review_gear;
            case "play" -> R.drawable.review_play;
            case "queue" -> R.drawable.review_queue;
            case "save" -> R.drawable.review_save;
            case "box" -> R.drawable.review_box;
            case "disk" -> R.drawable.review_disk;
            case "file" -> R.drawable.review_file;
            case "folder" -> R.drawable.review_folder;
            case "clock" -> R.drawable.review_clock;
            case "warn" -> R.drawable.review_warn;
            case "chart" -> R.drawable.review_chart;
            case "pause" -> R.drawable.review_pause;
            case "back" -> R.drawable.review_back;
            case "monitor" -> R.drawable.review_monitor;
            case "user" -> R.drawable.review_user;
            case "exit" -> R.drawable.review_exit;
            case "trophy" -> R.drawable.review_trophy;
            case "camera" -> R.drawable.review_camera;
            case "key" -> R.drawable.review_key;
            case "more" -> R.drawable.review_more;
            case "spark" -> R.drawable.review_spark;
            case "list" -> R.drawable.review_list;
            case "brand" -> R.drawable.vn_brand_logo;
            default -> R.drawable.review_gear;
        };
        Drawable icon = c.getDrawable(id).mutate();
        boolean brand = id == R.drawable.vn_brand_logo;
        if (!brand) icon.setTint(color);
        int size = Math.round(sizeDp * c.getResources().getDisplayMetrics().density);
        icon.setBounds(0, 0, size, size);
        return icon;
    }

    static String symbol(CharSequence label) {
        String s = label.toString().toLowerCase(Locale.ROOT);
        String[] groups = {"play|resume|launch","restart|retry|revert","exit|quit","performance|statistics",
                "dlc|pkg|package|add-on","zip|archive|elf|log|file","folder|scan","save|backup","storage|disk",
                "user|profile","troph|achievement","controls|input|button|controller","display|screen|graphics|render|overlay",
                "license","help|guide","queue|build","capture|artwork|screenshot","time|schedule","library|layout","search",
                "advanced|tools","about|version"};
        String[] names = {"play","keep","exit","chart","box","file","folder","save","disk","user","trophy",
                "device","monitor","key","book","queue","camera","clock","grid","search","spark","book"};
        for (int i=0;i<groups.length;i++)
            for (String needle:groups[i].split("\\|")) if (s.contains(needle)) return names[i];
        return "gear";
    }

    private abstract static class Scene extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static Drawable backdrop(int background) {
        if (background != 0xff080f1e) return new android.graphics.drawable.ColorDrawable(background);
        return new Scene() {
            Shader top, bottom;
            @Override protected void onBoundsChange(Rect r) {
                if (r.isEmpty()) return;
                top = glow(.85f,-.27f,.85f,1.27f,0x88184451,.62f);
                bottom = glow(-.05f,1.1f,1.05f,1.1f,0x5734356c,.60f);
            }
            Shader glow(float x,float y,float w,float h,int color,float radius) {
                RadialGradient g=new RadialGradient(0,0,radius*1.414f,color,color&0xffffff,Shader.TileMode.CLAMP);
                Matrix matrix = new Matrix();
                matrix.setScale(w*getBounds().width(),h*getBounds().height());
                matrix.postTranslate(x*getBounds().width(),y*getBounds().height());
                g.setLocalMatrix(matrix);
                return g;
            }
            @Override public void draw(Canvas c) {
                p.setShader(null); p.setColor(background); c.drawRect(getBounds(),p);
                p.setShader(bottom); c.drawRect(getBounds(),p);
                p.setShader(top); c.drawRect(getBounds(),p);
            }
        };
    }

    private static final int[][] COLORS = {
            {0xff15295a,0xfffa987a,0xffffdd99,0xff4151a4,0xff1b2458},
            {0xff0d1745,0xff239dc2,0xff9bffe6,0xff1b6482,0xff08344e},
            {0xff331553,0xffb373dd,0xffffd1ca,0xff603287,0xff301c55},
            {0xff103349,0xff6dc2ac,0xfffff69e,0xff227a74,0xff10404e},
            {0xff683856,0xfff67366,0xffffe19d,0xff853754,0xff3f2750},
            {0xff1d3172,0xff4b88df,0xffbbfaff,0xff29579f,0xff142859}};
    public static Drawable sky(int index) {
        int[] a=COLORS[Math.floorMod(index,COLORS.length)];
        return new Scene() {
            final LinearGradient gradient=new LinearGradient(0,0,0,600,new int[]{a[0],a[1],a[3]},
                    new float[]{0,.58f,1}, Shader.TileMode.CLAMP);
            final Path shape=new Path();
            void polygon(Canvas c,int color,int... points) {
                shape.rewind(); shape.moveTo(points[0],points[1]);
                for(int i=2;i<points.length;i+=2)shape.lineTo(points[i],points[i+1]);
                shape.close();p.setColor(color);c.drawPath(shape,p);
            }
            @Override public void draw(Canvas c) {
                Rect b=getBounds();
                int layer=c.save(); c.clipRect(b);
                float scale=Math.max(b.width()/1000f,b.height()/600f);
                c.translate(b.exactCenterX()-500*scale,b.exactCenterY()-300*scale);c.scale(scale,scale);
                p.setShader(gradient);p.setColor(Color.WHITE);c.drawRect(0,0,1000,600,p);p.setShader(null);
                p.setColor(a[2]);c.drawCircle(index%2==0?550:480,208,118,p);
                p.setStyle(Paint.Style.STROKE);p.setAlpha(164);p.setStrokeWidth(2);
                c.save();c.rotate(-24,500,221);c.drawOval(160,152,840,290,p);c.restore();
                p.setStrokeWidth(1);c.drawCircle(550,208,136,p);p.setStrokeWidth(3);
                c.drawLines(new float[]{52,206,423,75,738,182,977,89,367,225,591,225,545,238,717,238},p);
                p.setStyle(Paint.Style.FILL);
                polygon(c,(a[3]&0xffffff)|0x8c000000,0,280,140,183,252,286,369,217,546,341,676,273,760,295,893,176,1000,247,1000,467,0,467);
                for(int i=0;i<55;i++){
                    int x=(i*979+68)%1000,h=18+(i*73)%105;
                    p.setColor(a[3]);c.drawRect(x,394-h,x+17,394,p);
                    p.setColor(a[2]);p.setAlpha(153);c.drawRect(x+3,399-h,x+6,401-h,p);
                }
                polygon(c,a[4],0,405,0,179,164,345,220,307,360,392,451,408,576,379,639,322,684,330,767,276,822,272,1000,134,1000,455,0,455);
                polygon(c,a[4],610,360,633,175,641,279,659,293,668,368);
                polygon(c,a[4],328,391,346,240,365,386);
                polygon(c,a[4],450,440,481,327,489,185,499,320,532,364,514,423);
                p.setColor(a[1]);c.drawRect(0,401,1000,600,p);
                polygon(c,a[2],299,411,774,412,554,423,685,430,480,438,631,451,452,456,683,488,362,485,534,470,365,448,491,429);
                polygon(c,a[0],0,372,352,447,452,513,593,468,803,424,1000,355,1000,600,0,600);
                polygon(c,0xff060d25,0,423,320,542,540,534,776,459,916,453,1000,415,1000,600,0,600);
                p.setColor(a[2]);p.setAlpha(176);
                for(int i=0;i<45;i++) c.drawCircle((i*83+7)%991,(i*127+18)%174,i%4+.5f,p);
                c.restoreToCount(layer);
            }
        };
    }
}
