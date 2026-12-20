package com.goblinking.ar;

/**
 * Common 6DoF world-space interface for all ARCore 3D creatures (Spider-Stalker, Cyber Eye 3D).
 */
public interface ArEntity3D {
    String getDisplayName();
    void createOnGlThread();
    void spawnInFrontOfCamera(float camX, float camY, float camZ, float fwdX, float fwdZ, float detectedFloorY);
    void setRoomPlanes(float floorY, boolean hasTable, float tx, float ty, float tz, float tex, float tez);
    void triggerHideBehindTable(float camX, float camZ);
    boolean update(float dt, float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ,
                   boolean playerAimingAt, boolean playerReloading);
    boolean checkShotgunHit(float camX, float camY, float camZ, float fwdX, float fwdY, float fwdZ);
    boolean takeDamage(int dmg, float camX, float camZ);
    void draw(float[] viewMat, float[] projMat, float[] colorCorrection, ArCoreCameraShader camShader);

    boolean isSpawned();
    boolean hasTable();
    int getHp();
    int getMaxHp();
    int getKills();
    float getLungeScare();
    String getStatusText();
}
