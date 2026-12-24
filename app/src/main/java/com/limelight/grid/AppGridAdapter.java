package com.limelight.grid;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.limelight.AppView;
import com.limelight.LimeLog;
import com.limelight.R;
import com.limelight.cwt.CwtCoverLoader;
import com.limelight.cwt.CwtGame;
import com.limelight.cwt.CwtGridContent;
import com.limelight.cwt.CwtLibraryFilter;
import com.limelight.grid.assets.CachedAppAssetLoader;
import com.limelight.grid.assets.DiskAssetLoader;
import com.limelight.grid.assets.MemoryAssetLoader;
import com.limelight.grid.assets.NetworkAssetLoader;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.preferences.PreferenceConfiguration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SuppressWarnings("unchecked")
public class AppGridAdapter extends GenericGridAdapter<AppView.AppObject> {
    private static final int ART_WIDTH_PX = 300;
    private static final int SMALL_WIDTH_DP = 100;
    private static final int LARGE_WIDTH_DP = 150;

    private final ComputerDetails computer;
    private final String uniqueId;
    private final boolean showHiddenApps;

    private CachedAppAssetLoader loader;
    private Set<Integer> hiddenAppIds = new HashSet<>();
    // Only apps from Sunshine. The CWT games are kept apart, because they have their own view.
    private ArrayList<AppView.AppObject> allApps = new ArrayList<>();
    private final ArrayList<CwtGame> cwtGames = new ArrayList<>();
    // Tiles of all the CWT games by ID, including those hidden by the filter
    private final Map<Long, AppView.AppObject> allCwtGames = new HashMap<>();
    private final AppView.AppObject cwtLibraryTile = AppView.AppObject.createCwtLibraryTile();
    private boolean cwtLibraryOpen;
    private int visibleCwtGameCount;
    private CwtLibraryFilter libraryFilter = CwtLibraryFilter.DEFAULT;
    // Null if the PC isn't linked with Centro Windows Total
    private CwtCoverLoader cwtCoverLoader;

    public AppGridAdapter(Context context, PreferenceConfiguration prefs, ComputerDetails computer, String uniqueId, boolean showHiddenApps) {
        super(context, getLayoutIdForPreferences(prefs));

        this.computer = computer;
        this.uniqueId = uniqueId;
        this.showHiddenApps = showHiddenApps;

        updateLayoutWithPreferences(context, prefs);
    }

    public void updateHiddenApps(Set<Integer> newHiddenAppIds, boolean hideImmediately) {
        this.hiddenAppIds.clear();
        this.hiddenAppIds.addAll(newHiddenAppIds);

        for (AppView.AppObject app : allApps) {
            app.isHidden = hiddenAppIds.contains(app.app.getAppId());
        }

        if (hideImmediately) {
            rebuildVisibleItems();
        }
        else {
            // Just show the correct UI indication
            notifyDataSetChanged();
        }
    }

    /** Must be called after renaming an app, since it may affect the order. */
    public void onAppRenamed() {
        rebuildVisibleItems();
    }

    private void rebuildVisibleItems() {
        sortList(allApps);
        List<AppView.AppObject> visibleApps = new ArrayList<>();
        for (AppView.AppObject app : allApps) {
            if (!app.isHidden || showHiddenApps) {
                visibleApps.add(app);
            }
        }

        List<AppView.AppObject> visibleGames = new ArrayList<>();
        for (CwtGame game : libraryFilter.apply(cwtGames)) {
            visibleGames.add(allCwtGames.get(game.id));
        }
        visibleCwtGameCount = visibleGames.size();

        itemList.clear();
        itemList.addAll(CwtGridContent.select(cwtLibraryOpen, visibleApps,
                cwtCoverLoader != null ? cwtLibraryTile : null, visibleGames));

        notifyDataSetChanged();
    }

    private static int getLayoutIdForPreferences(PreferenceConfiguration prefs) {
        if (prefs.smallIconMode) {
            return R.layout.app_grid_item_small;
        }
        else {
            return R.layout.app_grid_item;
        }
    }

    public void updateLayoutWithPreferences(Context context, PreferenceConfiguration prefs) {
        int dpi = context.getResources().getDisplayMetrics().densityDpi;
        int dp;

        if (prefs.smallIconMode) {
            dp = SMALL_WIDTH_DP;
        }
        else {
            dp = LARGE_WIDTH_DP;
        }

        double scalingDivisor = ART_WIDTH_PX / (dp * (dpi / 160.0));
        if (scalingDivisor < 1.0) {
            // We don't want to make them bigger before draw-time
            scalingDivisor = 1.0;
        }
        LimeLog.info("Art scaling divisor: " + scalingDivisor);

        if (loader != null) {
            // Cancel operations on the old loader
            cancelQueuedOperations();
        }

        this.loader = new CachedAppAssetLoader(computer, scalingDivisor,
                new NetworkAssetLoader(context, uniqueId),
                new MemoryAssetLoader(),
                new DiskAssetLoader(context),
                BitmapFactory.decodeResource(context.getResources(), R.drawable.no_app_image));

        // This will trigger the view to reload with the new layout
        setLayoutId(getLayoutIdForPreferences(prefs));
    }

    public void cancelQueuedOperations() {
        loader.cancelForegroundLoads();
        loader.cancelBackgroundLoads();
        loader.freeCacheMemory();
        if (cwtCoverLoader != null) {
            cwtCoverLoader.cancel();
        }
    }

    private static void sortList(List<AppView.AppObject> list) {
        Collections.sort(list, new Comparator<AppView.AppObject>() {
            @Override
            public int compare(AppView.AppObject lhs, AppView.AppObject rhs) {
                return lhs.app.getAppName().toLowerCase().compareTo(rhs.app.getAppName().toLowerCase());
            }
        });
    }

    public void addApp(AppView.AppObject app) {
        // Update hidden state
        app.isHidden = hiddenAppIds.contains(app.app.getAppId());

        // Always add the app to the all apps list
        allApps.add(app);

        if (showHiddenApps || !app.isHidden) {
            // Queue a request to fetch this bitmap into cache
            loader.queueCacheLoad(app.app);
        }

        rebuildVisibleItems();
    }

    public void removeApp(AppView.AppObject app) {
        allApps.remove(app);
        rebuildVisibleItems();
    }

    /** Apps from Sunshine, including those hidden by the user. */
    public List<AppView.AppObject> getSunshineApps() {
        return Collections.unmodifiableList(allApps);
    }

    /** Must only be called if the PC is linked, since it also shows the tile that opens the library. */
    public void setCwtCoverLoader(CwtCoverLoader cwtCoverLoader) {
        this.cwtCoverLoader = cwtCoverLoader;
        rebuildVisibleItems();
    }

    /** Switches between the apps from Sunshine and the CWT games. */
    public void setCwtLibraryOpen(boolean open) {
        cwtLibraryOpen = open;
        rebuildVisibleItems();
    }

    /** Requires a cover loader. */
    public void setCwtGames(List<CwtGame> games, long runningGameId) {
        cwtGames.clear();
        cwtGames.addAll(games);
        allCwtGames.clear();
        for (CwtGame game : games) {
            AppView.AppObject app = new AppView.AppObject(game);
            app.isRunning = game.id == runningGameId;
            allCwtGames.put(game.id, app);
        }
        cwtLibraryTile.isRunning = runningGameId != 0;
        rebuildVisibleItems();
    }

    /** Installed CWT games, including those hidden by the filter. */
    public List<CwtGame> getCwtGames() {
        return Collections.unmodifiableList(cwtGames);
    }

    public int getTotalCwtGameCount() {
        return cwtGames.size();
    }

    public int getVisibleCwtGameCount() {
        return visibleCwtGameCount;
    }

    public void setLibraryFilter(CwtLibraryFilter filter) {
        libraryFilter = filter;
        rebuildVisibleItems();
    }

    public void setRunningCwtGame(long runningGameId) {
        boolean updated = cwtLibraryTile.isRunning != (runningGameId != 0);
        cwtLibraryTile.isRunning = runningGameId != 0;
        for (AppView.AppObject app : allCwtGames.values()) {
            boolean isRunning = app.cwtGame.id == runningGameId;
            updated |= app.isRunning != isRunning;
            app.isRunning = isRunning;
        }
        if (updated) {
            notifyDataSetChanged();
        }
    }

    @Override
    public void clear() {
        super.clear();
        allApps.clear();
        cwtGames.clear();
        allCwtGames.clear();
        visibleCwtGameCount = 0;
    }

    @Override
    public void populateView(View parentView, ImageView imgView, ProgressBar prgView, TextView txtView, ImageView overlayView, AppView.AppObject obj) {
        if (obj.isCwtLibraryTile()) {
            cwtCoverLoader.detach(imgView);
            // Ending a fade out from the previous use of this view sets its image, so do it before setting ours.
            // Replacing the image also makes the asset loader forget about this view.
            imgView.clearAnimation();
            imgView.setImageResource(R.drawable.cwt_library_tile);
            imgView.setVisibility(View.VISIBLE);
            txtView.setText(R.string.cwt_tile_label);
            txtView.setVisibility(View.VISIBLE);
        }
        else if (obj.isCwtGame()) {
            cwtCoverLoader.populateImageView(obj.cwtGame, imgView, txtView);
        }
        else {
            if (cwtCoverLoader != null) {
                cwtCoverLoader.detach(imgView);
            }

            // Let the cached asset loader handle it
            loader.populateImageView(obj.app, imgView, txtView);
        }

        if (obj.isRunning) {
            // Show the play button overlay
            overlayView.setImageResource(R.drawable.ic_play);
            overlayView.setVisibility(View.VISIBLE);
        }
        else {
            // The text is below the overlay, so keep its space if the text can't cover the center of the image
            overlayView.setVisibility(obj.isCwtLibraryTile() ? View.INVISIBLE : View.GONE);
        }

        if (obj.isHidden) {
            parentView.setAlpha(0.40f);
        }
        else {
            parentView.setAlpha(1.0f);
        }
    }
}
