package com.limelight;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.limelight.computers.ComputerManagerListener;
import com.limelight.computers.ComputerManagerService;
import com.limelight.cwt.CwtGame;
import com.limelight.cwt.CwtGameDetails;
import com.limelight.cwt.CwtLibrary;
import com.limelight.cwt.CwtLibraryFilterBar;
import com.limelight.grid.AppGridAdapter;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.AdapterFragment;
import com.limelight.ui.AdapterFragmentCallbacks;
import com.limelight.utils.CacheHelper;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.SpinnerDialog;
import com.limelight.utils.UiHelper;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ContextMenu;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ContextMenu.ContextMenuInfo;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.AdapterView.OnItemClickListener;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.AdapterView.AdapterContextMenuInfo;

import org.xmlpull.v1.XmlPullParserException;

public class AppView extends Activity implements AdapterFragmentCallbacks {
    private AppGridAdapter appGridAdapter;
    private String uuidString;
    private ShortcutHelper shortcutHelper;

    private ComputerDetails computer;
    private ComputerManagerService.ApplistPoller poller;
    private SpinnerDialog blockingLoadSpinner;
    private String lastRawApplist;
    private int lastRunningAppId;
    private boolean suspendGridUpdates;
    private boolean inForeground;
    private boolean showHiddenApps;
    private HashSet<Integer> hiddenAppIds = new HashSet<>();

    private CwtLibraryFilterBar libraryFilterBar;
    // Null if this PC isn't linked with Centro Windows Total
    private CwtLibrary cwtLibrary;
    private long runningCwtGameId;
    private boolean cwtLaunchInProgress;
    private AppObject contextMenuApp;
    private AlertDialog closeCwtGameDialog;
    private AlertDialog rateCwtGameDialog;

    private final static int START_OR_RESUME_ID = 1;
    private final static int QUIT_ID = 2;
    private final static int START_WITH_QUIT = 4;
    private final static int VIEW_DETAILS_ID = 5;
    private final static int CREATE_SHORTCUT_ID = 6;
    private final static int HIDE_APP_ID = 7;
    private final static int CWT_PLAY_ID = 8;
    private final static int CWT_RESUME_ID = 9;
    private final static int CWT_CLOSE_ID = 10;
    private final static int CWT_DETAILS_ID = 11;
    private final static int CWT_FAVORITE_ID = 12;
    private final static int CWT_RATE_ID = 13;

    public final static String HIDDEN_APPS_PREF_FILENAME = "HiddenApps";

    public final static String NAME_EXTRA = "Name";
    public final static String UUID_EXTRA = "UUID";
    public final static String NEW_PAIR_EXTRA = "NewPair";
    public final static String SHOW_HIDDEN_APPS_EXTRA = "ShowHiddenApps";

    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    ((ComputerManagerService.ComputerManagerBinder)binder);

            // Wait in a separate thread to avoid stalling the UI
            new Thread() {
                @Override
                public void run() {
                    // Wait for the binder to be ready
                    localBinder.waitForReady();

                    // Get the computer object
                    computer = localBinder.getComputer(uuidString);
                    if (computer == null) {
                        finish();
                        return;
                    }

                    // Add a launcher shortcut for this PC (forced, since this is user interaction)
                    shortcutHelper.createAppViewShortcut(computer, true, getIntent().getBooleanExtra(NEW_PAIR_EXTRA, false));
                    shortcutHelper.reportComputerShortcutUsed(computer);

                    try {
                        appGridAdapter = new AppGridAdapter(AppView.this,
                                PreferenceConfiguration.readPreferences(AppView.this),
                                computer, localBinder.getUniqueId(),
                                showHiddenApps);
                    } catch (Exception e) {
                        e.printStackTrace();
                        finish();
                        return;
                    }

                    appGridAdapter.updateHiddenApps(hiddenAppIds, true);

                    // Now make the binder visible. We must do this after appGridAdapter
                    // is set to prevent us from reaching updateUiWithServerinfo() and
                    // touching the appGridAdapter prior to initialization.
                    managerBinder = localBinder;

                    // Load the app grid with cached data (if possible).
                    // This must be done _before_ startComputerUpdates()
                    // so the initial serverinfo response can update the running
                    // icon.
                    populateAppGridWithCache();

                    // Start updates
                    startComputerUpdates();

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isChangingConfigurations()) {
                                return;
                            }

                            libraryFilterBar.setAdapter(appGridAdapter);
                            startCwtLibrary();

                            // Despite my best efforts to catch all conditions that could
                            // cause the activity to be destroyed when we try to commit
                            // I haven't been able to, so we have this try-catch block.
                            try {
                                getFragmentManager().beginTransaction()
                                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                                        .commitAllowingStateLoss();
                            } catch (IllegalStateException e) {
                                e.printStackTrace();
                            }
                        }
                    });
                }
            }.start();
        }

        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // If appGridAdapter is initialized, let it know about the configuration change.
        // If not, it will pick it up when it initializes.
        if (appGridAdapter != null) {
            // Update the app grid adapter to create grid items with the correct layout
            appGridAdapter.updateLayoutWithPreferences(this, PreferenceConfiguration.readPreferences(this));

            try {
                // Reinflate the app grid itself to pick up the layout change
                getFragmentManager().beginTransaction()
                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                        .commitAllowingStateLoss();
            } catch (IllegalStateException e) {
                e.printStackTrace();
            }
        }
    }

    private void startComputerUpdates() {
        // Don't start polling if we're not bound or in the foreground
        if (managerBinder == null || !inForeground) {
            return;
        }

        managerBinder.startPolling(new ComputerManagerListener() {
            @Override
            public void notifyComputerUpdated(final ComputerDetails details) {
                // Do nothing if updates are suspended
                if (suspendGridUpdates) {
                    return;
                }

                // Don't care about other computers
                if (!details.uuid.equalsIgnoreCase(uuidString)) {
                    return;
                }

                if (details.state == ComputerDetails.State.OFFLINE) {
                    // The PC is unreachable now
                    AppView.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            // Display a toast to the user and quit the activity
                            Toast.makeText(AppView.this, getResources().getText(R.string.lost_connection), Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });

                    return;
                }

                // Close immediately if the PC is no longer paired
                if (details.state == ComputerDetails.State.ONLINE && details.pairState != PairingManager.PairState.PAIRED) {
                    AppView.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            // Disable shortcuts referencing this PC for now
                            shortcutHelper.disableComputerShortcut(details,
                                    getResources().getString(R.string.scut_not_paired));

                            // Display a toast to the user and quit the activity
                            Toast.makeText(AppView.this, getResources().getText(R.string.scut_not_paired), Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });

                    return;
                }

                // App list is the same or empty
                if (details.rawAppList == null || details.rawAppList.equals(lastRawApplist)) {

                    // Let's check if the running app ID changed
                    if (details.runningGameId != lastRunningAppId) {
                        // Update the currently running game using the app ID
                        lastRunningAppId = details.runningGameId;
                        updateUiWithServerinfo(details);
                    }

                    return;
                }

                lastRunningAppId = details.runningGameId;
                lastRawApplist = details.rawAppList;

                try {
                    updateUiWithAppList(NvHTTP.getAppListByReader(new StringReader(details.rawAppList)));
                    updateUiWithServerinfo(details);

                    if (blockingLoadSpinner != null) {
                        blockingLoadSpinner.dismiss();
                        blockingLoadSpinner = null;
                    }
                } catch (XmlPullParserException | IOException e) {
                    e.printStackTrace();
                }
            }
        });

        if (poller == null) {
            poller = managerBinder.createAppListPoller(computer);
        }
        poller.start();
    }

    private void stopComputerUpdates() {
        if (poller != null) {
            poller.stop();
        }

        if (managerBinder != null) {
            managerBinder.stopPolling();
        }

        if (appGridAdapter != null) {
            appGridAdapter.cancelQueuedOperations();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Assume we're in the foreground when created to avoid a race
        // between binding to CMS and onResume()
        inForeground = true;

        shortcutHelper = new ShortcutHelper(this);

        UiHelper.setLocale(this);

        setContentView(R.layout.activity_app_view);

        // Allow floating expanded PiP overlays while browsing apps
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setShouldDockBigOverlays(false);
        }

        UiHelper.notifyNewRootView(this);

        showHiddenApps = getIntent().getBooleanExtra(SHOW_HIDDEN_APPS_EXTRA, false);
        uuidString = getIntent().getStringExtra(UUID_EXTRA);

        SharedPreferences hiddenAppsPrefs = getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE);
        for (String hiddenAppIdStr : hiddenAppsPrefs.getStringSet(uuidString, new HashSet<String>())) {
            hiddenAppIds.add(Integer.parseInt(hiddenAppIdStr));
        }

        String computerName = getIntent().getStringExtra(NAME_EXTRA);

        TextView label = findViewById(R.id.appListText);
        setTitle(computerName);
        label.setText(computerName);

        libraryFilterBar = new CwtLibraryFilterBar(this);

        // Bind to the computer manager service
        bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);
    }

    private void updateHiddenApps(boolean hideImmediately) {
        HashSet<String> hiddenAppIdStringSet = new HashSet<>();

        for (Integer hiddenAppId : hiddenAppIds) {
            hiddenAppIdStringSet.add(hiddenAppId.toString());
        }

        getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE)
                .edit()
                .putStringSet(uuidString, hiddenAppIdStringSet)
                .apply();

        appGridAdapter.updateHiddenApps(hiddenAppIds, hideImmediately);
    }

    private void populateAppGridWithCache() {
        try {
            // Try to load from cache
            lastRawApplist = CacheHelper.readInputStreamToString(CacheHelper.openCacheFileForInput(getCacheDir(), "applist", uuidString));
            List<NvApp> applist = NvHTTP.getAppListByReader(new StringReader(lastRawApplist));
            updateUiWithAppList(applist);
            LimeLog.info("Loaded applist from cache");
        } catch (IOException | XmlPullParserException e) {
            if (lastRawApplist != null) {
                LimeLog.warning("Saved applist corrupted: "+lastRawApplist);
                e.printStackTrace();
            }
            LimeLog.info("Loading applist from the network");
            // We'll need to load from the network
            loadAppsBlocking();
        }
    }

    private void loadAppsBlocking() {
        blockingLoadSpinner = SpinnerDialog.displayDialog(this, getResources().getString(R.string.applist_refresh_title),
                getResources().getString(R.string.applist_refresh_msg), true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        SpinnerDialog.closeDialogs(this);
        Dialog.closeDialogs();

        libraryFilterBar.destroy();
        if (closeCwtGameDialog != null) {
            closeCwtGameDialog.dismiss();
        }
        if (rateCwtGameDialog != null) {
            rateCwtGameDialog.dismiss();
        }
        if (cwtLibrary != null) {
            cwtLibrary.destroy();
            cwtLibrary = null;
        }

        if (managerBinder != null) {
            unbindService(serviceConnection);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this);

        inForeground = true;
        startComputerUpdates();

        if (cwtLibrary != null) {
            cwtLibrary.refresh();
        }
    }

    @Override
    // NOTE: This will NOT be called on Android 13+, where CwtLibraryFilterBar registers its own callback
    public void onBackPressed() {
        if (!libraryFilterBar.closeLibrary()) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();

        inForeground = false;
        stopComputerUpdates();
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);

        AdapterContextMenuInfo info = (AdapterContextMenuInfo) menuInfo;
        AppObject selectedApp = (AppObject) appGridAdapter.getItem(info.position);

        contextMenuApp = selectedApp;
        if (selectedApp.isCwtLibraryTile()) {
            return;
        }
        if (selectedApp.isCwtGame()) {
            createCwtContextMenu(menu, selectedApp);
            return;
        }

        menu.setHeaderTitle(selectedApp.app.getAppName());

        if (lastRunningAppId != 0) {
            if (lastRunningAppId == selectedApp.app.getAppId()) {
                menu.add(Menu.NONE, START_OR_RESUME_ID, 1, getResources().getString(R.string.applist_menu_resume));
                menu.add(Menu.NONE, QUIT_ID, 2, getResources().getString(R.string.applist_menu_quit));
            }
            else {
                menu.add(Menu.NONE, START_WITH_QUIT, 1, getResources().getString(R.string.applist_menu_quit_and_start));
            }
        }

        // Only show the hide checkbox if this is not the currently running app or it's already hidden
        if (lastRunningAppId != selectedApp.app.getAppId() || selectedApp.isHidden) {
            MenuItem hideAppItem = menu.add(Menu.NONE, HIDE_APP_ID, 3, getResources().getString(R.string.applist_menu_hide_app));
            hideAppItem.setCheckable(true);
            hideAppItem.setChecked(selectedApp.isHidden);
        }

        menu.add(Menu.NONE, VIEW_DETAILS_ID, 4, getResources().getString(R.string.applist_menu_details));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Only add an option to create shortcut if box art is loaded
            // and when we're in grid-mode (not list-mode).
            ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
            if (appImageView != null) {
                // We have a grid ImageView, so we must be in grid-mode
                BitmapDrawable drawable = (BitmapDrawable)appImageView.getDrawable();
                if (drawable != null && drawable.getBitmap() != null) {
                    // We have a bitmap loaded too
                    menu.add(Menu.NONE, CREATE_SHORTCUT_ID, 5, getResources().getString(R.string.applist_menu_scut));
                }
            }
        }
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        // The grid may have been rebuilt since the menu was opened, so don't use the position
        final AppObject app = contextMenuApp;
        if (app == null) {
            return super.onContextItemSelected(item);
        }
        if (app.isCwtGame()) {
            return onCwtContextItemSelected(item, app);
        }

        AdapterContextMenuInfo info = (AdapterContextMenuInfo) item.getMenuInfo();
        switch (item.getItemId()) {
            case START_WITH_QUIT:
                // Display a confirmation dialog first
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        ServerHelper.doStart(AppView.this, app.app, computer, managerBinder);
                    }
                }, null);
                return true;

            case START_OR_RESUME_ID:
                // Resume is the same as start for us
                ServerHelper.doStart(AppView.this, app.app, computer, managerBinder);
                return true;

            case QUIT_ID:
                // Display a confirmation dialog first
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        suspendGridUpdates = true;
                        ServerHelper.doQuit(AppView.this, computer,
                                app.app, managerBinder, new Runnable() {
                            @Override
                            public void run() {
                                // Trigger a poll immediately
                                suspendGridUpdates = false;
                                if (poller != null) {
                                    poller.pollNow();
                                }
                            }
                        });
                    }
                }, null);
                return true;

            case VIEW_DETAILS_ID:
                Dialog.displayDialog(AppView.this, getResources().getString(R.string.title_details), app.app.toString(), false);
                return true;

            case HIDE_APP_ID:
                if (item.isChecked()) {
                    // Transitioning hidden to shown
                    hiddenAppIds.remove(app.app.getAppId());
                }
                else {
                    // Transitioning shown to hidden
                    hiddenAppIds.add(app.app.getAppId());
                }
                updateHiddenApps(false);
                return true;

            case CREATE_SHORTCUT_ID:
                ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
                Bitmap appBits = ((BitmapDrawable)appImageView.getDrawable()).getBitmap();
                shortcutHelper.createPinnedGameShortcut(computer, app.app, appBits, new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(AppView.this, getResources().getString(R.string.unable_to_pin_shortcut), Toast.LENGTH_LONG).show();
                    }
                });
                return true;

            default:
                return super.onContextItemSelected(item);
        }
    }

    private void startCwtLibrary() {
        if (isDestroyed()) {
            return;
        }
        if (cwtLibrary != null) {
            cwtLibrary.destroy();
        }

        cwtLibrary = CwtLibrary.create(this, computer, new CwtLibrary.Listener() {
            @Override
            public void onGamesChanged(List<CwtGame> games) {
                appGridAdapter.setCwtGames(games, runningCwtGameId);
            }

            @Override
            public void onRunningGameChanged(long gameId) {
                runningCwtGameId = gameId;
                appGridAdapter.setRunningCwtGame(gameId);
            }

            @Override
            public void onRefreshFinished() {
                libraryFilterBar.onLibraryLoaded();
            }

            @Override
            public void onLibraryForbidden() {
                Toast.makeText(AppView.this, R.string.cwt_library_forbidden, Toast.LENGTH_LONG).show();
            }
        });
        if (cwtLibrary != null) {
            appGridAdapter.setCwtCoverLoader(cwtLibrary.getCoverLoader());
            if (inForeground) {
                cwtLibrary.refresh();
            }
        }
    }

    private void createCwtContextMenu(ContextMenu menu, AppObject game) {
        menu.setHeaderTitle(game.cwtGame.name);
        if (game.isRunning) {
            menu.add(Menu.NONE, CWT_RESUME_ID, 1, R.string.cwt_resume);
            menu.add(Menu.NONE, CWT_CLOSE_ID, 2, R.string.cwt_close_game);
        }
        else {
            menu.add(Menu.NONE, CWT_PLAY_ID, 1, R.string.cwt_play);
        }
        menu.add(Menu.NONE, CWT_FAVORITE_ID, 3,
                game.cwtGame.favorite ? R.string.cwt_favorite_remove : R.string.cwt_favorite_add);
        menu.add(Menu.NONE, CWT_RATE_ID, 4, R.string.cwt_rate);
        menu.add(Menu.NONE, CWT_DETAILS_ID, 5, R.string.title_details);
    }

    private boolean onCwtContextItemSelected(MenuItem item, AppObject game) {
        switch (item.getItemId()) {
            case CWT_PLAY_ID:
                playCwtGame(game);
                return true;

            case CWT_RESUME_ID:
                streamDesktop(new DesktopAction() {
                    @Override
                    public void run(NvApp desktopApp) {
                        ServerHelper.doStart(AppView.this, desktopApp, computer, managerBinder);
                    }
                });
                return true;

            case CWT_CLOSE_ID:
                confirmCloseCwtGame(game.cwtGame);
                return true;

            case CWT_FAVORITE_ID:
                if (cwtLibrary != null) {
                    cwtLibrary.setFavorite(game.cwtGame, !game.cwtGame.favorite, this::showCwtError);
                }
                return true;

            case CWT_RATE_ID:
                rateCwtGameDialog = CwtGameDetails.showRatingDialog(this, game.cwtGame, rating -> {
                    if (cwtLibrary != null) {
                        cwtLibrary.setRating(game.cwtGame, rating, this::showCwtError);
                    }
                });
                return true;

            case CWT_DETAILS_ID:
                Dialog.displayDialog(this, getResources().getString(R.string.title_details),
                        CwtGameDetails.describe(this, game.cwtGame), false);
                return true;

            default:
                return super.onContextItemSelected(item);
        }
    }

    private void showCwtError(String error) {
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        }
    }

    private void playCwtGame(final AppObject game) {
        if (cwtLaunchInProgress) {
            return;
        }

        streamDesktop(new DesktopAction() {
            @Override
            public void run(final NvApp desktopApp) {
                // The confirmation dialog may have been shown twice
                if (cwtLaunchInProgress || cwtLibrary == null) {
                    return;
                }

                cwtLaunchInProgress = true;
                Toast.makeText(AppView.this, getString(R.string.cwt_opening, game.cwtGame.name),
                        Toast.LENGTH_SHORT).show();
                cwtLibrary.launch(game.cwtGame, game.isRunning, new CwtLibrary.CommandListener() {
                    @Override
                    public void onFinished(String error) {
                        cwtLaunchInProgress = false;
                        if (error != null) {
                            Toast.makeText(AppView.this, error, Toast.LENGTH_LONG).show();
                        }
                        else if (inForeground && !isFinishing() && managerBinder != null) {
                            // Otherwise the user left while the PC was answering
                            ServerHelper.doStart(AppView.this, desktopApp, computer, managerBinder);
                        }
                    }
                });
            }
        });
    }

    private interface DesktopAction {
        void run(NvApp desktopApp);
    }

    /** Runs the action if the desktop can be streamed, asking first if that quits another app. */
    private void streamDesktop(final DesktopAction action) {
        NvApp desktopApp = null;
        for (AppObject app : appGridAdapter.getSunshineApps()) {
            if (app.app.getAppName().equalsIgnoreCase("Desktop")) {
                desktopApp = app.app;
                break;
            }
            else if (desktopApp == null) {
                desktopApp = app.app;
            }
        }
        if (desktopApp == null) {
            Toast.makeText(this, R.string.cwt_no_sunshine_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        if (managerBinder == null || computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            // Don't launch a game that can't be streamed
            Toast.makeText(this, R.string.pair_pc_offline, Toast.LENGTH_SHORT).show();
            return;
        }

        if (lastRunningAppId != 0 && lastRunningAppId != desktopApp.getAppId()) {
            final NvApp finalDesktopApp = desktopApp;
            UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                @Override
                public void run() {
                    action.run(finalDesktopApp);
                }
            }, null);
        }
        else {
            action.run(desktopApp);
        }
    }

    private void confirmCloseCwtGame(final CwtGame game) {
        closeCwtGameDialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.cwt_close_title, game.name))
                .setMessage(R.string.cwt_close_game_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.cwt_close_game, (dialog, which) -> {
                    if (cwtLibrary == null) {
                        return;
                    }
                    Toast.makeText(this, R.string.cwt_closing, Toast.LENGTH_SHORT).show();
                    cwtLibrary.closeGame(game, error -> {
                        if (error != null) {
                            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .show();
    }

    private void updateUiWithServerinfo(final ComputerDetails details) {
        AppView.this.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                boolean updated = false;

                    // Look through our current app list to tag the running app
                for (AppObject existingApp : new ArrayList<>(appGridAdapter.getSunshineApps())) {
                    // There can only be one or zero apps running.
                    if (existingApp.isRunning &&
                            existingApp.app.getAppId() == details.runningGameId) {
                        // This app was running and still is, so we're done now
                        return;
                    }
                    else if (existingApp.app.getAppId() == details.runningGameId) {
                        // This app wasn't running but now is
                        existingApp.isRunning = true;
                        updated = true;
                    }
                    else if (existingApp.isRunning) {
                        // This app was running but now isn't
                        existingApp.isRunning = false;
                        updated = true;
                    }
                    else {
                        // This app wasn't running and still isn't
                    }
                }

                if (updated) {
                    appGridAdapter.notifyDataSetChanged();
                }
            }
        });
    }

    private void updateUiWithAppList(final List<NvApp> appList) {
        AppView.this.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                boolean renamed = false;

                // First handle app updates and additions
                for (NvApp app : appList) {
                    boolean foundExistingApp = false;

                    // Try to update an existing app in the list first
                    for (AppObject existingApp : new ArrayList<>(appGridAdapter.getSunshineApps())) {
                        if (existingApp.app.getAppId() == app.getAppId()) {
                            // Found the app; update its properties
                            if (!existingApp.app.getAppName().equals(app.getAppName())) {
                                existingApp.app.setAppName(app.getAppName());
                                renamed = true;
                            }

                            foundExistingApp = true;
                            break;
                        }
                    }

                    if (!foundExistingApp) {
                        // This app must be new
                        appGridAdapter.addApp(new AppObject(app));

                        // We could have a leftover shortcut from last time this PC was paired
                        // or if this app was removed then added again. Enable those shortcuts
                        // again if present.
                        shortcutHelper.enableAppShortcut(computer, app);
                    }
                }

                // Next handle app removals
                for (AppObject existingApp : new ArrayList<>(appGridAdapter.getSunshineApps())) {
                    boolean foundExistingApp = false;

                    // Check if this app is in the latest list
                    for (NvApp app : appList) {
                        if (existingApp.app.getAppId() == app.getAppId()) {
                            foundExistingApp = true;
                            break;
                        }
                    }

                    // This app was removed in the latest app list
                    if (!foundExistingApp) {
                        shortcutHelper.disableAppShortcut(computer, existingApp.app, "App removed from PC");
                        appGridAdapter.removeApp(existingApp);
                    }
                }

                if (renamed) {
                    appGridAdapter.onAppRenamed();
                }
            }
        });
    }

    @Override
    public int getAdapterFragmentLayoutId() {
        return PreferenceConfiguration.readPreferences(AppView.this).smallIconMode ?
                    R.layout.app_grid_view_small : R.layout.app_grid_view;
    }

    @Override
    public void receiveAbsListView(AbsListView listView) {
        listView.setAdapter(appGridAdapter);
        listView.setOnItemClickListener(new OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> arg0, View arg1, int pos,
                                    long id) {
                AppObject app = (AppObject) appGridAdapter.getItem(pos);
                if (app.isCwtLibraryTile()) {
                    libraryFilterBar.openLibrary();
                    return;
                }
                if (app.isCwtGame()) {
                    playCwtGame(app);
                    return;
                }

                // Only open the context menu if something is running, otherwise start it
                if (lastRunningAppId != 0) {
                    openContextMenu(arg1);
                } else {
                    ServerHelper.doStart(AppView.this, app.app, computer, managerBinder);
                }
            }
        });
        UiHelper.applyStatusBarPadding(listView);
        registerForContextMenu(listView);
        libraryFilterBar.setListView(listView);
    }

    /**
     * Tile of the grid: an app from Sunshine, a game from Centro Windows Total or the tile that
     * opens the library with those games.
     */
    public static class AppObject {
        /** Only for a Sunshine app, null otherwise. */
        public final NvApp app;
        /** Only for a CWT game, null otherwise. */
        public final CwtGame cwtGame;
        public boolean isRunning;
        public boolean isHidden;

        private AppObject() {
            this.app = null;
            this.cwtGame = null;
        }

        public static AppObject createCwtLibraryTile() {
            return new AppObject();
        }

        public AppObject(NvApp app) {
            if (app == null) {
                throw new IllegalArgumentException("app must not be null");
            }
            this.app = app;
            this.cwtGame = null;
        }

        public AppObject(CwtGame cwtGame) {
            if (cwtGame == null) {
                throw new IllegalArgumentException("cwtGame must not be null");
            }
            this.app = null;
            this.cwtGame = cwtGame;
        }

        public boolean isCwtGame() {
            return cwtGame != null;
        }

        public boolean isCwtLibraryTile() {
            return app == null && cwtGame == null;
        }

        @Override
        public String toString() {
            if (isCwtLibraryTile()) {
                return "CWT";
            }
            return isCwtGame() ? cwtGame.name : app.getAppName();
        }
    }
}
