package com.goblinking.ar;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight procedural comedy sound synthesizer using AudioTrack (zero external assets).
 */
public class SoundEngine {
    private static final int SAMPLE_RATE = 22050;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Random rng = new Random();
    private volatile boolean enabled = true;

    private final short[] cakeSplatPcm;
    private final short[] slipperSlapPcm;
    private final short[] tomatoSquishPcm;
    private final short[] confettiBoomPcm;
    private final short[] chickenSquawkPcm;
    private final short[] waveWinPcm;
    private final short[] throwWhooshPcm;
    private final short[] ghostWhisperPcm;
    private final short[] pantherGrowlPcm;
    private final short[] radarPingPcm;
    private final short[] spiderSkitterPcm;

    public SoundEngine() {
        cakeSplatPcm = buildCakeSplat();
        slipperSlapPcm = buildSlipperSlap();
        tomatoSquishPcm = buildTomatoSquish();
        confettiBoomPcm = buildConfettiBoom();
        chickenSquawkPcm = buildChickenSquawk();
        waveWinPcm = buildWaveWin();
        throwWhooshPcm = buildWhoosh();
        ghostWhisperPcm = buildGhostWhisper();
        pantherGrowlPcm = buildPantherGrowl();
        radarPingPcm = buildRadarPing();
        spiderSkitterPcm = buildSpiderSkitter();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void playThrow() {
        play(throwWhooshPcm);
    }

    public void playHit(GameState.Weapon weapon) {
        switch (weapon) {
            case CAKE:
                play(cakeSplatPcm);
                break;
            case SLIPPER:
                play(slipperSlapPcm);
                break;
            case TOMATO:
                play(tomatoSquishPcm);
                break;
            case CONFETTI:
                play(confettiBoomPcm);
                break;
        }
        if (rng.nextFloat() < 0.55f) {
            play(chickenSquawkPcm);
        }
    }

    public void playWaveWin() {
        play(waveWinPcm);
    }

    public void playGhostWhisper() {
        play(ghostWhisperPcm);
    }

    public void playPantherGrowl() {
        play(pantherGrowlPcm);
    }

    public void playRadarPing() {
        play(radarPingPcm);
    }

    public void playSpiderSkitter() {
        play(spiderSkitterPcm);
    }

    public void release() {
        executor.shutdownNow();
    }

    private void play(final short[] pcm) {
        if (!enabled || pcm == null || pcm.length == 0) return;
        executor.execute(() -> {
            try {
                AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                    .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                    .setBufferSizeInBytes(pcm.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
                track.write(pcm, 0, pcm.length);
                track.play();
                int ms = Math.max(80, (pcm.length * 1000) / SAMPLE_RATE + 40);
                Thread.sleep(ms);
                track.stop();
                track.release();
            } catch (Throwable ignored) {
                // Keep gameplay uninterrupted if audio device is busy
            }
        });
    }

    private short[] buildWhoosh() {
        int n = SAMPLE_RATE / 9;
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.sin(t * Math.PI) * 0.25f;
            float freq = 260f + 420f * t;
            float sample = (float) Math.sin(2.0 * Math.PI * freq * i / SAMPLE_RATE) * 0.5f
                + (rng.nextFloat() * 2f - 1f) * 0.35f;
            out[i] = clamp(sample * env);
        }
        return out;
    }

    private short[] buildCakeSplat() {
        int n = (int) (SAMPLE_RATE * 0.24f);
        short[] out = new short[n];
        float lp = 0f;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.exp(-t * 8.0f);
            float noise = rng.nextFloat() * 2f - 1f;
            lp = lp * 0.78f + noise * 0.22f;
            float thud = (float) Math.sin(2.0 * Math.PI * (140f - 85f * t) * i / SAMPLE_RATE);
            out[i] = clamp((lp * 0.9f + thud * 0.55f) * env * 0.65f);
        }
        return out;
    }

    private short[] buildSlipperSlap() {
        int n = (int) (SAMPLE_RATE * 0.22f);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float snap = t < 0.18f ? (rng.nextFloat() * 2f - 1f) * (1f - t / 0.18f) : 0f;
            float boingFreq = 260f + 190f * (float) Math.sin(t * 28f) * (1f - t);
            float boing = (float) Math.sin(2.0 * Math.PI * boingFreq * i / SAMPLE_RATE) * (float) Math.exp(-t * 9f);
            out[i] = clamp((snap * 0.85f + boing * 0.45f) * 0.7f);
        }
        return out;
    }

    private short[] buildTomatoSquish() {
        int n = (int) (SAMPLE_RATE * 0.20f);
        short[] out = new short[n];
        float lp = 0f;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.exp(-t * 10f);
            float noise = rng.nextFloat() * 2f - 1f;
            lp = lp * 0.65f + noise * 0.35f;
            float pop = (float) Math.sin(2.0 * Math.PI * (320f * (1f - t * 0.7f)) * i / SAMPLE_RATE);
            out[i] = clamp((lp * 0.75f + pop * 0.45f) * env * 0.6f);
        }
        return out;
    }

    private short[] buildConfettiBoom() {
        int n = (int) (SAMPLE_RATE * 0.36f);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float popEnv = (float) Math.exp(-t * 14f);
            float noise = (rng.nextFloat() * 2f - 1f) * popEnv * 0.75f;
            float sparkle = (float) Math.sin(2.0 * Math.PI * (520f + 900f * t) * i / SAMPLE_RATE)
                * (float) Math.exp(-t * 4.5f) * 0.28f;
            out[i] = clamp((noise + sparkle) * 0.72f);
        }
        return out;
    }

    private short[] buildChickenSquawk() {
        int n = (int) (SAMPLE_RATE * 0.16f);
        short[] out = new short[n];
        float phase = 0f;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float freq = 720f + 260f * (float) Math.sin(t * 18f) - 180f * t;
            phase += (float) (2.0 * Math.PI * freq / SAMPLE_RATE);
            float env = (float) Math.sin(Math.min(1f, t * 4f) * Math.PI * 0.5f) * (1f - t);
            float sq = (float) Math.sin(phase) + 0.3f * (float) Math.sin(phase * 2.0);
            out[i] = clamp(sq * env * 0.24f);
        }
        return out;
    }

    private short[] buildWaveWin() {
        float[] notes = { 523.25f, 659.25f, 783.99f, 1046.50f };
        int noteLen = (int) (SAMPLE_RATE * 0.13f);
        short[] out = new short[noteLen * notes.length];
        for (int idx = 0; idx < notes.length; idx++) {
            float freq = notes[idx];
            for (int i = 0; i < noteLen; i++) {
                float t = (float) i / noteLen;
                float env = (1f - t * 0.6f) * (float) Math.min(1f, t * 12f);
                float s = (float) Math.sin(2.0 * Math.PI * freq * i / SAMPLE_RATE) * 0.6f
                    + (float) Math.sin(4.0 * Math.PI * freq * i / SAMPLE_RATE) * 0.2f;
                out[idx * noteLen + i] = clamp(s * env * 0.45f);
            }
        }
        return out;
    }

    private short[] buildGhostWhisper() {
        int n = (int) (SAMPLE_RATE * 0.55f);
        short[] out = new short[n];
        float lp = 0f;
        float ph1 = 0f;
        float ph2 = 0f;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.sin(t * Math.PI) * 0.42f;
            float f1 = 290f - 85f * t + 18f * (float) Math.sin(t * 14f);
            float f2 = f1 * 1.498f;
            ph1 += (float) (2.0 * Math.PI * f1 / SAMPLE_RATE);
            ph2 += (float) (2.0 * Math.PI * f2 / SAMPLE_RATE);
            float breath = rng.nextFloat() * 2f - 1f;
            lp = lp * 0.88f + breath * 0.12f;
            float s = ((float) Math.sin(ph1) * 0.45f + (float) Math.sin(ph2) * 0.25f + lp * 0.55f);
            out[i] = clamp(s * env);
        }
        return out;
    }

    private short[] buildPantherGrowl() {
        int n = (int) (SAMPLE_RATE * 0.48f);
        short[] out = new short[n];
        float ph = 0f;
        float lp = 0f;
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.sin(Math.min(1f, t * 4f) * Math.PI * 0.5f) * (1f - t * 0.7f);
            float freq = 92f - 28f * t + 14f * (float) Math.sin(t * 52f);
            ph += (float) (2.0 * Math.PI * freq / SAMPLE_RATE);
            float rasp = rng.nextFloat() * 2f - 1f;
            lp = lp * 0.72f + rasp * 0.28f;
            float growl = (float) Math.sin(ph) * 0.55f + (float) Math.sin(ph * 2.0) * 0.28f + lp * 0.45f;
            out[i] = clamp(growl * env * 0.65f);
        }
        return out;
    }

    private short[] buildRadarPing() {
        int n = (int) (SAMPLE_RATE * 0.28f);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            float env = (float) Math.exp(-t * 8.5f) * 0.48f;
            float s = (float) Math.sin(2.0 * Math.PI * 1380f * i / SAMPLE_RATE) * 0.7f
                + (float) Math.sin(2.0 * Math.PI * 2070f * i / SAMPLE_RATE) * 0.3f;
            out[i] = clamp(s * env);
        }
        return out;
    }

    private short[] buildSpiderSkitter() {
        int n = (int) (SAMPLE_RATE * 0.34f);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = (float) i / n;
            // Rapid creepy chitinous clicks (6 pulses)
            float pulse = (float) Math.pow(Math.max(0f, Math.sin(t * Math.PI * 12f)), 8.0);
            float click = (rng.nextFloat() * 2f - 1f) * 0.6f
                + (float) Math.sin(2.0 * Math.PI * (2400f + 900f * t) * i / SAMPLE_RATE) * 0.4f;
            out[i] = clamp(click * pulse * (1f - t * 0.4f) * 0.52f);
        }
        return out;
    }

    private short clamp(float v) {
        if (v > 1f) v = 1f;
        if (v < -1f) v = -1f;
        return (short) (v * 32767f);
    }
}
