package com.vr.bonelab;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity implements SensorEventListener {
    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private Sensor gyroSensor;

    private PhysicsSandboxEngine engine;
    private VRRenderer renderer;
    private GLSurfaceView glSurfaceView;

    private LinearLayout menuPanel;
    private TextView statusLabel;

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
        statusLabel.setText("Ready - Recenter & Start");
        statusLabel.setTextColor(Color.WHITE);
        statusLabel.setTextSize(13f);
        menuPanel.addView(statusLabel);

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
            engine.startSandboxMatch();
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
     * Hand-tracking bridge entry point: feed normalized or arena-relative (x, y, z)
     * coordinates from a camera hand-landmark detector or XR hand tracker.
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
        if (statusLabel != null) {
            statusLabel.setText(String.format(
                    "You: %d HP | Bot: %d HP | Speed: %.1fx",
                    engine.playerHp, engine.botHp, engine.botSpeedMultiplier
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        glSurfaceView.onPause();
    }
}
