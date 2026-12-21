---
name: screen-preview
description: >-
  Fast visual screen & feature preview generator for this Android AR app.
  Use when the user asks to preview how a UI screen, HUD change, or new 3D creature/feature
  will look BEFORE modifying app code or building an APK.
---

# Screen Preview Skill (`screen-preview`)

Generates realistic visual previews of how the app looks on a Galaxy S20 FE (`9:20` portrait, `1080×2400` supersampled to `540×1200`) directly in chat — **before** modifying app code or building an APK.

## Modes & Speed Targets

1. **UI / HUD Preview Mode — Hybrid Variant A (`~0.7 sec`, target `< 30 sec`):**
   - Uses `scripts/render_ui_preview.py` (Python 3 + Pillow) to composite exact 1-to-1 `ArDemoOverlayView.java` Android Canvas UI (2× supersampled) over the cached photorealistic room camera backdrop (`assets/room_backdrop.jpg`).
   - Best for UI layout changes, buttons, colors, text, start menu, and HUD overlays.
   - Never draws fake ARCore plane dots (the real app does not render them).
2. **Exact 3D Creature Preview Mode — PBR Parity (`~1.2 sec`, target `< 3 min`):**
   - Uses `scripts/render_3d_preview.py` (Python 3 + NumPy + Pillow) to render the **exact** 3D ellipsoid/mesh geometry (`ArMonster3D.java`, `ArDrone3D.java`, or proposed new creature geometry) with the **exact** `ArPbrShader.java` lighting equations (diffuse, specular, Fresnel rim, warm room color correction, procedural chitin/metal-hex textures, layered contact shadows) over `assets/room_backdrop.jpg`.
   - Outputs both a full-screen `9:20` AR room view and a `600×600` close-up inspection shot so geometry and material flaws are immediately visible before building an APK.
3. **Optional AI Concept Mode (`~20–30 sec`, target `< 2 min`):**
   - Use `image-generator` subagent **only** when the user wants a high-level artistic concept before designing 3D geometry (never claim an AI image is an exact OpenGL ES render).

## Workflow

1. **Zero Git Pollution Rule:**
   - Never leave temporary preview scripts or output PNGs tracked in Git.
   - Put all temporary scripts and output PNGs in `ai-sandbox/` (gitignored).
   - If a preview ever requires temporarily modifying project Java/XML code, **always** revert (`git checkout -- <files>`) immediately after capturing the preview.
2. **Render UI Preview (Variant A):**
   ```powershell
   python .agents/skills/screen-preview/scripts/render_ui_preview.py --screen 3d_start --entity spider --diff easy --out ai-sandbox/preview_ui.png
   ```
3. **Render Exact 3D Creature Preview:**
   ```powershell
   python .agents/skills/screen-preview/scripts/render_3d_preview.py --out ai-sandbox/preview_3d.png --closeup-out ai-sandbox/preview_3d_closeup.png
   ```
4. **Display in Chat:**
   - Copy generated PNG(s) from `ai-sandbox/` into the conversation artifact directory (`<appDataDir>\brain\<conversation-id>\`).
   - Embed them in a user-facing Markdown artifact (`UserFacing: true`) so the user sees the images directly in chat.
5. **Report Timing:**
   - Always report exact render time in seconds for each generated variant.
