package com.limelight.cwt;

import com.limelight.cwt.CwtLibraryFilter.PlayFilter;
import com.limelight.cwt.CwtLibraryFilter.RatingFilter;
import com.limelight.cwt.CwtLibraryFilter.SortOrder;
import com.limelight.cwt.CwtLibraryFilter.SourceCount;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class CwtLibraryFilterTest {
    private static final CwtLibraryFilter DEFAULT = CwtLibraryFilter.DEFAULT;

    // ---- Order ----

    @Test
    public void sortsFavoritesFirstByDefault() {
        assertSame(SortOrder.FAVORITES_NAME, DEFAULT.sortOrder);
        assertOrder(SortOrder.FAVORITES_NAME, Arrays.asList(
                new Game(1).name("Zelda"),
                new Game(2).name("The Witcher").sortName("Witcher"),
                new Game(8).name("Apex"),
                new Game(3).name("apex"),
                new Game(5).name("tetris").favorite(),
                new Game(6).name("Balatro").favorite()),
                6, 5, 3, 8, 2, 1);
    }

    @Test
    public void sortsByName() {
        List<Game> games = Arrays.asList(
                new Game(1).name("Zelda").favorite(),
                new Game(2).name("The Witcher").sortName("Witcher"),
                new Game(8).name("Apex"),
                new Game(3).name("apex"),
                new Game(5).name("tetris"));
        assertOrder(SortOrder.NAME_ASC, games, 3, 8, 5, 2, 1);
        // Only the names are reversed, not the tie-break
        assertOrder(SortOrder.NAME_DESC, games, 1, 2, 5, 3, 8);
    }

    @Test
    public void sortsByLastPlayed() {
        assertOrder(SortOrder.LAST_PLAYED, Arrays.asList(
                new Game(1).name("C"),
                new Game(2).name("B").lastPlayed(100),
                new Game(3).name("A").lastPlayed(-5),
                new Game(4).name("Z").lastPlayed(300),
                new Game(6).name("A").lastPlayed(100),
                new Game(5).name("a").lastPlayed(100),
                new Game(7).name("B")),
                4, 5, 6, 2, 3, 7, 1);
    }

    @Test
    public void sortsByPlaytime() {
        List<Game> games = Arrays.asList(
                new Game(1).name("C").playtime(10),
                new Game(2).name("The B").sortName("B").playtime(10),
                new Game(3).name("Z").playtime(500),
                new Game(4).name("M"),
                new Game(6).name("C").playtime(10));
        assertOrder(SortOrder.PLAYTIME_DESC, games, 3, 2, 1, 6, 4);
        assertOrder(SortOrder.PLAYTIME_ASC, games, 4, 2, 1, 6, 3);
    }

    @Test
    public void sortsByRatingWithUnratedLast() {
        assertOrder(SortOrder.RATING_DESC, Arrays.asList(
                new Game(1).name("B"),
                new Game(2).name("Z").rating(0),
                new Game(3).name("Y").rating(50),
                new Game(4).name("X").rating(35),
                new Game(7).name("C").rating(35),
                new Game(6).name("C").rating(35),
                new Game(5).name("A").rating(-7)),
                3, 6, 7, 4, 2, 5, 1);
    }

    @Test
    public void sortsByDateAddedWithUnknownLast() {
        assertOrder(SortOrder.ADDED_DESC, Arrays.asList(
                new Game(1).name("B"),
                new Game(2).name("Z").added(100),
                new Game(3).name("Y").added(200),
                new Game(6).name("D").added(100),
                new Game(5).name("D").added(100),
                new Game(4).name("A").added(-1)),
                3, 5, 6, 2, 4, 1);
    }

    // ---- Filters ----

    @Test
    public void neverShowsUninstalledGames() {
        List<Game> games = Arrays.asList(new Game(1).name("Hades").favorite().uninstalled(), new Game(2).name("Hades"));
        assertIds(DEFAULT, games, 2);
        assertIds(DEFAULT.withOnlyFavorites(true), games);
        assertIds(DEFAULT.withQuery("hades"), games, 2);
    }

    @Test
    public void returnsANewList() {
        List<CwtGame> games = Collections.unmodifiableList(build(Arrays.asList(new Game(2).name("B"), new Game(1).name("A"))));
        List<CwtGame> result = DEFAULT.apply(games);
        assertNotSame(games, result);
        assertSame(games.get(1), result.get(0));
        assertEquals(2, games.get(0).id);
        assertTrue(DEFAULT.apply(Collections.emptyList()).isEmpty());
    }

    @Test
    public void filtersFavorites() {
        assertIds(DEFAULT.withOnlyFavorites(true), Arrays.asList(new Game(1), new Game(2).favorite()), 2);
    }

    @Test
    public void filtersByPlayed() {
        List<Game> games = Arrays.asList(new Game(1), new Game(2).playtime(1), new Game(3).lastPlayed(1));
        assertIds(DEFAULT.withPlayFilter(PlayFilter.ALL), games, 1, 2, 3);
        assertIds(DEFAULT.withPlayFilter(PlayFilter.PLAYED), games, 2, 3);
        assertIds(DEFAULT.withPlayFilter(PlayFilter.UNPLAYED), games, 1);
    }

    @Test
    public void filtersByRating() {
        List<Game> games = Arrays.asList(new Game(1), new Game(2).rating(0), new Game(3).rating(29),
                new Game(4).rating(30), new Game(5).rating(39), new Game(6).rating(40), new Game(7).rating(50));
        assertIds(DEFAULT.withRatingFilter(RatingFilter.ALL), games, 1, 2, 3, 4, 5, 6, 7);
        assertIds(DEFAULT.withRatingFilter(RatingFilter.FOUR_PLUS), games, 6, 7);
        assertIds(DEFAULT.withRatingFilter(RatingFilter.THREE_PLUS), games, 4, 5, 6, 7);
        assertIds(DEFAULT.withRatingFilter(RatingFilter.RATED), games, 2, 3, 4, 5, 6, 7);
        assertIds(DEFAULT.withRatingFilter(RatingFilter.UNRATED), games, 1);
    }

    @Test
    public void filtersBySourceIgnoringCase() {
        List<Game> games = Arrays.asList(new Game(1).source("Steam"), new Game(2).source(" steam "),
                new Game(3).source("epic"), new Game(4).source(""));
        assertEquals("steam", DEFAULT.withSource(" STEAM ").source);
        assertIds(DEFAULT.withSource(" STEAM "), games, 1, 2);
        assertIds(DEFAULT.withSource("gog"), games);
        assertIds(DEFAULT.withSource(""), games, 1, 2, 3, 4);
    }

    @Test
    public void searchesIgnoringCaseAndDiacritics() {
        List<Game> games = Arrays.asList(
                new Game(1).name("Pokémon Azul"),
                // Already decomposed
                new Game(2).name("Pokemo\u0301n Rojo"),
                new Game(3).name("NieR: Automata"));
        assertIds(DEFAULT.withQuery("pokemon"), games, 1, 2);
        assertIds(DEFAULT.withQuery("  POKÉMON "), games, 1, 2);
        assertIds(DEFAULT.withQuery("autómata"), games, 3);
        assertIds(DEFAULT.withQuery("mon r"), games, 2);
        assertIds(DEFAULT.withQuery("zelda"), games);
        assertIds(DEFAULT.withQuery("   "), games, 1, 2, 3);
    }

    @Test
    public void searchesEveryText() {
        List<Game> games = Arrays.asList(
                new Game(1).name("One").source("epic"),
                new Game(2).name("GTA V").sortName("Grand Theft Auto 5").source("steam"),
                new Game(3).name("Three").source("battlenet"));
        assertIds(DEFAULT.withQuery("gta"), games, 2);
        assertIds(DEFAULT.withQuery("theft"), games, 2);
        assertIds(DEFAULT.withQuery("steam"), games, 2);
        assertIds(DEFAULT.withQuery("Epic Games"), games, 1);
        assertIds(DEFAULT.withQuery("battlenet"), games, 3);
        assertIds(DEFAULT.withQuery("battle.net"), games, 3);
    }

    @Test
    public void combinesFilters() {
        List<Game> games = Arrays.asList(
                new Game(1).name("Hades").favorite().playtime(5).rating(45).source("steam"),
                new Game(2).name("Hades II").favorite().playtime(9).rating(50).source("steam"),
                new Game(3).name("Hades").playtime(5).rating(45).source("steam"),
                new Game(4).name("Hades").favorite().rating(45).source("steam"),
                new Game(5).name("Hades").favorite().playtime(5).rating(30).source("steam"),
                new Game(6).name("Hades").favorite().playtime(5).rating(45).source("epic"),
                new Game(7).name("Celeste").favorite().playtime(5).rating(45).source("steam"));
        assertIds(DEFAULT.withSortOrder(SortOrder.PLAYTIME_DESC).withOnlyFavorites(true)
                .withPlayFilter(PlayFilter.PLAYED).withRatingFilter(RatingFilter.FOUR_PLUS)
                .withSource("steam").withQuery("hades"), games, 2, 1);
    }

    // ---- State ----

    @Test
    public void knowsWhichFiltersAreActive() {
        assertActive(DEFAULT, false, false);
        assertActive(DEFAULT.withSortOrder(SortOrder.NAME_DESC), false, false);
        assertActive(DEFAULT.withQuery("  "), false, false);
        assertActive(DEFAULT.withQuery("a"), true, false);
        assertActive(DEFAULT.withOnlyFavorites(true), true, true);
        assertActive(DEFAULT.withPlayFilter(PlayFilter.UNPLAYED), true, true);
        assertActive(DEFAULT.withRatingFilter(RatingFilter.UNRATED), true, true);
        assertActive(DEFAULT.withSource("steam"), true, true);
    }

    @Test
    public void clearsEverythingButTheOrder() {
        CwtLibraryFilter filter = everything();
        CwtLibraryFilter cleared = filter.clearFilters();
        assertSame(SortOrder.RATING_DESC, cleared.sortOrder);
        assertFalse(cleared.onlyFavorites);
        assertSame(PlayFilter.ALL, cleared.playFilter);
        assertSame(RatingFilter.ALL, cleared.ratingFilter);
        assertEquals("", cleared.source);
        assertEquals("", cleared.query);
        assertFalse(cleared.hasActiveFilters());
        // It's immutable
        assertTrue(filter.onlyFavorites);
        assertEquals("hades", filter.query);
    }

    @Test
    public void removesOnlyTheFiltersOfCwt() {
        CwtLibraryFilter filter = everything().withoutCwtOnlyFilters();
        assertSame(SortOrder.RATING_DESC, filter.sortOrder);
        assertEquals("hades", filter.query);
        assertActive(filter, true, false);
    }

    @Test
    public void eachChangeKeepsTheRest() {
        CwtLibraryFilter filter = everything().withSortOrder(SortOrder.ADDED_DESC);
        assertSame(SortOrder.ADDED_DESC, filter.sortOrder);
        assertTrue(filter.onlyFavorites);
        assertSame(PlayFilter.PLAYED, filter.playFilter);
        assertSame(RatingFilter.RATED, filter.ratingFilter);
        assertEquals("steam", filter.source);
        assertEquals("hades", filter.query);
    }

    // ---- Sunshine ----

    @Test
    public void matchesSunshineApps() {
        assertTrue(DEFAULT.matchesSunshineApp("Desktop"));
        assertTrue(DEFAULT.withSortOrder(SortOrder.RATING_DESC).matchesSunshineApp("Desktop"));
        assertTrue(DEFAULT.withQuery(" ").matchesSunshineApp("Desktop"));
        assertTrue(DEFAULT.withQuery("désk").matchesSunshineApp("Desktop"));
        assertFalse(DEFAULT.withQuery("steam").matchesSunshineApp("Desktop"));
        assertTrue(DEFAULT.withQuery("steam").matchesSunshineApp("Steam Big Picture"));

        assertFalse(DEFAULT.withOnlyFavorites(true).matchesSunshineApp("Desktop"));
        assertFalse(DEFAULT.withPlayFilter(PlayFilter.UNPLAYED).matchesSunshineApp("Desktop"));
        assertFalse(DEFAULT.withRatingFilter(RatingFilter.UNRATED).matchesSunshineApp("Desktop"));
        assertFalse(DEFAULT.withSource("steam").withQuery("steam").matchesSunshineApp("Steam Big Picture"));
    }

    // ---- Stores and ratings ----

    @Test
    public void countsSources() {
        List<SourceCount> sources = CwtLibraryFilter.collectSources(build(Arrays.asList(
                new Game(1).source("manual"), new Game(2).source("Steam"), new Game(3).source("steam"),
                new Game(4).source(""), new Game(5).source("epic"), new Game(6).source("  "),
                new Game(7).source("battlenet"))));
        List<String> texts = new ArrayList<>();
        for (SourceCount source : sources) {
            texts.add(source.source + " " + source.count);
        }
        assertEquals(Arrays.asList("steam 2", "battlenet 1", "epic 1", "manual 1"), texts);
        assertTrue(CwtLibraryFilter.collectSources(Collections.emptyList()).isEmpty());
    }

    @Test
    public void formatsSourceNames() {
        String[][] names = {
                {"steam", "Steam"}, {"epic", "Epic Games"}, {"gog", "GOG"}, {"xbox", "Xbox"}, {"manual", "Manual"},
                {"ea", "EA"}, {"ubisoft", "Ubisoft"}, {"battlenet", "Battle.net"}, {"itch", "itch.io"},
                {"f95zone", "F95Zone"}, {"riot", "Riot"}, {"x", "X"}, {" STEAM ", "Steam"}, {"", ""}
        };
        for (String[] name : names) {
            assertEquals(name[1], CwtLibraryFilter.formatSourceName(name[0]));
        }
    }

    @Test
    public void detectsRatings() {
        assertFalse(CwtLibraryFilter.hasAnyRating(Collections.emptyList()));
        assertFalse(CwtLibraryFilter.hasAnyRating(build(Arrays.asList(new Game(1)))));
        assertTrue(CwtLibraryFilter.hasAnyRating(build(Arrays.asList(new Game(1), new Game(2).rating(0)))));
    }

    // ---- Persistence ----

    @Test
    public void keysAreStable() {
        List<String> keys = new ArrayList<>();
        for (SortOrder value : SortOrder.values()) {
            keys.add(value.key);
            assertSame(value, SortOrder.fromKey(value.key));
        }
        assertEquals(Arrays.asList("favorites_name", "name_asc", "name_desc", "last_played", "playtime_desc",
                "playtime_asc", "rating_desc", "added_desc"), keys);

        keys.clear();
        for (PlayFilter value : PlayFilter.values()) {
            keys.add(value.key);
            assertSame(value, PlayFilter.fromKey(value.key));
        }
        assertEquals(Arrays.asList("all", "played", "unplayed"), keys);

        keys.clear();
        for (RatingFilter value : RatingFilter.values()) {
            keys.add(value.key);
            assertSame(value, RatingFilter.fromKey(value.key));
        }
        assertEquals(Arrays.asList("all", "4plus", "3plus", "rated", "unrated"), keys);
    }

    @Test
    public void unknownKeysFallBackToTheDefault() {
        for (String key : new String[] {null, "", "NAME_ASC", "future"}) {
            assertSame(SortOrder.FAVORITES_NAME, SortOrder.fromKey(key));
            assertSame(PlayFilter.ALL, PlayFilter.fromKey(key));
            assertSame(RatingFilter.ALL, RatingFilter.fromKey(key));
        }
    }

    private static CwtLibraryFilter everything() {
        return DEFAULT.withSortOrder(SortOrder.RATING_DESC).withOnlyFavorites(true).withPlayFilter(PlayFilter.PLAYED)
                .withRatingFilter(RatingFilter.RATED).withSource("steam").withQuery("hades");
    }

    private static void assertActive(CwtLibraryFilter filter, boolean active, boolean cwtOnly) {
        assertEquals(active, filter.hasActiveFilters());
        assertEquals(cwtOnly, filter.hasCwtOnlyFilters());
    }

    private static void assertOrder(SortOrder order, List<Game> games, long... expected) {
        assertEquals(toList(expected), ids(DEFAULT.withSortOrder(order).apply(build(games))));

        // The result can't depend on the order of the PC
        List<Game> reversed = new ArrayList<>(games);
        Collections.reverse(reversed);
        assertEquals(toList(expected), ids(DEFAULT.withSortOrder(order).apply(build(reversed))));
    }

    private static void assertIds(CwtLibraryFilter filter, List<Game> games, long... expected) {
        List<Long> ids = ids(filter.apply(build(games)));
        if (filter.sortOrder == SortOrder.FAVORITES_NAME) {
            // Tests of filters don't care about the default order
            Set<Long> unique = new HashSet<>(ids);
            assertEquals(ids.size(), unique.size());
            assertEquals(new HashSet<>(toList(expected)), unique);
        }
        else {
            assertEquals(toList(expected), ids);
        }
    }

    private static List<Long> toList(long... values) {
        List<Long> list = new ArrayList<>();
        for (long value : values) {
            list.add(value);
        }
        return list;
    }

    private static List<Long> ids(List<CwtGame> games) {
        List<Long> ids = new ArrayList<>();
        for (CwtGame game : games) {
            ids.add(game.id);
        }
        return ids;
    }

    private static List<CwtGame> build(List<Game> games) {
        List<CwtGame> result = new ArrayList<>();
        for (Game game : games) {
            result.add(game.build());
        }
        return result;
    }

    private static final class Game {
        private final long id;
        private String name = "Game";
        private String sortName = "";
        private String source = "steam";
        private boolean installed = true;
        private boolean favorite;
        private long playtimeMs;
        private long lastPlayedMs;
        private int rating = CwtGame.NO_RATING;
        private long addedMs;

        Game(long id) {
            this.id = id;
        }

        Game name(String name) {
            this.name = name;
            return this;
        }

        Game sortName(String sortName) {
            this.sortName = sortName;
            return this;
        }

        Game source(String source) {
            this.source = source;
            return this;
        }

        Game uninstalled() {
            installed = false;
            return this;
        }

        Game favorite() {
            favorite = true;
            return this;
        }

        Game playtime(long playtimeMs) {
            this.playtimeMs = playtimeMs;
            return this;
        }

        Game lastPlayed(long lastPlayedMs) {
            this.lastPlayedMs = lastPlayedMs;
            return this;
        }

        Game rating(int rating) {
            this.rating = rating;
            return this;
        }

        Game added(long addedMs) {
            this.addedMs = addedMs;
            return this;
        }

        CwtGame build() {
            return new CwtGame(id, name, sortName, source, installed, favorite, playtimeMs, lastPlayedMs, false,
                    rating, addedMs, CwtGame.NO_COMPLETION);
        }
    }
}
