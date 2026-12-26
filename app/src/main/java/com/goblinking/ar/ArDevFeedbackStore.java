package com.goblinking.ar;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Local SharedPreferences-backed feedback store for DEV -> Log checklist.
 * Automatically resets when ArDebugConfig.RELEASE_VERSION changes.
 */
public final class ArDevFeedbackStore {

    public static final int STATUS_NONE = 0;
    public static final int STATUS_OK = 1;
    public static final int STATUS_FIX = 2;

    private static final String PREF_VERSION = "dev_fb_version";
    private static final String PREF_STATUS_PREFIX = "dev_fb_st_";
    private static final String PREF_NOTE_PREFIX = "dev_fb_nt_";
    private static final String PREF_GENERAL_NOTE = "dev_fb_general";

    private final int count;
    private final int[] statuses;
    private final String[] notes;
    private String generalNote = "";

    public ArDevFeedbackStore(int itemCount) {
        this.count = Math.max(0, itemCount);
        this.statuses = new int[this.count];
        this.notes = new String[this.count];
        for (int i = 0; i < this.count; i++) {
            this.notes[i] = "";
        }
    }

    public int getCount() {
        return count;
    }

    public int getStatus(int idx) {
        if (idx < 0 || idx >= count) return STATUS_NONE;
        return statuses[idx];
    }

    public String getNote(int idx) {
        if (idx == -1) return generalNote;
        if (idx < 0 || idx >= count) return "";
        return notes[idx];
    }

    public String getGeneralNote() {
        return generalNote;
    }

    public void load(Context ctx) {
        if (ctx == null) return;
        SharedPreferences prefs = ctx.getSharedPreferences("goblin_king_ar", Context.MODE_PRIVATE);
        String savedVer = prefs.getString(PREF_VERSION, "");
        if (!ArDebugConfig.RELEASE_VERSION.equals(savedVer)) {
            clearMemory();
            save(ctx);
            return;
        }
        for (int i = 0; i < count; i++) {
            statuses[i] = prefs.getInt(PREF_STATUS_PREFIX + i, STATUS_NONE);
            notes[i] = prefs.getString(PREF_NOTE_PREFIX + i, "");
        }
        generalNote = prefs.getString(PREF_GENERAL_NOTE, "");
    }

    public void save(Context ctx) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences("goblin_king_ar", Context.MODE_PRIVATE).edit();
        ed.putString(PREF_VERSION, ArDebugConfig.RELEASE_VERSION);
        for (int i = 0; i < count; i++) {
            ed.putInt(PREF_STATUS_PREFIX + i, statuses[i]);
            ed.putString(PREF_NOTE_PREFIX + i, notes[i]);
        }
        ed.putString(PREF_GENERAL_NOTE, generalNote);
        ed.apply();
    }

    public void toggleStatus(Context ctx, int idx) {
        if (idx < 0 || idx >= count) return;
        boolean hasNote = !notes[idx].isEmpty();
        if (statuses[idx] == STATUS_OK) {
            statuses[idx] = hasNote ? STATUS_FIX : STATUS_NONE;
        } else {
            statuses[idx] = STATUS_OK;
        }
        save(ctx);
    }

    public void setNote(Context ctx, int idx, String rawNote) {
        String clean = sanitizeText(rawNote);
        if (idx == -1) {
            generalNote = clean;
            save(ctx);
            return;
        }
        if (idx < 0 || idx >= count) return;
        notes[idx] = clean;
        if (!clean.isEmpty()) {
            statuses[idx] = STATUS_FIX;
        } else if (statuses[idx] == STATUS_FIX) {
            statuses[idx] = STATUS_NONE;
        }
        save(ctx);
    }

    public void setItemFeedback(Context ctx, int idx, int status, String rawNote) {
        String clean = sanitizeText(rawNote);
        if (idx == -1) {
            generalNote = clean;
            save(ctx);
            return;
        }
        if (idx < 0 || idx >= count) return;
        notes[idx] = clean;
        statuses[idx] = (status == STATUS_OK || status == STATUS_FIX) ? status : STATUS_NONE;
        save(ctx);
    }

    public void resetAll(Context ctx) {
        clearMemory();
        save(ctx);
    }

    private void clearMemory() {
        for (int i = 0; i < count; i++) {
            statuses[i] = STATUS_NONE;
            notes[i] = "";
        }
        generalNote = "";
    }

    public int countOk() {
        int n = 0;
        for (int s : statuses) if (s == STATUS_OK) n++;
        return n;
    }

    public int countFix() {
        int n = 0;
        for (int s : statuses) if (s == STATUS_FIX) n++;
        return n;
    }

    public int countNotes() {
        int n = generalNote.isEmpty() ? 0 : 1;
        for (String s : notes) if (!s.isEmpty()) n++;
        return n;
    }

    public static String sanitizeText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            // Strip invisible zero-width / BiDi / BOM control chars that break OneNote & clipboards
            if (c == '\uFEFF' || (c >= '\u200B' && c <= '\u200F')
                || (c >= '\u202A' && c <= '\u202E') || (c >= '\u2066' && c <= '\u2069')) {
                continue;
            }
            if (c == '\r' || c == '\n' || c == '\t') {
                out.append(' ');
            } else if (c == '\u2014' || c == '\u2013' || c == '\u2012') {
                out.append('-');
            } else if (c == '\u00AB' || c == '\u00BB' || c == '\u201C' || c == '\u201D') {
                out.append('"');
            } else if (c == '\u00A0') {
                out.append(' ');
            } else if (c >= 32) {
                out.append(c);
            }
        }
        return out.toString().replaceAll(" {2,}", " ").trim();
    }

    public String formatReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("GoblinKingAR ").append(sanitizeText(ArDebugConfig.RELEASE_VERSION)).append(" feedback:\n");
        String[] labels = ArDebugConfig.RELEASE_NOTES;
        for (int i = 0; i < count; i++) {
            String tag = (statuses[i] == STATUS_OK) ? "OK" : (statuses[i] == STATUS_FIX ? "FIX" : "TODO");
            String label = (i < labels.length) ? sanitizeText(labels[i]) : ("Item " + (i + 1));
            sb.append(i + 1).append(") ").append(tag).append(": ").append(label);
            String note = sanitizeText(notes[i]);
            if (!note.isEmpty()) {
                sb.append(" - \"").append(note).append('"');
            }
            sb.append('\n');
        }
        String gen = sanitizeText(generalNote);
        if (!gen.isEmpty()) {
            sb.append("+) \"").append(gen).append("\"\n");
        }
        return sb.toString().trim();
    }
}
