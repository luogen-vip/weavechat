package com.luogen.weavechat.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.ChatBackend;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 头像 / 图片加载：mxc://、vcard:、http(s)、content: 统一入口，带内存缓存。 */
public class ImageCache {
    public interface Cb {
        void onBitmap(Bitmap bmp);
    }

    private static ImageCache instance;

    public static synchronized ImageCache get(Context ctx) {
        if (instance == null) instance = new ImageCache(ctx.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final LruCache<String, Bitmap> cache;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, List<Cb>> pending = new ConcurrentHashMap<>();

    private ImageCache(Context ctx) {
        app = ctx;
        int max = (int) (Runtime.getRuntime().maxMemory() / 8);
        cache = new LruCache<String, Bitmap>(Math.min(max, 64 * 1024 * 1024)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount();
            }
        };
    }

    public Bitmap peek(String url) {
        return url == null ? null : cache.get(url);
    }

    public void load(String accountId, String url, Cb cb) {
        if (url == null || url.isEmpty()) {
            cb.onBitmap(null);
            return;
        }
        Bitmap hit = cache.get(url);
        if (hit != null) {
            cb.onBitmap(hit);
            return;
        }
        List<Cb> list = pending.get(url);
        if (list != null) {
            list.add(cb);
            return;
        }
        list = new ArrayList<>();
        list.add(cb);
        pending.put(url, list);
        pool.execute(() -> {
            Bitmap bmp = null;
            try {
                bmp = decode(accountId, url);
            } catch (Exception ignored) {
            }
            final Bitmap result = bmp;
            if (result != null) cache.put(url, result);
            main.post(() -> {
                List<Cb> waiters = pending.remove(url);
                if (waiters != null) for (Cb c : waiters) c.onBitmap(result);
            });
        });
    }

    private Bitmap decode(String accountId, String url) throws Exception {
        if (url.startsWith("content:") || url.startsWith("file:")) {
            try (InputStream in = app.getContentResolver().openInputStream(Uri.parse(url))) {
                return in == null ? null : BitmapFactory.decodeStream(in);
            }
        }
        ChatBackend b = Core.get(app).backend(accountId);
        if (b == null) return null;
        try (InputStream in = b.openMedia(url)) {
            if (in == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            Bitmap bmp = BitmapFactory.decodeStream(in, null, o);
            if (bmp != null && Math.max(bmp.getWidth(), bmp.getHeight()) > 2048) {
                float scale = 2048f / Math.max(bmp.getWidth(), bmp.getHeight());
                bmp = Bitmap.createScaledBitmap(bmp,
                        Math.round(bmp.getWidth() * scale), Math.round(bmp.getHeight() * scale), true);
            }
            return bmp;
        }
    }

    public static Bitmap round(Bitmap src, int size) {
        if (src == null) return null;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        RectF dst = new RectF(0, 0, size, size);
        c.drawBitmap(src, null, dst, p);
        return out;
    }

    public static Bitmap centerCrop(Bitmap src, int w, int h, float radius) {
        if (src == null) return null;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF dst = new RectF(0, 0, w, h);
        c.drawRoundRect(dst, radius, radius, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        float scale = Math.max(w / (float) src.getWidth(), h / (float) src.getHeight());
        int sw = (int) (w / scale), sh = (int) (h / scale);
        int left = Math.max(0, (src.getWidth() - sw) / 2);
        int top = Math.max(0, (src.getHeight() - sh) / 2);
        Rect srcRect = new Rect(left, top, Math.min(src.getWidth(), left + sw), Math.min(src.getHeight(), top + sh));
        c.drawBitmap(src, srcRect, dst, p);
        return out;
    }
}
