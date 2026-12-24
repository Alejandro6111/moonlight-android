package com.limelight.cwt;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What the user wants to see in the app grid and in which order. Immutable and independent of
 * Android.
 */
public final class CwtLibraryFilter {
    // Must be declared before DEFAULT, which uses it
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final int FOUR_STARS = 40;
    private static final int THREE_STARS = 30;

    // The keys are persisted, so they must never change. Games without a rating or a date go last.
    public enum SortOrder {
        FAVORITES_NAME("favorites_name", (lhs, rhs) -> Boolean.compare(rhs.favorite, lhs.favorite)),
        NAME_ASC("name_asc", (lhs, rhs) -> 0),
        NAME_DESC("name_desc", (lhs, rhs) -> compareNames(rhs, lhs)),
        LAST_PLAYED("last_played", (lhs, rhs) ->
                Long.compare(Math.max(0, rhs.lastPlayedMs), Math.max(0, lhs.lastPlayedMs))),
        PLAYTIME_DESC("playtime_desc", (lhs, rhs) -> Long.compare(rhs.playtimeMs, lhs.playtimeMs)),
        PLAYTIME_ASC("playtime_asc", (lhs, rhs) -> Long.compare(lhs.playtimeMs, rhs.playtimeMs)),
        RATING_DESC("rating_desc", (lhs, rhs) ->
                Integer.compare(Math.max(CwtGame.NO_RATING, rhs.rating), Math.max(CwtGame.NO_RATING, lhs.rating))),
        ADDED_DESC("added_desc", (lhs, rhs) ->
                Long.compare(Math.max(0, rhs.addedMs), Math.max(0, lhs.addedMs)));

        public final String key;
        // Ties are resolved by name and then by ID
        private final Comparator<CwtGame> comparator;

        SortOrder(String key, Comparator<CwtGame> comparator) {
            this.key = key;
            this.comparator = comparator;
        }

        public static SortOrder fromKey(String key) {
            for (SortOrder value : values()) {
                if (value.key.equals(key)) {
                    return value;
                }
            }
            return FAVORITES_NAME;
        }
    }

    public enum PlayFilter {
        ALL("all"),
        PLAYED("played"),
        UNPLAYED("unplayed");

        public final String key;

        PlayFilter(String key) {
            this.key = key;
        }

        public static PlayFilter fromKey(String key) {
            for (PlayFilter value : values()) {
                if (value.key.equals(key)) {
                    return value;
                }
            }
            return ALL;
        }

        private boolean matches(CwtGame game) {
            boolean played = game.playtimeMs > 0 || game.lastPlayedMs > 0;
            switch (this) {
                case PLAYED:
                    return played;
                case UNPLAYED:
                    return !played;
                default:
                    return true;
            }
        }
    }

    public enum RatingFilter {
        ALL("all"),
        FOUR_PLUS("4plus"),
        THREE_PLUS("3plus"),
        RATED("rated"),
        UNRATED("unrated");

        public final String key;

        RatingFilter(String key) {
            this.key = key;
        }

        public static RatingFilter fromKey(String key) {
            for (RatingFilter value : values()) {
                if (value.key.equals(key)) {
                    return value;
                }
            }
            return ALL;
        }

        private boolean matches(CwtGame game) {
            switch (this) {
                case FOUR_PLUS:
                    return game.rating >= FOUR_STARS;
                case THREE_PLUS:
                    return game.rating >= THREE_STARS;
                case RATED:
                    return game.rating >= 0;
                case UNRATED:
                    return game.rating < 0;
                default:
                    return true;
            }
        }
    }

    /** Store of the library and how many games come from it. */
    public static final class SourceCount {
        /** Normalized as in {@link CwtLibraryFilter#source}. */
        public final String source;
        public final int count;

        SourceCount(String source, int count) {
            this.source = source;
            this.count = count;
        }
    }

    public static final CwtLibraryFilter DEFAULT = new CwtLibraryFilter(
            SortOrder.FAVORITES_NAME, false, PlayFilter.ALL, RatingFilter.ALL, "", "");

    public final SortOrder sortOrder;
    public final boolean onlyFavorites;
    public final PlayFilter playFilter;
    public final RatingFilter ratingFilter;
    /** Lowercase key of the store, or empty for all of them. */
    public final String source;
    /** Search text as typed by the user. It's never persisted. */
    public final String query;

    private final String searchQuery;

    private CwtLibraryFilter(SortOrder sortOrder, boolean onlyFavorites, PlayFilter playFilter,
                             RatingFilter ratingFilter, String source, String query) {
        this.sortOrder = sortOrder;
        this.onlyFavorites = onlyFavorites;
        this.playFilter = playFilter;
        this.ratingFilter = ratingFilter;
        this.source = normalizeSource(source);
        this.query = query != null ? query : "";
        this.searchQuery = normalizeText(this.query.trim());
    }

    public CwtLibraryFilter withSortOrder(SortOrder sortOrder) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    public CwtLibraryFilter withOnlyFavorites(boolean onlyFavorites) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    public CwtLibraryFilter withPlayFilter(PlayFilter playFilter) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    public CwtLibraryFilter withRatingFilter(RatingFilter ratingFilter) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    /** @param source key of the store, or an empty string for all of them */
    public CwtLibraryFilter withSource(String source) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    public CwtLibraryFilter withQuery(String query) {
        return new CwtLibraryFilter(sortOrder, onlyFavorites, playFilter, ratingFilter, source, query);
    }

    /** Shows everything again, in the same order. */
    public CwtLibraryFilter clearFilters() {
        return DEFAULT.withSortOrder(sortOrder);
    }

    /** Keeps only the order and the search, which also make sense without CWT games. */
    public CwtLibraryFilter withoutCwtOnlyFilters() {
        return clearFilters().withQuery(query);
    }

    public boolean hasActiveFilters() {
        return hasCwtOnlyFilters() || hasQuery();
    }

    /** Whether there are filters that no app from Sunshine can match. */
    public boolean hasCwtOnlyFilters() {
        return onlyFavorites || playFilter != PlayFilter.ALL || ratingFilter != RatingFilter.ALL || !source.isEmpty();
    }

    public boolean hasQuery() {
        return !query.trim().isEmpty();
    }

    /** Returns a new list with the installed games that match, in order. */
    public List<CwtGame> apply(List<CwtGame> installedGames) {
        List<CwtGame> result = new ArrayList<>();
        for (CwtGame game : installedGames) {
            if (game.installed && matches(game)) {
                result.add(game);
            }
        }
        Collections.sort(result, (lhs, rhs) -> {
            int order = sortOrder.comparator.compare(lhs, rhs);
            if (order == 0) {
                order = compareNames(lhs, rhs);
            }
            return order != 0 ? order : Long.compare(lhs.id, rhs.id);
        });
        return result;
    }

    private boolean matches(CwtGame game) {
        return (!onlyFavorites || game.favorite) &&
                playFilter.matches(game) &&
                ratingFilter.matches(game) &&
                (source.isEmpty() || source.equals(normalizeSource(game.source))) &&
                (!hasQuery() || matchesQuery(game.name) || matchesQuery(game.sortName) ||
                        matchesQuery(game.source) || matchesQuery(formatSourceName(game.source)));
    }

    /** Whether the text contains the search, ignoring case and diacritics. */
    public boolean matchesQuery(String text) {
        return searchQuery.isEmpty() || normalizeText(text).contains(searchQuery);
    }

    public boolean matchesSunshineApp(String appName) {
        return !hasCwtOnlyFilters() && matchesQuery(appName);
    }

    /** Stores of the given games, starting with the one that has the most. */
    public static List<SourceCount> collectSources(List<CwtGame> installedGames) {
        Map<String, Integer> counts = new HashMap<>();
        for (CwtGame game : installedGames) {
            String source = normalizeSource(game.source);
            if (!source.isEmpty()) {
                Integer count = counts.get(source);
                counts.put(source, count == null ? 1 : count + 1);
            }
        }

        List<SourceCount> sources = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            sources.add(new SourceCount(entry.getKey(), entry.getValue()));
        }
        Collections.sort(sources, (lhs, rhs) -> lhs.count != rhs.count ? Integer.compare(rhs.count, lhs.count) :
                formatSourceName(lhs.source).compareToIgnoreCase(formatSourceName(rhs.source)));
        return sources;
    }

    public static boolean hasAnyRating(List<CwtGame> installedGames) {
        for (CwtGame game : installedGames) {
            if (game.rating >= 0) {
                return true;
            }
        }
        return false;
    }

    public static String formatSourceName(String source) {
        String key = normalizeSource(source);
        switch (key) {
            case "":
                return "";
            case "steam":
                return "Steam";
            case "epic":
                return "Epic Games";
            case "gog":
                return "GOG";
            case "xbox":
                return "Xbox";
            case "manual":
                return "Manual";
            case "ea":
                return "EA";
            case "ubisoft":
                return "Ubisoft";
            case "battlenet":
                return "Battle.net";
            case "itch":
                return "itch.io";
            case "f95zone":
                return "F95Zone";
            default:
                return key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
        }
    }

    private static int compareNames(CwtGame lhs, CwtGame rhs) {
        return getSortName(lhs).compareToIgnoreCase(getSortName(rhs));
    }

    private static String getSortName(CwtGame game) {
        return game.sortName.isEmpty() ? game.name : game.sortName;
    }

    private static String normalizeSource(String source) {
        return source == null ? "" : source.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("");
    }
}
