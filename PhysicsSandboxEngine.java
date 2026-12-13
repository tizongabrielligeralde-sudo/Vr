package com.vr.bonelab;

import java.util.Random;

public class PhysicsSandboxEngine {
    public enum GameMode {
        FREE_SANDBOX,
        BOT_COMBAT
    }

    public GameMode currentMode = GameMode.FREE_SANDBOX;

    // Player head pose (yaw/pitch/roll in radians)
    public float headYaw = 0f, headPitch = 0f, headRoll = 0f;

    // Tracked target vs. simulated physics hand positions (spring-damper feel)
    public float[] leftTarget = {-0.35f, -0.25f, -0.65f};
    public float[] rightTarget = {0.35f, -0.25f, -0.65f};
    public float[] leftHandPos = {-0.35f, -0.25f, -0.65f};
    public float[] rightHandPos = {0.35f, -0.25f, -0.65f};
    private float[] leftVel = {0f, 0f, 0f};
    private float[] rightVel = {0f, 0f, 0f};

    // Enemy bot state
    public float[] botPos = {0f, 0f, -2.2f};
    public float[] botFistPos = {0.25f, 0.1f, -1.9f};
    public int playerHp = 100;
    public int botHp = 100;
    public boolean isSessionRunning = false;
    public float botSpeedMultiplier = 1.0f;

    private final Random rng = new Random();
    private float punchTimer = 0f;
    private float punchDuration = 0.6f;
    private boolean currentPunchFast = false;
    private int punchPhase = 0; // 0 = idle, 1 = windup, 2 = strike, 3 = recover

    public void setGameMode(GameMode mode) {
        currentMode = mode;
        punchPhase = 0;
        punchTimer = 0.5f;
        resetBotTransform();
    }

    public void startSession() {
        playerHp = 100;
        botHp = 100;
        isSessionRunning = true;
        punchPhase = 0;
        punchTimer = 0.5f;
        resetBotTransform();
    }

    private void resetBotTransform() {
        botPos[0] = 0f;
        botPos[1] = 0f;
        botPos[2] = -2.2f;
        botFistPos[0] = 0.25f;
        botFistPos[1] = 0.1f;
        botFistPos[2] = -1.9f;
    }

    public void update(float dt) {
        // 1. BONELAB-style spring physics for hands (always active in both modes)
        updateSpringHand(leftHandPos, leftVel, leftTarget, dt);
        updateSpringHand(rightHandPos, rightVel, rightTarget, dt);

        if (!isSessionRunning) return;

        // 2. Player punches always impart knockback; only deal HP damage in BOT_COMBAT
        checkPlayerStrike(leftHandPos, leftVel);
        checkPlayerStrike(rightHandPos, rightVel);

        // In FREE_SANDBOX mode, keep dummy passive as a physics punching bag
        if (currentMode == GameMode.FREE_SANDBOX) {
            // Gently spring dummy back toward its anchor spot after knockback
            botPos[2] += (-2.2f - botPos[2]) * Math.min(1f, dt * 3f);
            return;
        }

        // 3. BOT_COMBAT state machine with randomized FAST or SLOW punches
        if (playerHp <= 0 || botHp <= 0) return;

        punchTimer -= dt * botSpeedMultiplier;
        if (punchPhase == 0 && punchTimer <= 0f) {
            currentPunchFast = rng.nextBoolean();
            punchPhase = 1;
            punchDuration = currentPunchFast ? 0.22f : 0.78f;
            punchTimer = punchDuration;
        } else if (punchPhase == 1) {
            botFistPos[2] = -2.35f;
            if (punchTimer <= 0f) {
                punchPhase = 2;
                punchDuration = currentPunchFast ? 0.14f : 0.52f;
                punchTimer = punchDuration;
            }
        } else if (punchPhase == 2) {
            float t = 1f - Math.max(0f, punchTimer / punchDuration);
            botFistPos[0] = 0.15f * (1f - t);
            botFistPos[1] = 0.05f;
            botFistPos[2] = -2.35f + (1.85f * t);

            if (distance(botFistPos, leftHandPos) < 0.28f || distance(botFistPos, rightHandPos) < 0.28f) {
                punchPhase = 3;
                punchDuration = 0.45f;
                punchTimer = punchDuration;
            } else if (punchTimer <= 0f) {
                playerHp = Math.max(0, playerHp - (currentPunchFast ? 10 : 22));
                punchPhase = 3;
                punchDuration = currentPunchFast ? 0.25f : 0.55f;
                punchTimer = punchDuration;
            }
        } else if (punchPhase == 3) {
            botFistPos[2] = -1.9f;
            if (punchTimer <= 0f) {
                punchPhase = 0;
                punchTimer = 0.4f + rng.nextFloat() * 0.9f;
            }
        }
    }

    private void updateSpringHand(float[] pos, float[] vel, float[] target, float dt) {
        float stiffness = 140f;
        float damping = 18f;
        for (int i = 0; i < 3; i++) {
            float force = (target[i] - pos[i]) * stiffness - vel[i] * damping;
            vel[i] += force * dt;
            pos[i] += vel[i] * dt;
        }
    }

    private void checkPlayerStrike(float[] handPos, float[] handVel) {
        float speed = (float) Math.sqrt(handVel[0]*handVel[0] + handVel[1]*handVel[1] + handVel[2]*handVel[2]);
        if (speed > 2.4f && distance(handPos, botPos) < 0.65f) {
            botPos[2] -= 0.15f;
            if (currentMode == GameMode.BOT_COMBAT) {
                botHp = Math.max(0, botHp - Math.min(25, (int)(speed * 5f)));
            }
        }
    }

    private float distance(float[] a, float[] b) {
        float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return (float) Math.sqrt(dx*dx + dy*dy + dz*dz);
    }
}
