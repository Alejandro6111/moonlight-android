package com.limelight.cwt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.database.DataSetObserver;
import android.graphics.Insets;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.DisplayCutout;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.cwt.CwtLibraryFilter.PlayFilter;
import com.limelight.cwt.CwtLibraryFilter.RatingFilter;
import com.limelight.cwt.CwtLibraryFilter.SortOrder;
import com.limelight.cwt.CwtLibraryFilter.SourceCount;
import com.limelight.grid.AppGridAdapter;

import java.util.List;

/**
 * Search, order and filters above the app grid. It owns the current filter and applies it to the
 * adapter. All methods must be called on the main thread.
 */
public final class CwtLibraryFilterBar {
    private final Activity activity;
    private final CwtLinkStore store;

    private final TextView countText;
    private final View searchButton;
    private final TextView sortButton;
    private final View searchRow;
    private final EditText searchText;
    private final View chips;
    private final View favoritesChip;
    private final View playedChip;
    private final View unplayedChip;
    private final TextView storeChip;
    private final TextView ratingChip;
    private final View clearChip;
    private final View emptyState;

    private final DataSetObserver adapterObserver = new DataSetObserver() {
        @Override
        public void onChanged() {
            updateViews();
        }
    };

    private CwtLibraryFilter filter;
    // Null until the PC is known
    private AppGridAdapter adapter;
    // Null until the grid is shown
    private AbsListView listView;
    // An empty grid can't take the initial focus
    private boolean focusGridWhenFilled;
    private AlertDialog dialog;

    /** The layout of the activity must be already set. */
    public CwtLibraryFilterBar(Activity activity) {
        this.activity = activity;
        store = new CwtLinkStore(activity);
        filter = store.loadLibraryFilter();

        countText = activity.findViewById(R.id.cwtGameCount);
        searchButton = activity.findViewById(R.id.cwtSearchButton);
        sortButton = activity.findViewById(R.id.cwtSortButton);
        searchRow = activity.findViewById(R.id.cwtSearchRow);
        searchText = activity.findViewById(R.id.cwtSearchText);
        chips = activity.findViewById(R.id.cwtFilterChips);
        favoritesChip = activity.findViewById(R.id.cwtFilterFavorites);
        playedChip = activity.findViewById(R.id.cwtFilterPlayed);
        unplayedChip = activity.findViewById(R.id.cwtFilterUnplayed);
        storeChip = activity.findViewById(R.id.cwtFilterStore);
        ratingChip = activity.findViewById(R.id.cwtFilterRating);
        clearChip = activity.findViewById(R.id.cwtFilterClear);
        emptyState = activity.findViewById(R.id.cwtEmptyState);

        searchButton.setOnClickListener(view -> setSearchOpen(searchRow.getVisibility() != View.VISIBLE));
        activity.findViewById(R.id.cwtSearchClear).setOnClickListener(view -> {
            if (searchText.length() > 0) {
                searchText.setText("");
            }
            else {
                setSearchOpen(false);
            }
        });
        searchText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable text) {
                if (!filter.query.contentEquals(text)) {
                    setFilter(filter.withQuery(text.toString()));
                }
            }
        });
        searchText.setOnEditorActionListener((view, actionId, event) -> {
            hideKeyboard();
            focusGrid();
            return true;
        });

        sortButton.setOnClickListener(view -> showSortDialog());
        favoritesChip.setOnClickListener(view -> setFilter(filter.withOnlyFavorites(!filter.onlyFavorites)));
        playedChip.setOnClickListener(view -> togglePlayFilter(PlayFilter.PLAYED));
        unplayedChip.setOnClickListener(view -> togglePlayFilter(PlayFilter.UNPLAYED));
        storeChip.setOnClickListener(view -> showStoreDialog());
        ratingChip.setOnClickListener(view -> showRatingDialog());
        clearChip.setOnClickListener(view -> clearFilters());
        activity.findViewById(R.id.cwtEmptyStateClear).setOnClickListener(view -> clearFilters());

        avoidDisplayCutout(activity.findViewById(R.id.cwtFilterBar));
        updateViews();
    }

    /** Applies the filter to the adapter, now and each time it changes. */
    public void setAdapter(AppGridAdapter adapter) {
        if (this.adapter != null) {
            this.adapter.unregisterDataSetObserver(adapterObserver);
        }
        this.adapter = adapter;
        adapter.registerDataSetObserver(adapterObserver);
        adapter.setLibraryFilter(filter);
    }

    /** Must be called each time the grid is created, with its adapter already set. */
    public void setListView(AbsListView listView) {
        this.listView = listView;
        // The grid is created again when rotating the device, which may happen while typing
        if (!searchText.hasFocus()) {
            focusGridWhenFilled = !listView.requestFocus() && listView.getCount() == 0;
        }
    }

    public void destroy() {
        if (dialog != null) {
            dialog.dismiss();
        }
        if (adapter != null) {
            adapter.unregisterDataSetObserver(adapterObserver);
            adapter = null;
        }
    }

    // ---- Filter ----

    private void setFilter(CwtLibraryFilter newFilter) {
        filter = newFilter;
        // Setting the same values again, as when typing a search, doesn't write to disk
        store.saveLibraryFilter(filter);
        focusGridWhenFilled = false;
        if (adapter == null) {
            updateViews();
            return;
        }

        // This updates the views too
        adapter.setLibraryFilter(filter);
        if (listView != null) {
            listView.setSelection(0);
        }
    }

    private void togglePlayFilter(PlayFilter playFilter) {
        setFilter(filter.withPlayFilter(filter.playFilter == playFilter ? PlayFilter.ALL : playFilter));
    }

    private void clearFilters() {
        setFilter(filter.clearFilters());
        // The filter already has no search, so this doesn't apply it again
        searchText.setText("");
        // The button that was pressed is now hidden
        hideKeyboard();
        focusGrid();
    }

    // ---- Views ----

    private void updateViews() {
        int gameCount = adapter != null ? adapter.getTotalCwtGameCount() : 0;
        int visibleGameCount = adapter != null ? adapter.getVisibleCwtGameCount() : 0;

        countText.setVisibility(gameCount > 0 ? View.VISIBLE : View.GONE);
        countText.setText(filter.hasActiveFilters() ?
                activity.getString(R.string.cwt_game_count_filtered, visibleGameCount, gameCount) :
                activity.getString(R.string.cwt_game_count, gameCount));

        searchButton.setSelected(filter.hasQuery());
        String sortLabel = activity.getString(getSortLabel(filter.sortOrder));
        sortButton.setText(sortLabel);
        sortButton.setContentDescription(activity.getString(R.string.cwt_sort_description, sortLabel));

        chips.setVisibility(gameCount > 0 ? View.VISIBLE : View.GONE);
        if (gameCount > 0) {
            updateChips(adapter.getCwtGames());
        }

        CwtLibraryFilter effectiveFilter = gameCount > 0 ? filter : filter.withoutCwtOnlyFilters();
        boolean empty = adapter != null && adapter.getCount() == 0 && effectiveFilter.hasActiveFilters();
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);

        if (focusGridWhenFilled && adapter != null && adapter.getCount() > 0) {
            focusGridWhenFilled = false;
            focusGrid();
        }
    }

    private void updateChips(List<CwtGame> games) {
        favoritesChip.setSelected(filter.onlyFavorites);
        playedChip.setSelected(filter.playFilter == PlayFilter.PLAYED);
        unplayedChip.setSelected(filter.playFilter == PlayFilter.UNPLAYED);

        // An active filter is always shown, even if the library no longer has anything to choose from
        boolean storeActive = !filter.source.isEmpty();
        storeChip.setVisibility(storeActive || CwtLibraryFilter.collectSources(games).size() >= 2 ?
                View.VISIBLE : View.GONE);
        storeChip.setSelected(storeActive);
        storeChip.setText(storeActive ?
                activity.getString(R.string.cwt_filter_store_value, CwtLibraryFilter.formatSourceName(filter.source)) :
                activity.getString(R.string.cwt_filter_store));

        boolean ratingActive = filter.ratingFilter != RatingFilter.ALL;
        ratingChip.setVisibility(ratingActive || CwtLibraryFilter.hasAnyRating(games) ? View.VISIBLE : View.GONE);
        ratingChip.setSelected(ratingActive);
        ratingChip.setText(ratingActive ?
                activity.getString(R.string.cwt_filter_rating_value,
                        activity.getString(getRatingLabel(filter.ratingFilter, true))) :
                activity.getString(R.string.cwt_filter_rating));

        clearChip.setVisibility(filter.hasActiveFilters() ? View.VISIBLE : View.GONE);
    }

    private void setSearchOpen(boolean open) {
        if (open) {
            searchRow.setVisibility(View.VISIBLE);
            searchText.requestFocus();
            // The keyboard is only shown for a view that already has a size
            searchText.post(() -> getInputMethodManager().showSoftInput(searchText, InputMethodManager.SHOW_IMPLICIT));
        }
        else {
            hideKeyboard();
            // Otherwise the focus may go anywhere when using a D-pad
            searchButton.requestFocus();
            searchRow.setVisibility(View.GONE);
        }
    }

    private void hideKeyboard() {
        getInputMethodManager().hideSoftInputFromWindow(searchText.getWindowToken(), 0);
    }

    private InputMethodManager getInputMethodManager() {
        return (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private void focusGrid() {
        if (listView != null) {
            listView.requestFocus();
        }
    }

    /** In landscape, the camera would cover the name of the PC or the buttons on the other side. */
    private static void avoidDisplayCutout(View bar) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return;
        }
        bar.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            DisplayCutout cutout = windowInsets.getDisplayCutout();
            // UiHelper.notifyNewRootView() already applies the tappable insets
            Insets applied = windowInsets.getTappableElementInsets();
            view.setPadding(cutout != null ? Math.max(0, cutout.getSafeInsetLeft() - applied.left) : 0, 0,
                    cutout != null ? Math.max(0, cutout.getSafeInsetRight() - applied.right) : 0, 0);
            return windowInsets;
        });
    }

    // ---- Dialogs ----

    private void showSortDialog() {
        SortOrder[] orders = SortOrder.values();
        String[] labels = new String[orders.length];
        for (int i = 0; i < orders.length; i++) {
            labels[i] = activity.getString(getSortLabel(orders[i]));
        }
        showChoices(R.string.cwt_sort_title, labels, filter.sortOrder.ordinal(),
                which -> filter.withSortOrder(orders[which]));
    }

    private void showStoreDialog() {
        if (adapter == null) {
            return;
        }
        List<CwtGame> games = adapter.getCwtGames();
        List<SourceCount> sources = CwtLibraryFilter.collectSources(games);
        int checked = 0;
        for (int i = 0; i < sources.size(); i++) {
            if (sources.get(i).source.equals(filter.source)) {
                checked = i + 1;
            }
        }
        if (checked == 0 && !filter.source.isEmpty()) {
            // The library no longer has games from the chosen store
            sources.add(new SourceCount(filter.source, 0));
            checked = sources.size();
        }

        String[] labels = new String[sources.size() + 1];
        labels[0] = activity.getString(R.string.cwt_filter_store_all, games.size());
        for (int i = 0; i < sources.size(); i++) {
            SourceCount source = sources.get(i);
            labels[i + 1] = activity.getString(R.string.cwt_filter_store_count,
                    CwtLibraryFilter.formatSourceName(source.source), source.count);
        }
        showChoices(R.string.cwt_filter_store, labels, checked,
                which -> filter.withSource(which == 0 ? "" : sources.get(which - 1).source));
    }

    private void showRatingDialog() {
        RatingFilter[] ratings = RatingFilter.values();
        String[] labels = new String[ratings.length];
        for (int i = 0; i < ratings.length; i++) {
            labels[i] = activity.getString(getRatingLabel(ratings[i], false));
        }
        showChoices(R.string.cwt_filter_rating, labels, filter.ratingFilter.ordinal(),
                which -> filter.withRatingFilter(ratings[which]));
    }

    private interface Choice {
        CwtLibraryFilter apply(int which);
    }

    private void showChoices(int title, String[] labels, int checked, Choice choice) {
        if (dialog != null) {
            dialog.dismiss();
        }
        dialog = new AlertDialog.Builder(activity, R.style.CwtDialog)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked, (choices, which) -> {
                    choices.dismiss();
                    setFilter(choice.apply(which));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static int getSortLabel(SortOrder sortOrder) {
        switch (sortOrder) {
            case NAME_ASC:
                return R.string.cwt_sort_name_asc;
            case NAME_DESC:
                return R.string.cwt_sort_name_desc;
            case LAST_PLAYED:
                return R.string.cwt_sort_last_played;
            case PLAYTIME_DESC:
                return R.string.cwt_sort_playtime_desc;
            case PLAYTIME_ASC:
                return R.string.cwt_sort_playtime_asc;
            case RATING_DESC:
                return R.string.cwt_sort_rating;
            case ADDED_DESC:
                return R.string.cwt_sort_added;
            default:
                return R.string.cwt_sort_favorites;
        }
    }

    private static int getRatingLabel(RatingFilter ratingFilter, boolean concise) {
        switch (ratingFilter) {
            case FOUR_PLUS:
                return concise ? R.string.cwt_filter_rating_four_short : R.string.cwt_filter_rating_four;
            case THREE_PLUS:
                return concise ? R.string.cwt_filter_rating_three_short : R.string.cwt_filter_rating_three;
            case RATED:
                return R.string.cwt_filter_rating_rated;
            case UNRATED:
                return R.string.cwt_filter_rating_unrated;
            default:
                return R.string.cwt_filter_rating_any;
        }
    }
}
