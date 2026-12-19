package com.tvcast.hotspot;

import android.app.Activity;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SuppressWarnings("deprecation")
public final class ScanActivity extends Activity implements SurfaceHolder.Callback {
    private final Handler main = new Handler();
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private SurfaceHolder preview;
    private TextView message;
    private Camera camera;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        message = new TextView(this);
        message.setText("Point your camera at the TV Cast QR code on the TV.");
        message.setTextSize(18);
        message.setGravity(Gravity.CENTER);
        layout.addView(message);
        SurfaceView view = new SurfaceView(this);
        layout.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        Button back = new Button(this);
        back.setText("Use manual entry");
        back.setOnClickListener(button -> finish());
        layout.addView(back);
        setContentView(layout);
        view.getHolder().addCallback(this);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        startPreview();
    }

    @Override protected void onPause() {
        resumed = false;
        closeCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        decoder.shutdownNow();
        super.onDestroy();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        preview = holder;
        startPreview();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        preview = null;
        closeCamera();
    }

    private void startPreview() {
        if (!resumed || preview == null || camera != null || isFinishing()) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int id = 0; id < Camera.getNumberOfCameras(); id++) {
                Camera.getCameraInfo(id, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                    camera = Camera.open(id);
                    break;
                }
            }
            if (camera == null) throw new IOException("No rear camera.");
            Camera.Parameters params = camera.getParameters();
            params.setPreviewFormat(ImageFormat.NV21);
            if (params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            camera.setParameters(params);
            Camera.Size size = camera.getParameters().getPreviewSize();
            camera.setDisplayOrientation(info.orientation);
            camera.setPreviewDisplay(preview);
            camera.startPreview();
            scanFrame(camera, size.width, size.height);
        } catch (IOException | RuntimeException error) {
            closeCamera();
            message.setText("Camera unavailable. Use manual entry to connect.");
        }
    }

    private void scanFrame(Camera active, int width, int height) {
        if (camera != active || isFinishing()) return;
        active.setOneShotPreviewCallback((bytes, source) -> decoder.execute(() -> {
            PairingQr match = bytes == null ? null : PairingQr.scan(bytes, width, height);
            main.post(() -> {
                if (camera != active || isFinishing()) return;
                if (match != null) {
                    setResult(RESULT_OK, new Intent().putExtra("address", match.address).putExtra("code", match.code));
                    finish();
                } else {
                    main.postDelayed(() -> scanFrame(active, width, height), 125);
                }
            });
        }));
    }

    private void closeCamera() {
        if (camera == null) return;
        camera.setOneShotPreviewCallback(null);
        camera.release();
        camera = null;
    }
}
