package com.limelight.cwt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.preference.Preference;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.limelight.R;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Behavior of the preference that links this device with Centro Windows Total. */
public final class CwtLinkSettings {
    private final Activity activity;
    private final Preference preference;
    private final CwtLinkStore store;
    private final CwtBitrateGuard bitrateGuard;

    private AlertDialog dialog;
    private AtomicBoolean pairingCancelled;

    public CwtLinkSettings(Activity activity, Preference preference) {
        this.activity = activity;
        this.preference = preference;
        this.store = new CwtLinkStore(activity);
        this.bitrateGuard = new CwtBitrateGuard(activity, preference.getPreferenceManager());

        preference.setOnPreferenceClickListener(clicked -> {
            if (store.isLinked()) {
                showUnlinkDialog();
            }
            else {
                showCodeDialog();
            }
            return true;
        });
        updateSummary();
    }

    /** Must be called when the settings are destroyed. */
    public void destroy() {
        bitrateGuard.destroy();
        cancelPairing();
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }

    private void updateSummary() {
        preference.setSummary(store.isLinked() ?
                activity.getString(R.string.cwt_summary_linked, store.getPcName()) :
                activity.getString(R.string.cwt_summary_not_linked));
    }

    private void showUnlinkDialog() {
        dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.cwt_summary_linked, store.getPcName()))
                .setMessage(R.string.cwt_unlink_message)
                .setPositiveButton(R.string.cwt_unlink, (d, which) -> {
                    store.clearLink();
                    updateSummary();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCodeDialog() {
        final EditText codeView = new EditText(activity);
        codeView.setHint("cwtlink://pair?…");
        codeView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI |
                InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        codeView.setMaxLines(5);

        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        FrameLayout container = new FrameLayout(activity);
        container.setPadding(padding, 0, padding, 0);
        container.addView(codeView);

        final AlertDialog codeDialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.cwt_title_link)
                .setMessage(R.string.cwt_link_message)
                .setView(container)
                .setPositiveButton(R.string.cwt_link, null)
                .setNeutralButton(R.string.cwt_paste, null)
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        dialog = codeDialog;

        // Set after showing so that these buttons don't dismiss the dialog by themselves
        codeDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            CharSequence text = readClipboard();
            if (text != null) {
                codeView.setText(text);
                codeView.setSelection(codeView.length());
            }
            else {
                codeView.setError(activity.getString(R.string.cwt_clipboard_empty));
            }
        });
        codeDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                CwtPairUri uri = CwtPairUri.parse(codeView.getText().toString(), System.currentTimeMillis());
                codeDialog.dismiss();
                startPairing(uri);
            } catch (CwtPairUri.InvalidCodeException e) {
                codeView.setError(CwtTexts.describe(activity, e.error));
                codeView.requestFocus();
            }
        });
    }

    private CharSequence readClipboard() {
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            return null;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(activity);
        return text == null || text.length() == 0 ? null : text;
    }

    private void startPairing(final CwtPairUri uri) {
        cancelPairing();
        final AtomicBoolean cancelled = pairingCancelled = new AtomicBoolean();

        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.cwt_title_link)
                .setMessage(activity.getString(R.string.cwt_pairing, uri.pcName))
                .setNegativeButton(android.R.string.cancel, (d, which) -> cancelled.set(true))
                .setCancelable(false)
                .show();

        final String deviceId = store.getDeviceId();
        new Thread(() -> {
            String credential = null;
            String error = null;
            try {
                credential = CwtLinkClient.pair(uri, deviceId, "Moonlight CWT (" + Build.MODEL + ")", cancelled);
            } catch (CwtLinkClient.CwtException e) {
                error = CwtTexts.describe(activity, e.code, e.getMessage());
            } catch (IOException e) {
                error = activity.getString(R.string.cwt_error_unreachable);
            } catch (InterruptedException e) {
                return;
            }

            final String finalCredential = credential;
            final String finalError = error;
            activity.runOnUiThread(() -> onPairingFinished(uri, cancelled, finalCredential, finalError));
        }, "CWT pairing").start();
    }

    private void onPairingFinished(CwtPairUri uri, AtomicBoolean cancelled, String credential, String error) {
        if (cancelled.get()) {
            return;
        }

        if (credential != null) {
            store.saveLink(uri, credential);
            updateSummary();
        }

        dialog.dismiss();
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.cwt_title_link)
                .setMessage(credential != null ? activity.getString(R.string.cwt_summary_linked, uri.pcName) : error)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void cancelPairing() {
        if (pairingCancelled != null) {
            pairingCancelled.set(true);
        }
    }
}
