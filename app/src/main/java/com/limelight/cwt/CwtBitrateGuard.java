package com.limelight.cwt;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceManager;

import com.limelight.R;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.SeekBarPreference;

/**
 * Keeps the bitrate chosen by the user when the settings screen resets it to the default of the
 * resolution and frame rate, and shows the current bitrate in its summary.
 */
final class CwtBitrateGuard {
    // Same keys as PreferenceConfiguration, where they aren't public
    private static final String BITRATE_KEY = "seekbar_bitrate_kbps";
    private static final String RESOLUTION_KEY = "list_resolution";
    private static final String FPS_KEY = "list_fps";
    private static final int NOT_SAVED = 0;

    private final Activity activity;
    private final PreferenceManager preferenceManager;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Preference bitratePreference;
    private final CharSequence originalSummary;
    private final int initialBitrateKbps;
    private boolean started;

    /**
     * Must be created before the settings screen adjusts its preferences to the device, which may
     * reset the bitrate. The rest is done once that screen has set its own listeners.
     */
    CwtBitrateGuard(Activity activity, PreferenceManager preferenceManager) {
        this.activity = activity;
        this.preferenceManager = preferenceManager;
        prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        bitratePreference = preferenceManager.findPreference(BITRATE_KEY);
        originalSummary = bitratePreference != null ? bitratePreference.getSummary() : null;
        initialBitrateKbps = getSavedBitrate();
        handler.post(this::start);
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
        if (!started) {
            // The bitrate may have been reset already
            restoreBitrate(initialBitrateKbps);
        }
    }

    private void start() {
        started = true;
        restoreBitrate(initialBitrateKbps);
        keepBitrateWhenChanging(RESOLUTION_KEY);
        keepBitrateWhenChanging(FPS_KEY);

        if (bitratePreference != null) {
            Preference.OnPreferenceChangeListener original = bitratePreference.getOnPreferenceChangeListener();
            bitratePreference.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean accepted = original == null || original.onPreferenceChange(preference, newValue);
                if (accepted) {
                    showBitrate((Integer) newValue);
                }
                return accepted;
            });
        }
        showCurrentBitrate();
    }

    private void keepBitrateWhenChanging(String key) {
        Preference target = preferenceManager.findPreference(key);
        if (target == null) {
            return;
        }
        Preference.OnPreferenceChangeListener original = target.getOnPreferenceChangeListener();
        target.setOnPreferenceChangeListener((preference, newValue) -> {
            int savedBitrateKbps = getSavedBitrate();
            boolean accepted = original == null || original.onPreferenceChange(preference, newValue);
            restoreBitrate(savedBitrateKbps);
            showCurrentBitrate();
            return accepted;
        });
    }

    private int getSavedBitrate() {
        return prefs.getInt(BITRATE_KEY, NOT_SAVED);
    }

    private void restoreBitrate(int savedBitrateKbps) {
        if (!shouldRestore(savedBitrateKbps, getSavedBitrate())) {
            return;
        }
        prefs.edit().putInt(BITRATE_KEY, savedBitrateKbps).apply();
        if (bitratePreference instanceof SeekBarPreference) {
            ((SeekBarPreference) bitratePreference).setProgress(savedBitrateKbps);
        }
    }

    private void showCurrentBitrate() {
        showBitrate(PreferenceConfiguration.readPreferences(activity).bitrate);
    }

    private void showBitrate(int bitrateKbps) {
        if (bitratePreference != null) {
            bitratePreference.setSummary(formatSummary(bitrateKbps,
                    activity.getString(R.string.suffix_seekbar_bitrate_mbps), originalSummary));
        }
    }

    // ---- Independent of Android ----

    /**
     * @param savedBitrateKbps bitrate before the change, or 0 if there was none, in which case the
     *                         default of Moonlight is respected
     */
    static boolean shouldRestore(int savedBitrateKbps, int currentBitrateKbps) {
        return savedBitrateKbps > 0 && currentBitrateKbps != savedBitrateKbps;
    }

    /** Formats with at most one decimal, like the dialog of the slider. */
    static String formatMbps(int bitrateKbps, String unit) {
        int tenths = (bitrateKbps + 50) / 100;
        String value = tenths % 10 == 0 ? String.valueOf(tenths / 10) : tenths / 10 + "." + tenths % 10;
        return value + " " + unit;
    }

    static String formatSummary(int bitrateKbps, String unit, CharSequence originalSummary) {
        String bitrate = formatMbps(bitrateKbps, unit);
        return originalSummary == null || originalSummary.length() == 0 ? bitrate : bitrate + " · " + originalSummary;
    }
}
