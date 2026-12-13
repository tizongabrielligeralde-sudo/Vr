package com.vr.bonelab;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements SensorEventListener {
    private static final int CAMERA_PERMISSION_CODE = 1001;
    private static final String HAND_MODEL_ASSET = "hand_landmarker.task";

    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private Sensor gyroSensor;

    private PhysicsSandboxEngine engine;
    private VRRenderer renderer;
    private GLSurfaceView glSurfaceView;

    private LinearLayout menuPanel;
    private TextView statusLabel;
    private Switch camHandSwitch;

    // Camera & MediaPipe HandLandmarker state
    private ExecutorService cameraExecutor;
    private HandLandmarker handLandmarker;
    private boolean useCameraHandTracking = true;
    private boolean handTrackerReady = false;

    private float gyroSensitivity = 1.0f;
    private boolean hasBaseYaw = false;
    private float baseYaw = 0f;
    private long lastGyroNs = 0L;

    private final float[] rotMatrix = new float[9];
    private final float[] orientationAngles = new float[3];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN |
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        );

        engine = new PhysicsSandboxEngine();
        renderer = new VRRenderer(engine);

        glSurfaceView = new GLSurfaceView(this);
        glSurfaceView.setEGLContextClientVersion(2);
        glSurfaceView.setRenderer(renderer);
        glSurfaceView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);

        // Touch fallback: drag/tap on screen to move right hand & punch
        glSurfaceView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN || event.getAction() == MotionEvent.ACTION_MOVE) {
                float w = Math.max(1f, v.getWidth());
                float h = Math.max(1f, v.getHeight());
                float nx = (event.getX() / w) - 0.5f; // -0.5 .. +0.5
                float ny = 0.5f - (event.getY() / h); // -0.5 .. +0.5
                float punchDepth = (event.getAction() == MotionEvent.ACTION_DOWN) ? -1.45f : -0.75f;
                updateTrackedHand(false, nx * 1.1f, ny * 0.8f, punchDepth);
                return true;
            }
            return false;
        });

        FrameLayout root = new FrameLayout(this);
        root.addView(glSurfaceView);
        buildMenuOverlay(root);
        setContentView(root);

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();
        initHandLandmarker();
        ensureCameraPermissionAndStart();
    }

    private void initHandLandmarker() {
        try {
            BaseOptions baseOptions = BaseOptions.builder()
                    .setModelAssetPath(HAND_MODEL_ASSET)
                    .build();

            HandLandmarker.HandLandmarkerOptions options =
                    HandLandmarker.HandLandmarkerOptions.builder()
                            .setBaseOptions(baseOptions)
                            .setRunningMode(RunningMode.LIVE_STREAM)
                            .setNumHands(2)
                            .setResultListener(this::onHandLandmarkerResult)
                            .setErrorListener((error) -> runOnUiThread(() -> {
                                if (statusLabel != null) {
                                    statusLabel.setText("Hand tracker error: " + error.getMessage());
                                }
                            }))
                            .build();

            handLandmarker = HandLandmarker.createFromOptions(this, options);
            handTrackerReady = true;
        } catch (Exception e) {
            handTrackerReady = false;
            if (statusLabel != null) {
                statusLabel.setText("Touch mode active (add hand_landmarker.task for cam)");
            }
        }
    }

    private void ensureCameraPermissionAndStart() {
        if (!useCameraHandTracking) return;

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCameraAnalysis();
        } else {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_CODE
            );
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_CODE
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCameraAnalysis();
        }
    }

    private void startCameraAnalysis() {
        if (!useCameraHandTracking || !handTrackerReady || handLandmarker == null) return;

        ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
                ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();
                cameraProvider.unbindAll();

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setTargetResolution(new Size(640, 480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();

                imageAnalysis.setAnalyzer(cameraExecutor, this::analyzeCameraFrame);

                CameraSelector cameraSelector = new CameraSelector.Builder()
                        .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                        .build();

                cameraProvider.bindToLifecycle(this, cameraSelector, imageAnalysis);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (statusLabel != null) {
                        statusLabel.setText("Camera unavailable - using touch/gyro");
                    }
                });
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyzeCameraFrame(ImageProxy imageProxy) {
        try {
            if (!useCameraHandTracking || !handTrackerReady || handLandmarker == null) {
                return;
            }

            Bitmap rawBitmap = imageProxy.toBitmap();
            if (rawBitmap == null) return;

            int rotationDegrees = imageProxy.getImageInfo().getRotationDegrees();
            Bitmap uprightBitmap = rotateBitmap(rawBitmap, rotationDegrees);

            MPImage mpImage = new BitmapImageBuilder(uprightBitmap).build();
            long frameTimeMs = SystemClock.uptimeMillis();
            handLandmarker.detectAsync(mpImage, frameTimeMs);
        } finally {
            imageProxy.close();
        }
    }

    private Bitmap rotateBitmap(Bitmap source, int degrees) {
        if (degrees == 0) return source;
        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        return Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
    }

    private void onHandLandmarkerResult(HandLandmarkerResult result, MPImage input) {
        if (!useCameraHandTracking || result == null) return;

        List<List<NormalizedLandmark>> allHands = result.landmarks();
        List<List<Category>> handednesses = result.handednesses();
        if (allHands == null || allHands.isEmpty()) return;

        for (int i = 0; i < allHands.size(); i++) {
            List<NormalizedLandmark> landmarks = allHands.get(i);
            if (landmarks == null || landmarks.size() <= 9) continue;

            // Landmark 9 is middle_finger_mcp (center of palm/knuckle)
            NormalizedLandmark palm = landmarks.get(9);
            float arenaX = (palm.x() - 0.5f) * 1.4f;
            float arenaY = (0.5f - palm.y()) * 1.0f;

            // Landmark z is depth relative to wrist; closer/larger hand moves forward (-Z)
            float depthOffset = Math.max(-0.35f, Math.min(0.35f, palm.z() * 1.5f));
            float arenaZ = -0.80f + depthOffset;

            boolean isLeftHand = false;
            if (handednesses != null && i < handednesses.size() && !handednesses.get(i).isEmpty()) {
                String label = handednesses.get(i).get(0).categoryName();
                isLeftHand = "Left".equalsIgnoreCase(label);
            }

            updateTrackedHand(isLeftHand, arenaX, arenaY, arenaZ);
        }
    }

    private void buildMenuOverlay(FrameLayout root) {
        menuPanel = new LinearLayout(this);
        menuPanel.setOrientation(LinearLayout.VERTICAL);
        menuPanel.setBackgroundColor(Color.parseColor("#CC101622"));
        menuPanel.setPadding(36, 28, 36, 28);

        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START
        );
        panelParams.setMargins(24, 24, 24, 24);
        menuPanel.setLayoutParams(panelParams);

        TextView title = new TextView(this);
        title.setText("BONELAB VR // SANDBOX");
        title.setTextColor(Color.CYAN);
        title.setTextSize(16f);
        menuPanel.addView(title);

        statusLabel = new TextView(this);
        statusLabel.setText("Free Sandbox | Dummy passive");
        statusLabel.setTextColor(Color.WHITE);
        statusLabel.setTextSize(13f);
        menuPanel.addView(statusLabel);

        // Mode Switch: Free Sandbox vs. Bot Combat
        Switch modeSwitch = new Switch(this);
        modeSwitch.setText("Mode: Free Sandbox");
        modeSwitch.setTextColor(Color.YELLOW);
        modeSwitch.setChecked(false);
        modeSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                engine.setGameMode(PhysicsSandboxEngine.GameMode.BOT_COMBAT);
                modeSwitch.setText("Mode: Bot Combat");
                statusLabel.setText("Bot Combat: Fast & slow punches enabled");
            } else {
                engine.setGameMode(PhysicsSandboxEngine.GameMode.FREE_SANDBOX);
                modeSwitch.setText("Mode: Free Sandbox");
                statusLabel.setText("Free Sandbox: Dummy won't attack");
            }
        });
        menuPanel.addView(modeSwitch);

        // Camera Hand Landmarks Switch
        camHandSwitch = new Switch(this);
        camHandSwitch.setText("Cam Hand Landmarks: ON");
        camHandSwitch.setTextColor(Color.GREEN);
        camHandSwitch.setChecked(true);
        camHandSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            useCameraHandTracking = isChecked;
            camHandSwitch.setText(isChecked ? "Cam Hand Landmarks: ON" : "Cam Hand Landmarks: OFF");
            if (isChecked) {
                ensureCameraPermissionAndStart();
            }
        });
        menuPanel.addView(camHandSwitch);

        // Gyro Sensitivity Slider
        menuPanel.addView(createSliderRow("Gyro Sensitivity", 5, 25, 10, progress -> {
            gyroSensitivity = progress / 10f;
            statusLabel.setText(String.format("Gyro Sens: %.1fx", gyroSensitivity));
        }));

        // VR Lens IPD Slider (0.050m to 0.075m)
        menuPanel.addView(createSliderRow("Lens Eye Spacing (IPD)", 50, 75, 64, progress -> {
            renderer.ipd = progress / 1000f;
            statusLabel.setText(String.format("IPD: %.0f mm", renderer.ipd * 1000f));
        }));

        // Enemy Punch Speed Slider (0.5x to 2.0x)
        menuPanel.addView(createSliderRow("Bot Punch Speed", 5, 20, 10, progress -> {
            engine.botSpeedMultiplier = progress / 10f;
            statusLabel.setText(String.format("Bot Speed: %.1fx", engine.botSpeedMultiplier));
        }));

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonRow.setPadding(0, 14, 0, 0);

        Button startBtn = new Button(this);
        startBtn.setText("Start");
        startBtn.setOnClickListener(v -> {
            engine.startSession();
            menuPanel.setVisibility(View.GONE);
        });
        buttonRow.addView(startBtn);

        Button recenterBtn = new Button(this);
        recenterBtn.setText("Recenter");
        recenterBtn.setOnClickListener(v -> recenterHead());
        buttonRow.addView(recenterBtn);

        menuPanel.addView(buttonRow);
        root.addView(menuPanel);

        // Quick toggle button in top-right corner to reopen menu anytime
        Button toggleMenuBtn = new Button(this);
        toggleMenuBtn.setText("Menu");
        FrameLayout.LayoutParams toggleParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END
        );
        toggleParams.setMargins(24, 24, 24, 24);
        toggleMenuBtn.setLayoutParams(toggleParams);
        toggleMenuBtn.setOnClickListener(v -> {
            boolean show = menuPanel.getVisibility() != View.VISIBLE;
            menuPanel.setVisibility(show ? View.VISIBLE : View.GONE);
            refreshStatusHud();
        });
        root.addView(toggleMenuBtn);
    }

    private LinearLayout createSliderRow(String labelText, int min, int max, int initial, OnSliderChanged cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, 10, 0, 0);

        TextView label = new TextView(this);
        label.setText(labelText);
        label.setTextColor(Color.LTGRAY);
        label.setTextSize(12f);
        row.addView(label);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(max - min);
        seekBar.setProgress(initial - min);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                cb.onChange(min + progress);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(seekBar);
        return row;
    }

    private interface OnSliderChanged {
        void onChange(int value);
    }

    /**
     * Hand-tracking bridge entry point: feed arena-relative (x, y, z)
     * coordinates from camera hand landmarks, touch fallback, or an XR tracker.
     */
    public void updateTrackedHand(boolean isLeft, float x, float y, float z) {
        float[] target = isLeft ? engine.leftTarget : engine.rightTarget;
        target[0] = x;
        target[1] = y;
        target[2] = z;
    }

    public void recenterHead() {
        hasBaseYaw = false;
        engine.headYaw = 0f;
        engine.headPitch = 0f;
        engine.headRoll = 0f;
        statusLabel.setText("Head recentered");
    }

    private void refreshStatusHud() {
        if (statusLabel == null) return;
        if (engine.currentMode == PhysicsSandboxEngine.GameMode.FREE_SANDBOX) {
            statusLabel.setText("Free Sandbox | Dummy passive");
        } else {
            statusLabel.setText(String.format(
                    "Bot Combat | You: %d HP | Bot: %d HP",
                    engine.playerHp, engine.botHp
            ));
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotMatrix, event.values);
            SensorManager.getOrientation(rotMatrix, orientationAngles);

            float azimuth = orientationAngles[0]; // yaw
            float pitch = orientationAngles[1];
            float roll = orientationAngles[2];

            if (!hasBaseYaw) {
                baseYaw = azimuth;
                hasBaseYaw = true;
            }

            engine.headYaw = -(azimuth - baseYaw) * gyroSensitivity;
            engine.headPitch = -pitch * gyroSensitivity;
            engine.headRoll = roll * gyroSensitivity;
        } else if (rotationSensor == null && event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            if (lastGyroNs != 0L) {
                float dt = (event.timestamp - lastGyroNs) / 1_000_000_000f;
                engine.headYaw += -event.values[1] * dt * gyroSensitivity;
                engine.headPitch += -event.values[0] * dt * gyroSensitivity;
            }
            lastGyroNs = event.timestamp;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    protected void onResume() {
        super.onResume();
        glSurfaceView.onResume();
        lastGyroNs = 0L;
        if (sensorManager != null) {
            if (rotationSensor != null) {
                sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
            } else if (gyroSensor != null) {
                sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME);
            }
        }
        if (useCameraHandTracking) {
            ensureCameraPermissionAndStart();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        glSurfaceView.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (handLandmarker != null) {
            handLandmarker.close();
            handLandmarker = null;
        }
        if (cameraExecutor != null) {
            cameraExecutor.shutdown();
        }
    }
}
