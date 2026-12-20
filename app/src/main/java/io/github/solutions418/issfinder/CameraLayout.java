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
import android.util.AttributeSet;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

/**
 * Lays out the camera TextureView centred and as large as fits (portrait, whole
 * frame visible, so nothing of the camera's field of view is cropped), and every
 * other child at full size. Reports the camera's focal length in
 * view pixels once the preview geometry is known.
 */
public class CameraLayout extends ViewGroup {

    public interface FocalListener {
        void onFocal(float focalPx);
    }

    private int previewLong, previewShort;
    private float focalMm, cropMm;
    private FocalListener focalListener;

    public CameraLayout(Context context) {
        super(context);
    }

    public CameraLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setPreview(int longPx, int shortPx, float focalMm, float cropMm) {
        previewLong = longPx;
        previewShort = shortPx;
        this.focalMm = focalMm;
        this.cropMm = cropMm;
        requestLayout();
    }

    public void setFocalListener(FocalListener l) {
        focalListener = l;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(w, h);
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            int cw = w, ch = h;
            if (c instanceof TextureView && previewLong > 0) {
                float scale = Math.min((float) w / previewShort, (float) h / previewLong);
                cw = Math.round(previewShort * scale);
                ch = Math.round(previewLong * scale);
            }
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            int left = (w - c.getMeasuredWidth()) / 2, top = (h - c.getMeasuredHeight()) / 2;
            c.layout(left, top, left + c.getMeasuredWidth(), top + c.getMeasuredHeight());
            if (c instanceof TextureView && previewLong > 0 && focalMm > 0 && cropMm > 0 && focalListener != null) {
                focalListener.onFocal(focalMm / cropMm * c.getMeasuredHeight());
            }
        }
    }
}
