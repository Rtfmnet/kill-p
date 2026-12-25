# Sim Contract (`tools/sim/CONTRACT.md`)

Короткий контракт форматов для Этапов 1–6 (новый чат стартует с этого файла + раздела 1 в `ai-sandbox/auto-testing-analysis.md`).

## 1. Контракт в приложении (`com.goblinking.ar`)
1. `DepthSampler` — интерфейс:
   - `boolean hasDepth()`
   - `float sampleDepthMetersAtNdc(float ndcX, float ndcY, ArDebugConfig cfg)`
   - Реализует `ArCoreCameraShader`. Принимает `ArRoomObstacles.evaluateAndAvoid(...)`.
2. `ArTuning` — настраиваемые поля (дефолты = профиль `P3` / `mix_11`, выбранный на S20 FE в `v0.6.3`):
   - `wallMargin = 0.34f`
   - `wallFrontMargin = 0.28f`
   - `wallBackDepth = -1.20f`
   - `wallRayTolerance = 0.48f`
   - `depthTriggerDiff = 0.08f`
   - `thinTriggerDiff = 0.34f`
   - `minSafeDist = 0.85f`
   - `obstacleClearance = 0.40f`
   - `occlusionMarginMm = 450` (`ArTuning.DEFAULT_OCCLUSION_MARGIN_MM` / `ArDebugConfig` дефолт)
   - `maxDepthMeters = 3.5f`
   - `GROUND_OFFSET_Y` (`0.098f`) **не** входит (связан с `footY = -0.098f` в `ArMonster3D.legDefs`).
3. Детерминизм: `ArEntity3D.setRandomSeed(long seed)` и `ArTestMotionPattern.setSeed(long seed)`.
4. `ArCoreCameraShader` / `ArPbrShader` в `draw(...)` — на ПК (Этап 2) заменяются лёгкими stub-классами с теми же сигнатурами (`hasDepth`, `sampleDepthMetersAtNdc`, `getDepthTextureId`, `getDepthUvCorners`, uniform locations).

## 2. Сцена (`tools/sim/scenes/*.json`)
```json
{
  "name": "room_test",
  "floorY": -1.0,
  "zones": [{ "id": "main", "bounds": [-2.5, -4.0, 2.5, 1.0] }],
  "primitives": [
    { "id": "wall_back", "type": "plane_v", "center": [0, 0.2, -3.2], "size": [5.0, 2.4], "normal": [0, 0, 1], "isWall": true },
    { "id": "table_1", "type": "box", "center": [0.7, -0.62, -2.0], "size": [1.1, 0.76, 0.7], "isTable": true },
    { "id": "leg_1", "type": "cyl", "base": [-0.6, -1.0, -1.8], "radius": 0.025, "height": 0.45 }
  ]
}
```
- Координаты: ARCore world (right-handed, `Y` вверх, метры).

## 3. Кеш глубины (`depth.npz` — синтетика)
- `depth_mm`: `uint16 [N, H, W]` (little-endian мм, `0` = дыра/нет данных; типично `160×120`).
- `view_mat`: `float32 [N, 16]` (column-major, OpenGL).
- `proj_mat`: `float32 [N, 16]` (column-major, OpenGL).
- `cam_pos`: `float32 [N, 3]`, `cam_fwd`: `float32 [N, 3]`.
- `uv_corners`: `float32 [N, 8]` (BL, TL, BR, TR — `IMAGE_NORMALIZED`).
- `color_correction`: `float32 [N, 4]`.
- `timestamps_s`: `float32 [N]`.

## 4. Реальная запись с телефона (`ai-sandbox/sim-in/<YYYY-MM-DD_HH-mm_name>/`)
- `manifest.json`: `{ "zone": "...", "depthW": 160, "depthH": 120, "fps": 12, "frames": 360 }`
- `poses.csv`: `idx,ts_s,camX,camY,camZ,fwdX,fwdY,fwdZ,view0..view15,proj0..proj15,uv0..uv7,cc0..cc3`
- `depth.bin`: подряд `N * depthH * depthW * 2` байт (`uint16` LE, мм, без padding).
- `planes.json`: снимки плоскостей (раз в 0.5 с): `ts_s`, `type` (`FLOOR`/`TABLE`/`WALL`), `center`, `axes`, `halfX`, `halfZ`.
- `frames/0000.jpg` … `frames/NNNN.jpg` (480×640).

## 5. Выход `SimRunner` (на прогон)
- `trace.csv`: `idx,ts_s,entX,entY,entZ,vx,vy,vz,state,obstacleState,virtDistM,realDistM`
- `drawlist.bin` / `drawlist.jsonl`: на кадр `idx`, `colorCorrection[4]`, `uvCorners[8]`, список вызовов:
  `{ "mesh": "sphere|torus", "mv": [16], "mvp": [16], "color": [4], "emissive": f, "roughness": f, "useTex": 0|1, "texId": int, "marginMm": f, "blend": 0|1, "depthMask": 0|1 }`

## 6. Метрики (`metrics.json` / `results.csv`) и `top3.md`
1. `inside_pct` — % кадров внутри твёрдых предметов (исключая стены при `wallPhaseEnabled=true`).
2. `false_avoid_pct` — % кадров `AVOID`, когда на пути до зверя нет реального препятствия.
3. `foot_gap_mm_mean` / `floor_clip_pct` — средний зазор лап (мм) и % врастания в пол.
4. `jerk_count` — число скачков скорости выше порога.
5. `occ_ok_pct` / `occ_bad_pct` — корректное и ошибочное перекрытие (`Occlusion`).
- `top3.md`: ≤ 60 строк (лучшие 3 набора `ArTuning` + таблица метрик).
