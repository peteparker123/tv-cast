package com.tvcast.hotspot;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ResultReceiver;
import android.util.Size;
import android.view.Display;
import android.view.Surface;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;

public final class CastService extends Service {
    static final String STOP = "com.tvcast.hotspot.STOP";
    static final String STATUS = "com.tvcast.hotspot.STATUS";
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private volatile Size captureSize;
    private ResultReceiver receiver;
    private Socket socket;
    private MediaProjection projection;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finish("Casting stopped.");
            return START_NOT_STICKY;
        }
        if (socket != null) return START_NOT_STICKY;
        receiver = intent.getParcelableExtra(STATUS);
        startForeground(1, notification());
        try {
            MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
            Intent permission = intent.getParcelableExtra("permission");
            projection = manager.getMediaProjection(intent.getIntExtra("result", 0), permission);
            if (projection == null) throw new IOException("Screen capture permission unavailable.");
            captureSize = displaySize();
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onCapturedContentResize(int width, int height) {
                    if (width > 0 && height > 0) captureSize = new Size(width, height);
                }
                @Override public void onStop() { finish("Screen sharing ended."); }
            }, main);
            socket = new Socket();
            running = true;
            Socket sessionSocket = socket;
            MediaProjection sessionProjection = projection;
            new Thread(() -> stream(intent, sessionSocket, sessionProjection), "cast-encoder").start();
        } catch (IOException | RuntimeException error) {
            finish("Could not start: " + error.getMessage());
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        Intent stop = new Intent(this, CastService.class).setAction(STOP);
        PendingIntent action = PendingIntent.getService(this, 0, stop, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("cast", "Screen sharing", NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, "cast");
        } else {
            builder = new Notification.Builder(this);
        }
        return builder.setContentTitle(getString(R.string.app_name)).setContentText("Sharing your screen with the TV")
                .setSmallIcon(android.R.drawable.ic_menu_slideshow).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", action).build()).build();
    }

    private void stream(Intent intent, Socket connection, MediaProjection session) {
        VideoEncoder encoder = null;
        VirtualDisplay display = null;
        String outcome = "Casting ended.";
        boolean audioStarted = false;
        try {
            DataOutputStream out = Wire.connect(connection, Wire.ipv4(intent.getStringExtra("address")),
                    intent.getIntExtra("pin", -1), Wire.MEDIA);
            Size resolution = encodeSize(captureSize);
            encoder = new VideoEncoder(resolution);
            if (!running) return;
            int density = getResources().getDisplayMetrics().densityDpi;
            display = session.createVirtualDisplay(getString(R.string.app_name), resolution.getWidth(), resolution.getHeight(),
                    density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, encoder.input, null, null);
            if (display == null) throw new IOException("Android did not create the capture display.");

            boolean audioAllowed = Build.VERSION.SDK_INT >= 29
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            while (running) {
                Size updated = encodeSize(Build.VERSION.SDK_INT >= 34 ? captureSize : displaySize());
                if (!resolution.equals(updated)) {
                    display.setSurface(null);
                    encoder.close();
                    encoder = null;
                    encoder = new VideoEncoder(updated);
                    display.resize(updated.getWidth(), updated.getHeight(), density);
                    display.setSurface(encoder.input);
                    resolution = updated;
                }
                if (encoder.sendNext(out) && !audioStarted) {
                    audioStarted = true;
                    String status = audioAllowed ? "Casting to the TV. Playback audio is enabled."
                            : "Casting video. Playback audio is unavailable or permission was declined.";
                    main.post(() -> { if (running) report(1, status); });
                    if (audioAllowed) new Thread(() -> sendAudio(session, out), "cast-audio").start();
                }
            }
        } catch (IOException | RuntimeException error) {
            outcome = "Cast ended: " + error.getMessage();
        } finally {
            if (display != null) display.release();
            if (encoder != null) encoder.close();
            String message = outcome;
            main.post(() -> { if (running) finish(message); });
        }
    }

    private void sendAudio(MediaProjection session, DataOutputStream out) {
        try {
            PlaybackAudio.send(session, out, () -> running);
        } catch (IOException | RuntimeException error) {
            main.post(() -> {
                if (running) report(1, "Casting video. Could not capture playback audio.");
            });
        }
    }

    private Size displaySize() {
        Display screen = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point pixels = new Point();
        if (screen != null) screen.getRealSize(pixels);
        return pixels.x > 0 && pixels.y > 0 ? new Size(pixels.x, pixels.y) : new Size(1280, 720);
    }

    private static Size encodeSize(Size size) {
        int width = size.getWidth();
        int height = size.getHeight();
        double scale = Math.min(1, Math.min(1280.0 / Math.max(width, height), 720.0 / Math.min(width, height)));
        return new Size(Math.max(16, ((int) Math.round(width * scale)) & ~15),
                Math.max(16, ((int) Math.round(height * scale)) & ~15));
    }

    private static final class VideoEncoder implements AutoCloseable {
        final MediaCodec codec;
        final Surface input;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private boolean configured;

        VideoEncoder(Size size) throws IOException {
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", size.getWidth(), size.getHeight());
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            if (Build.VERSION.SDK_INT >= 29) format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 30f);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L);
            codec = MediaCodec.createEncoderByType("video/avc");
            Surface surface = null;
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface = codec.createInputSurface();
                codec.start();
            } catch (RuntimeException error) {
                codec.release();
                if (surface != null) surface.release();
                throw error;
            }
            input = surface;
        }

        boolean sendNext(DataOutputStream out) throws IOException {
            int index = codec.dequeueOutputBuffer(info, 100_000);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat format = codec.getOutputFormat();
                synchronized (out) {
                    out.writeByte(Wire.VIDEO_FORMAT);
                    out.writeInt(format.getInteger(MediaFormat.KEY_WIDTH));
                    out.writeInt(format.getInteger(MediaFormat.KEY_HEIGHT));
                    writeConfig(out, format.getByteBuffer("csd-0"));
                    writeConfig(out, format.getByteBuffer("csd-1"));
                    out.flush();
                }
                configured = true;
                return true;
            }
            if (index < 0) return false;
            try {
                if (configured && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    if (info.size > Wire.LIMIT) throw new IOException("Encoded frame is too large.");
                    ByteBuffer frame = codec.getOutputBuffer(index);
                    frame.position(info.offset);
                    frame.limit(info.offset + info.size);
                    byte[] bytes = new byte[info.size];
                    frame.get(bytes);
                    synchronized (out) {
                        out.writeByte(Wire.VIDEO_FRAME);
                        out.writeInt(bytes.length);
                        out.writeLong(info.presentationTimeUs);
                        out.write(bytes);
                        out.flush();
                    }
                }
            } finally {
                codec.releaseOutputBuffer(index, false);
            }
            return false;
        }

        private static void writeConfig(DataOutputStream out, ByteBuffer config) throws IOException {
            byte[] bytes = new byte[config == null ? 0 : config.remaining()];
            if (config != null) config.duplicate().get(bytes);
            out.writeInt(bytes.length);
            out.write(bytes);
        }

        @Override public void close() {
            codec.release();
            input.release();
        }
    }

    private void report(int code, String message) {
        if (receiver == null) return;
        android.os.Bundle data = new android.os.Bundle();
        data.putString("message", message);
        receiver.send(code, data);
    }

    private void finish(String message) {
        if (running || receiver != null) report(0, message);
        receiver = null;
        closeSession();
        stopForeground(true);
        stopSelf();
    }

    private void closeSession() {
        running = false;
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        if (projection != null) {
            projection.stop();
            projection = null;
        }
    }

    @Override public void onDestroy() {
        closeSession();
        super.onDestroy();
    }
}
