package com.goblinking.ar;

/**
 * Common 6DoF world-space interface for all ARCore 3D creatures (Spider 3D, Cyber Eye 3D).
 * NOTE: Whenever creature AI/behavior changes in any implementation, update ArDemoDirector.java too!
 */
public interface ArEntity3D {
    String getDisplayName();
    void createOnGlThread();
    void spawnInFrontOfCamera(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY);
    void resetForNewGame(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY);
    void setRoomPlanes(float floorY, boolean hasTable, float tx, float ty, float tz, float tex, float tez);
    void setDifficulty(GameState.Difficulty difficulty);
    void triggerHideBehindTable(float camX, float camZ);
    void triggerAttack();
    boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                   boolean playerAimingAt, boolean playerReloading);
    boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ);
    boolean takeDamage(int dmg, float camX, float camZ);
    void draw(ArPbrShader shader, float[] viewMat, float[] projMat, float[] colorCorrection,
              ArCoreCameraShader camShader, boolean depthEnabled, boolean highQuality);

    boolean isSpawned();
    boolean hasTable();
    float getX();
    float getY();
    float getZ();
    int getHp();
    int getMaxHp();
    int getKills();
    float getLungeScare();
    String getStatusText();
}
