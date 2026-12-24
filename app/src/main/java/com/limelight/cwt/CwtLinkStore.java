package com.limelight.cwt;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.UUID;

/**
 * Persistent state of the link with Centro Windows Total. The preferences are private to the app
 * and excluded from backups by the app's existing backup rules.
 */
public final class CwtLinkStore {
    public static final String LINK_PREFERENCE_KEY = "cwt_link";
    public static final String FLOATING_BUTTONS_PREFERENCE_KEY = "checkbox_cwt_floating_buttons";

    private static final float DEFAULT_X = 0.92f;
    private static final float DEFAULT_Y = 0.08f;

    private final SharedPreferences prefs;
    private final SharedPreferences settings;

    public CwtLinkStore(Context context) {
        prefs = context.getSharedPreferences("CwtLink", Context.MODE_PRIVATE);
        settings = PreferenceManager.getDefaultSharedPreferences(context);
    }

    public boolean isLinked() {
        return !prefs.getString("credential", "").isEmpty();
    }

    String getHost() {
        return prefs.getString("host", "");
    }

    /** Identifies the linked PC in names of cache files. */
    String getLinkKey() {
        String fingerprint = prefs.getString("spki_fingerprint", "");
        return fingerprint.substring(0, Math.min(16, fingerprint.length()));
    }

    public String getPcName() {
        return prefs.getString("pc_name", "");
    }

    /** Identifies this installation to the PC. It stays the same when linking again. */
    public String getDeviceId() {
        String deviceId = prefs.getString("device_id", null);
        if (deviceId == null) {
            deviceId = UUID.randomUUID().toString();
            prefs.edit().putString("device_id", deviceId).apply();
        }
        return deviceId;
    }

    public void saveLink(CwtPairUri uri, String credential) {
        prefs.edit()
                .putString("host", uri.host)
                .putInt("port", uri.port)
                .putString("spki_fingerprint", uri.spkiFingerprint)
                .putString("pc_name", uri.pcName)
                .putString("credential", credential)
                .apply();
    }

    public void clearLink() {
        prefs.edit()
                .remove("host")
                .remove("port")
                .remove("spki_fingerprint")
                .remove("pc_name")
                .remove("credential")
                .apply();
    }

    /** Returns null if there's no link. */
    public CwtLinkClient createClient() {
        if (!isLinked()) {
            return null;
        }
        return new CwtLinkClient(
                prefs.getString("host", ""),
                prefs.getInt("port", 0),
                prefs.getString("spki_fingerprint", ""),
                getDeviceId() + "." + prefs.getString("credential", ""));
    }

    public boolean areFloatingButtonsEnabled() {
        return settings.getBoolean(FLOATING_BUTTONS_PREFERENCE_KEY, true);
    }

    /** Center of the floating buttons relative to the video, where 0 and 1 are its edges. */
    public float getButtonsX() {
        return prefs.getFloat("buttons_x", DEFAULT_X);
    }

    public float getButtonsY() {
        return prefs.getFloat("buttons_y", DEFAULT_Y);
    }

    public void saveButtonsPosition(float x, float y) {
        prefs.edit().putFloat("buttons_x", x).putFloat("buttons_y", y).apply();
    }
}
