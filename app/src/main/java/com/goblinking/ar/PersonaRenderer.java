package com.goblinking.ar;

import android.graphics.Canvas;

/**
 * Common rendering contract for all AR personas (classic Goblin King + Smart Personas).
 */
public interface PersonaRenderer {
    void draw(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
              float cx, float cy, float size);

    default void drawScreenEffect(Canvas canvas, GameState state, RoomVisionAnalyzer.RoomContext room,
                                  int screenW, int screenH) {
    }
}
