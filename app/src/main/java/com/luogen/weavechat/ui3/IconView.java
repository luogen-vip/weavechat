package com.luogen.weavechat.ui3;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 自绘矢量图标视图：24×24 坐标系，按目标尺寸缩放。 */
public class IconView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private Glyph glyph = Glyph.INFO;
    private int color = Theme.INK;
    private float stroke = 1.9f;

    public IconView(Context c) {
        super(c);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public IconView glyph(Glyph g) {
        glyph = g;
        invalidate();
        return this;
    }

    public IconView color(int c) {
        color = c;
        invalidate();
        return this;
    }

    public IconView stroke(float s) {
        stroke = s;
        invalidate();
        return this;
    }

    public Glyph glyph() {
        return glyph;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        float sc = size / 24f;
        c.save();
        c.translate((w - size) / 2f, (h - size) / 2f);
        c.scale(sc, sc);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(stroke);
        p.setAlpha(255);
        path.reset();
        switch (glyph) {
            case BACK:
                path.moveTo(15.5f, 4.5f);
                path.lineTo(8f, 12f);
                path.lineTo(15.5f, 19.5f);
                c.drawPath(path, p);
                break;
            case CHEVRON:
                path.moveTo(9f, 5.5f);
                path.lineTo(15.5f, 12f);
                path.lineTo(9f, 18.5f);
                c.drawPath(path, p);
                break;
            case PLUS:
                path.moveTo(12f, 5f);
                path.lineTo(12f, 19f);
                path.moveTo(5f, 12f);
                path.lineTo(19f, 12f);
                c.drawPath(path, p);
                break;
            case CLOSE:
                path.moveTo(6f, 6f);
                path.lineTo(18f, 18f);
                path.moveTo(18f, 6f);
                path.lineTo(6f, 18f);
                c.drawPath(path, p);
                break;
            case SEARCH:
                oval.set(4.5f, 4.5f, 15f, 15f);
                c.drawOval(oval, p);
                path.moveTo(14.6f, 14.6f);
                path.lineTo(19.5f, 19.5f);
                c.drawPath(path, p);
                break;
            case SEND:
                p.setStyle(Paint.Style.FILL);
                path.moveTo(3.6f, 11.2f);
                path.lineTo(20.4f, 3.8f);
                path.lineTo(14.2f, 20.6f);
                path.lineTo(11.2f, 13.2f);
                path.close();
                c.drawPath(path, p);
                break;
            case IMAGE:
                oval.set(3.5f, 4.5f, 20.5f, 19.5f);
                c.drawRoundRect(oval, 3.4f, 3.4f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8.6f, 9.6f, 1.5f, p);
                p.setStyle(Paint.Style.STROKE);
                path.moveTo(4.6f, 17.4f);
                path.lineTo(9.4f, 12.4f);
                path.lineTo(13.4f, 16.2f);
                path.lineTo(16.2f, 13.4f);
                path.lineTo(19.6f, 17f);
                c.drawPath(path, p);
                break;
            case MORE:
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(5.2f, 12f, 1.75f, p);
                c.drawCircle(12f, 12f, 1.75f, p);
                c.drawCircle(18.8f, 12f, 1.75f, p);
                break;
            case CHECK:
                path.moveTo(4.5f, 12.6f);
                path.lineTo(9.6f, 17.6f);
                path.lineTo(19.5f, 6.4f);
                c.drawPath(path, p);
                break;
            case USERS:
                c.drawCircle(9f, 9f, 3.3f, p);
                path.moveTo(3.2f, 19.4f);
                path.addArc(new RectF(3.2f, 13.4f, 14.8f, 25f), 180f, 180f);
                c.drawPath(path, p);
                c.drawCircle(17.2f, 8.2f, 2.3f, p);
                path.reset();
                path.moveTo(15.6f, 14.6f);
                path.quadTo(20.6f, 15.2f, 20.8f, 19.4f);
                c.drawPath(path, p);
                break;
            case HASH:
                path.moveTo(9.6f, 4f);
                path.lineTo(7.6f, 20f);
                path.moveTo(16.4f, 4f);
                path.lineTo(14.4f, 20f);
                path.moveTo(4f, 9.2f);
                path.lineTo(20f, 9.2f);
                path.moveTo(4f, 14.8f);
                path.lineTo(20f, 14.8f);
                c.drawPath(path, p);
                break;
            case MOON:
                p.setStyle(Paint.Style.FILL);
                path.reset();
                path.addArc(new RectF(2.4f, 2.4f, 21.6f, 21.6f), 300f, 300f);
                path.close();
                path.reset();
                path.moveTo(15.8f, 3.4f);
                path.quadTo(9f, 6.4f, 10.6f, 13.2f);
                path.quadTo(12f, 18.4f, 18.6f, 19.8f);
                path.quadTo(11f, 22.4f, 9.2f, 15.6f);
                path.quadTo(7.4f, 8.2f, 15.8f, 3.4f);
                path.close();
                c.drawPath(path, p);
                break;
            case SUN:
                c.drawCircle(12f, 12f, 4.2f, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4.0;
                    float x1 = (float) (12 + Math.cos(a) * 6.6), y1 = (float) (12 + Math.sin(a) * 6.6);
                    float x2 = (float) (12 + Math.cos(a) * 9.2), y2 = (float) (12 + Math.sin(a) * 9.2);
                    path.reset();
                    path.moveTo(x1, y1);
                    path.lineTo(x2, y2);
                    c.drawPath(path, p);
                }
                break;
            case EDIT:
                path.moveTo(4f, 20f);
                path.lineTo(4.9f, 15.8f);
                path.lineTo(15.9f, 4.8f);
                path.lineTo(19.2f, 8.1f);
                path.lineTo(8.2f, 19.1f);
                path.close();
                c.drawPath(path, p);
                break;
            case COPY:
                oval.set(8.5f, 3.5f, 20.5f, 15.5f);
                c.drawRoundRect(oval, 2.6f, 2.6f, p);
                path.reset();
                path.moveTo(15.6f, 17.6f);
                path.lineTo(15.6f, 19f);
                path.quadTo(15.6f, 20.5f, 14.1f, 20.5f);
                path.lineTo(5f, 20.5f);
                path.quadTo(3.5f, 20.5f, 3.5f, 19f);
                path.lineTo(3.5f, 9.9f);
                path.quadTo(3.5f, 8.4f, 5f, 8.4f);
                path.lineTo(6.4f, 8.4f);
                c.drawPath(path, p);
                break;
            case TRASH:
                path.moveTo(4.5f, 6.5f);
                path.lineTo(19.5f, 6.5f);
                path.moveTo(9.5f, 6.5f);
                path.lineTo(9.5f, 4.2f);
                path.lineTo(14.5f, 4.2f);
                path.lineTo(14.5f, 6.5f);
                path.moveTo(6.2f, 6.5f);
                path.lineTo(7.3f, 20f);
                path.lineTo(16.7f, 20f);
                path.lineTo(17.8f, 6.5f);
                path.moveTo(10.4f, 10f);
                path.lineTo(10.9f, 16.6f);
                path.moveTo(13.6f, 10f);
                path.lineTo(13.1f, 16.6f);
                c.drawPath(path, p);
                break;
            case BELL:
                path.moveTo(12f, 3.4f);
                path.quadTo(6.6f, 3.4f, 6.6f, 9.4f);
                path.lineTo(6.6f, 13f);
                path.lineTo(4.8f, 16.4f);
                path.lineTo(19.2f, 16.4f);
                path.lineTo(17.4f, 13f);
                path.lineTo(17.4f, 9.4f);
                path.quadTo(17.4f, 3.4f, 12f, 3.4f);
                path.close();
                c.drawPath(path, p);
                path.reset();
                path.moveTo(9.8f, 19.2f);
                path.quadTo(12f, 21.4f, 14.2f, 19.2f);
                c.drawPath(path, p);
                break;
            case EXIT:
                path.moveTo(14f, 4.4f);
                path.lineTo(5.6f, 4.4f);
                path.lineTo(5.6f, 19.6f);
                path.lineTo(14f, 19.6f);
                path.moveTo(11.4f, 12f);
                path.lineTo(20.2f, 12f);
                path.moveTo(17.2f, 8.8f);
                path.lineTo(20.4f, 12f);
                path.lineTo(17.2f, 15.2f);
                c.drawPath(path, p);
                break;
            case INFO:
                c.drawCircle(12f, 12f, 8.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12f, 7.6f, 1.2f, p);
                p.setStyle(Paint.Style.STROKE);
                path.moveTo(12f, 11f);
                path.lineTo(12f, 16.6f);
                c.drawPath(path, p);
                break;
            case AT:
                c.drawCircle(12f, 12f, 4f, p);
                path.moveTo(16f, 12f);
                path.lineTo(16f, 14.4f);
                path.quadTo(16f, 16.4f, 18.2f, 16.4f);
                path.quadTo(20.4f, 16.4f, 20.4f, 12f);
                path.quadTo(20.4f, 3.6f, 12f, 3.6f);
                path.quadTo(3.6f, 3.6f, 3.6f, 12f);
                path.quadTo(3.6f, 20.4f, 12f, 20.4f);
                path.quadTo(15.2f, 20.4f, 17.4f, 18.6f);
                c.drawPath(path, p);
                break;
            case LOCK:
                oval.set(3.6f, 10.4f, 20.4f, 20.6f);
                c.drawRoundRect(oval, 3f, 3f, p);
                path.moveTo(7.6f, 10.4f);
                path.lineTo(7.6f, 7.8f);
                path.quadTo(7.6f, 3.8f, 12f, 3.8f);
                path.quadTo(16.4f, 3.8f, 16.4f, 7.8f);
                path.lineTo(16.4f, 10.4f);
                c.drawPath(path, p);
                break;
            case INBOX:
                path.moveTo(3.4f, 13.6f);
                path.lineTo(3.4f, 19.2f);
                path.quadTo(3.4f, 20.6f, 4.8f, 20.6f);
                path.lineTo(19.2f, 20.6f);
                path.quadTo(20.6f, 20.6f, 20.6f, 19.2f);
                path.lineTo(20.6f, 13.6f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(3.4f, 13.6f);
                path.lineTo(8.4f, 13.6f);
                path.lineTo(9.8f, 16.2f);
                path.lineTo(14.2f, 16.2f);
                path.lineTo(15.6f, 13.6f);
                path.lineTo(20.6f, 13.6f);
                path.moveTo(6.6f, 13.6f);
                path.lineTo(8.4f, 5.2f);
                path.lineTo(15.6f, 5.2f);
                path.lineTo(17.4f, 13.6f);
                c.drawPath(path, p);
                break;
            case STAR:
                path.reset();
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + Math.PI * i / 5.0;
                    float r = (i % 2 == 0) ? 8.6f : 3.8f;
                    float x = (float) (12 + Math.cos(a) * r), y = (float) (12 + Math.sin(a) * r);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                c.drawPath(path, p);
                break;
            default:
                break;
        }
        c.restore();
    }
}
