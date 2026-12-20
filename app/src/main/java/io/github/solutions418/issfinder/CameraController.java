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

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Size;
import android.util.SizeF;
import android.view.Surface;
import android.view.TextureView;

import java.util.Collections;

/** Back-camera preview into a TextureView (Camera2), plus the optics needed for the overlay. */
final class CameraController {

    interface Listener {
        /**
         * @param longPx   preview long side in pixels
         * @param shortPx  preview short side in pixels
         * @param focalMm  lens focal length, or 0 if unknown
         * @param cropMm   width of the sensor area the preview's long side covers, or 0 if unknown
         */
        void onPreviewConfigured(int longPx, int shortPx, float focalMm, float cropMm);

        void onCameraError(String message);
    }

    private final Context context;
    private final TextureView view;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice device;
    private CameraCaptureSession session;
    private Size size;
    private String cameraId;
    private boolean running;

    CameraController(Context context, TextureView view, Listener listener) {
        this.context = context;
        this.view = view;
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        thread = new HandlerThread("camera");
        thread.start();
        handler = new Handler(thread.getLooper());
        if (view.isAvailable()) {
            open();
        } else {
            view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    if (running) open();
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture st) {}
            });
        }
    }

    void stop() {
        running = false;
        if (session != null) {
            try {
                session.close();
            } catch (RuntimeException ignored) {
            }
            session = null;
        }
        if (device != null) {
            device.close();
            device = null;
        }
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            handler = null;
        }
    }

    boolean isStreaming() {
        return session != null;
    }

    @SuppressLint("MissingPermission") // checked by the caller
    private void open() {
        CameraManager cm = context.getSystemService(CameraManager.class);
        try {
            if (cm == null) throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
            CameraCharacteristics ch = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    ch = c;
                    break;
                }
            }
            if (ch == null) {
                fail(context.getString(R.string.no_camera));
                return;
            }
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                fail(context.getString(R.string.no_camera));
                return;
            }
            // 4:3 uses the whole sensor, so the view is as wide as the camera allows.
            size = choosePreviewSize(map.getOutputSizes(SurfaceTexture.class), 4.0 / 3);

            float focal = 0, crop = 0;
            float[] focals = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            SizeF phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            Size pixels = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
            Rect active = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            if (focals != null && focals.length > 0 && phys != null && pixels != null && active != null
                    && pixels.getWidth() > 0) {
                focal = focals[0];
                float mmPerPx = phys.getWidth() / pixels.getWidth();
                float aw = active.width() * mmPerPx, ah = active.height() * mmPerPx;
                float streamAspect = (float) size.getWidth() / size.getHeight();
                crop = streamAspect >= aw / ah ? aw : ah * streamAspect;
            }
            final float f = focal, c = crop;
            final int lw = size.getWidth(), sh = size.getHeight();
            main.post(() -> listener.onPreviewConfigured(lw, sh, f, c));

            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice d) {
                    if (!running) {
                        d.close();
                        return;
                    }
                    device = d;
                    startPreview();
                }

                @Override
                public void onDisconnected(CameraDevice d) {
                    d.close();
                    if (device == d) device = null;
                    session = null;
                }

                @Override
                public void onError(CameraDevice d, int error) {
                    d.close();
                    if (device == d) device = null;
                    session = null;
                    fail(context.getString(R.string.camera_error, error));
                }
            }, handler);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            fail(context.getString(R.string.camera_error_text, String.valueOf(e.getMessage())));
        }
    }

    private void startPreview() {
        try {
            SurfaceTexture st = view.getSurfaceTexture();
            if (st == null || device == null) return;
            st.setDefaultBufferSize(size.getWidth(), size.getHeight());
            Surface surface = new Surface(st);
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(surface);
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            final CaptureRequest request = b.build();
            SessionConfiguration config = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Collections.singletonList(new OutputConfiguration(surface)),
                    handler::post,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession s) {
                            if (device == null) {
                                s.close();
                                return;
                            }
                            session = s;
                            try {
                                s.setRepeatingRequest(request, null, handler);
                            } catch (CameraAccessException | IllegalStateException e) {
                                fail(context.getString(R.string.camera_error_text, String.valueOf(e.getMessage())));
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession s) {
                            fail(context.getString(R.string.camera_error_text, "configure failed"));
                        }
                    });
            device.createCaptureSession(config);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
            fail(context.getString(R.string.camera_error_text, String.valueOf(e.getMessage())));
        }
    }

    private void fail(String msg) {
        main.post(() -> listener.onCameraError(msg));
    }

    /** Largest size up to about 1920x1440 whose aspect is closest to the wanted one. */
    static Size choosePreviewSize(Size[] sizes, double wantAspect) {
        Size best = null;
        double bestScore = Double.MAX_VALUE;
        for (Size s : sizes) {
            int lo = Math.max(s.getWidth(), s.getHeight()), sh = Math.min(s.getWidth(), s.getHeight());
            if (lo > 2000 || sh > 1500 || sh < 360) continue;
            double aspect = (double) lo / sh;
            // aspect mismatch dominates; among equal aspects prefer more pixels
            double score = Math.abs(Math.log(aspect / wantAspect)) * 10 - (double) lo * sh / (1920.0 * 1080);
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best != null ? best : sizes[0];
    }
}
