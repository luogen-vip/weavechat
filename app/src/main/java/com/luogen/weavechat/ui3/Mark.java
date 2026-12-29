package com.luogen.weavechat.ui3;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 品牌标记：一枚圆角方印，里面三股线交织，取“织语”的织。 */
public class Mark extends View {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public Mark(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float r = w * 0.28f;
        fill.setColor(Theme.ACCENT);
        c.drawRoundRect(new RectF(0, 0, w, h), r, r, fill);

        line.setColor(Theme.ON_ACCENT);
        line.setStrokeWidth(Math.max(2f, w * 0.055f));
        float pad = w * 0.24f;
        float step = (w - pad * 2) / 3f;
        for (int i = 0; i < 3; i++) {
            float x = pad + step * i + step * 0.22f;
            path.reset();
            path.moveTo(x, h * 0.30f);
            path.cubicTo(x + step * 0.62f, h * 0.40f,
                    x - step * 0.42f, h * 0.58f,
                    x + step * 0.40f, h * 0.70f);
            c.drawPath(path, line);
        }
    }
}
