package com.goblinking.ar;

import android.graphics.Canvas;

/**
 * Common rendering contract for all AR personas (classic Goblin King + Smart Personas).
 */
public interface PersonaRenderer {
    /**
     * Draw the persona at projected screen position (cx, cy) with base scale size.
     */
    void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
              float cx, float cy, float size);

    /**
     * Optional fullscreen atmospheric overlay (e.g. cold frost vignette, scanner HUD, claw marks).
     */
    default void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                  int screenW, int screenH) {
    }
}
