package com.goblinking.ar;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Holds all simulation state for the Goblin King AR game.
 */
public class GameState {

    public enum Persona {
        GOBLIN("Гоблін-Цар", "Класика • мультяшний цар", 0xFF7CD847),
        PHANTOM("Тінь Кімнати", "Світло камери • привид і холодний туман", 0xFF80DEEA),
        PANTHER("Чорна Пантера", "Меблі й тінь • хижак на краю кімнати", 0xFFFFCA28),
        DRONE("Кібер-Око 3D", "3D-проекція • лазерний сканер і тривога", 0xFF00E5FF),
        SPIDER("Павук-Мисливець", "8 живих лап (IK) • спуск на павутині", 0xFFFF5252);

        public final String title;
        public final String subtitle;
        public final int accentColor;

        Persona(String title, String subtitle, int accentColor) {
            this.title = title;
            this.subtitle = subtitle;
            this.accentColor = accentColor;
        }
    }

    public enum Phase {
        TITLE,
        PLAYING,
        WAVE_CLEAR
    }

    public enum Difficulty {
        EASY("Легкий", 0.60f, 0.38f, 2.10f, 1.55f, 0.04f, 0.85f, 0xFF66EE57),
        MEDIUM("Середній", 1.00f, 1.00f, 1.00f, 1.00f, 0.30f, 1.00f, 0xFFFFCA28),
        HARD("Складний", 1.35f, 1.48f, 0.68f, 0.78f, 0.52f, 1.35f, 0xFFFF5252);

        public final String label;
        public final float hpMult;
        public final float speedMult;
        public final float moveIntervalMult;
        public final float hitRadiusMult;
        public final float rearChance;
        public final float scoreMult;
        public final int accentColor;

        Difficulty(String label, float hpMult, float speedMult, float moveIntervalMult,
                   float hitRadiusMult, float rearChance, float scoreMult, int accentColor) {
            this.label = label;
            this.hpMult = hpMult;
            this.speedMult = speedMult;
            this.moveIntervalMult = moveIntervalMult;
            this.hitRadiusMult = hitRadiusMult;
            this.rearChance = rearChance;
            this.scoreMult = scoreMult;
            this.accentColor = accentColor;
        }
    }

    public enum Weapon {
        CAKE("Торт", 22, 0.42f, 0.14f, 0xFFFF85C0),
        SLIPPER("Капець", 18, 0.28f, 0.13f, 0xFF42A5F5),
        TOMATO("Помідор", 16, 0.24f, 0.12f, 0xFFEF5350),
        CONFETTI("Гармата", 30, 0.85f, 0.24f, 0xFFFFCA28);

        public final String label;
        public final int damage;
        public final float cooldownSec;
        public final float hitRadiusRatio;
        public final int accentColor;

        Weapon(String label, int damage, float cooldownSec, float hitRadiusRatio, int accentColor) {
            this.label = label;
            this.damage = damage;
            this.cooldownSec = cooldownSec;
            this.hitRadiusRatio = hitRadiusRatio;
            this.accentColor = accentColor;
        }
    }

    public static class Projectile {
        public Weapon weapon;
        public float startX, startY;
        public float targetX, targetY;
        public float t;         // 0..1 progress
        public float duration;  // seconds
        public float spin;
        public float targetYaw;
        public float targetPitch;
    }

    public static class Particle {
        public float x, y;
        public float vx, vy;
        public float size;
        public float life, maxLife;
        public int color;
        public float angle, vAngle;
        public int shape; // 0=circle, 1=confetti rect, 2=feather, 3=star, 4=splat drop
        public float gravity;
    }

    public static class FloatingText {
        public String text;
        public float x, y;
        public float vy;
        public float life, maxLife;
        public int color;
        public float scale;
    }

    public static class SplatDecal {
        public float localX, localY; // offset relative to goblin face center (normalized -1..1)
        public float radius;
        public int color;
        public int type; // 0=cake frosting, 1=tomato juice
    }

    public final Random rng = new Random();

    public Phase phase = Phase.TITLE;
    public Persona persona = Persona.GOBLIN;
    public Difficulty difficulty = Difficulty.MEDIUM;
    public Weapon selectedWeapon = Weapon.CAKE;
    public boolean soundEnabled = true;

    public int score = 0;
    public int bestScore = 0;
    public int wave = 1;
    public int combo = 0;
    public float comboTimer = 0f;

    public int goblinMaxHp = 100;
    public int goblinHp = 100;

    // 360-degree room orientation (relative to player's calibrated center)
    public float playerYaw = 0f;   // degrees -180..180
    public float playerPitch = 0f; // degrees -80..80

    // Goblin position in room spherical coords (degrees)
    public float goblinYaw = 0f;
    public float goblinPitch = 0f;
    public float goblinTargetYaw = 0f;
    public float goblinTargetPitch = 0f;
    public float goblinMoveTimer = 0f;
    public float goblinDistance = 1.0f; // 0.72 (close) .. 1.35 (far)
    public float goblinTargetDist = 1.0f;
    public float goblinPeeking = 1.0f;

    // Animation & reaction timers
    public float time = 0f;
    public float weaponCooldown = 0f;
    public float weaponCooldownMax = 0.42f;
    public float hitFlashTimer = 0f;
    public float hurtExprTimer = 0f;
    public float tauntExprTimer = 0f;
    public float chickenJump = 0f;
    public float chickenVel = 0f;
    public float screenShake = 0f;
    public float waveClearTimer = 0f;
    public float goblinDefeatSpin = 0f;
    public float goblinDefeatFall = 0f;
    public float goblinKnockX = 0f;
    public float goblinKnockY = 0f;

    // Smart Persona presence timers & state
    public float lungeTimer = 0f;
    public float lungeCooldown = 3.5f;
    public float alertLevel = 0f;
    public float silkDropProgress = 1f;
    public float prevPlayerYaw = 0f;

    // Last projected screen position of the goblin
    public float goblinScreenX = 0f;
    public float goblinScreenY = 0f;
    public float goblinScreenRadius = 120f;
    public boolean goblinOnScreen = true;

    // Speech bubble
    public String speechText = "";
    public float speechTimer = 0f;

    // Accumulated funny splats on the Goblin King
    public final List<SplatDecal> goblinSplats = new ArrayList<>();
    public final List<Projectile> projectiles = new ArrayList<>();
    public final List<Particle> particles = new ArrayList<>();
    public final List<FloatingText> floatingTexts = new ArrayList<>();

    public static final String[] TAUNTS = {
        "Хи-хи! Не зловиш!",
        "Я цар! Бе-бе-бе!",
        "Ко-ко-ко! Промазав!",
        "Ой, не сюди!",
        "Хто тут головний? Я!",
        "Спробуй дотягнутись!",
        "Моя курка сміється!",
        "Тортик хочеш? А я ні!"
    };

    public static final String[] HIT_CAKE_LINES = {
        "ОЙ, СМАЧНО!",
        "КРЕМ У ОЧІ!",
        "МММ... ВАФЛІ!",
        "Я НЕ ДЕСЕРТ!"
    };

    public static final String[] HIT_SLIPPER_LINES = {
        "АЙ! НЕ КАПЦЕМ!",
        "ОЙ, БОЛЯЧЕ!",
        "ЦЕ НЕ ПО-ЦАРСЬКИ!",
        "КУРКО, РЯТУЙ!"
    };

    public static final String[] HIT_TOMATO_LINES = {
        "ПФФ! ПОМІДОР!",
        "Я НЕ САЛАТ!",
        "ХТО КИНУВ?!",
        "ЧЕРВОНИЙ ЦАР!"
    };

    public static final String[] HIT_CONFETTI_LINES = {
        "ОЙ, СВЯТО!",
        "ЗАБАГАТО КОНФЕТТІ!",
        "КО-КО-БУМ!",
        "ГОЛОВА КРУТИТЬСЯ!"
    };

    public static float normalizeAngle(float deg) {
        while (deg > 180f) deg -= 360f;
        while (deg < -180f) deg += 360f;
        return deg;
    }

    public static float lerpAngle(float a, float b, float t) {
        float diff = normalizeAngle(b - a);
        return normalizeAngle(a + diff * t);
    }

    public void startNewGame() {
        score = 0;
        wave = 1;
        combo = 0;
        comboTimer = 0f;
        startWave(1, true);
    }

    public void returnToTitle() {
        phase = Phase.TITLE;
        projectiles.clear();
        particles.clear();
        floatingTexts.clear();
        goblinSplats.clear();
        combo = 0;
        comboTimer = 0f;
        hurtExprTimer = 0f;
        hitFlashTimer = 0f;
        screenShake = 0f;
        goblinDefeatSpin = 0f;
        goblinDefeatFall = 0f;
        say("Привіт! Зіграємо?", 2.0f);
    }

    public void startWave(int waveNum, boolean centerInFront) {
        this.wave = waveNum;
        this.phase = Phase.PLAYING;
        this.goblinMaxHp = Math.round((90 + (waveNum - 1) * 35) * difficulty.hpMult);
        this.goblinHp = this.goblinMaxHp;
        this.goblinSplats.clear();
        this.projectiles.clear();
        this.goblinDefeatSpin = 0f;
        this.goblinDefeatFall = 0f;
        this.hurtExprTimer = 0f;
        this.hitFlashTimer = 0f;
        this.goblinKnockX = 0f;
        this.goblinKnockY = 0f;
        this.chickenJump = 0f;
        this.chickenVel = 0f;
        this.weaponCooldown = 0f;

        if (centerInFront) {
            this.goblinYaw = playerYaw;
            this.goblinPitch = Math.max(-18f, Math.min(18f, playerPitch));
        } else {
            this.goblinYaw = normalizeAngle(playerYaw + (rng.nextBoolean() ? 1 : -1) * (20f + rng.nextFloat() * 35f));
            this.goblinPitch = (rng.nextFloat() - 0.5f) * 20f;
        }
        this.goblinTargetYaw = this.goblinYaw;
        this.goblinTargetPitch = this.goblinPitch;
        this.goblinDistance = (difficulty == Difficulty.EASY) ? 0.82f : 1.0f;
        this.goblinTargetDist = this.goblinDistance;
        this.goblinMoveTimer = (difficulty == Difficulty.EASY) ? 2.6f : 1.4f;
        say(waveNum == 1 ? "Хи-хи! Почнемо!" : "Хвиля " + waveNum + "! Я ще тут!", 2.2f);
    }

    public void pickNextGoblinSpot() {
        boolean isEasy = (difficulty == Difficulty.EASY);
        float spread = Math.min(155f, (52f + (wave - 1) * 24f) * (isEasy ? 0.45f : 1f));
        // Chance to dart behind or far to the side so 360 AR radar shines!
        float delta;
        float rearProb = isEasy ? difficulty.rearChance : Math.min(0.65f, difficulty.rearChance + wave * 0.04f);
        if (rng.nextFloat() < rearProb) {
            delta = (rng.nextBoolean() ? 1f : -1f) * (58f + rng.nextFloat() * 95f);
        } else {
            delta = (rng.nextFloat() * 2f - 1f) * spread;
        }
        goblinTargetYaw = normalizeAngle(goblinYaw + delta);
        goblinTargetPitch = (rng.nextFloat() * 2f - 1f) * (isEasy ? 8f : 22f);
        goblinTargetDist = isEasy
            ? (0.72f + rng.nextFloat() * 0.18f)
            : (0.78f + rng.nextFloat() * (difficulty == Difficulty.HARD ? 0.52f : 0.36f));
        float speedFactor = Math.max(0.50f, 1.0f - (wave - 1) * 0.08f);
        goblinMoveTimer = (1.5f + rng.nextFloat() * 1.4f) * speedFactor * difficulty.moveIntervalMult;

        if (rng.nextFloat() < 0.55f && speechTimer <= 0f) {
            say(TAUNTS[rng.nextInt(TAUNTS.length)], 1.8f);
            tauntExprTimer = 1.1f;
        }
    }

    public void say(String text, float duration) {
        this.speechText = text;
        this.speechTimer = duration;
    }

    public void addSplat(Weapon weapon) {
        if (goblinSplats.size() >= 18) {
            goblinSplats.remove(0);
        }
        SplatDecal s = new SplatDecal();
        s.localX = (rng.nextFloat() * 2f - 1f) * 0.62f;
        s.localY = -0.35f + rng.nextFloat() * 0.9f;
        if (weapon == Weapon.CAKE) {
            s.type = 0;
            s.radius = 0.16f + rng.nextFloat() * 0.12f;
            s.color = rng.nextFloat() < 0.75f ? 0xFFFFF8F2 : 0xFFFFA6D2;
            goblinSplats.add(s);
        } else if (weapon == Weapon.TOMATO) {
            s.type = 1;
            s.radius = 0.14f + rng.nextFloat() * 0.10f;
            s.color = rng.nextFloat() < 0.8f ? 0xFFE53935 : 0xFFFF5252;
            goblinSplats.add(s);
        }
    }
}
