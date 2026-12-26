package com.goblinking.ar;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Continuous in-app dictation dialog (up to 3 minutes, pure Android SpeechRecognizer).
 * Race-free monotonic session guards, automatic engine fallback chain, live RMS meter,
 * bilingual RU/UK toggle, paused-time tracking, and smooth keyboard handoff.
 */
public final class ArVoiceDictationDialog {

    public interface Callback {
        void onSave(int status, String finalText);
        void onDismiss();
    }

    private static final class EngineCandidate {
        static final int TYPE_DEFAULT = 0;
        static final int TYPE_COMPONENT = 1;
        static final int TYPE_ON_DEVICE = 2;

        final int type;
        final ComponentName component;
        final String label;

        EngineCandidate(int type, ComponentName component, String label) {
            this.type = type;
            this.component = component;
            this.label = label;
        }
    }

    private static final String PREF_NAME = "goblin_king_ar";
    private static final String PREF_MODE = "dev_fb_voice_mode";
    private static final String MODE_AUTO = "auto";
    private static final String LANG_RU = "ru-RU";
    private static final String LANG_UK = "uk-UA";
    private static final String LANG_EN = "en-US";

    private static final long MAX_DURATION_MS = 180_000L; // 3 minutes
    private static final long TICK_MS = 500L;
    private static final long RMS_THROTTLE_MS = 180L;
    private static final int RECREATE_EVERY_N_RESULTS = 12;

    private static final String[] RMS_LEVELS = {
        "[    ]",
        "[|   ]",
        "[||  ]",
        "[||| ]",
        "[||||]"
    };

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<EngineCandidate> engines = new ArrayList<>();

    private SpeechRecognizer recognizer;
    private AlertDialog dialog;
    private TextView statusView;
    private TextView langBtn;
    private TextView stNoneBtn;
    private TextView stOkBtn;
    private TextView stFixBtn;
    private TextView micToggleBtn;
    private TextView clearBtn;
    private EditText inputView;
    private int selectedStatus = ArDevFeedbackStore.STATUS_NONE;
    private boolean userPickedStatusExplicitly = false;
    private boolean statusPickerShown = false;
    private StringBuilder committed;
    private String lastPartial = "";
    private Intent recIntent;

    private int engineIndex = 0;
    private String engineLabel = "system";
    private String currentMode = MODE_AUTO;
    private String detectedLangTag = "";
    private boolean autoMultiLangAllowed = true;
    private String rmsMeter = RMS_LEVELS[0];

    private boolean active = false;
    private boolean userPaused = true;
    private boolean pendingRecreate = false;
    private boolean readyForSpeechFired = false;
    private boolean engineSucceededOnce = false;
    private boolean callbackFired = false;

    private int sessionGen = 0;
    private int consecutiveErrors = 0;
    private int restartsSinceRecreate = 0;
    private int triedEngines = 0;

    private long accumulatedMs = 0L;
    private long segmentStartMs = 0L;
    private long listenStartMs = 0L;
    private long lastRmsUpdateMs = 0L;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long elapsed = getElapsedMs();
            if (!userPaused && elapsed >= MAX_DURATION_MS) {
                pauseListening("Лимит 3:00 достигнут — нажмите ✓ ОК");
                updateMicButtonUi();
                return;
            }
            if (!userPaused) {
                updateListeningStatus();
                handler.postDelayed(this, TICK_MS);
            }
        }
    };

    private final Runnable restartRunnable = new Runnable() {
        @Override
        public void run() {
            boolean recreate = pendingRecreate;
            pendingRecreate = false;
            if (!active || userPaused) return;
            if (getElapsedMs() >= MAX_DURATION_MS) {
                pauseListening("Лимит 3:00 достигнут — нажмите ✓ ОК");
                updateMicButtonUi();
                return;
            }
            if (recreate || recognizer == null) {
                startRecognizer();
                return;
            }
            try {
                readyForSpeechFired = false;
                listenStartMs = System.currentTimeMillis();
                recognizer.startListening(recIntent);
                updateListeningStatus();
            } catch (Throwable t) {
                startRecognizer();
            }
        }
    };

    public ArVoiceDictationDialog(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String savedMode = prefs.getString(PREF_MODE, MODE_AUTO);
        if (LANG_RU.equals(savedMode) || LANG_UK.equals(savedMode) || LANG_EN.equals(savedMode)) {
            this.currentMode = savedMode;
        } else {
            this.currentMode = MODE_AUTO;
        }
    }

    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    public void show(String title, String featureSummary, String featureDetail,
                     int initialStatus, boolean showStatusPicker,
                     String initialText, boolean autoStartMic, Callback cb) {
        dismiss();
        buildEngineListIfEmpty();
        if (engineIndex < 0 || engineIndex >= engines.size()) {
            engineIndex = 0;
        }

        committed = new StringBuilder(ArDevFeedbackStore.sanitizeText(initialText));
        lastPartial = "";
        active = true;
        callbackFired = false;
        selectedStatus = (initialStatus == ArDevFeedbackStore.STATUS_OK
            || initialStatus == ArDevFeedbackStore.STATUS_FIX)
            ? initialStatus : ArDevFeedbackStore.STATUS_NONE;
        userPickedStatusExplicitly = false;
        statusPickerShown = showStatusPicker;
        accumulatedMs = 0L;
        consecutiveErrors = 0;
        restartsSinceRecreate = 0;
        triedEngines = 0;
        engineSucceededOnce = false;
        pendingRecreate = false;
        detectedLangTag = "";
        autoMultiLangAllowed = true;
        rmsMeter = RMS_LEVELS[0];

        if (autoStartMic) {
            userPaused = false;
            segmentStartMs = System.currentTimeMillis();
        } else {
            userPaused = true;
            segmentStartMs = 0L;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        int padPx = Math.round(18f * density);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padPx, padPx / 2, padPx, 0);

        if (featureSummary != null && !featureSummary.isEmpty()) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            int cPad = Math.round(10f * density);
            card.setPadding(cPad, cPad, cPad, cPad);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(0xFF18222B);
            cardBg.setCornerRadius(10f * density);
            cardBg.setStroke(Math.max(1, Math.round(1.1f * density)), 0xFF355159);
            card.setBackground(cardBg);

            TextView sumView = new TextView(activity);
            sumView.setText(featureSummary);
            sumView.setTextSize(14f);
            sumView.setTypeface(Typeface.DEFAULT_BOLD);
            sumView.setTextColor(0xFFF4F8FA);
            card.addView(sumView);

            if (featureDetail != null && !featureDetail.isEmpty()) {
                TextView detView = new TextView(activity);
                detView.setText(featureDetail);
                detView.setTextSize(12.2f);
                detView.setTextColor(0xFFB8CAD4);
                detView.setPadding(0, Math.round(4f * density), 0, 0);
                card.addView(detView);
            }

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.setMargins(0, 0, 0, Math.round(10f * density));
            box.addView(card, cardLp);
        }

        if (showStatusPicker) {
            LinearLayout statusRow = new LinearLayout(activity);
            statusRow.setOrientation(LinearLayout.HORIZONTAL);
            int stH = Math.round(34f * density);
            int stGap = Math.round(6f * density);

            stNoneBtn = makeStatusPill("☐ Нет", () -> {
                selectedStatus = ArDevFeedbackStore.STATUS_NONE;
                userPickedStatusExplicitly = true;
                updateStatusPickerUi();
            });
            LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(0, stH, 1f);
            lp0.setMargins(0, 0, stGap, 0);
            statusRow.addView(stNoneBtn, lp0);

            stOkBtn = makeStatusPill("✓ OK", () -> {
                selectedStatus = ArDevFeedbackStore.STATUS_OK;
                userPickedStatusExplicitly = true;
                updateStatusPickerUi();
            });
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, stH, 1f);
            lp1.setMargins(0, 0, stGap, 0);
            statusRow.addView(stOkBtn, lp1);

            stFixBtn = makeStatusPill("! FIX", () -> {
                selectedStatus = ArDevFeedbackStore.STATUS_FIX;
                userPickedStatusExplicitly = true;
                updateStatusPickerUi();
            });
            statusRow.addView(stFixBtn, new LinearLayout.LayoutParams(0, stH, 1f));

            LinearLayout.LayoutParams statusRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            statusRowLp.setMargins(0, 0, 0, Math.round(10f * density));
            box.addView(statusRow, statusRowLp);
            updateStatusPickerUi();
        }

        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, Math.round(8f * density));

        statusView = new TextView(activity);
        statusView.setTextSize(12.5f);
        statusView.setTextColor(0xFF6BA8A9);
        statusView.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.setMargins(0, 0, Math.round(8f * density), 0);
        headerRow.addView(statusView, statusLp);

        langBtn = new TextView(activity);
        langBtn.setTextSize(12f);
        langBtn.setTextColor(0xFFC8EAEA);
        langBtn.setGravity(Gravity.CENTER);
        int hPad = Math.round(11f * density);
        int vPad = Math.round(4f * density);
        langBtn.setPadding(hPad, vPad, hPad, vPad);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xFF1C3437);
        pill.setCornerRadius(14f * density);
        pill.setStroke(Math.max(1, Math.round(1.2f * density)), 0xFF6BA8A9);
        langBtn.setBackground(pill);
        updateLangPillText();
        langBtn.setOnClickListener(v -> toggleLanguage());
        headerRow.addView(langBtn, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        box.addView(headerRow);

        inputView = new EditText(activity);
        inputView.setTextSize(15.5f);
        inputView.setInputType(
            InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        inputView.setMinLines(4);
        inputView.setMaxLines(10);
        inputView.setGravity(Gravity.TOP | Gravity.START);
        inputView.setHint("Говорите свободно (до 3 мин) или печатайте здесь…");
        inputView.setText(committed.toString());
        inputView.setSelection(committed.length());
        inputView.setOnTouchListener((v, event) -> {
            if (!userPaused && event.getAction() == MotionEvent.ACTION_DOWN) {
                pauseListening("Редактирование — нажмите ✓ ОК или 🎤 Дописать");
                updateMicButtonUi();
            }
            return false;
        });
        box.addView(inputView);

        LinearLayout controlsRow = new LinearLayout(activity);
        controlsRow.setOrientation(LinearLayout.HORIZONTAL);
        controlsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams controlsLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        controlsLp.setMargins(0, Math.round(10f * density), 0, Math.round(4f * density));

        int btnH = Math.round(42f * density);
        micToggleBtn = new TextView(activity);
        micToggleBtn.setTextSize(14f);
        micToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        micToggleBtn.setGravity(Gravity.CENTER);
        micToggleBtn.setOnClickListener(v -> {
            if (userPaused) {
                hideKeyboard();
                syncCommittedFromInput();
                consecutiveErrors = 0;
                triedEngines = 0;
                engineSucceededOnce = false;
                userPaused = false;
                segmentStartMs = System.currentTimeMillis();
                updateMicButtonUi();
                startRecognizer();
            } else {
                pauseListening("Готово • " + fmtTime(getElapsedMs()) + " — проверьте текст и нажмите ✓ ОК");
                updateMicButtonUi();
            }
        });
        controlsRow.addView(micToggleBtn, new LinearLayout.LayoutParams(0, btnH, 1f));

        clearBtn = new TextView(activity);
        clearBtn.setText("Очистить");
        clearBtn.setTextSize(13.5f);
        clearBtn.setTextColor(0xFFC8D4DE);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setPadding(Math.round(14f * density), 0, Math.round(14f * density), 0);
        GradientDrawable clearBg = new GradientDrawable();
        clearBg.setColor(0xFF222A32);
        clearBg.setCornerRadius(12f * density);
        clearBg.setStroke(Math.max(1, Math.round(1.2f * density)), 0xFF4A5866);
        clearBtn.setBackground(clearBg);
        clearBtn.setOnClickListener(v -> {
            committed.setLength(0);
            lastPartial = "";
            accumulatedMs = 0L;
            if (!userPaused) {
                segmentStartMs = System.currentTimeMillis();
            }
            if (inputView != null) {
                inputView.setText("");
            }
            updateStatus("Очищено");
            updateMicButtonUi();
        });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
        clearLp.setMargins(Math.round(8f * density), 0, 0, 0);
        controlsRow.addView(clearBtn, clearLp);

        box.addView(controlsRow, controlsLp);
        updateMicButtonUi();

        final AlertDialog currentDialog = new AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("✓ ОК", (d, w) -> {
                String out = readCurrentText();
                int finalSt = selectedStatus;
                if (statusPickerShown && !userPickedStatusExplicitly && !out.isEmpty()
                    && finalSt == ArDevFeedbackStore.STATUS_NONE) {
                    finalSt = ArDevFeedbackStore.STATUS_FIX;
                }
                if (!callbackFired) {
                    callbackFired = true;
                    dismiss();
                    if (cb != null) cb.onSave(finalSt, out);
                }
            })
            .setNegativeButton("✕ Отмена", (d, w) -> {
                if (!callbackFired) {
                    callbackFired = true;
                    dismiss();
                    if (cb != null) cb.onDismiss();
                }
            })
            .setOnCancelListener(d -> {
                if (!callbackFired) {
                    callbackFired = true;
                    dismiss();
                    if (cb != null) cb.onDismiss();
                }
            })
            .create();

        currentDialog.setOnDismissListener(d -> {
            if (dialog == currentDialog) {
                if (!callbackFired) {
                    callbackFired = true;
                    dismiss();
                    if (cb != null) cb.onDismiss();
                }
            }
        });

        dialog = currentDialog;
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        dialog.show();

        if (autoStartMic) {
            hideKeyboard();
            startRecognizer();
        } else {
            updatePausedIdleStatus();
        }
    }

    public void pauseOnActivityPause() {
        if (!active) return;
        pauseListening("Пауза (приложение свёрнуто)");
        updateMicButtonUi();
    }

    public void dismiss() {
        active = false;
        if (!userPaused) {
            accumulatedMs += Math.max(0L, System.currentTimeMillis() - segmentStartMs);
            userPaused = true;
        }
        pendingRecreate = false;
        sessionGen++;
        handler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        AlertDialog old = dialog;
        dialog = null;
        if (old != null) {
            try {
                old.setOnDismissListener(null);
                if (old.isShowing()) old.dismiss();
            } catch (Throwable ignored) {
            }
        }
        statusView = null;
        langBtn = null;
        stNoneBtn = null;
        stOkBtn = null;
        stFixBtn = null;
        micToggleBtn = null;
        clearBtn = null;
        inputView = null;
    }

    private void toggleLanguage() {
        if (MODE_AUTO.equals(currentMode)) currentMode = LANG_RU;
        else if (LANG_RU.equals(currentMode)) currentMode = LANG_UK;
        else if (LANG_UK.equals(currentMode)) currentMode = LANG_EN;
        else currentMode = MODE_AUTO;
        detectedLangTag = "";
        autoMultiLangAllowed = true;
        prefs.edit().putString(PREF_MODE, currentMode).apply();
        updateLangPillText();
        if (!userPaused && active) {
            commitPartialIfAny();
            consecutiveErrors = 0;
            engineSucceededOnce = false;
            triedEngines = 0;
            startRecognizer();
        } else {
            String desc;
            if (MODE_AUTO.equals(currentMode)) desc = "AUTO (RU / UK / EN)";
            else if (LANG_UK.equals(currentMode)) desc = "українська";
            else if (LANG_EN.equals(currentMode)) desc = "English";
            else desc = "русский";
            updateStatus("Язык: " + desc);
        }
    }

    private void updateLangPillText() {
        if (langBtn == null) return;
        if (MODE_AUTO.equals(currentMode)) {
            langBtn.setText(detectedLangTag.isEmpty() ? "AUTO" : ("AUTO·" + detectedLangTag));
        } else if (LANG_UK.equals(currentMode)) {
            langBtn.setText("UK");
        } else if (LANG_EN.equals(currentMode)) {
            langBtn.setText("EN");
        } else {
            langBtn.setText("RU");
        }
    }

    private void pauseListening(String reason) {
        if (!userPaused) {
            accumulatedMs += Math.max(0L, System.currentTimeMillis() - segmentStartMs);
            userPaused = true;
        }
        pendingRecreate = false;
        sessionGen++;
        commitPartialIfAny();
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(restartRunnable);
        destroyRecognizer();
        updateStatus(reason);
    }

    private void buildEngineListIfEmpty() {
        if (!engines.isEmpty()) return;
        engines.add(new EngineCandidate(EngineCandidate.TYPE_DEFAULT, null, "system"));

        Set<String> seen = new HashSet<>();
        List<EngineCandidate> ttsList = new ArrayList<>();
        List<EngineCandidate> googleAppPreferred = new ArrayList<>();
        List<EngineCandidate> googleAppOther = new ArrayList<>();
        List<EngineCandidate> others = new ArrayList<>();

        try {
            PackageManager pm = activity.getPackageManager();
            List<ResolveInfo> list = pm.queryIntentServices(
                new Intent(RecognitionService.SERVICE_INTERFACE), 0);
            if (list != null) {
                for (ResolveInfo ri : list) {
                    if (ri == null || ri.serviceInfo == null) continue;
                    if (!ri.serviceInfo.exported) continue;
                    String pkg = ri.serviceInfo.packageName;
                    String name = ri.serviceInfo.name;
                    if (pkg == null || name == null) continue;
                    // com.google.android.as is on-device-only; binding via createSpeechRecognizer fails
                    if ("com.google.android.as".equals(pkg)) continue;

                    String key = pkg + "/" + name;
                    if (!seen.add(key)) continue;
                    ComponentName cn = new ComponentName(pkg, name);

                    if ("com.google.android.tts".equals(pkg)) {
                        ttsList.add(new EngineCandidate(EngineCandidate.TYPE_COMPONENT, cn, "google.tts"));
                    } else if ("com.google.android.googlequicksearchbox".equals(pkg)) {
                        EngineCandidate cand = new EngineCandidate(EngineCandidate.TYPE_COMPONENT, cn, "google.app");
                        if (name.contains("GoogleRecognitionService")) {
                            googleAppPreferred.add(cand);
                        } else {
                            googleAppOther.add(cand);
                        }
                    } else {
                        String shortLabel = pkg
                            .replace("com.samsung.android.", "samsung.")
                            .replace("com.google.android.", "google.");
                        if (shortLabel.length() > 18) {
                            int dot = shortLabel.lastIndexOf('.');
                            if (dot >= 0 && dot + 1 < shortLabel.length()) {
                                shortLabel = shortLabel.substring(dot + 1);
                            }
                        }
                        others.add(new EngineCandidate(EngineCandidate.TYPE_COMPONENT, cn, shortLabel));
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        engines.addAll(ttsList);
        engines.addAll(googleAppPreferred);
        engines.addAll(googleAppOther);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)) {
                    engines.add(new EngineCandidate(EngineCandidate.TYPE_ON_DEVICE, null, "on-device"));
                }
            } catch (Throwable ignored) {
            }
        }
        engines.addAll(others);
    }

    private void startRecognizer() {
        handler.removeCallbacks(restartRunnable);
        pendingRecreate = false;
        destroyRecognizer();

        final int gen = ++sessionGen;
        restartsSinceRecreate = 0;
        readyForSpeechFired = false;
        rmsMeter = RMS_LEVELS[0];

        if (engines.isEmpty()) {
            engines.add(new EngineCandidate(EngineCandidate.TYPE_DEFAULT, null, "system"));
        }
        if (engineIndex < 0 || engineIndex >= engines.size()) {
            engineIndex = 0;
        }
        EngineCandidate cand = engines.get(engineIndex);
        engineLabel = cand.label;

        try {
            if (cand.type == EngineCandidate.TYPE_COMPONENT && cand.component != null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(activity, cand.component);
            } else if (cand.type == EngineCandidate.TYPE_ON_DEVICE && Build.VERSION.SDK_INT >= 31) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(activity);
            } else {
                recognizer = SpeechRecognizer.createSpeechRecognizer(activity);
            }
        } catch (Throwable t) {
            if (tryNextEngine("Init fail: " + t.getClass().getSimpleName())) {
                return;
            }
            pauseListening("SpeechRecognizer недоступен: " + t.getClass().getSimpleName());
            updateMicButtonUi();
            return;
        }

        recIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recIntent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.getPackageName());
        recIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        recIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        if (MODE_AUTO.equals(currentMode)) {
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANG_RU);
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANG_RU);
            if (autoMultiLangAllowed) {
                ArrayList<String> allowed = new ArrayList<>();
                allowed.add(LANG_RU);
                allowed.add(LANG_UK);
                allowed.add(LANG_EN);
                recIntent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
                recIntent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, allowed);
                recIntent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
                recIntent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, allowed);
                recIntent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES",
                    new String[] { LANG_UK, LANG_EN, LANG_RU });
            }
        } else {
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentMode);
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, currentMode);
        }

        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (gen != sessionGen || !active || userPaused) return;
                readyForSpeechFired = true;
                engineSucceededOnce = true;
                consecutiveErrors = 0;
                updateListeningStatus();
            }

            @Override public void onBeginningOfSpeech() {}

            @Override
            public void onRmsChanged(float rmsdB) {
                if (gen != sessionGen || !active || userPaused) return;
                float norm = (rmsdB + 2f) / 12f;
                int idx = Math.max(0, Math.min(RMS_LEVELS.length - 1, Math.round(norm * (RMS_LEVELS.length - 1))));
                rmsMeter = RMS_LEVELS[idx];
                long now = System.currentTimeMillis();
                if (now - lastRmsUpdateMs >= RMS_THROTTLE_MS) {
                    lastRmsUpdateMs = now;
                    updateListeningStatus();
                }
            }

            @Override public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {
                if (gen != sessionGen || !active || userPaused) return;
                updateStatus("Обработка фразы…");
            }

            @Override public void onEvent(int eventType, Bundle params) {}

            @Override
            public void onLanguageDetection(Bundle results) {
                if (gen != sessionGen || !active || userPaused || results == null) return;
                String lang = results.getString(SpeechRecognizer.DETECTED_LANGUAGE);
                if (lang != null && !lang.isEmpty() && MODE_AUTO.equals(currentMode)) {
                    String low = lang.toLowerCase(Locale.US);
                    if (low.startsWith("uk")) detectedLangTag = "UK";
                    else if (low.startsWith("en")) detectedLangTag = "EN";
                    else if (low.startsWith("ru")) detectedLangTag = "RU";
                    updateLangPillText();
                }
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (gen != sessionGen || !active || userPaused || inputView == null) return;
                ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) {
                    String part = ArDevFeedbackStore.sanitizeText(list.get(0));
                    if (!part.isEmpty()) {
                        lastPartial = part;
                        String text = committed.length() > 0 ? (committed + " " + part) : part;
                        inputView.setText(text);
                        inputView.setSelection(text.length());
                        autoMarkFixIfUnset();
                    }
                }
            }

            @Override
            public void onResults(Bundle results) {
                if (gen != sessionGen || !active || userPaused) return;
                consecutiveErrors = 0;
                engineSucceededOnce = true;
                ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) {
                    String phrase = ArDevFeedbackStore.sanitizeText(list.get(0));
                    if (!phrase.isEmpty()) {
                        appendCommitted(phrase);
                    }
                } else {
                    commitPartialIfAny();
                }
                lastPartial = "";
                restartsSinceRecreate++;
                scheduleRestart(140L, restartsSinceRecreate >= RECREATE_EVERY_N_RESULTS);
            }

            @Override
            public void onError(int error) {
                if (gen != sessionGen || !active || userPaused) return;
                commitPartialIfAny();
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    pauseListening("Нет разрешения на микрофон");
                    updateMicButtonUi();
                    Toast.makeText(activity, "Разрешите микрофон в настройках", Toast.LENGTH_SHORT).show();
                    return;
                }

                boolean isNoMatchOrTimeout = (error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                long sinceListen = System.currentTimeMillis() - listenStartMs;
                if (isNoMatchOrTimeout && (readyForSpeechFired || sinceListen >= 1200L)) {
                    scheduleRestart(180L, false);
                    return;
                }

                consecutiveErrors++;
                boolean fatalBindOrLang = (error == SpeechRecognizer.ERROR_CLIENT
                    || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                    || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                    || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                    || error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT);

                if (fatalBindOrLang || (!engineSucceededOnce && consecutiveErrors >= 2)) {
                    if (MODE_AUTO.equals(currentMode) && autoMultiLangAllowed && !engineSucceededOnce) {
                        autoMultiLangAllowed = false;
                        consecutiveErrors = 0;
                        updateStatus("AUTO-переключение не поддерживается → базовый режим…");
                        scheduleRestart(250L, true);
                        return;
                    }
                    if (tryNextEngine(errorName(error))) {
                        return;
                    }
                }

                boolean allExhausted = (triedEngines >= engines.size() - 1);
                if (consecutiveErrors >= 5 || (allExhausted && consecutiveErrors >= 3)) {
                    pauseListening("Стоп: " + errorName(error) + " (" + engineLabel + ") — проверьте текст");
                    updateMicButtonUi();
                    return;
                }

                updateStatus("Перезапуск (" + errorName(error) + ")…");
                long delay = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 650L : 350L;
                scheduleRestart(delay, true);
            }
        });

        try {
            listenStartMs = System.currentTimeMillis();
            recognizer.startListening(recIntent);
            updateListeningStatus();
            handler.removeCallbacks(tickRunnable);
            handler.postDelayed(tickRunnable, TICK_MS);
        } catch (Throwable t) {
            if (tryNextEngine("Start fail: " + t.getClass().getSimpleName())) {
                return;
            }
            pauseListening("Не удалось запустить микрофон: " + t.getClass().getSimpleName());
            updateMicButtonUi();
        }
    }

    private boolean tryNextEngine(String reason) {
        if (engines.size() > 1 && triedEngines < engines.size() - 1) {
            engineIndex = (engineIndex + 1) % engines.size();
            triedEngines++;
            consecutiveErrors = 0;
            engineSucceededOnce = false;
            updateStatus(reason + " → пробую " + engines.get(engineIndex).label + "…");
            scheduleRestart(350L, true);
            return true;
        }
        return false;
    }

    private void scheduleRestart(long delayMs, boolean recreate) {
        handler.removeCallbacks(restartRunnable);
        pendingRecreate = pendingRecreate || recreate;
        handler.postDelayed(restartRunnable, delayMs);
    }

    private void destroyRecognizer() {
        sessionGen++;
        SpeechRecognizer old = recognizer;
        recognizer = null;
        if (old != null) {
            try {
                old.cancel();
            } catch (Throwable ignored) {
            }
            try {
                old.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    private void appendCommitted(String phrase) {
        if (phrase == null || phrase.isEmpty()) return;
        String current = committed.toString();
        if (current.equals(phrase) || current.endsWith(" " + phrase)) {
            return;
        }
        if (committed.length() > 0) committed.append(' ');
        committed.append(phrase);
        if (inputView != null) {
            String text = committed.toString();
            inputView.setText(text);
            inputView.setSelection(text.length());
        }
        autoMarkFixIfUnset();
    }

    private void commitPartialIfAny() {
        if (lastPartial != null && !lastPartial.isEmpty()) {
            appendCommitted(lastPartial);
            lastPartial = "";
        }
    }

    private void syncCommittedFromInput() {
        if (inputView != null) {
            committed.setLength(0);
            committed.append(ArDevFeedbackStore.sanitizeText(inputView.getText().toString()));
        }
        lastPartial = "";
    }

    private String readCurrentText() {
        if (inputView != null) {
            return ArDevFeedbackStore.sanitizeText(inputView.getText().toString());
        }
        return ArDevFeedbackStore.sanitizeText(committed.toString());
    }

    private void showKeyboard() {
        if (inputView == null) return;
        inputView.requestFocus();
        inputView.post(() -> {
            if (inputView == null) return;
            try {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(inputView, InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private void hideKeyboard() {
        if (inputView == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && inputView.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(inputView.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }

    private TextView makeStatusPill(String label, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void autoMarkFixIfUnset() {
        if (statusPickerShown && !userPickedStatusExplicitly
            && selectedStatus == ArDevFeedbackStore.STATUS_NONE) {
            selectedStatus = ArDevFeedbackStore.STATUS_FIX;
            updateStatusPickerUi();
        }
    }

    private void updateStatusPickerUi() {
        float density = activity.getResources().getDisplayMetrics().density;
        int strokePx = Math.max(1, Math.round(1.3f * density));
        styleStatusPill(stNoneBtn, selectedStatus == ArDevFeedbackStore.STATUS_NONE,
            0xFF28333E, 0xFF8AA0B2, 0xFFE6EEF4, strokePx, density);
        styleStatusPill(stOkBtn, selectedStatus == ArDevFeedbackStore.STATUS_OK,
            0xFF1A4E34, 0xFF66E098, 0xFFD9FBE6, strokePx, density);
        styleStatusPill(stFixBtn, selectedStatus == ArDevFeedbackStore.STATUS_FIX,
            0xFF603E10, 0xFFFFC14A, 0xFFFFF0C8, strokePx, density);
    }

    private static void styleStatusPill(TextView tv, boolean active,
                                        int activeBg, int activeStroke, int activeText,
                                        int strokePx, float density) {
        if (tv == null) return;
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(10f * density);
        if (active) {
            gd.setColor(activeBg);
            gd.setStroke(strokePx, activeStroke);
            tv.setTextColor(activeText);
        } else {
            gd.setColor(0xFF1A222A);
            gd.setStroke(Math.max(1, Math.round(1.0f * density)), 0xFF3E4B57);
            tv.setTextColor(0xFF9FB0BE);
        }
        tv.setBackground(gd);
    }

    private void updateMicButtonUi() {
        if (micToggleBtn == null) return;
        float density = activity.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12f * density);
        int strokePx = Math.max(1, Math.round(1.3f * density));
        if (!userPaused) {
            bg.setColor(0xFF5C1C1E);
            bg.setStroke(strokePx, 0xFFEF5350);
            micToggleBtn.setTextColor(0xFFFFE5E5);
            micToggleBtn.setText("■ Пауза");
        } else {
            bg.setColor(0xFF1C3437);
            bg.setStroke(strokePx, 0xFF6BA8A9);
            micToggleBtn.setTextColor(0xFFC8EAEA);
            boolean hasText = !readCurrentText().isEmpty();
            micToggleBtn.setText(hasText ? "🎤 Дописать" : "🎤 Говорить");
        }
        micToggleBtn.setBackground(bg);
    }

    private void updatePausedIdleStatus() {
        long elapsed = getElapsedMs();
        if (elapsed > 0L) {
            updateStatus("Готово • " + fmtTime(elapsed) + " — проверьте текст и нажмите ✓ ОК");
        } else {
            updateStatus("Печатайте или нажмите 🎤 Говорить");
        }
    }

    private long getElapsedMs() {
        if (userPaused) return accumulatedMs;
        return accumulatedMs + Math.max(0L, System.currentTimeMillis() - segmentStartMs);
    }

    private void updateListeningStatus() {
        updateStatus("● " + fmtTime(getElapsedMs()) + " / 3:00  " + rmsMeter);
    }

    private void updateStatus(String msg) {
        if (statusView != null) {
            statusView.setText(msg);
        }
    }

    private static String errorName(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "#1 NET_TIMEOUT";
            case SpeechRecognizer.ERROR_NETWORK: return "#2 NETWORK";
            case SpeechRecognizer.ERROR_AUDIO: return "#3 AUDIO";
            case SpeechRecognizer.ERROR_SERVER: return "#4 SERVER";
            case SpeechRecognizer.ERROR_CLIENT: return "#5 CLIENT";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "#6 TIMEOUT";
            case SpeechRecognizer.ERROR_NO_MATCH: return "#7 NO_MATCH";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "#8 BUSY";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "#9 NO_PERM";
            case SpeechRecognizer.ERROR_SERVER_DISCONNECTED: return "#11 DISCONNECTED";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED: return "#12 LANG_UNSUP";
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE: return "#13 LANG_UNAVAIL";
            case SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT: return "#14 NO_CHECK";
            default: return "#" + error;
        }
    }

    private static String fmtTime(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return (sec / 60L) + ":" + String.format(Locale.US, "%02d", sec % 60L);
    }
}
