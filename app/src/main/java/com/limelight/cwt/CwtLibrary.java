package com.limelight.cwt;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.limelight.LimeLog;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.utils.CacheHelper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Installed games of the PC linked with Centro Windows Total, for the app grid. All methods must be
 * called on the main thread, which is also where the listeners are called.
 */
public final class CwtLibrary {
    private static final long REFRESH_AFTER_CLOSE_MS = 1500;

    public interface Listener {
        void onGamesChanged(List<CwtGame> games);

        /** @param gameId 0 if no game is running */
        void onRunningGameChanged(long gameId);

        /** Called after each request to the PC, even if it failed. */
        void onRefreshFinished();

        /** Called at most once. */
        void onLibraryForbidden();
    }

    public interface CommandListener {
        /** @param error user-visible explanation, or null if the PC accepted the command */
        void onFinished(String error);
    }

    private interface Command {
        CwtLinkClient.CommandResult run();
    }

    private final Context context;
    private final CwtLinkStore store;
    private final CwtLinkClient client;
    private final CwtCoverLoader coverLoader;
    private final Listener listener;
    private final File cacheFile;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService refreshExecutor = Executors.newSingleThreadExecutor();
    private final Runnable refreshRunnable = this::refresh;
    private boolean destroyed;

    // Only used by the refresh thread
    private boolean cacheLoaded;
    private boolean forbiddenReported;
    private String etag = "";

    /** Returns null if the given PC isn't linked with Centro Windows Total. */
    public static CwtLibrary create(Context context, ComputerDetails computer, Listener listener) {
        CwtLinkStore store = new CwtLinkStore(context);
        if (!store.isLinked()) {
            return null;
        }
        if (!CwtLibraryHelper.isSamePc(store.getHost(), store.getPcName(), computer.name,
                getAddress(computer.activeAddress), getAddress(computer.localAddress),
                getAddress(computer.manualAddress), getAddress(computer.remoteAddress))) {
            LimeLog.info("Centro Windows Total is linked to another PC");
            return null;
        }
        return new CwtLibrary(context, store, listener);
    }

    private static String getAddress(ComputerDetails.AddressTuple address) {
        return address != null ? address.address : null;
    }

    private CwtLibrary(Context context, CwtLinkStore store, Listener listener) {
        this.context = context;
        this.store = store;
        this.listener = listener;
        client = store.createClient();
        coverLoader = new CwtCoverLoader(context, client, store.getLinkKey());
        cacheFile = new File(context.getCacheDir(), "cwt_library/" + store.getLinkKey() + ".json");
    }

    public CwtCoverLoader getCoverLoader() {
        return coverLoader;
    }

    /** Must be called each time the grid is shown. */
    public void refresh() {
        handler.removeCallbacks(refreshRunnable);
        coverLoader.resume();
        refreshExecutor.execute(this::refreshBlocking);
    }

    public void destroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        coverLoader.destroy();
        refreshExecutor.execute(client::close);
        refreshExecutor.shutdown();
    }

    /**
     * Launches a game on the virtual monitor, unless it's already running.
     *
     * @param seemsRunning whether the game was the running one in the last refresh
     */
    public void launch(CwtGame game, boolean seemsRunning, CommandListener commandListener) {
        runCommand(() -> {
            if (seemsRunning && isStillRunning(game.id)) {
                return null;
            }

            CwtMonitor monitor = null;
            try {
                monitor = CwtLibraryHelper.selectStreamMonitor(client.fetchMonitors());
            } catch (IOException e) {
                LimeLog.warning("Unable to get the monitors from CWT: " + e);
            }
            // Read each time, because the user may change it in Settings while the grid is open
            boolean migrateWindows = monitor != null && store.isMigrateWindowsEnabled();
            boolean makePrimary = monitor != null && !migrateWindows;
            // Moonlight already shows its own floating buttons
            return client.launchGame(game.id, monitor != null ? monitor.id : null, makePrimary, migrateWindows,
                    "hide");
        }, commandListener);
    }

    public void closeGame(CwtGame game, CommandListener commandListener) {
        runCommand(() -> client.sendCommand("close_game", game.id), error -> {
            // The game takes a moment to close its window
            handler.postDelayed(refreshRunnable, REFRESH_AFTER_CLOSE_MS);
            commandListener.onFinished(error);
        });
    }

    public void setFavorite(CwtGame game, boolean favorite, CommandListener commandListener) {
        updateMeta(game, favorite, null, commandListener);
    }

    /** @param rating tenths of a star, from 0 to 50, or CwtGame.NO_RATING to remove it */
    public void setRating(CwtGame game, int rating, CommandListener commandListener) {
        updateMeta(game, null, rating, commandListener);
    }

    private void updateMeta(CwtGame game, Boolean favorite, Integer rating, CommandListener commandListener) {
        runCommand(() -> client.updateGameMeta(game.id, favorite, rating), error -> {
            if (error == null) {
                refresh();
            }
            commandListener.onFinished(error);
        });
    }

    private void runCommand(Command command, CommandListener commandListener) {
        new Thread(() -> {
            CwtLinkClient.CommandResult result = command.run();
            String error = result == null || result.isAccepted() ? null :
                    CwtTexts.describe(context, result.code, result.message);
            post(() -> commandListener.onFinished(error));
        }, "CWT command").start();
    }

    private void post(Runnable runnable) {
        handler.post(() -> {
            if (!destroyed) {
                runnable.run();
            }
        });
    }

    // ---- Background threads ----

    private boolean isStillRunning(long gameId) {
        try {
            return client.fetchLive().gameId == gameId;
        } catch (IOException e) {
            // Trust the last known state, because streaming may work even if CWT doesn't
            return true;
        }
    }

    private void refreshBlocking() {
        if (!cacheLoaded) {
            cacheLoaded = true;
            loadCache();
        }

        try {
            refreshRunningGame();
            refreshLibrary();
        } catch (IOException e) {
            // Expected if the PC is off or on another network. The grid works without CWT.
            LimeLog.info("Unable to refresh the CWT library: " + e);
        }
        post(listener::onRefreshFinished);
    }

    private void refreshRunningGame() throws IOException {
        long gameId = 0;
        try {
            gameId = client.fetchLive().gameId;
        } catch (CwtLinkClient.CwtException e) {
            // It has its own permission, so the library may still be available
            LimeLog.info("CWT live state not available: " + e.code);
        }
        final long finalGameId = gameId;
        post(() -> listener.onRunningGameChanged(finalGameId));
    }

    private void refreshLibrary() throws IOException {
        CwtLibraryResult library;
        try {
            library = client.fetchLibrary(etag);
        } catch (CwtLinkClient.CwtException e) {
            LimeLog.info("CWT library not available: " + e.code);
            switch (e.code) {
                case "forbidden":
                    if (!forbiddenReported) {
                        forbiddenReported = true;
                        post(listener::onLibraryForbidden);
                    }
                    clearLibrary();
                    break;
                case "unauthorized":
                case "revoked":
                    clearLibrary();
                    break;
            }
            return;
        }

        if (!library.notModified) {
            etag = library.etag;
            publish(library);
            saveCache(library.json);
        }
    }

    private void publish(CwtLibraryResult library) {
        List<CwtGame> games = CwtLibraryHelper.filterAndSortInstalled(library.games);
        post(() -> listener.onGamesChanged(games));
    }

    /** The PC withdrew the access to its library. */
    private void clearLibrary() {
        etag = "";
        cacheFile.delete();
        post(() -> listener.onGamesChanged(Collections.emptyList()));
    }

    private void loadCache() {
        if (!cacheFile.exists()) {
            return;
        }
        try (InputStream in = new FileInputStream(cacheFile)) {
            ByteArrayOutputStream json = new ByteArrayOutputStream();
            CacheHelper.writeInputStreamToOutputStream(in, json, CwtLinkClient.MAX_LIBRARY_BYTES + 1);
            CwtLibraryResult library = CwtLinkClient.parseLibrary(json.toString("UTF-8"));
            etag = library.etag;
            publish(library);
        } catch (IOException | IllegalArgumentException e) {
            LimeLog.warning("Unable to read the cached CWT library: " + e);
            cacheFile.delete();
        }
    }

    private void saveCache(String json) {
        File temporary = new File(cacheFile.getPath() + ".tmp");
        temporary.getParentFile().mkdirs();
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(json.getBytes("UTF-8"));
            }
            if (!temporary.renameTo(cacheFile)) {
                throw new IOException("Unable to rename the cache");
            }
        } catch (IOException e) {
            LimeLog.warning("Unable to cache the CWT library: " + e);
            temporary.delete();
        }
    }
}
