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
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Draws the horizon with compass points, the path of an ISS pass and the
 * station itself over the camera view, or an arrow at the screen edge
 * pointing toward it when it's out of view.
 */
public class OverlayView extends View {

    public interface NudgeListener {
        void onNudge(double yawDeg, double pitchDeg, double fovScale);
    }

    /** A point along a pass. */
    public static final class PathPoint {
        final float[] vec;
        final boolean lit, minute;

        public PathPoint(double az, double el, boolean lit, boolean minute) {
            this.vec = Sky.enu(az, el);
            this.lit = lit;
            this.minute = minute;
        }
    }

    /** A labelled spot on the path (start, highest point, end). */
    public static final class Mark {
        final float[] vec;
        final String text;

        public Mark(double az, double el, String text) {
            this.vec = Sky.enu(az, el);
            this.text = text;
        }
    }

    /** Something an edge arrow can point to. */
    private static final class Target {
        final float[] vec;
        final String name;
        final int color;
        final boolean main;

        Target(float[] vec, String name, int color, boolean main) {
            this.vec = vec;
            this.name = name;
            this.color = color;
            this.main = main;
        }
    }

    private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final Projector proj = new Projector();
    private final float[] rotation = Projector.uprightMatrix(180, 20);
    private boolean hasOrientation;
    private double declination, yaw, pitch, fovScale = 1;
    private float baseFocal; // 0 = derive from view height

    private float[] issVec;
    private boolean issUp, issLit;
    private String issName = "ISS", issSub;
    private final List<PathPoint> path = new ArrayList<>();
    private final List<Mark> marks = new ArrayList<>();
    private float[] startVec;
    private String startText;

    private boolean nudgeMode;
    private float insetTop, insetBottom;
    private NudgeListener nudgeListener;
    /** Where the station was drawn last (NaN if off screen), for nudge taps. */
    private final float[] issAt = {Float.NaN, Float.NaN};
    /** Where the station was drawn in this frame (canvas px). */
    private float stationX = Float.NaN, stationY = Float.NaN;

    private final float dp;
    private final int issColor, panelColor, pathColor, shadowPathColor, startColor;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path path2 = new Path();
    private final RectF rect = new RectF();
    private final float[] ca = new float[3], cb = new float[3], cc = new float[3], s = new float[2];
    private final List<RectF> labelBoxes = new ArrayList<>();

    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;

    public OverlayView(Context context) {
        this(context, null);
    }

    public OverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        issColor = context.getColor(R.color.iss);
        panelColor = context.getColor(R.color.iss_panel);
        pathColor = context.getColor(R.color.path);
        shadowPathColor = context.getColor(R.color.path_shadow);
        startColor = context.getColor(R.color.start_marker);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        shadow.set(line);
        shadow.setColor(0x80000000);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        textOutline.setTypeface(Typeface.DEFAULT_BOLD);
        textOutline.setStyle(Paint.Style.STROKE);
        textOutline.setStrokeJoin(Paint.Join.ROUND);
        textOutline.setColor(0xB0000000);

        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (!nudgeMode || scaler.isInProgress()) return false;
                nudgeBy(-dx, -dy);
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                // Tap where the real station is: move the computed one there.
                if (nudgeMode && !Float.isNaN(issAt[0])
                        && Math.hypot(e.getX() - issAt[0], e.getY() - issAt[1]) < Math.max(getWidth(), getHeight()) / 3f) {
                    nudgeBy(e.getX() - issAt[0], e.getY() - issAt[1]);
                }
                return true;
            }
        });
        scaler = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (!nudgeMode) return false;
                fovScale = Math.max(0.6, Math.min(1.6, fovScale * d.getScaleFactor()));
                notifyNudge();
                return true;
            }
        });
    }

    private void nudgeBy(float dxPx, float dyPx) {
        float f = focal(getHeight());
        // A degree of azimuth spans less of the view the higher you look.
        double cosEl = Math.max(0.2, Math.cos(Math.toRadians(proj.viewElevation())));
        yaw += Math.toDegrees(dxPx / f) / cosEl;
        pitch -= Math.toDegrees(dyPx / f);
        yaw = Math.max(-45, Math.min(45, yaw));
        pitch = Math.max(-30, Math.min(30, pitch));
        notifyNudge();
    }

    private void notifyNudge() {
        if (nudgeListener != null) nudgeListener.onNudge(yaw, pitch, fovScale);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (nudgeMode) scaler.onTouchEvent(e);
        gestures.onTouchEvent(e);
        if (e.getAction() == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    public void setNudgeMode(boolean on, NudgeListener l) {
        nudgeMode = on;
        nudgeListener = l;
    }

    public void setOffsets(double yawDeg, double pitchDeg, double scale) {
        yaw = yawDeg;
        pitch = pitchDeg;
        fovScale = scale;
        invalidate();
    }

    /** The station's place now (null = unknown), whether it's above the horizon and sunlit, and a second label line. */
    public void setIss(Sky.Look l, String sub) {
        issVec = l == null ? null : Sky.enu(l.azimuth, l.elevation);
        issUp = l != null && l.up();
        issLit = l != null && l.sunlit;
        issSub = sub;
        invalidate();
    }

    /** The pass to draw, and labels for points along it. */
    public void setPath(List<PathPoint> points, List<Mark> labels) {
        path.clear();
        path.addAll(points);
        marks.clear();
        marks.addAll(labels);
        invalidate();
    }

    /** Where the coming pass starts, for an edge arrow when it's out of view (null = none). */
    public void setStart(double az, double el, String label) {
        startVec = label == null ? null : Sky.enu(az, el);
        startText = label;
        invalidate();
    }

    /** Heights (view px) covered by panels at the top and bottom; edge arrows stay clear of them. */
    public void setInsets(float top, float bottom) {
        if (top == insetTop && bottom == insetBottom) return;
        insetTop = top;
        insetBottom = bottom;
        invalidate();
    }

    public void setDeclination(double d) {
        declination = d;
        invalidate();
    }

    /** Focal length in view pixels for the un-scaled camera, or 0 if unknown. */
    public void setBaseFocal(float f) {
        baseFocal = f;
        invalidate();
    }

    public void setRotation(float[] r) {
        System.arraycopy(r, 0, rotation, 0, 9);
        hasOrientation = true;
        invalidate();
    }

    public boolean hasOrientation() {
        return hasOrientation;
    }

    /** Projector state after the last draw (for heading readouts). */
    public Projector projector() {
        return proj;
    }

    float focal(int h) {
        // Without camera data assume a typical 65 degree vertical field of view.
        float f = baseFocal > 0 ? baseFocal : (float) (h / 2.0 / Math.tan(Math.toRadians(32.5)));
        return (float) (f * fovScale);
    }

    /** Updates the projector for a canvas of the given size without drawing. */
    public void updateProjector(int w, int h) {
        proj.set(rotation, declination, yaw, pitch, focal(h), w / 2f, h / 2f);
    }

    @Override
    protected void onDraw(Canvas c) {
        drawOverlay(c, getWidth(), getHeight());
    }

    /** Draws everything; also used to draw onto snapshots. */
    public void drawOverlay(Canvas c, int w, int h) {
        updateProjector(w, h);
        float scale = Math.max(1f, Math.min(w, h) / (360 * dp)); // bigger strokes on hi-res snapshots
        float u = dp * scale;
        labelBoxes.clear();
        issAt[0] = issAt[1] = Float.NaN;
        stationX = stationY = Float.NaN;

        drawHorizon(c, w, h, u);
        drawPath(c, w, h, u);

        List<Target> offscreen = new ArrayList<>();

        if (issVec != null) {
            if (proj.project(issVec[0], issVec[1], issVec[2], s) && onScreen(s, w, h, -2 * u)) {
                float x = s[0], y = s[1];
                stationX = x;
                stationY = y;
                drawStation(c, x, y, u);
                drawStationLabel(c, x, y, u);
                if (getHeight() > 0) {
                    issAt[0] = x * getHeight() / h;
                    issAt[1] = y * getHeight() / h;
                }
            } else {
                offscreen.add(new Target(issVec, issName, issUp ? issColor : 0x96FFFFFF, true));
            }
        }
        if (startVec != null && !(proj.project(startVec[0], startVec[1], startVec[2], s) && onScreen(s, w, h, -2 * u))) {
            offscreen.add(new Target(startVec, startText, startColor, false));
        }
        drawMarks(c, w, h, u);
        drawArrows(c, offscreen, w, h, u);
    }

    private void drawHorizon(Canvas c, int w, int h, float u) {
        linePath.reset();
        boolean open = false;
        for (int az = 0; az <= 360; az += 2) {
            float[] v = Sky.enu(az, 0);
            proj.toCamera(v[0], v[1], v[2], cb);
            if (az > 0) open = addSegment(open, linePath);
            System.arraycopy(cb, 0, ca, 0, 3);
        }
        shadow.setStrokeWidth(3.5f * u);
        c.drawPath(linePath, shadow);
        line.setStrokeWidth(1.5f * u);
        line.setColor(0xD0FFFFFF);
        c.drawPath(linePath, line);

        // ticks every 15 degrees, labels every 45 degrees
        float[] p1 = new float[2], p2 = new float[2];
        for (int az = 0; az < 360; az += 15) {
            float[] lo = Sky.enu(az, 0);
            float[] hi = Sky.enu(az, az % 45 == 0 ? 2.5 : 1.2);
            if (!proj.project(lo[0], lo[1], lo[2], p1) || !proj.project(hi[0], hi[1], hi[2], p2)) continue;
            if (!onScreen(p1, w, h, 50 * u)) continue;
            line.setStrokeWidth((az % 45 == 0 ? 2f : 1.2f) * u);
            c.drawLine(p1[0], p1[1], p2[0], p2[1], line);
            if (az % 45 == 0) {
                String label = POINTS[az / 45];
                float size = (az % 90 == 0 ? 18 : 14) * u;
                drawLabel(c, label, p2[0], p2[1] - 4 * u, size, az == 0 ? 0xFFFF5252 : Color.WHITE, Paint.Align.CENTER);
            } else if (az % 30 == 0) {
                drawLabel(c, az + "°", p2[0], p2[1] - 3 * u, 10 * u, 0xC0FFFFFF, Paint.Align.CENTER);
            }
        }
    }

    /** The pass: solid where the station is sunlit, dashed in Earth's shadow, a dot each minute. */
    private void drawPath(Canvas c, int w, int h, float u) {
        if (path.size() < 2) return;
        for (int pass = 0; pass < 2; pass++) {
            boolean lit = pass == 1;
            linePath.reset();
            boolean open = false;
            for (int i = 1; i < path.size(); i++) {
                PathPoint a = path.get(i - 1), b = path.get(i);
                if (a.lit != lit && b.lit != lit) {
                    open = false;
                    continue;
                }
                proj.toCamera(a.vec[0], a.vec[1], a.vec[2], ca);
                proj.toCamera(b.vec[0], b.vec[1], b.vec[2], cb);
                open = addSegment(open, linePath);
            }
            shadow.setStrokeWidth((lit ? 5.5f : 4f) * u);
            if (!lit) shadow.setPathEffect(new DashPathEffect(new float[]{7 * u, 6 * u}, 0));
            c.drawPath(linePath, shadow);
            shadow.setPathEffect(null);
            line.setStrokeWidth((lit ? 3f : 2f) * u);
            line.setColor(lit ? pathColor : shadowPathColor);
            if (!lit) line.setPathEffect(new DashPathEffect(new float[]{7 * u, 6 * u}, 0));
            c.drawPath(linePath, line);
            line.setPathEffect(null);
        }
        // minute dots
        for (PathPoint p : path) {
            if (!p.minute || !proj.project(p.vec[0], p.vec[1], p.vec[2], s) || !onScreen(s, w, h, 10 * u)) continue;
            fill.setColor(0xA0000000);
            c.drawCircle(s[0], s[1], 4.5f * u, fill);
            fill.setColor(p.lit ? pathColor : shadowPathColor);
            c.drawCircle(s[0], s[1], 3f * u, fill);
        }
        // which way it moves: chevrons a quarter, half and three quarters along
        for (int k = 1; k <= 3; k++) {
            int i = path.size() * k / 4;
            if (i < 1 || i >= path.size()) continue;
            PathPoint a = path.get(i - 1), b = path.get(i);
            float[] sa = new float[2], sb = new float[2];
            if (!proj.project(a.vec[0], a.vec[1], a.vec[2], sa) || !proj.project(b.vec[0], b.vec[1], b.vec[2], sb)) continue;
            if (!onScreen(sb, w, h, 0)) continue;
            float ang = (float) Math.toDegrees(Math.atan2(sb[1] - sa[1], sb[0] - sa[0]));
            c.save();
            c.rotate(ang, sb[0], sb[1]);
            path2.reset();
            path2.moveTo(sb[0] - 5 * u, sb[1] - 6 * u);
            path2.lineTo(sb[0] + 3 * u, sb[1]);
            path2.lineTo(sb[0] - 5 * u, sb[1] + 6 * u);
            shadow.setStrokeWidth(4.5f * u);
            c.drawPath(path2, shadow);
            line.setStrokeWidth(2.2f * u);
            line.setColor(b.lit ? pathColor : shadowPathColor);
            c.drawPath(path2, line);
            c.restore();
        }
    }

    /** Labels on the path: start, highest point, end (drawn after the station so its label wins). */
    private void drawMarks(Canvas c, int w, int h, float u) {
        for (Mark m : marks) {
            if (!proj.project(m.vec[0], m.vec[1], m.vec[2], s) || !onScreen(s, w, h, 0)) continue;
            // the station is right there: its own label says enough
            if (!Float.isNaN(stationX) && Math.hypot(s[0] - stationX, s[1] - stationY) < 60 * u) continue;
            fill.setColor(0xA0000000);
            c.drawCircle(s[0], s[1], 6 * u, fill);
            fill.setColor(startColor);
            c.drawCircle(s[0], s[1], 4 * u, fill);
            placeLabel(c, m.text, null, s[0], s[1], 7 * u, 13 * u, startColor, false, u);
        }
    }

    /** The station: a module and truss with two pairs of solar wings (outlined when below the horizon). */
    private void drawStation(Canvas c, float x, float y, float u) {
        float k = 1.25f * u;
        if (issUp && issLit) {
            fill.setColor(0x40FFFFFF);
            c.drawCircle(x, y, 20 * k, fill);
        }
        fill.setColor(0xA0000000);
        rect.set(x - 15.5f * k, y - 9.5f * k, x + 15.5f * k, y + 9.5f * k);
        c.drawRoundRect(rect, 3 * k, 3 * k, fill);
        Paint p;
        if (issUp) {
            p = fill;
            fill.setColor(issLit ? panelColor : withAlpha(panelColor, 150));
        } else {
            p = line;
            line.setColor(0x96FFFFFF);
            line.setStrokeWidth(1.4f * u);
        }
        for (float x0 : new float[]{x - 14 * k, x + 6 * k}) {
            c.drawRect(x0, y - 8 * k, x0 + 8 * k, y - 1.8f * k, p);
            c.drawRect(x0, y + 1.8f * k, x0 + 8 * k, y + 8 * k, p);
        }
        if (issUp) fill.setColor(issLit ? issColor : 0xFFB0BEC5);
        c.drawRect(x - 14.5f * k, y - 0.9f * k, x + 14.5f * k, y + 0.9f * k, p);
        c.drawRect(x - 2.2f * k, y - 5 * k, x + 2.2f * k, y + 5 * k, p);
    }

    private void drawStationLabel(Canvas c, float x, float y, float u) {
        placeLabel(c, issName, issSub, x, y, 22 * u, 16 * u, issUp ? issColor : 0xC8FFFFFF, true, u);
    }

    /** Draws a label beside a point (right, left, below or above, whichever is free). */
    private void placeLabel(Canvas c, String main, String sub, float x, float y, float r, float size, int color,
                            boolean must, float u) {
        float subSize = 11 * u;
        text.setTextSize(size);
        float tw = text.measureText(main);
        if (sub != null) {
            text.setTextSize(subSize);
            tw = Math.max(tw, text.measureText(sub));
        }
        float th = size + (sub != null ? subSize + 2 * u : 0);
        float gap = 4 * u;
        float[][] spots = {
                {x + r + gap, y - th / 2},
                {x - r - gap - tw, y - th / 2},
                {x - tw / 2, y + r + gap},
                {x - tw / 2, y - r - gap - th},
        };
        RectF box = null;
        for (float[] sp : spots) {
            RectF b = new RectF(sp[0], sp[1], sp[0] + tw, sp[1] + th);
            boolean clash = false;
            for (RectF o : labelBoxes) {
                if (RectF.intersects(o, b)) {
                    clash = true;
                    break;
                }
            }
            if (!clash) {
                box = b;
                break;
            }
        }
        if (box == null) {
            if (!must) return;
            box = new RectF(spots[0][0], spots[0][1], spots[0][0] + tw, spots[0][1] + th);
        }
        labelBoxes.add(box);
        drawLabel(c, main, box.left, box.top + size * 0.85f, size, color, Paint.Align.LEFT);
        if (sub != null) {
            drawLabel(c, sub, box.left, box.top + size + 2 * u + subSize * 0.85f, subSize, 0xD0FFFFFF, Paint.Align.LEFT);
        }
    }

    /** Arrows at the screen edge toward things out of view, spread out along the edge so they don't overlap. */
    private void drawArrows(Canvas c, List<Target> offscreen, int w, int h, float u) {
        if (offscreen.isEmpty()) return;
        float margin = 34 * u;
        // keep arrows clear of the panels drawn over the top and bottom of the view
        float scaleY = getHeight() > 0 ? (float) h / getHeight() : 1;
        float left = margin, right = w - margin;
        float top = insetTop * scaleY + margin * 0.8f, bottom = h - insetBottom * scaleY - margin * 0.8f;
        if (bottom - top < 4 * margin) {
            top = margin;
            bottom = h - margin;
        }
        if (right <= left) return;
        float cx = w / 2f, cy = h / 2f;
        float hw = (right - left) / 2, hh = (bottom - top) / 2;
        int n = offscreen.size();
        double[] dirX = new double[n], dirY = new double[n], pos = new double[n];
        Integer[] idx = new Integer[n];
        for (int k = 0; k < n; k++) {
            Target it = offscreen.get(k);
            proj.toCamera(it.vec[0], it.vec[1], it.vec[2], cc);
            double dx = cc[0], dy = -cc[1];
            if (cc[2] > 0.01) {
                dx = cc[0] / cc[2];
                dy = -cc[1] / cc[2];
            }
            double len = Math.hypot(dx, dy);
            if (len < 1e-9) {
                dx = 0;
                dy = 1;
                len = 1;
            }
            dirX[k] = dx / len;
            dirY[k] = dy / len;
            // where the ray from the view centre leaves the arrow rectangle
            double kx = dirX[k] > 1e-6 ? (right - cx) / dirX[k] : dirX[k] < -1e-6 ? (left - cx) / dirX[k] : 1e9;
            double ky = dirY[k] > 1e-6 ? (bottom - cy) / dirY[k] : dirY[k] < -1e-6 ? (top - cy) / dirY[k] : 1e9;
            double kk = Math.max(0, Math.min(kx, ky));
            pos[k] = perimeterPos(cx + dirX[k] * kk, cy + dirY[k] * kk, left, top, right - left, bottom - top);
            idx[k] = k;
        }
        // spread along the perimeter
        double perim = 4 * (hw + hh);
        double minGap = Math.min(70 * u, perim / n);
        Arrays.sort(idx, (a, b) -> Double.compare(pos[a], pos[b]));
        double[] placed = new double[n];
        for (int j = 0; j < n; j++) {
            double p = pos[idx[j]];
            if (j > 0 && p - placed[j - 1] < minGap) p = placed[j - 1] + minGap;
            placed[j] = p;
        }
        double over = placed[n - 1] - (placed[0] + perim - minGap);
        if (over > 0) for (int j = 0; j < n; j++) placed[j] -= over * (j + 1) / n;

        for (int j = 0; j < n; j++) {
            int k = idx[j];
            Target it = offscreen.get(k);
            float[] pt = perimeterPoint(placed[j], left, top, right - left, bottom - top);
            float ax = pt[0], ay = pt[1];
            float sz = it.main ? 1.35f : 1f;
            float ang = (float) Math.toDegrees(Math.atan2(dirY[k], dirX[k]));
            c.save();
            c.rotate(ang, ax, ay);
            linePath.reset();
            linePath.moveTo(ax + 14 * u * sz, ay);
            linePath.lineTo(ax - 7 * u * sz, ay - 10 * u * sz);
            linePath.lineTo(ax - 2.5f * u * sz, ay);
            linePath.lineTo(ax - 7 * u * sz, ay + 10 * u * sz);
            linePath.close();
            shadow.setStrokeWidth(4 * u);
            c.drawPath(linePath, shadow);
            fill.setColor(it.color);
            c.drawPath(linePath, fill);
            c.restore();
            // label on the inward side of the arrow
            float size = (it.main ? 14 : 12) * u;
            float lx = ax, ly;
            Paint.Align align = Paint.Align.CENTER;
            if (ax <= left + 60 * u) {
                lx = ax + 16 * u;
                align = Paint.Align.LEFT;
                ly = ay + size * 0.35f;
            } else if (ax >= right - 60 * u) {
                lx = ax - 16 * u;
                align = Paint.Align.RIGHT;
                ly = ay + size * 0.35f;
            } else if (ay <= top + 1) {
                ly = ay + 16 * u + size * 0.7f;
            } else {
                ly = ay - 16 * u;
            }
            drawLabel(c, it.name, lx, ly, size, it.color, align);
        }
    }

    /** Distance along the rectangle's edge, clockwise from its top-left corner. */
    static double perimeterPos(double x, double y, float left, float top, float w, float h) {
        double r = left + w, b = top + h;
        double dl = Math.abs(x - left), dr = Math.abs(x - r), dt = Math.abs(y - top), db = Math.abs(y - b);
        double m = Math.min(Math.min(dl, dr), Math.min(dt, db));
        if (m == dt) return clamp(x - left, 0, w);
        if (m == dr) return w + clamp(y - top, 0, h);
        if (m == db) return w + h + clamp(r - x, 0, w);
        return 2 * w + h + clamp(b - y, 0, h);
    }

    static float[] perimeterPoint(double p, float left, float top, float w, float h) {
        double perim = 2 * (w + h);
        p = ((p % perim) + perim) % perim;
        if (p < w) return new float[]{(float) (left + p), top};
        p -= w;
        if (p < h) return new float[]{left + w, (float) (top + p)};
        p -= h;
        if (p < w) return new float[]{(float) (left + w - p), top + h};
        p -= w;
        return new float[]{left, (float) (top + h - p)};
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * Adds the segment from {@link #ca} to {@link #cb} (camera coordinates) to
     * a path, clipped at the near plane. Returns whether the path is
     * still open at cb.
     */
    private boolean addSegment(boolean open, Path path) {
        boolean ina = ca[2] > Projector.NEAR, inb = cb[2] > Projector.NEAR;
        if (!ina && !inb) return false;
        float[] a = ca, b = cb;
        if (!ina || !inb) {
            float t = (Projector.NEAR - ca[2]) / (cb[2] - ca[2]);
            for (int i = 0; i < 3; i++) cc[i] = ca[i] + t * (cb[i] - ca[i]);
            cc[2] = Projector.NEAR;
            if (!ina) a = cc; else b = cc;
        }
        if (!open || !ina) {
            proj.toScreen(a, s);
            path.moveTo(s[0], s[1]);
        }
        proj.toScreen(b, s);
        path.lineTo(s[0], s[1]);
        return inb;
    }

    private void drawLabel(Canvas c, String str, float x, float y, float size, int color, Paint.Align align) {
        text.setTextSize(size);
        text.setTextAlign(align);
        text.setColor(color);
        textOutline.setTextSize(size);
        textOutline.setTextAlign(align);
        textOutline.setStrokeWidth(size / 4.5f);
        c.drawText(str, x, y, textOutline);
        c.drawText(str, x, y, text);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static boolean onScreen(float[] p, int w, int h, float pad) {
        return p[0] >= -pad && p[0] <= w + pad && p[1] >= -pad && p[1] <= h + pad;
    }
}
