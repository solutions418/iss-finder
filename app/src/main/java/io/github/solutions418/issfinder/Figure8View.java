/*
 * ISS Finder - an International Space Station finder app for Android.
 * Copyright (C) 2026 Mike Howell
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.solutions418.issfinder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** Animated figure-8 showing how to move the phone to calibrate the compass. */
public class Figure8View extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint phone = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint screen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float dp;

    public Figure8View(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(2.5f * dp);
        track.setColor(0xFF90A4AE);
        track.setPathEffect(new DashPathEffect(new float[]{6 * dp, 6 * dp}, 0));
        phone.setColor(0xFFECEFF1);
        screen.setColor(0xFF263238);
    }

    private void point(double t, float cx, float cy, float a, float[] out) {
        double s = Math.sin(t), c = Math.cos(t), d = 1 + s * s;
        out[0] = (float) (cx + a * c / d);
        out[1] = (float) (cy + a * s * c / d * 1.3);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2, cy = h / 2, a = Math.min(w / 2 - 24 * dp, (h / 2 - 24 * dp) / 0.46f);
        float[] p = new float[2], q = new float[2];
        path.reset();
        for (int i = 0; i <= 100; i++) {
            point(i * 2 * Math.PI / 100, cx, cy, a, p);
            if (i == 0) path.moveTo(p[0], p[1]); else path.lineTo(p[0], p[1]);
        }
        canvas.drawPath(path, track);

        double t = (SystemClock.uptimeMillis() % 3000) / 3000.0 * 2 * Math.PI;
        point(t, cx, cy, a, p);
        point(t + 0.01, cx, cy, a, q);
        float ang = (float) Math.toDegrees(Math.atan2(q[1] - p[1], q[0] - p[0]));
        canvas.save();
        canvas.rotate(ang + 90, p[0], p[1]);
        rect.set(p[0] - 11 * dp, p[1] - 19 * dp, p[0] + 11 * dp, p[1] + 19 * dp);
        canvas.drawRoundRect(rect, 4 * dp, 4 * dp, phone);
        rect.inset(2.5f * dp, 4 * dp);
        canvas.drawRect(rect, screen);
        canvas.restore();
        if (isShown()) postInvalidateOnAnimation();
    }
}
