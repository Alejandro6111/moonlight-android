package com.limelight.cwt;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating capture, clip and close game buttons shown over the stream, backed by Centro Windows
 * Total. All methods must be called on the main thread.
 */
public final class CwtFloatingOverlay {
    private static final int PILL_BACKGROUND = 0xD81D2428;
    private static final int STATUS_BACKGROUND = 0xDC1D2428;
    private static final int BORDER = 0xC75F6B71;
    private static final int ERROR = 0xFFF0506E;

    private static final long LIVE_POLL_INTERVAL_MS = 3000;
    private static final long LIVE_REFRESH_AFTER_COMMAND_MS = 350;
    private static final long CAPTURE_CONFIRMATION_MS = 1200;
    private static final long STATUS_DURATION_MS = 3500;

    private final Activity activity;
    private final FrameLayout root;
    private final View videoView;
    private final String sunshineAppName;
    private final Runnable quitSunshineApp;

    private final CwtLinkStore store;
    private final CwtLinkClient client;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // One thread, so a poll can never report a state older than the last command's
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final CwtFloatingPill pill;
    private final CwtIconButton captureButton;
    private final CwtIconButton clipButton;
    private final TextView clipTimerView;
    private final TextView statusView;
    private AlertDialog closeDialog;

    private float relativeX, relativeY;
    private boolean connected, resumed, hiddenForPip, destroyed;
    private boolean commandInProgress;
    private boolean recordingClip;
    private long clipStartTime;
    private long activeGameId;
    private String activeGameName = "";
    private String lastLiveError;

    private final Runnable pollLiveRunnable = this::pollLive;
    private final Runnable hideStatusRunnable;
    private final Runnable resetCaptureRunnable;
    private final Runnable clipTimerRunnable = this::updateClipTimer;
    private final View.OnLayoutChangeListener layoutListener =
            (v, l, t, r, b, oldL, oldT, oldR, oldB) -> positionViews();

    /**
     * @param videoView the view with the video, whose parent will contain the buttons
     * @param sunshineAppName name of the app started by Sunshine, or null if unknown
     * @param quitSunshineApp quits the app through Sunshine and ends the stream
     */
    public CwtFloatingOverlay(Activity activity, View videoView, String sunshineAppName, Runnable quitSunshineApp) {
        this.activity = activity;
        this.videoView = videoView;
        this.root = (FrameLayout) videoView.getParent();
        this.sunshineAppName = sunshineAppName;
        this.quitSunshineApp = quitSunshineApp;

        store = new CwtLinkStore(activity);
        client = store.createClient();
        relativeX = store.getButtonsX();
        relativeY = store.getButtonsY();

        pill = new CwtFloatingPill(activity, new CwtFloatingPill.DragListener() {
            @Override
            public void onDrag(float left, float top) {
                dragTo(left, top);
            }

            @Override
            public void onDragFinished() {
                store.saveButtonsPosition(relativeX, relativeY);
            }
        });
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(4), dp(4), dp(4), dp(4));

        captureButton = addButton(CwtIconButton.Icon.CAMERA, v -> capture());
        clipButton = addButton(CwtIconButton.Icon.RECORD, v -> toggleClip());

        clipTimerView = new TextView(activity);
        clipTimerView.setTypeface(Typeface.MONOSPACE);
        clipTimerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clipTimerView.setTextColor(CwtIconButton.CORAL);
        clipTimerView.setPadding(dp(6), 0, dp(6), 0);
        clipTimerView.setVisibility(View.GONE);
        pill.addView(clipTimerView);

        CwtIconButton closeButton = addButton(CwtIconButton.Icon.POWER, v -> confirmCloseGame());
        closeButton.setContentDescription(activity.getString(R.string.cwt_close_game));

        statusView = new TextView(activity);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setMaxLines(2);
        statusView.setEllipsize(TextUtils.TruncateAt.END);
        statusView.setPadding(dp(12), dp(6), dp(12), dp(6));
        statusView.setClickable(false);
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusView.setVisibility(View.GONE);

        hideStatusRunnable = () -> statusView.setVisibility(View.GONE);
        resetCaptureRunnable = this::showCaptureIcon;

        showCaptureIcon();
        showClipState();
        pill.setVisibility(View.GONE);

        // Stay above the on-screen controls, which are added again each time they are configured
        pill.setZ(1);
        statusView.setZ(1);
        pill.setOutlineProvider(null);
        statusView.setOutlineProvider(null);

        root.addView(pill, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));
        root.addView(statusView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        root.addOnLayoutChangeListener(layoutListener);
        videoView.addOnLayoutChangeListener(layoutListener);
        pill.addOnLayoutChangeListener(layoutListener);
    }

    public void onStreamStarted() {
        connected = true;
        updateActiveState();
    }

    public void onResume() {
        resumed = true;
        updateActiveState();
    }

    public void onPause() {
        resumed = false;
        updateActiveState();
    }

    public void setHiddenForPip(boolean hidden) {
        hiddenForPip = hidden;
        if (hidden) {
            handler.removeCallbacks(hideStatusRunnable);
            statusView.setVisibility(View.GONE);
        }
        updateActiveState();
    }

    public void destroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        if (closeDialog != null) {
            closeDialog.dismiss();
        }
        if (client != null) {
            executor.execute(client::close);
        }
        // Lets a command that was already sent finish
        executor.shutdown();
    }

    private CwtIconButton addButton(CwtIconButton.Icon icon, View.OnClickListener listener) {
        CwtIconButton button = new CwtIconButton(activity, icon);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
        if (pill.getChildCount() > 0) {
            params.leftMargin = dp(4);
        }
        pill.addView(button, params);
        return button;
    }

    private void updateActiveState() {
        pill.setVisibility(connected && !hiddenForPip ? View.VISIBLE : View.GONE);

        handler.removeCallbacks(pollLiveRunnable);
        handler.removeCallbacks(clipTimerRunnable);
        if (isPolling()) {
            handler.post(pollLiveRunnable);
        }
        if (resumed && recordingClip) {
            updateClipTimer();
        }
    }

    // ---- State of the PC ----

    private boolean isPolling() {
        return connected && resumed && client != null && !destroyed;
    }

    private void pollLive() {
        executor.execute(() -> {
            CwtLinkClient.LiveState live = null;
            String error = null;
            try {
                live = client.fetchLive();
            } catch (CwtLinkClient.CwtException e) {
                error = CwtTexts.describe(activity, e.code, e.getMessage());
            } catch (IOException e) {
                // Expected with a flaky network. Using the buttons will report it.
            }

            final CwtLinkClient.LiveState finalLive = live;
            final String finalError = error;
            handler.post(() -> onLiveResult(finalLive, finalError));
        });
    }

    private void onLiveResult(CwtLinkClient.LiveState live, String error) {
        if (!isPolling()) {
            return;
        }

        if (live != null) {
            lastLiveError = null;
            activeGameId = live.gameId;
            activeGameName = live.gameName;
            // A command that is still queued will change this state
            if (!commandInProgress) {
                setRecordingClip(live.recordingClip);
            }
        }
        else if (error != null && !error.equals(lastLiveError)) {
            // Only report each problem once rather than every 3 seconds
            lastLiveError = error;
            showStatus(error, true);
        }

        handler.removeCallbacks(pollLiveRunnable);
        handler.postDelayed(pollLiveRunnable, LIVE_POLL_INTERVAL_MS);
    }

    // ---- Commands ----

    private void capture() {
        sendCommand("capture_game", activeGameId, R.string.cwt_capturing, () -> {
            captureButton.setIcon(CwtIconButton.Icon.CHECK, true, activity.getString(R.string.cwt_capture));
            handler.removeCallbacks(resetCaptureRunnable);
            handler.postDelayed(resetCaptureRunnable, CAPTURE_CONFIRMATION_MS);
        });
    }

    private void toggleClip() {
        final boolean start = !recordingClip;
        sendCommand(start ? "start_clip" : "stop_clip", activeGameId,
                start ? R.string.cwt_clip_starting : R.string.cwt_clip_saving,
                () -> setRecordingClip(start));
    }

    private void confirmCloseGame() {
        if (closeDialog != null && closeDialog.isShowing()) {
            return;
        }

        // Close the game named in the dialog, even if the active one changes meanwhile
        final long gameId = activeGameId;
        String name = !activeGameName.isEmpty() ? activeGameName : sunshineAppName;

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(name != null && !name.isEmpty() ?
                        activity.getString(R.string.cwt_close_title, name) :
                        activity.getString(R.string.cwt_close_title_unknown))
                .setMessage(client != null ? R.string.cwt_close_message : R.string.cwt_close_message_not_linked)
                .setNeutralButton(R.string.cwt_quit_sunshine, (dialog, which) -> quitSunshineApp.run())
                .setNegativeButton(android.R.string.cancel, null);
        if (client != null) {
            builder.setPositiveButton(R.string.cwt_close_game, (dialog, which) ->
                    sendCommand("close_game", gameId, R.string.cwt_closing, () -> {}));
        }
        closeDialog = builder.show();
    }

    private void sendCommand(final String kind, final long gameId, int progressText, final Runnable onCompleted) {
        if (client == null) {
            showStatus(activity.getString(R.string.cwt_not_linked), true);
            return;
        }
        if (commandInProgress) {
            showStatus(activity.getString(R.string.cwt_busy), false);
            return;
        }

        commandInProgress = true;
        showStatus(activity.getString(progressText), false);
        executor.execute(() -> {
            final CwtLinkClient.CommandResult result = client.sendCommand(kind, gameId);
            handler.post(() -> onCommandResult(result, onCompleted));
        });
    }

    private void onCommandResult(CwtLinkClient.CommandResult result, Runnable onCompleted) {
        if (destroyed) {
            return;
        }

        commandInProgress = false;
        if (result.isCompleted()) {
            onCompleted.run();
        }

        boolean problem = result.isError() || CwtLinkClient.ERROR_NO_RESPONSE.equals(result.code);
        String text;
        if (problem) {
            text = CwtTexts.describe(activity, result.code, result.message);
        }
        else {
            text = !result.message.isEmpty() ? result.message : activity.getString(R.string.cwt_done);
        }
        showStatus(text, problem);

        if (isPolling()) {
            handler.removeCallbacks(pollLiveRunnable);
            handler.postDelayed(pollLiveRunnable, LIVE_REFRESH_AFTER_COMMAND_MS);
        }
    }

    // ---- Presentation ----

    private void showCaptureIcon() {
        captureButton.setIcon(CwtIconButton.Icon.CAMERA, false, activity.getString(R.string.cwt_capture));
    }

    private void setRecordingClip(boolean recording) {
        if (recordingClip != recording) {
            recordingClip = recording;
            clipStartTime = SystemClock.elapsedRealtime();
            showClipState();
        }
    }

    private void showClipState() {
        clipButton.setIcon(recordingClip ? CwtIconButton.Icon.STOP : CwtIconButton.Icon.RECORD, recordingClip,
                activity.getString(recordingClip ? R.string.cwt_clip_stop : R.string.cwt_clip_start));
        clipTimerView.setVisibility(recordingClip ? View.VISIBLE : View.GONE);
        pill.setBackground(createBackground(PILL_BACKGROUND,
                recordingClip ? CwtIconButton.CORAL : BORDER, recordingClip ? 1.5f : 1));

        handler.removeCallbacks(clipTimerRunnable);
        if (recordingClip) {
            updateClipTimer();
        }
    }

    private void updateClipTimer() {
        long elapsedMs = SystemClock.elapsedRealtime() - clipStartTime;
        long seconds = elapsedMs / 1000;
        clipTimerView.setText(String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60));
        handler.postDelayed(clipTimerRunnable, 1000 - elapsedMs % 1000);
    }

    private void showStatus(String text, boolean error) {
        if (hiddenForPip) {
            return;
        }
        statusView.setText(text);
        statusView.setTextColor(error ? ERROR : CwtIconButton.PAPER);
        statusView.setBackground(createBackground(STATUS_BACKGROUND, error ? ERROR : BORDER, 1));
        statusView.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideStatusRunnable);
        handler.postDelayed(hideStatusRunnable, STATUS_DURATION_MS);
    }

    private GradientDrawable createBackground(int color, int borderColor, float borderDp) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(4));
        background.setStroke(Math.max(1, Math.round(borderDp * activity.getResources().getDisplayMetrics().density)),
                borderColor);
        return background;
    }

    // ---- Position ----

    private void positionViews() {
        if (pill.getWidth() == 0 || videoView.getWidth() == 0) {
            return;
        }

        int[] safe = getSafeArea();
        placePill(safe,
                videoView.getX() + relativeX * videoView.getWidth() - pill.getWidth() / 2f,
                videoView.getY() + relativeY * videoView.getHeight() - pill.getHeight() / 2f);
        statusView.setTranslationY(safe[1]);

        // This runs during layout, so only request another one if something changed
        int maxWidth = Math.max(0, safe[2] - safe[0]);
        if (statusView.getMaxWidth() != maxWidth) {
            statusView.post(() -> statusView.setMaxWidth(maxWidth));
        }
    }

    private void dragTo(float left, float top) {
        placePill(getSafeArea(), left, top);
        relativeX = (pill.getX() + pill.getWidth() / 2f - videoView.getX()) / Math.max(1, videoView.getWidth());
        relativeY = (pill.getY() + pill.getHeight() / 2f - videoView.getY()) / Math.max(1, videoView.getHeight());
    }

    private void placePill(int[] safe, float left, float top) {
        pill.setX(Math.max(safe[0], Math.min(left, safe[2] - pill.getWidth())));
        pill.setY(Math.max(safe[1], Math.min(top, safe[3] - pill.getHeight())));
    }

    /** Left, top, right and bottom of the area without cutouts, in the root's coordinates. */
    private int[] getSafeArea() {
        int margin = dp(6);
        int left = 0, top = 0, right = 0, bottom = 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowInsets insets = root.getRootWindowInsets();
            DisplayCutout cutout = insets != null ? insets.getDisplayCutout() : null;
            if (cutout != null) {
                // The root may already be laid out inside part of the cutout's insets
                int[] location = new int[2];
                root.getLocationInWindow(location);
                View window = root.getRootView();
                left = Math.max(0, cutout.getSafeInsetLeft() - location[0]);
                top = Math.max(0, cutout.getSafeInsetTop() - location[1]);
                right = Math.max(0, cutout.getSafeInsetRight() -
                        (window.getWidth() - location[0] - root.getWidth()));
                bottom = Math.max(0, cutout.getSafeInsetBottom() -
                        (window.getHeight() - location[1] - root.getHeight()));
            }
        }

        return new int[] {
                left + margin, top + margin,
                root.getWidth() - right - margin, root.getHeight() - bottom - margin
        };
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
