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
import android.widget.Switch;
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
        statusLabel.setText("Free Sandbox | Dummy passive");
        statusLabel.setTextColor(Color.WHITE);
        statusLabel.setTextSize(13f);
        menuPanel.addView(statusLabel);

        // Mode Switch: Free Sandbox vs. Bot Combat
        Switch modeSwitch = new Switch(this);
        mode
 
