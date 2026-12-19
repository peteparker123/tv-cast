package com.tvcast.hotspot;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.ResultReceiver;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int CAPTURE = 10;
    private static final int PLAYBACK_AUDIO = 11;
    private static final int SCAN_QR = 12;
    private static final int CAMERA_PERMISSION = 13;
    private TextView status;
    private Button cast;
    private Button check;
    private Button scan;
    private EditText addressField;
    private EditText pinField;
    private String address;
    private int pin;
    private boolean tv;
    private boolean started;
    private boolean playing;
    private boolean fill;
    private int videoWidth;
    private int videoHeight;
    private Surface surface;
    private SurfaceView screen;
    private FrameLayout tvRoot;
    private LinearLayout pairing;
    private TextView endpoint;
    private ImageView qr;
    private TvReceiver receiver;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tv = getSystemService(UiModeManager.class).getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        if (tv) showReceiver(); else showSender();
    }

    private LinearLayout column(int padding) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(padding);
        view.setPadding(inset, inset, inset, inset);
        return view;
    }

    private TextView text(LinearLayout parent, String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Color.WHITE);
        view.setPadding(0, 0, 0, dp(10));
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener action) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(action);
        parent.addView(view);
        return view;
    }

    private EditText field(LinearLayout parent, String label, String hint, int inputType, String initial) {
        TextView caption = text(parent, label, 16);
        EditText view = new EditText(this);
        view.setId(View.generateViewId());
        caption.setLabelFor(view.getId());
        view.setHint(hint);
        view.setInputType(inputType);
        view.setSingleLine(true);
        view.setText(initial);
        parent.addView(view);
        return view;
    }

    private void showSender() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout panel = column(24);
        panel.setBackgroundColor(0xff14263a);
        panel.setFocusableInTouchMode(true);
        scroll.addView(panel);
        setContentView(scroll);
        panel.requestFocus();
        text(panel, getString(R.string.app_name), 30);
        text(panel, "Turn on your phone’s hotspot, connect the TV to it and open TV Cast on the TV.", 17);
        text(panel, "Allow audio permission to include supported app sounds.", 16);
        scan = button(panel, "Scan TV QR code", view -> {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openScanner();
            else requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        });
        addressField = field(panel, "TV address", "192.168.x.x", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                getPreferences(MODE_PRIVATE).getString("address", ""));
        pinField = field(panel, "Pairing code", "Six digits shown on TV", InputType.TYPE_CLASS_NUMBER, "");
        check = button(panel, "Test connection", view -> testConnection());
        cast = button(panel, "Start casting", view -> requestCapture());
        button(panel, "Stop casting", view -> {
            startService(new Intent(this, CastService.class).setAction(CastService.STOP));
            senderState(false, "Casting stopped.");
        });
        status = text(panel, "", 16);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private boolean readDestination() {
        address = addressField.getText().toString().trim();
        String value = pinField.getText().toString().trim();
        try {
            Wire.ipv4(address);
            if (!value.matches("[0-9]{6}")) throw new IOException("Enter the six-digit code shown on the TV.");
            pin = Integer.parseInt(value);
            getPreferences(MODE_PRIVATE).edit().putString("address", address).apply();
            return true;
        } catch (IOException error) {
            status.setText(error.getMessage());
            return false;
        }
    }

    private void senderState(boolean busy, String message) {
        cast.setEnabled(!busy);
        check.setEnabled(!busy);
        scan.setEnabled(!busy);
        status.setText(message);
    }

    private void testConnection() {
        if (!readDestination()) return;
        String target = address;
        int code = pin;
        senderState(true, "Checking the hotspot connection…");
        new Thread(() -> {
            String result;
            try (Socket socket = new Socket()) {
                Wire.connect(socket, Wire.ipv4(target), code, Wire.CHECK);
                result = "TV reached. Pairing code accepted.";
            } catch (IOException error) {
                result = "Connection test failed: " + error.getMessage();
            }
            String message = result;
            runOnUiThread(() -> { if (!isDestroyed()) senderState(false, message); });
        }, "cast-connection-check").start();
    }

    private void requestCapture() {
        if (!readDestination()) return;
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PLAYBACK_AUDIO);
            return;
        }
        openScreenSharePrompt();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == PLAYBACK_AUDIO && results.length > 0) openScreenSharePrompt();
        if (request == CAMERA_PERMISSION && results.length > 0) {
            if (results[0] == PackageManager.PERMISSION_GRANTED) openScanner();
            else status.setText("Allow camera access to scan, or enter the TV details manually.");
        }
    }

    private void openScanner() {
        startActivityForResult(new Intent(this, ScanActivity.class), SCAN_QR);
    }

    private void openScreenSharePrompt() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        senderState(true, "Waiting for screen sharing permission…");
        Intent permission = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(permission, CAPTURE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SCAN_QR && result == RESULT_OK && data != null) {
            addressField.setText(data.getStringExtra("address"));
            pinField.setText(data.getStringExtra("code"));
            testConnection();
            return;
        }
        if (request != CAPTURE) return;
        if (result != RESULT_OK || data == null) {
            senderState(false, "Screen sharing was canceled.");
            return;
        }
        if (address == null && !readDestination()) {
            senderState(false, "Enter the TV address and pairing code again.");
            return;
        }
        Intent service = new Intent(this, CastService.class).putExtra("permission", data)
                .putExtra("result", result).putExtra("address", address).putExtra("pin", pin);
        service.putExtra(CastService.STATUS, new ResultReceiver(new Handler(getMainLooper())) {
            @Override protected void onReceiveResult(int code, Bundle message) {
                if (!isDestroyed()) senderState(code == 1, message.getString("message"));
            }
        });
        senderState(true, "Connecting to the TV…");
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
    }

    private void showReceiver() {
        tvRoot = new FrameLayout(this);
        tvRoot.setBackgroundColor(Color.BLACK);
        screen = new SurfaceView(this);
        tvRoot.addView(screen, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
        tvRoot.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (playing && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) layoutVideo();
        });
        pairing = column(36);
        pairing.setOrientation(LinearLayout.HORIZONTAL);
        pairing.setBackgroundColor(0xff14263a);
        pairing.setGravity(Gravity.CENTER_VERTICAL);
        tvRoot.addView(pairing, new FrameLayout.LayoutParams(-1, -1));
        setContentView(tvRoot);
        LinearLayout details = column(0);
        details.setPadding(0, 0, dp(16), 0);
        pairing.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        text(details, getString(R.string.app_name), 30);
        text(details, "Tap Scan TV QR code in TV Cast on your phone.", 20);
        endpoint = text(details, "Looking for the TV’s Wi-Fi address…", 24);
        status = text(details, "", 18);
        text(details, "During playback, press OK to switch between Fit and Fill.", 16);
        button(details, "Refresh connection", view -> {
            stopReceiver();
            startReceiver();
        }).requestFocus();
        qr = new ImageView(this);
        qr.setContentDescription("TV Cast pairing QR code");
        pairing.addView(qr, new LinearLayout.LayoutParams(dp(220), dp(220)));
        screen.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                surface = holder.getSurface();
                startReceiver();
            }
            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                surface = null;
                stopReceiver();
            }
        });
    }

    private InetAddress wifiAddress() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties links = manager.getLinkProperties(network);
            if (links == null) continue;
            for (LinkAddress link : links.getLinkAddresses()) {
                InetAddress candidate = link.getAddress();
                if (candidate instanceof Inet4Address && (candidate.isSiteLocalAddress() || candidate.isLinkLocalAddress())) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private void startReceiver() {
        if (!started || surface == null || !surface.isValid() || receiver != null) return;
        InetAddress local = wifiAddress();
        if (local == null) {
            endpoint.setText("Connect the TV to your phone’s hotspot.");
            status.setText("Then select Refresh connection.");
            return;
        }
        try {
            TvReceiver session = new TvReceiver(local);
            receiver = session;
            int code = 100000 + new SecureRandom().nextInt(900000);
            endpoint.setText(String.format(Locale.US, "TV address  %s\nPairing code  %06d", local.getHostAddress(), code));
            showPairingQr(local.getHostAddress(), code);
            status.setText("Ready to connect.");
            Surface target = surface;
            new Thread(() -> session.listen(target, code, new TvReceiver.Listener() {
                @Override public void status(String message) {
                    runOnUiThread(() -> { if (receiver == session) status.setText(message); });
                }
                @Override public void videoSize(int width, int height) {
                    runOnUiThread(() -> { if (receiver == session) showVideo(width, height); });
                }
                @Override public void videoStopped() {
                    runOnUiThread(() -> { if (receiver == session) showPairing(); });
                }
            }), "cast-receiver").start();
        } catch (IOException error) {
            endpoint.setText("TV address  " + local.getHostAddress());
            status.setText("Could not start receiver: " + error.getMessage());
        }
    }

    private void showPairingQr(String address, int code) {
        int size = dp(220);
        try {
            BitMatrix grid = PairingQr.encode(address, code, size);
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) pixels[y * size + x] = grid.get(x, y) ? Color.BLACK : Color.WHITE;
            }
            qr.setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888));
        } catch (WriterException error) {
            qr.setImageDrawable(null);
        }
    }

    private void showVideo(int width, int height) {
        videoWidth = width;
        videoHeight = height;
        playing = true;
        layoutVideo();
        pairing.setVisibility(View.INVISIBLE);
    }

    private void layoutVideo() {
        double horizontal = tvRoot.getWidth() / (double) videoWidth;
        double vertical = tvRoot.getHeight() / (double) videoHeight;
        double fit = Math.min(horizontal, vertical);
        if (fit <= 0) return;
        screen.setLayoutParams(new FrameLayout.LayoutParams(Math.max(1, (int) (videoWidth * fit)),
                Math.max(1, (int) (videoHeight * fit)), Gravity.CENTER));
        float zoom = fill ? (float) (Math.max(horizontal, vertical) / fit) : 1f;
        screen.setScaleX(zoom);
        screen.setScaleY(zoom);
    }

    private void showPairing() {
        playing = false;
        fill = false;
        screen.setScaleX(1f);
        screen.setScaleY(1f);
        pairing.setVisibility(View.VISIBLE);
        screen.setLayoutParams(new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
    }

    private void stopReceiver() {
        if (receiver == null) return;
        receiver.close();
        receiver = null;
        qr.setImageDrawable(null);
        showPairing();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (tv) startReceiver();
    }

    @Override protected void onStop() {
        started = false;
        if (tv) stopReceiver();
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (tv && playing) {
            stopReceiver();
            startReceiver();
        } else {
            super.onBackPressed();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (tv && playing && (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                fill = !fill;
                layoutVideo();
                Toast.makeText(this, fill ? "Fill · edges may be cropped" : "Fit · entire screen", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
