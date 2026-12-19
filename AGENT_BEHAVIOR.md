# AGENT_BEHAVIOR

Рабочие инструкции для агентов в этом репозитории (могут меняться в полуавтоматическом режиме / semi-auto mode).

## Автономность (Autonomy / Semi-Auto Mode)
1. **Делай сам без лишних пауз:** правки кода, проверку сборки (build check), обновление `GoblinKingAR.apk` в Google Drive и локальные коммиты (commits). Не требуй «Делай / OK» перед каждой мелкой задачей.
2. **Сначала спроси (ключевые решения):** крупные решения из [AGENTS.md](AGENTS.md) (с объяснением плюсов/минусов простыми словами и рекомендацией), удаление файлов в Drive, изменение прав доступа (sharing permissions) и принудительный пуш (force-push) в git.

## Коммуникация и формат (Communication & Style)
1. **Формат терминов (Terminology Format):** при использовании технических или UI-терминов пиши русский вариант, затем в скобках английский — например: Холст (Canvas), Кнопка (Button), Подпись (Signing).
2. **Нумерация списков (Numbered Lists):** в ответах и `.md`-файлах используй нумерацию (`1.`, `2.`, `3.`). Если элементы списка уже пронумерованы — не добавляй поверх ещё одну нумерацию.
3. **Краткость (Concise Output):** отвечай лаконично и структурно, без воды: что изменилось, размер/версия APK, ссылка на Drive (если обновлялся).
4. **Отчёт о коммите (Commit Message Reporting):** после коммита (Commit) и пуша (Push) выводи точный английский текст сообщения коммита + 1 короткую строку пояснения на русском.

## Песочница (AI Sandbox)
1. Все временные файлы отладки, черновики, скриншоты и логи складывай только в папку `ai-sandbox/` в корне проекта (добавлена в `.gitignore`).

## Сборка и подпись (Build & Signing)
1. Команда: `powershell -ExecutionPolicy Bypass -File .\build.ps1`
2. Результат: `GoblinKingAR.apk` в корне репозитория.
3. **Проверка сборки (Build Check):** после любых правок кода запускай `build.ps1` и убеждайся, что APK собирается и проходит проверку подписи без ошибок.
4. **Подпись (Signing):** всегда переиспользуй постоянный `debug.keystore` в корне репо (в `.gitignore`). Не удаляй и не пересоздавай его, иначе Android не даст обновить приложение поверх старой версии.
5. **Предупреждение о системных файлах:** если правишь `AndroidManifest.xml`, разрешения (permissions) или `build.ps1` — коротко упомяни об этом одной строкой в ответе.
6. **Камера и датчики (Sensors):** освобождай в `onPause`, переподключай в `onResume`; не ломай запасной режим (fallback) без камеры или гироскопа.
7. **Версионирование (Versioning):** увеличивай `android:versionCode` в `app/src/main/AndroidManifest.xml` для каждой новой сборки для установки. Синхронизируй `versionName` с git-тегом (tag), когда пользователь просит пометить релиз (release).

## Автозагрузка в Google Drive
1. Папка назначения (`ai-apks`): `1I5r29-uDKKrU_TDcZu-iICOsPT-sJWwt`
   URL: https://drive.google.com/drive/folders/1I5r29-uDKKrU_TDcZu-iICOsPT-sJWwt
2. Файл назначения (`GoblinKingAR.apk`): `15bEVuhyIsZzygqDzU0OubxuyR-rKHpha`
   URL: https://drive.google.com/file/d/15bEVuhyIsZzygqDzU0OubxuyR-rKHpha/view?usp=drivesdk
3. После новой сборки **обновляй файл на месте** (ссылка и доступы / permissions сохраняются):
   ```powershell
   gdrive mutate update 15bEVuhyIsZzygqDzU0OubxuyR-rKHpha "GoblinKingAR.apk" --mime-type "application/vnd.android.package-archive"
   ```
4. Загружай новый файл только если обновление по ID не сработало или пользователь попросил отдельный APK с версией.

## Git и GitHub
1. Удалённый репозиторий (remote): `https://github.com/Rtfmnet/kill-p.git` (ветка / branch `main`).
2. Игнорируй промежуточные артефакты (artifacts): `build/`, `ai-sandbox/`, `*.keystore`, `*.idsig`; `GoblinKingAR.apk` коммить при выпуске сборки.
3. Запускай `git push` **одной командой** (не объединяй через `;`), чтобы корректно работало подтверждение по префиксу (prefix).
4. Не делай принудительный пуш (force-push) в `main`. Перезаписывай тег (tag) только если пользователь явно попросил перенести эту версию.
