package com.agentmonitor.live;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Non-exported native camera screen. It only returns text; it never opens scanned URLs. */
public final class NativeQrScanner extends Activity implements TextureView.SurfaceTextureListener {
    public static final String EXTRA_TEXT = "com.agentmonitor.live.QR_TEXT";
    private static final int CAMERA_PERMISSION = 81, PICK_IMAGE = 82;
    private static final int SCANNER_BACKGROUND = 0xFF0A0D12;
    private static final String DEFAULT_HINT = "将电脑上的配对二维码放入框内";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object imageLock = new Object();
    private TextureView preview;
    private ScannerMaskView maskView;
    private TextView status, permissionButton, torchLabel;
    private LinearLayout imagePill, torchPill;
    private Typeface font, mediumFont;
    private HandlerThread analysisThread;
    private Handler analysis;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private ImageReader reader;
    private Surface previewSurface;
    private Size previewSize;
    private boolean active, opening, destroyed, delivered, askedPermission, permissionPending, galleryLoading, torch;
    private int cameraGeneration, sensorOrientation;
    private volatile int frameCropEdge;
    private Uri pendingImage;
    private String deferredText, deferredMessage;
    private String scanHint = DEFAULT_HINT;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (preview != null && preview.getDisplay() != null && preview.getDisplay().getDisplayId() == id) configureTransform();
        }
    };
    private long lastFrame;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setResult(RESULT_CANCELED);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        try {
            font = Typeface.createFromAsset(getAssets(), "fonts/MiSans-Regular.ttf");
            mediumFont = Build.VERSION.SDK_INT >= 28 ? Typeface.create(font, 540, false) : Typeface.create(font, Typeface.BOLD);
        } catch (RuntimeException ignored) {
            font = Typeface.DEFAULT;
            mediumFont = Typeface.DEFAULT_BOLD;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(SCANNER_BACKGROUND);

        preview = new TextureView(this);
        preview.setContentDescription(MonitorI18n.tr("二维码相机取景框"));
        preview.setSurfaceTextureListener(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        maskView = new ScannerMaskView();
        maskView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(maskView, new FrameLayout.LayoutParams(-1, -1));

        // Minimal floating top bar: circular back icon + centered title
        FrameLayout topBar = new FrameLayout(this);
        View backBtn = buildBackCircleButton();
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.START | Gravity.CENTER_VERTICAL);
        topBar.addView(backBtn, backLp);

        TextView title = label("扫一扫", 17f, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        title.setShadowLayer(dp(4), 0, dp(1), 0x66000000);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        topBar.addView(title, titleLp);

        FrameLayout.LayoutParams topBarLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        root.addView(topBar, topBarLp);

        // Minimal floating bottom controls: hint + optional permission CTA + compact capsule actions
        LinearLayout bottomZone = new LinearLayout(this);
        bottomZone.setOrientation(LinearLayout.VERTICAL);
        bottomZone.setGravity(Gravity.CENTER_HORIZONTAL);

        status = label(DEFAULT_HINT, 13.5f, 0xD9F1F5F9, false);
        status.setGravity(Gravity.CENTER);
        status.setShadowLayer(dp(4), 0, dp(1), 0x80000000);
        bottomZone.addView(status, new LinearLayout.LayoutParams(-1, -2));

        permissionButton = buildPrimaryPill("开启相机");
        permissionButton.setVisibility(View.GONE);
        permissionButton.setOnClickListener(v -> {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                permissionButton.setVisibility(View.GONE);
                openCamera();
            } else if (askedPermission && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                    && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } else {
                askCameraPermission();
            }
        });
        LinearLayout.LayoutParams permLp = new LinearLayout.LayoutParams(-2, dp(40));
        permLp.topMargin = dp(14);
        bottomZone.addView(permissionButton, permLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        imagePill = buildGlassActionPill("gallery", "从相册选择", null);
        imagePill.setOnClickListener(v -> {
            try { startActivityForResult(NativeAvatar.pickerIntent(), PICK_IMAGE); }
            catch (RuntimeException failure) { setStatusText("无法打开相册，请重试"); }
        });
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(-2, dp(44));
        imgLp.setMargins(dp(6), 0, dp(6), 0);
        actions.addView(imagePill, imgLp);

        TextView[] torchTextRef = new TextView[1];
        torchPill = buildGlassActionPill("torch", "打开闪光灯", torchTextRef);
        torchLabel = torchTextRef[0];
        torchPill.setVisibility(View.GONE);
        torchPill.setOnClickListener(v -> toggleTorch());
        LinearLayout.LayoutParams torchLp = new LinearLayout.LayoutParams(-2, dp(44));
        torchLp.setMargins(dp(6), 0, dp(6), 0);
        actions.addView(torchPill, torchLp);

        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-2, -2);
        actionsLp.topMargin = dp(22);
        bottomZone.addView(actions, actionsLp);

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(bottomZone, bottomLp);

        topBar.setPadding(dp(16), dp(36), dp(16), dp(8));
        bottomZone.setPadding(dp(24), dp(12), dp(24), dp(34));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = Math.max(dp(24), insets.getSystemWindowInsetTop());
            int bottom = Math.max(dp(16), insets.getSystemWindowInsetBottom());
            int left = insets.getSystemWindowInsetLeft();
            int right = insets.getSystemWindowInsetRight();
            topBar.setPadding(dp(16) + left, top + dp(8), dp(16) + right, dp(8));
            bottomZone.setPadding(dp(24) + left, dp(12), dp(24) + right, bottom + dp(26));
            maskView.setVerticalBias(-dp(18));
            return insets.consumeSystemWindowInsets();
        });

        setContentView(root);
        root.requestApplyInsets();

        analysisThread = new HandlerThread("Monitor QR decode");
        analysisThread.start();
        analysis = new Handler(analysisThread.getLooper());
        if (saved != null) {
            askedPermission = saved.getBoolean("asked_camera");
            deferredText = saved.getString("decoded_image");
            deferredMessage = saved.getString("image_error");
            String pending = saved.getString("pending_image");
            if (pending != null && pending.length() <= 4096) decodeImage(Uri.parse(pending));
        }
    }

    private void setStatusText(String raw) {
        status.setText(MonitorI18n.tr(raw));
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).registerDisplayListener(displayListener, main);
        if (deferredText != null) { String text = deferredText; deferredText = null; deliver(text); return; }
        if (galleryLoading) return;
        if (deferredMessage != null) { scanHint = deferredMessage; setStatusText(scanHint); deferredMessage = null; }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionButton.setText(MonitorI18n.tr("开启相机"));
            permissionButton.setVisibility(View.VISIBLE);
            setStatusText(DEFAULT_HINT.equals(scanHint) ? "允许使用相机，或从相册选择二维码" : scanHint);
            if (!askedPermission && !permissionPending) askCameraPermission();
        } else {
            permissionButton.setVisibility(View.GONE);
            openCamera();
        }
        if (maskView != null) maskView.updateAnimation();
    }

    @Override protected void onPause() {
        active = false;
        closeCamera();
        if (maskView != null) maskView.stopAnimation();
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(displayListener);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("asked_camera", askedPermission);
        if (pendingImage != null) state.putString("pending_image", pendingImage.toString());
        if (deferredText != null) state.putString("decoded_image", deferredText);
        if (deferredMessage != null) state.putString("image_error", deferredMessage);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        closeCamera();
        if (maskView != null) maskView.stopAnimation();
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(displayListener);
        if (analysisThread != null) analysisThread.quitSafely();
        super.onDestroy();
    }

    private void askCameraPermission() {
        askedPermission = true;
        permissionPending = true;
        requestPermissions(new String[] {Manifest.permission.CAMERA}, CAMERA_PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != CAMERA_PERMISSION) return;
        permissionPending = false;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            permissionButton.setVisibility(View.GONE);
            openCamera();
        } else {
            permissionButton.setVisibility(View.VISIBLE);
            setStatusText("相机未授权，仍可从相册选择二维码");
        }
    }

    private void openCamera() {
        if (!active || destroyed || delivered || galleryLoading || opening || camera != null || !preview.isAvailable()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        final int generation = ++cameraGeneration;
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            String chosen = null;
            CameraCharacteristics selected = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (chosen == null || (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK)) {
                    chosen = id;
                    selected = characteristics;
                }
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
            }
            if (chosen == null || selected == null) throw new IllegalStateException("No camera");
            Integer sensor = selected.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = sensor == null ? 0 : sensor;
            previewSize = chooseSize(selected.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP));
            if (previewSize == null) throw new IllegalStateException("No camera stream");
            final boolean flashSupported = Boolean.TRUE.equals(selected.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            opening = true;
            manager.openCamera(chosen, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    if (!active || destroyed || delivered || generation != cameraGeneration) { device.close(); return; }
                    opening = false;
                    camera = device;
                    torchPill.setVisibility(flashSupported ? View.VISIBLE : View.GONE);
                    beginPreview(generation);
                }
                @Override public void onDisconnected(CameraDevice device) { device.close(); cameraFailure(generation); }
                @Override public void onError(CameraDevice device, int error) { device.close(); cameraFailure(generation); }
            }, main);
        } catch (Exception failure) { cameraFailure(generation); }
    }

    private static Size chooseSize(StreamConfigurationMap streams) {
        if (streams == null) return null;
        Size[] previewSizes = streams.getOutputSizes(SurfaceTexture.class);
        Size[] analysisSizes = streams.getOutputSizes(android.graphics.ImageFormat.YUV_420_888);
        if (previewSizes == null || analysisSizes == null) return null;
        Size best = null, smallest = null;
        for (Size size : previewSizes) {
            if (!Arrays.asList(analysisSizes).contains(size)) continue;
            long area = (long) size.getWidth() * size.getHeight();
            if (smallest == null || area < (long) smallest.getWidth() * smallest.getHeight()) smallest = size;
            if (size.getWidth() <= 1280 && size.getHeight() <= 720
                    && (best == null || area > (long) best.getWidth() * best.getHeight())) best = size;
        }
        return best != null ? best : smallest != null && smallest.getWidth() <= 2048 && smallest.getHeight() <= 2048 ? smallest : null;
    }

    private void beginPreview(final int generation) {
        try {
            SurfaceTexture texture = preview.getSurfaceTexture();
            if (texture == null || camera == null) return;
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            configureTransform();
            previewSurface = new Surface(texture);
            reader = ImageReader.newInstance(previewSize.getWidth(), previewSize.getHeight(), android.graphics.ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(source -> decodeFrame(source, generation), analysis);
            request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(previewSurface);
            request.addTarget(reader.getSurface());
            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            camera.createCaptureSession(Arrays.asList(previewSurface, reader.getSurface()), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) {
                    if (!active || destroyed || generation != cameraGeneration || camera == null) { configured.close(); return; }
                    session = configured;
                    try {
                        session.setRepeatingRequest(request.build(), null, main);
                        setStatusText(scanHint);
                        if (maskView != null) maskView.updateAnimation();
                    } catch (Exception failure) { cameraFailure(generation); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession failed) { failed.close(); cameraFailure(generation); }
            }, main);
        } catch (Exception failure) { cameraFailure(generation); }
    }

    private void decodeFrame(ImageReader source, int generation) {
        byte[] luminance;
        int width, height;
        synchronized (imageLock) {
            Image image = null;
            try {
                image = source.acquireLatestImage();
                if (image == null) return;
                long now = SystemClock.elapsedRealtime();
                if (now - lastFrame < 300) return;
                lastFrame = now;
                int frameWidth = image.getWidth(), frameHeight = image.getHeight();
                int edge = Math.min(frameCropEdge, Math.min(frameWidth, frameHeight));
                if (frameWidth > 2048 || frameHeight > 2048 || edge < 1) return;
                int left = (frameWidth - edge) / 2, top = (frameHeight - edge) / 2;
                width = edge;
                height = edge;
                Image.Plane plane = image.getPlanes()[0];
                ByteBuffer buffer = plane.getBuffer();
                int stride = plane.getRowStride(), step = plane.getPixelStride(), start = buffer.position();
                start += top * stride + left * step;
                if ((long) start + (height - 1L) * stride + (width - 1L) * step >= buffer.limit()) return;
                luminance = new byte[width * height];
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        luminance[y * width + x] = buffer.get(start + y * stride + x * step);
                    }
                }
            } catch (RuntimeException ignored) {
                return;
            } finally {
                if (image != null) image.close();
            }
        }
        String text = NativeQrDecoder.luminance(luminance, width, height);
        if (text != null) main.post(() -> { if (active && generation == cameraGeneration) deliver(text); });
    }

    private void configureTransform() {
        if (previewSize == null || preview.getWidth() == 0 || preview.getHeight() == 0) return;
        int rotationDegrees = getWindowManager().getDefaultDisplay().getRotation() * 90;
        Matrix matrix = new Matrix();
        float viewWidth = preview.getWidth(), viewHeight = preview.getHeight();
        float centerX = viewWidth / 2f, centerY = viewHeight / 2f;
        boolean sensorSwapped = sensorOrientation % 180 != 0;
        float naturalWidth = sensorSwapped ? previewSize.getHeight() : previewSize.getWidth();
        float naturalHeight = sensorSwapped ? previewSize.getWidth() : previewSize.getHeight();
        boolean displaySwapped = rotationDegrees % 180 != 0;
        float orientedWidth = displaySwapped ? naturalHeight : naturalWidth;
        float orientedHeight = displaySwapped ? naturalWidth : naturalHeight;
        float scale = Math.max(viewWidth / orientedWidth, viewHeight / orientedHeight);
        matrix.setScale(naturalWidth / viewWidth, naturalHeight / viewHeight, centerX, centerY);
        matrix.postRotate(-rotationDegrees, centerX, centerY);
        matrix.postScale(scale, scale, centerX, centerY);
        frameCropEdge = NativeQrDecoder.guideEdge(previewSize.getWidth(), previewSize.getHeight(),
                preview.getWidth(), preview.getHeight(), sensorSwapped != displaySwapped);
        preview.setTransform(matrix);
    }

    private void toggleTorch() {
        if (session == null || request == null) return;
        try {
            boolean next = !torch;
            request.set(CaptureRequest.FLASH_MODE, next ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(request.build(), null, main);
            torch = next;
            if (torchLabel != null) torchLabel.setText(MonitorI18n.tr(torch ? "关闭闪光灯" : "打开闪光灯"));
            styleGlassPill(torchPill, torch);
        } catch (Exception ignored) { setStatusText("暂时无法使用闪光灯"); }
    }

    private void cameraFailure(int generation) {
        if (generation != cameraGeneration || destroyed) return;
        closeCamera();
        setStatusText("相机暂时不可用，可从相册选择二维码");
        permissionButton.setText(MonitorI18n.tr("重试相机"));
        permissionButton.setVisibility(View.VISIBLE);
    }

    private void closeCamera() {
        cameraGeneration++;
        opening = false;
        torch = false;
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        synchronized (imageLock) { if (reader != null) { reader.close(); reader = null; } }
        if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
        request = null;
        if (torchPill != null) {
            if (torchLabel != null) torchLabel.setText(MonitorI18n.tr("打开闪光灯"));
            styleGlassPill(torchPill, false);
            torchPill.setVisibility(View.GONE);
        }
        if (maskView != null) maskView.updateAnimation();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_IMAGE || result != RESULT_OK || data == null || data.getData() == null) return;
        decodeImage(data.getData());
    }

    private void decodeImage(final Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) { setStatusText("请选择相册中的图片"); return; }
        pendingImage = uri;
        galleryLoading = true;
        closeCamera();
        imagePill.setEnabled(false);
        imagePill.setAlpha(0.55f);
        setStatusText("正在识别二维码…");
        analysis.post(() -> {
            String decoded = null, error = "图片中没有找到二维码";
            Bitmap bitmap = null;
            try {
                bitmap = NativeAvatar.decodeDocument(this, uri, 1600);
                int width = bitmap.getWidth(), height = bitmap.getHeight();
                int[] pixels = new int[width * height];
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
                decoded = NativeQrDecoder.rgb(pixels, width, height);
            } catch (OutOfMemoryError failure) {
                error = "图片尺寸过大，请换一张图片";
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "无法读取这张图片" : failure.getMessage();
            } finally {
                if (bitmap != null) bitmap.recycle();
            }
            final String text = decoded, message = error;
            main.post(() -> {
                if (destroyed || isFinishing()) return;
                pendingImage = null;
                galleryLoading = false;
                imagePill.setEnabled(true);
                imagePill.setAlpha(1f);
                if (!active) { deferredText = text; deferredMessage = text == null ? message : null; return; }
                if (text != null) deliver(text);
                else { scanHint = message; setStatusText(message); openCamera(); }
            });
        });
    }

    private void deliver(String text) {
        if (destroyed || delivered || isFinishing()) return;
        delivered = true;
        closeCamera();
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_TEXT, text));
        finish();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) { openCamera(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) { configureTransform(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { closeCamera(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView label(String value, float size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(MonitorI18n.tr(value));
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(strong ? mediumFont : font);
        view.setIncludeFontPadding(false);
        return view;
    }

    private View buildBackCircleButton() {
        View view = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path chevron = new Path();
            @Override protected void onDraw(Canvas canvas) {
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                float s = dp(6.5f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(dp(2f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                chevron.reset();
                chevron.moveTo(cx + s * 0.45f, cy - s);
                chevron.lineTo(cx - s * 0.55f, cy);
                chevron.lineTo(cx + s * 0.45f, cy + s);
                canvas.drawPath(chevron, paint);
            }
        };
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x52000000);
        circle.setStroke(dp(1), 0x26FFFFFF);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), circle, mask));
        view.setClickable(true);
        view.setFocusable(true);
        view.setContentDescription(MonitorI18n.tr("返回"));
        view.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        view.setOnClickListener(v -> finish());
        return view;
    }

    private TextView buildPrimaryPill(String text) {
        TextView btn = label(text, 13.5f, 0xFF0F172A, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(20), 0, dp(20), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF1F5F9);
        bg.setCornerRadius(dp(20));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(20));
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), bg, mask));
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setAccessibilityDelegate(NativeUi.buttonAccessibility());
        return btn;
    }

    private LinearLayout buildGlassActionPill(String kind, String text, TextView[] outLabel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(18), 0, dp(20), 0);
        styleGlassPill(row, false);
        row.setClickable(true);
        row.setFocusable(true);
        row.setAccessibilityDelegate(NativeUi.buttonAccessibility());

        View icon = new View(this) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            private final RectF box = new RectF();
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                p.setColor(Color.WHITE);
                p.setStrokeWidth(dp(1.6f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                if ("gallery".equals(kind)) {
                    p.setStyle(Paint.Style.STROKE);
                    float pad = dp(2.2f);
                    box.set(pad, pad + dp(1), w - pad, h - pad - dp(1));
                    c.drawRoundRect(box, dp(3.5f), dp(3.5f), p);
                    path.reset();
                    path.moveTo(box.left + dp(2), box.bottom - dp(3));
                    path.lineTo(box.left + box.width() * 0.38f, box.top + box.height() * 0.48f);
                    path.lineTo(box.left + box.width() * 0.64f, box.bottom - dp(3.5f));
                    path.lineTo(box.right - dp(2.2f), box.top + box.height() * 0.56f);
                    c.drawPath(path, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(box.right - dp(4.5f), box.top + dp(4.2f), dp(1.4f), p);
                } else {
                    p.setStyle(Paint.Style.STROKE);
                    path.reset();
                    path.moveTo(w * 0.56f, dp(1.8f));
                    path.lineTo(w * 0.24f, h * 0.54f);
                    path.lineTo(w * 0.50f, h * 0.54f);
                    path.lineTo(w * 0.42f, h - dp(1.8f));
                    path.lineTo(w * 0.76f, h * 0.44f);
                    path.lineTo(w * 0.50f, h * 0.44f);
                    path.close();
                    c.drawPath(path, p);
                }
            }
        };
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLp.rightMargin = dp(8);
        row.addView(icon, iconLp);

        TextView tv = label(text, 13.5f, Color.WHITE, false);
        row.addView(tv, new LinearLayout.LayoutParams(-2, -2));
        if (outLabel != null && outLabel.length > 0) outLabel[0] = tv;
        return row;
    }

    private void styleGlassPill(View pill, boolean highlighted) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(22));
        bg.setColor(highlighted ? 0x8C2A435C : 0x66161E28);
        bg.setStroke(dp(1), highlighted ? 0x8893C5FD : 0x2EFFFFFF);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(22));
        mask.setColor(Color.WHITE);
        pill.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask));
    }

    /** Single-pass rounded viewfinder cutout with crisp corner brackets and gentle scan beam. */
    private final class ScannerMaskView extends View {
        private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path maskPath = new Path();
        private final Path cornerPath = new Path();
        private final RectF cutout = new RectF();
        private final RectF arcRect = new RectF();
        private ValueAnimator animator;
        private float sweep = 0.5f;
        private float verticalBias;
        private float cachedLeft, cachedRight;

        ScannerMaskView() {
            super(NativeQrScanner.this);
            scrimPaint.setStyle(Paint.Style.FILL);
            scrimPaint.setColor(0x8E070A0F);

            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(dp(1));
            rimPaint.setColor(0x28FFFFFF);

            cornerPaint.setStyle(Paint.Style.STROKE);
            cornerPaint.setStrokeWidth(dp(3.2f));
            cornerPaint.setStrokeCap(Paint.Cap.ROUND);
            cornerPaint.setStrokeJoin(Paint.Join.ROUND);
            cornerPaint.setColor(0xFFFFFFFF);
        }

        void setVerticalBias(float offsetPx) {
            verticalBias = offsetPx;
            invalidate();
        }

        void updateAnimation() {
            boolean shouldRun = active && session != null && ValueAnimator.areAnimatorsEnabled();
            if (!shouldRun) {
                stopAnimation();
                invalidate();
                return;
            }
            if (animator != null && animator.isRunning()) return;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2300L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.addUpdateListener(a -> {
                sweep = (Float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        void stopAnimation() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float edge = Math.min(dp(264), Math.min(w, h) * 0.66f);
            float cx = w / 2f, cy = h / 2f + verticalBias;
            float r = dp(24);
            cutout.set(cx - edge / 2f, cy - edge / 2f, cx + edge / 2f, cy + edge / 2f);

            maskPath.reset();
            maskPath.setFillType(Path.FillType.EVEN_ODD);
            maskPath.addRect(0, 0, w, h, Path.Direction.CW);
            maskPath.addRoundRect(cutout, r, r, Path.Direction.CW);
            canvas.drawPath(maskPath, scrimPaint);
            canvas.drawRoundRect(cutout, r, r, rimPaint);

            float arm = dp(18);
            float d = r * 2f;
            cornerPath.reset();
            // Top-left
            cornerPath.moveTo(cutout.left, cutout.top + r + arm);
            cornerPath.lineTo(cutout.left, cutout.top + r);
            arcRect.set(cutout.left, cutout.top, cutout.left + d, cutout.top + d);
            cornerPath.arcTo(arcRect, 180f, 90f, false);
            cornerPath.lineTo(cutout.left + r + arm, cutout.top);
            // Top-right
            cornerPath.moveTo(cutout.right - r - arm, cutout.top);
            cornerPath.lineTo(cutout.right - r, cutout.top);
            arcRect.set(cutout.right - d, cutout.top, cutout.right, cutout.top + d);
            cornerPath.arcTo(arcRect, 270f, 90f, false);
            cornerPath.lineTo(cutout.right, cutout.top + r + arm);
            // Bottom-right
            cornerPath.moveTo(cutout.right, cutout.bottom - r - arm);
            cornerPath.lineTo(cutout.right, cutout.bottom - r);
            arcRect.set(cutout.right - d, cutout.bottom - d, cutout.right, cutout.bottom);
            cornerPath.arcTo(arcRect, 0f, 90f, false);
            cornerPath.lineTo(cutout.right - r - arm, cutout.bottom);
            // Bottom-left
            cornerPath.moveTo(cutout.left + r + arm, cutout.bottom);
            cornerPath.lineTo(cutout.left + r, cutout.bottom);
            arcRect.set(cutout.left, cutout.bottom - d, cutout.left + d, cutout.bottom);
            cornerPath.arcTo(arcRect, 90f, 90f, false);
            cornerPath.lineTo(cutout.left, cutout.bottom - r - arm);
            canvas.drawPath(cornerPath, cornerPaint);

            if (session != null) {
                float inset = dp(18);
                float left = cutout.left + inset, right = cutout.right - inset;
                if (left != cachedLeft || right != cachedRight) {
                    cachedLeft = left;
                    cachedRight = right;
                    beamPaint.setShader(new LinearGradient(left, 0, right, 0,
                            new int[] {0x007CC4FA, 0xCC93C5FD, 0x007CC4FA},
                            new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                }
                float y = cutout.top + dp(24) + (cutout.height() - dp(48)) * sweep;
                beamPaint.setStrokeWidth(dp(2.2f));
                beamPaint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(left, y, right, y, beamPaint);
            }
        }
    }
}
