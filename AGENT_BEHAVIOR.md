# AGENT_BEHAVIOR

Рабочие инструкции для агентов в этом репозитории (могут меняться в полуавтоматическом режиме / semi-auto mode).

## Сборка и подпись (build & signing)
- Команда: `powershell -ExecutionPolicy Bypass -File .\build.ps1`
- Результат: `GoblinKingAR.apk` в корне репозитория.
- **Проверка сборки (build check):** после любых правок кода запускай `build.ps1` и убеждайся, что APK собирается и проходит проверку подписи без ошибок.
- **Подпись (signing):** всегда переиспользуй постоянный `debug.keystore` в корне репо (в `.gitignore`). Не удаляй и не пересоздавай его, иначе Android не даст обновить приложение поверх старой версии.
- **Предупреждение о системных файлах:** если правишь `AndroidManifest.xml`, разрешения (permissions) или `build.ps1` — коротко упомяни об этом одной строкой в ответе.
- **Камера и датчики (sensors):** освобождай в `onPause`, переподключай в `onResume`; не ломай запасной режим (fallback) без камеры или гироскопа.
- **Версионирование (versioning):** увеличивай `android:versionCode` в `app/src/main/AndroidManifest.xml` для каждой новой сборки для установки. Синхронизируй `versionName` с git-тегом (tag), когда пользователь просит пометить релиз (release).

## Автозагрузка в Google Drive
- Папка назначения (`ai-apks`): `1I5r29-uDKKrU_TDcZu-iICOsPT-sJWwt`
  URL: https://drive.google.com/drive/folders/1I5r29-uDKKrU_TDcZu-iICOsPT-sJWwt
- Файл назначения (`GoblinKingAR.apk`): `15bEVuhyIsZzygqDzU0OubxuyR-rKHpha`
  URL: https://drive.google.com/file/d/15bEVuhyIsZzygqDzU0OubxuyR-rKHpha/view?usp=drivesdk
- После новой сборки **обновляй файл на месте** (ссылка и доступы / permissions сохраняются):
  ```powershell
  gdrive mutate update 15bEVuhyIsZzygqDzU0OubxuyR-rKHpha "GoblinKingAR.apk" --mime-type "application/vnd.android.package-archive"
  ```
- Загружай новый файл только если обновление по ID не сработало или пользователь попросил отдельный APK с версией.

## Git и GitHub
- Удалённый репозиторий (remote): `https://github.com/Rtfmnet/kill-p.git` (ветка / branch `main`).
- Игнорируй промежуточные артефакты (artifacts): `build/`, `*.keystore`, `*.idsig`; `GoblinKingAR.apk` коммить при выпуске сборки.
- Запускай `git push` **одной командой** (не объединяй через `;`), чтобы корректно работало подтверждение по префиксу (prefix).
- Не делай принудительный пуш (force-push) в `main`. Перезаписывай тег (tag) только если пользователь явно попросил перенести эту версию.

## Автономность (полуавтоматический режим / semi-auto mode)
- Можно сразу выполнять: правки кода, пересборку (rebuild), обновление `GoblinKingAR.apk` в Google Drive и локальные коммиты (commits).
- Сначала спрашивай перед: крупными решениями из `AGENTS.md`, удалением файлов в Drive, изменением прав доступа (sharing permissions) и force-push в git.
- Отвечай коротко: что изменилось, размер/версия APK, ссылка на Drive (если обновлялся) и хеш коммита (commit hash, если пушили).
