package com.vr.bonelab;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class VRRenderer implements GLSurfaceView.Renderer {
    private final PhysicsSandboxEngine engine;

    private int surfaceWidth = 1280;
    private int surfaceHeight = 720;
    private long lastFrameMs = 0L;

    // Interpupillary distance (eye spacing) for stereoscopic VR lenses
    public float ipd = 0.064f;

    // OpenGL shader & buffers
    private int programId;
    private int positionHandle;
    private int colorHandle;
    private int mvpMatrixHandle;

    private FloatBuffer cubeVertexBuffer;
    private FloatBuffer gridVertexBuffer;
    private int gridVertexCount;

    // Matrices
    private final float[] viewMatrix = new float[16];
    private final float[] eyeProjMatrix = new float[16];
    private final float[] vpMatrix = new float[16];
    private final float[] modelMatrix = new float[16];
    private final float[] mvpMatrix = new float[16];
    private final float[] headRotMatrix = new float[16];
    private final float[] tempRotMatrix = new float[16];

    private static final String VERTEX_SHADER =
            "uniform mat4 uMVPMatrix;\n" +
            "attribute vec4 vPosition;\n" +
            "void main() {\n" +
            "  gl_Position = uMVPMatrix * vPosition;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform vec4 vColor;\n" +
            "void main() {\n" +
            "  gl_FragColor = vColor;\n" +
            "}\n";

    // Unit cube (-0.5 to +0.5) drawn with triangle strips/fans per face
    private static final float[] CUBE_COORDS = {
            // Front (+Z)
            -0.5f, -0.5f,  0.5f,   0.5f, -0.5f,  0.5f,  -0.5f,  0.5f,  0.5f,   0.5f,  0.5f,  0.5f,
            // Back (-Z)
             0.5f, -0.5f, -0.5f,  -0.5f, -0.5f, -0.5f,   0.5f,  0.5f, -0.5f,  -0.5f,  0.5f, -0.5f,
            // Top (+Y)
            -0.5f,  0.5f,  0.5f,   0.5f,  0.5f,  0.5f,  -0.5f,  0.5f, -0.5f,   0.5f,  0.5f, -0.5f,
            // Bottom (-Y)
            -0.5f, -0.5f, -0.5f,   0.5f, -0.5f, -0.5f,  -0.5f, -0.5f,  0.5f,   0.5f, -0.5f,  0.5f,
            // Right (+X)
             0.5f, -0.5f,  0.5f,   0.5f, -0.5f, -0.5f,   0.5f,  0.5f,  0.5f,   0.5f,  0.5f, -0.5f,
            // Left (-X)
            -0.5f, -0.5f, -0.5f,  -0.5f, -0.5f,  0.5f,  -0.5f,  0.5f, -0.5f,  -0.5f,  0.5f,  0.5f
    };

    public VRRenderer(PhysicsSandboxEngine engine) {
        this.engine = engine;
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.06f, 0.08f, 0.11f, 1.0f);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        cubeVertexBuffer = createFloatBuffer(CUBE_COORDS);
        buildTestChamberGrid(-1.1f, 8.0f, 1.0f);

        int vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);

        programId = GLES20.glCreateProgram();
        GLES20.glAttachShader(programId, vertexShader);
        GLES20.glAttachShader(programId, fragmentShader);
        GLES20.glLinkProgram(programId);

        positionHandle = GLES20.glGetAttribLocation(programId, "vPosition");
        colorHandle = GLES20.glGetUniformLocation(programId, "vColor");
        mvpMatrixHandle = GLES20.glGetUniformLocation(programId, "uMVPMatrix");

        lastFrameMs = SystemClock.uptimeMillis();
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        surfaceWidth = Math.max(1, width);
        surfaceHeight = Math.max(1, height);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000f));
        lastFrameMs = now;

        engine.update(dt);

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glUseProgram(programId);

        // Build head orientation matrix from gyroscope yaw/pitch/roll
        Matrix.setIdentityM(headRotMatrix, 0);
        Matrix.rotateM(headRotMatrix, 0, (float) Math.toDegrees(engine.headYaw), 0f, 1f, 0f);
        Matrix.rotateM(tempRotMatrix, 0, (float) Math.toDegrees(engine.headPitch), 1f, 0f, 0f);
        float[] combinedHead = new float[16];
        Matrix.multiplyMM(combinedHead, 0, headRotMatrix, 0, tempRotMatrix, 0);

        int halfWidth = surfaceWidth / 2;
        float eyeAspect = (float) halfWidth / (float) surfaceHeight;

        Matrix.perspectiveM(eyeProjMatrix, 0, 75f, eyeAspect, 0.05f, 50f);

        // Left Eye (-0.5 * IPD)
        GLES20.glViewport(0, 0, halfWidth, surfaceHeight);
        renderEye(-ipd * 0.5f, combinedHead);

        // Right Eye (+0.5 * IPD)
        GLES20.glViewport(halfWidth, 0, surfaceWidth - halfWidth, surfaceHeight);
        renderEye(ipd * 0.5f, combinedHead);
    }

    private void renderEye(float eyeOffsetX, float[] headRot) {
        // Forward & up vectors rotated by head orientation
        float[] forwardIn = {0f, 0f, -1f, 0f};
        float[] upIn = {0f, 1f, 0f, 0f};
        float[] eyeOffsetIn = {eyeOffsetX, 0f, 0f, 0f};

        float[] forwardOut = new float[4];
        float[] upOut = new float[4];
        float[] eyeOffsetOut = new float[4];

        Matrix.multiplyMV(forwardOut, 0, headRot, 0, forwardIn, 0);
        Matrix.multiplyMV(upOut, 0, headRot, 0, upIn, 0);
        Matrix.multiplyMV(eyeOffsetOut, 0, headRot, 0, eyeOffsetIn, 0);

        float eyeX = eyeOffsetOut[0];
        float eyeY = eyeOffsetOut[1];
        float eyeZ = eyeOffsetOut[2];

        Matrix.setLookAtM(
                viewMatrix, 0,
                eyeX, eyeY, eyeZ,
                eyeX + forwardOut[0], eyeY + forwardOut[1], eyeZ + forwardOut[2],
                upOut[0], upOut[1], upOut[2]
        );

        Matrix.multiplyMM(vpMatrix, 0, eyeProjMatrix, 0, viewMatrix, 0);

        // 1. BONELAB-style test chamber grid floor
        drawGrid(new float[]{0.18f, 0.32f, 0.45f, 1.0f});

        // 2. Arena boundary pillars & physics block prop
        drawBox(-2.2f, -0.35f, -3.2f, 0.25f, 1.5f, 0.25f, new float[]{0.35f, 0.42f, 0.52f, 1.0f});
        drawBox( 2.2f, -0.35f, -3.2f, 0.25f, 1.5f, 0.25f, new float[]{0.35f, 0.42f, 0.52f, 1.0f});
        drawBox( 1.2f, -0.80f, -1.8f, 0.55f, 0.55f, 0.55f, new float[]{0.85f, 0.48f, 0.14f, 1.0f});

        // 3. Enemy combat dummy/bot torso & punching fist
        drawBox(
                engine.botPos[0], engine.botPos[1], engine.botPos[2],
                0.55f, 0.95f, 0.35f,
                new float[]{0.78f, 0.18f, 0.22f, 1.0f}
        );
        drawBox(
                engine.botFistPos[0], engine.botFistPos[1], engine.botFistPos[2],
                0.24f, 0.24f, 0.24f,
                new float[]{0.98f, 0.32f, 0.20f, 1.0f}
        );

        // 4. Left & Right physics hands
        drawBox(
                engine.leftHandPos[0], engine.leftHandPos[1], engine.leftHandPos[2],
                0.16f, 0.16f, 0.22f,
                new float[]{0.15f, 0.82f, 0.78f, 1.0f}
        );
        drawBox(
                engine.rightHandPos[0], engine.rightHandPos[1], engine.rightHandPos[2],
                0.16f, 0.16f, 0.22f,
                new float[]{0.15f, 0.82f, 0.78f, 1.0f}
        );
    }

    private void drawBox(float x, float y, float z, float sx, float sy, float sz, float[] color) {
        Matrix.setIdentityM(modelMatrix, 0);
        Matrix.translateM(modelMatrix, 0, x, y, z);
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz);
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0);

        GLES20.glUniformMatrix4fv(mvpMatrixHandle, 1, false, mvpMatrix, 0);
        GLES20.glUniform4fv(colorHandle, 1, color, 0);

        GLES20.glEnableVertexAttribArray(positionHandle);
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, cubeVertexBuffer);

        // Draw each of the 6 quad faces as a 4-vertex triangle strip
        for (int face = 0; face < 6; face++) {
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, face * 4, 4);
        }

        GLES20.glDisableVertexAttribArray(positionHandle);
    }

    private void drawGrid(float[] color) {
        Matrix.setIdentityM(modelMatrix, 0);
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0);

        GLES20.glUniformMatrix4fv(mvpMatrixHandle, 1, false, mvpMatrix, 0);
        GLES20.glUniform4fv(colorHandle, 1, color, 0);

        GLES20.glEnableVertexAttribArray(positionHandle);
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 0, gridVertexBuffer);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount);
        GLES20.glDisableVertexAttribArray(positionHandle);
    }

    private void buildTestChamberGrid(float floorY, float halfSize, float step) {
        int linesPerAxis = (int) ((halfSize * 2f) / step) + 1;
        // 2 axes * linesPerAxis * 2 endpoints * 3 floats
        float[] verts = new float[linesPerAxis * 2 * 2 * 3];
        int idx = 0;

        for (int i = 0; i < linesPerAxis; i++) {
            float pos = -halfSize + i * step;

            // Line along Z
            verts[idx++] = pos;
            verts[idx++] = floorY;
            verts[idx++] = -halfSize;
            verts[idx++] = pos;
            verts[idx++] = floorY;
            verts[idx++] = halfSize;

            // Line along X
            verts[idx++] = -halfSize;
            verts[idx++] = floorY;
            verts[idx++] = pos;
            verts[idx++] = halfSize;
            verts[idx++] = floorY;
            verts[idx++] = pos;
        }

        gridVertexCount = verts.length / 3;
        gridVertexBuffer = createFloatBuffer(verts);
    }

    private FloatBuffer createFloatBuffer(float[] data) {
        ByteBuffer bb = ByteBuffer.allocateDirect(data.length * 4);
        bb.order(ByteOrder.nativeOrder());
        FloatBuffer fb = bb.asFloatBuffer();
        fb.put(data);
        fb.position(0);
        return fb;
    }

    private int compileShader(int type, String code) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, code);
        GLES20.glCompileShader(shader);
        return shader;
    }
}
