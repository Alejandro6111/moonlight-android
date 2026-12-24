package com.limelight.cwt;

import com.limelight.cwt.CwtPairUriAndClientTest.FakePc;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.limelight.cwt.CwtPairUriAndClientTest.assertHeader;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class CwtLibraryTest {
    private static final String COMMAND_ID = "6f1c2a34-0b1d-4c5e-8f90-123456789abc";
    private static final long NOW = 1764036000000L;

    // Same shape as biblioteca_json() in src/core/vinculo/almacen.cpp
    private static final String LIBRARY = "{\"etag\":\"9c2f00aa11bb22cc\",\"games\":[" +
            "{\"id\":42,\"name\":\"Hades \\u00e9\",\"sort_name\":\"Hades\",\"source\":\"steam\",\"installed\":true," +
            "\"favorite\":true,\"rating\":45,\"playtime_ms\":36000000,\"last_played_ms\":1764036000000," +
            "\"added_ms\":1760000000000,\"has_cover\":true,\"completion\":null}," +
            "{\"id\":7,\"name\":\"Celeste\",\"sort_name\":\"Celeste\",\"source\":\"manual\",\"installed\":false," +
            "\"favorite\":false,\"rating\":null,\"playtime_ms\":0,\"last_played_ms\":0," +
            "\"added_ms\":1760000000000,\"has_cover\":false,\"completion\":2}]}";

    private static final String MONITORS = "{\"monitors\":[" +
            "{\"id\":\"\\\\\\\\.\\\\DISPLAY1\",\"number\":1,\"name\":\"AOC 24G42HE\",\"width\":1920,\"height\":1080," +
            "\"hz\":200,\"x\":0,\"y\":0,\"primary\":true}," +
            "{\"id\":\"\\\\\\\\.\\\\DISPLAY2\",\"number\":2,\"name\":\"S19A33x\",\"width\":1366,\"height\":768," +
            "\"hz\":60,\"x\":1920,\"y\":0,\"primary\":false}," +
            "{\"id\":\"\\\\\\\\.\\\\DISPLAY5\",\"number\":3,\"name\":\"CMN1521\",\"width\":1920,\"height\":1080," +
            "\"hz\":144,\"x\":-1920,\"y\":0,\"primary\":false}," +
            "{\"id\":\"\\\\\\\\.\\\\DISPLAY9\",\"number\":4,\"name\":\"VDD by MTT\",\"width\":2712,\"height\":1220," +
            "\"hz\":120,\"x\":3286,\"y\":0,\"primary\":false}],\"button_setting\":1}";

    // ---- Library ----

    @Test
    public void parsesLibrary() {
        CwtLibraryResult library = CwtLinkClient.parseLibrary(LIBRARY);
        assertEquals("9c2f00aa11bb22cc", library.etag);
        assertFalse(library.notModified);
        assertEquals(LIBRARY, library.json);
        assertEquals(2, library.games.size());

        CwtGame game = library.games.get(0);
        assertEquals(42, game.id);
        assertEquals("Hades é", game.name);
        assertEquals("Hades", game.sortName);
        assertEquals("steam", game.source);
        assertTrue(game.installed);
        assertTrue(game.favorite);
        assertEquals(36000000, game.playtimeMs);
        assertEquals(NOW, game.lastPlayedMs);
        assertTrue(game.hasCover);
        assertEquals(45, game.rating);
        assertEquals(1760000000000L, game.addedMs);
        assertEquals(CwtGame.NO_COMPLETION, game.completion);

        game = library.games.get(1);
        assertFalse(game.installed);
        assertFalse(game.favorite);
        assertFalse(game.hasCover);
        assertEquals(0, game.lastPlayedMs);
        assertEquals(CwtGame.NO_RATING, game.rating);
        assertEquals(2, game.completion);
    }

    @Test
    public void distinguishesZeroFromNullAndMissing() {
        List<CwtGame> games = CwtLinkClient.parseLibrary("{\"games\":[" +
                "{\"id\":1,\"rating\":0,\"added_ms\":0,\"completion\":0}," +
                "{\"id\":2,\"rating\":null,\"added_ms\":null,\"completion\":null}," +
                "{\"id\":3}," +
                "{\"id\":4,\"rating\":\"45\",\"added_ms\":\"1\",\"completion\":true}]}").games;
        assertEquals(4, games.size());
        assertEquals(0, games.get(0).rating);
        assertEquals(0, games.get(0).addedMs);
        assertEquals(0, games.get(0).completion);
        for (CwtGame game : games.subList(1, 4)) {
            assertEquals(CwtGame.NO_RATING, game.rating);
            assertEquals(0, game.addedMs);
            assertEquals(CwtGame.NO_COMPLETION, game.completion);
        }
    }

    @Test
    public void shortConstructorHasNoRatingDateOrCompletion() {
        CwtGame game = game(1, "Zelda", "", true, false);
        assertEquals(CwtGame.NO_RATING, game.rating);
        assertEquals(0, game.addedMs);
        assertEquals(CwtGame.NO_COMPLETION, game.completion);
    }

    @Test
    public void toleratesUnexpectedLibraryItems() {
        assertTrue(CwtLinkClient.parseLibrary("{}").games.isEmpty());
        assertTrue(CwtLinkClient.parseLibrary("{\"games\":null}").games.isEmpty());
        assertTrue(CwtLinkClient.parseLibrary("{\"games\":[1,null,[],{},{\"id\":0,\"name\":\"x\"}]}").games.isEmpty());
    }

    @Test
    public void keepsInstalledGamesWithFavoritesFirst() {
        List<CwtGame> games = CwtLibraryHelper.filterAndSortInstalled(Arrays.asList(
                game(1, "Zelda", "", true, false),
                game(2, "The Witcher", "Witcher", true, false),
                game(3, "apex", "apex", true, false),
                game(4, "Portal", "Portal", false, true),
                game(5, "tetris", "tetris", true, true),
                game(6, "Balatro", "Balatro", true, true),
                game(8, "Apex", "Apex", true, false)));
        List<Long> ids = new ArrayList<>();
        for (CwtGame game : games) {
            ids.add(game.id);
        }
        assertEquals(Arrays.asList(6L, 5L, 3L, 8L, 2L, 1L), ids);
        assertTrue(CwtLibraryHelper.filterAndSortInstalled(Collections.emptyList()).isEmpty());
    }

    @Test
    public void fetchesLibraryWithEtag() throws Exception {
        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);

            pc.respond(200, LIBRARY);
            CwtLibraryResult library = client.fetchLibrary("");
            assertEquals(2, library.games.size());
            assertTrue(pc.requests.get(0).startsWith("GET /v1/library HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(0), "Authorization: Bearer device.cred");
            assertFalse(pc.requests.get(0).contains("If-None-Match"));

            pc.respond(304, "");
            CwtLibraryResult unchanged = client.fetchLibrary(library.etag);
            assertTrue(unchanged.notModified);
            assertEquals(library.etag, unchanged.etag);
            assertTrue(unchanged.games.isEmpty());
            assertHeader(pc.requests.get(1), "If-None-Match: \"9c2f00aa11bb22cc\"");
        }
    }

    @Test
    public void reportsLibraryErrors() throws Exception {
        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);

            pc.respond(403, "{\"error\":{\"code\":\"forbidden\",\"message\":\"\"}}");
            assertEquals("forbidden", assertThrows(CwtLinkClient.CwtException.class,
                    () -> client.fetchLibrary("")).code);

            pc.respond(200, "<html>");
            assertEquals(CwtLinkClient.ERROR_BAD_RESPONSE, assertThrows(CwtLinkClient.CwtException.class,
                    () -> client.fetchLibrary("")).code);
        }
    }

    @Test
    public void acceptsLargeLibrariesUpToTheLimit() throws Exception {
        StringBuilder json = new StringBuilder("{\"etag\":\"e\",\"games\":[");
        for (int i = 1; i <= 3000; i++) {
            json.append(i > 1 ? "," : "").append("{\"id\":").append(i).append(",\"name\":\"Game ").append(i)
                    .append("\",\"sort_name\":\"Game ").append(i).append("\",\"source\":\"steam\",\"installed\":true,")
                    .append("\"favorite\":false,\"rating\":null,\"playtime_ms\":0,\"last_played_ms\":0,")
                    .append("\"added_ms\":1760000000000,\"has_cover\":true,\"completion\":null}");
        }
        json.append("]}");
        assertTrue(json.length() > 256 * 1024);

        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);

            pc.respond(200, json.toString());
            assertEquals(3000, client.fetchLibrary("").games.size());

            pc.respond(200, json + new String(new char[CwtLinkClient.MAX_LIBRARY_BYTES]).replace('\0', ' '));
            assertEquals(CwtLinkClient.ERROR_BAD_RESPONSE, assertThrows(CwtLinkClient.CwtException.class,
                    () -> client.fetchLibrary("")).code);
        }
    }

    // ---- Covers ----

    @Test
    public void fetchesCovers() throws Exception {
        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);
            byte[] jpeg = { (byte)0xFF, (byte)0xD8, 0, 1, (byte)0x80, (byte)0xFF, (byte)0xD9 };

            pc.respond(200, "image/jpeg", jpeg);
            assertArrayEquals(jpeg, client.fetchCoverBytes(42));
            assertTrue(pc.requests.get(0).startsWith("GET /v1/library/42/cover HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(0), "Authorization: Bearer device.cred");

            pc.respond(404, "{\"error\":{\"code\":\"not_found\",\"message\":\"\"}}");
            assertNull(client.fetchCoverBytes(42));
            pc.respond(503, "");
            assertNull(client.fetchCoverBytes(42));

            pc.respond(200, "image/jpeg", new byte[1024 * 1024]);
            assertEquals(1024 * 1024, client.fetchCoverBytes(42).length);
            pc.respond(200, "image/jpeg", new byte[1024 * 1024 + 1]);
            assertNull(client.fetchCoverBytes(42));
        }
    }

    // ---- Monitors ----

    @Test
    public void picksVirtualMonitor() throws Exception {
        try (FakePc pc = new FakePc()) {
            pc.respond(200, MONITORS);
            List<CwtMonitor> monitors = pc.createClient(pc.fingerprint).fetchMonitors();
            assertTrue(pc.requests.get(0).startsWith("GET /v1/monitors HTTP/1.1\r\n"));
            assertEquals(4, monitors.size());

            CwtMonitor first = monitors.get(0);
            assertEquals("\\\\.\\DISPLAY1", first.id);
            assertEquals(1, first.number);
            assertEquals("AOC 24G42HE", first.name);
            assertEquals(1920, first.width);
            assertEquals(1080, first.height);
            assertEquals(200, first.hz);
            assertTrue(first.primary);

            CwtMonitor virtual = CwtLibraryHelper.selectStreamMonitor(monitors);
            assertEquals("VDD by MTT", virtual.name);
            assertEquals("\\\\.\\DISPLAY9", virtual.id);
            assertFalse(virtual.primary);

            assertNull(CwtLibraryHelper.selectStreamMonitor(monitors.subList(0, 3)));
            assertNull(CwtLibraryHelper.selectStreamMonitor(Collections.emptyList()));
        }
    }

    @Test
    public void recognizesVirtualMonitorsLikeThePc() {
        for (String name : new String[] { "Virtual Display", "vdd", "IDD Sample", "MTT1337", "Sunshine", "MOONLIGHT",
                "ParsecVDA", "Apollo", "SudoVDA suda", "Headless", "Indirect Display" }) {
            CwtMonitor monitor = new CwtMonitor("id", 1, name, 1, 1, 60, false);
            assertEquals(name, monitor, CwtLibraryHelper.selectStreamMonitor(Collections.singletonList(monitor)));
        }
    }

    @Test
    public void parsesWhetherMonitorsAreVirtual() {
        List<CwtMonitor> monitors = CwtLinkClient.parseMonitors(CwtJson.parseObject("{\"monitors\":[" +
                "{\"id\":\"a\",\"virtual\":true},{\"id\":\"b\",\"virtual\":false},{\"id\":\"c\"}," +
                "{\"id\":\"d\",\"virtual\":null},{\"id\":\"e\",\"virtual\":\"true\"}]}"));
        assertEquals(5, monitors.size());
        assertEquals(Boolean.TRUE, monitors.get(0).virtualMonitor);
        assertEquals(Boolean.FALSE, monitors.get(1).virtualMonitor);
        for (CwtMonitor monitor : monitors.subList(2, 5)) {
            assertNull(monitor.virtualMonitor);
        }
    }

    @Test
    public void trustsThePcAboutVirtualMonitors() {
        CwtMonitor misleading = new CwtMonitor("a", 1, "VDD by MTT", 1, 1, 60, true, false);
        CwtMonitor generic = new CwtMonitor("b", 2, "Generic PnP Monitor", 1, 1, 60, false, true);
        assertEquals(generic, CwtLibraryHelper.selectStreamMonitor(Arrays.asList(misleading, generic)));
        assertNull(CwtLibraryHelper.selectStreamMonitor(Collections.singletonList(misleading)));

        // The name only matters if the PC doesn't tell
        CwtMonitor unknownGeneric = new CwtMonitor("c", 3, "Generic PnP Monitor", 1, 1, 60, false, null);
        CwtMonitor unknownVirtual = new CwtMonitor("d", 4, "VDD by MTT", 1, 1, 60, false, null);
        assertEquals(unknownVirtual, CwtLibraryHelper.selectStreamMonitor(
                Arrays.asList(misleading, unknownGeneric, unknownVirtual)));
        assertNull(CwtLibraryHelper.selectStreamMonitor(Collections.singletonList(unknownGeneric)));
    }

    // ---- Launching ----

    @Test
    public void formatsLaunchCommands() {
        assertEquals("{\"id\":\"" + COMMAND_ID + "\",\"kind\":\"launch_game\",\"game_id\":42," +
                        "\"monitor_id\":\"\\\\\\\\.\\\\DISPLAY9\",\"make_primary\":true,\"button\":\"hide\"," +
                        "\"expires_ms\":" + (NOW + 30000) + "}",
                CwtLinkClient.launchGameJson(COMMAND_ID, 42, "\\\\.\\DISPLAY9", true, false, "hide", NOW));

        String withoutMonitor = "{\"id\":\"" + COMMAND_ID + "\",\"kind\":\"launch_game\",\"game_id\":42," +
                "\"make_primary\":false,\"button\":\"hide\",\"expires_ms\":" + (NOW + 30000) + "}";
        assertEquals(withoutMonitor, CwtLinkClient.launchGameJson(COMMAND_ID, 42, null, false, false, "hide", NOW));
        assertEquals(withoutMonitor, CwtLinkClient.launchGameJson(COMMAND_ID, 42, "", false, false, "hide", NOW));
    }

    @Test
    public void formatsLaunchCommandsThatMigrateWindows() {
        String migrating = "{\"id\":\"" + COMMAND_ID + "\",\"kind\":\"launch_game\",\"game_id\":42," +
                "\"monitor_id\":\"\\\\\\\\.\\\\DISPLAY9\",\"make_primary\":false,\"migrate_windows\":true," +
                "\"button\":\"hide\",\"expires_ms\":" + (NOW + 30000) + "}";
        assertEquals(migrating,
                CwtLinkClient.launchGameJson(COMMAND_ID, 42, "\\\\.\\DISPLAY9", false, true, "hide", NOW));
        // Migrating never changes the primary monitor
        assertEquals(migrating,
                CwtLinkClient.launchGameJson(COMMAND_ID, 42, "\\\\.\\DISPLAY9", true, true, "hide", NOW));

        // There's nowhere to move the windows without a monitor
        for (String monitorId : new String[] { null, "" }) {
            assertFalse(CwtLinkClient.launchGameJson(COMMAND_ID, 42, monitorId, false, true, "hide", NOW)
                    .contains("migrate_windows"));
        }
    }

    @Test
    public void launchesGamesMigratingWindows() throws Exception {
        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);

            pc.respond(202, "{\"state\":\"running\",\"code\":\"starting\",\"message\":\"\"}");
            assertTrue(client.launchGame(42, "\\\\.\\DISPLAY9", true, true, "hide").isAccepted());
            Map<String, Object> body = body(pc.requests.get(0));
            assertEquals("\\\\.\\DISPLAY9", CwtJson.getString(body, "monitor_id"));
            assertEquals(Boolean.FALSE, body.get("make_primary"));
            assertEquals(Boolean.TRUE, body.get("migrate_windows"));

            pc.respond(202, "{\"state\":\"running\",\"code\":\"starting\",\"message\":\"\"}");
            assertTrue(client.launchGame(42, "\\\\.\\DISPLAY9", true, false, "hide").isAccepted());
            body = body(pc.requests.get(1));
            assertEquals(Boolean.TRUE, body.get("make_primary"));
            assertFalse(body.containsKey("migrate_windows"));
        }
    }

    // ---- Favorites and ratings ----

    @Test
    public void formatsGameMeta() {
        assertEquals("{\"favorite\":true}", CwtLinkClient.gameMetaJson(true, null));
        assertEquals("{\"favorite\":false}", CwtLinkClient.gameMetaJson(false, null));
        assertEquals("{\"rating\":0}", CwtLinkClient.gameMetaJson(null, 0));
        assertEquals("{\"rating\":50}", CwtLinkClient.gameMetaJson(null, 50));
        assertEquals("{\"rating\":null}", CwtLinkClient.gameMetaJson(null, CwtGame.NO_RATING));
        assertEquals("{\"favorite\":true,\"rating\":45}", CwtLinkClient.gameMetaJson(true, 45));
    }

    @Test
    public void updatesGameMeta() throws Exception {
        CwtLinkClient client;
        try (FakePc pc = new FakePc()) {
            client = pc.createClient(pc.fingerprint);

            pc.respond(200, "{\"ok\":true,\"id\":42}");
            CwtLinkClient.CommandResult result = client.updateGameMeta(42, true, null);
            assertTrue(result.isCompleted());
            assertTrue(result.isAccepted());
            assertTrue(pc.requests.get(0).startsWith("POST /v1/library/42/meta HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(0), "Authorization: Bearer device.cred");
            assertEquals(Collections.singletonMap("favorite", true), body(pc.requests.get(0)));

            pc.respond(200, "{\"ok\":true,\"id\":42}");
            assertTrue(client.updateGameMeta(42, null, 35).isAccepted());
            assertEquals(Collections.singletonMap("rating", 35L), body(pc.requests.get(1)));

            pc.respond(200, "{\"ok\":true,\"id\":42}");
            assertTrue(client.updateGameMeta(42, null, CwtGame.NO_RATING).isAccepted());
            assertEquals(Collections.singletonMap("rating", null), body(pc.requests.get(2)));

            pc.respond(403, "{\"error\":{\"code\":\"forbidden\",\"message\":\"\"}}");
            result = client.updateGameMeta(42, true, null);
            assertFalse(result.isAccepted());
            assertEquals("forbidden", result.code);

            pc.respond(401, "{\"error\":{\"code\":\"revoked\",\"message\":\"Ya no está vinculado\"}}");
            result = client.updateGameMeta(42, true, null);
            assertFalse(result.isAccepted());
            assertEquals("revoked", result.code);
            assertEquals("Ya no está vinculado", result.message);

            for (String unexpected : new String[] { "{}", "<html>" }) {
                pc.respond(200, unexpected);
                result = client.updateGameMeta(42, true, null);
                assertFalse(result.isAccepted());
                assertEquals(CwtLinkClient.ERROR_BAD_RESPONSE, result.code);
            }
        }

        CwtLinkClient.CommandResult unanswered = client.updateGameMeta(42, true, null);
        assertEquals(CwtLinkClient.ERROR_NO_RESPONSE, unanswered.code);
        assertFalse(unanswered.isAccepted());
    }

    @Test
    public void convertsRatingChoices() {
        assertEquals(CwtGame.NO_RATING, CwtLibraryHelper.choiceToRating(0));
        assertEquals(5, CwtLibraryHelper.choiceToRating(1));
        assertEquals(50, CwtLibraryHelper.choiceToRating(CwtLibraryHelper.RATING_CHOICE_COUNT - 1));
        for (int i = 0; i < CwtLibraryHelper.RATING_CHOICE_COUNT; i++) {
            assertEquals(i, CwtLibraryHelper.ratingToChoice(CwtLibraryHelper.choiceToRating(i)));
        }
        // Valid on the PC, but not in the list
        assertEquals(-1, CwtLibraryHelper.ratingToChoice(0));
        assertEquals(-1, CwtLibraryHelper.ratingToChoice(43));
    }

    // ---- Settings ----

    @Test
    public void migratingWindowsIsAnEnabledSettingByDefault() throws Exception {
        NodeList settings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new File("src/main/res/xml/preferences.xml")).getElementsByTagName("CheckBoxPreference");
        int found = 0;
        for (int i = 0; i < settings.getLength(); i++) {
            Element setting = (Element)settings.item(i);
            if (CwtLinkStore.MIGRATE_WINDOWS_PREFERENCE_KEY.equals(setting.getAttribute("android:key"))) {
                found++;
                assertEquals("true", setting.getAttribute("android:defaultValue"));
                assertEquals("@string/cwt_category",
                        ((Element)setting.getParentNode()).getAttribute("android:title"));
            }
        }
        assertEquals(1, found);
    }

    @Test
    public void launchesGames() throws Exception {
        CwtLinkClient client;
        try (FakePc pc = new FakePc()) {
            client = pc.createClient(pc.fingerprint);

            pc.respond(202, "{\"state\":\"running\",\"code\":\"starting\",\"message\":\"Iniciando en VDD by MTT\"}");
            long before = System.currentTimeMillis();
            CwtLinkClient.CommandResult result = client.launchGame(42, "\\\\.\\DISPLAY9", true, "hide");
            assertEquals("running", result.state);
            assertTrue(result.isAccepted());

            String request = pc.requests.get(0);
            assertTrue(request.startsWith("POST /v1/commands HTTP/1.1\r\n"));
            Map<String, Object> body = body(request);
            assertEquals(36, CwtJson.getString(body, "id").length());
            assertEquals("launch_game", CwtJson.getString(body, "kind"));
            assertEquals(42, CwtJson.getLong(body, "game_id"));
            assertEquals("\\\\.\\DISPLAY9", CwtJson.getString(body, "monitor_id"));
            assertTrue(CwtJson.getBoolean(body, "make_primary"));
            assertEquals("hide", CwtJson.getString(body, "button"));
            assertTrue(CwtJson.getLong(body, "expires_ms") >= before + 30000);

            for (String state : new String[] { "accepted", "completed" }) {
                pc.respond(202, "{\"state\":\"" + state + "\",\"code\":\"already_running\",\"message\":\"\"}");
                assertTrue(client.launchGame(42, null, false, "hide").isAccepted());
            }

            pc.respond(202, "{\"state\":\"rejected\",\"code\":\"study_mode\",\"message\":\"Modo estudio\"}");
            result = client.launchGame(42, null, false, "hide");
            assertFalse(result.isAccepted());
            assertEquals("study_mode", result.code);
            assertEquals("Modo estudio", result.message);

            pc.respond(403, "{\"error\":{\"code\":\"forbidden\",\"message\":\"\"}}");
            result = client.launchGame(42, null, false, "hide");
            assertFalse(result.isAccepted());
            assertEquals("forbidden", result.code);
        }

        CwtLinkClient.CommandResult unanswered = client.launchGame(42, null, false, "hide");
        assertEquals(CwtLinkClient.ERROR_NO_RESPONSE, unanswered.code);
        assertFalse(unanswered.isAccepted());
    }

    // ---- Which PC ----

    @Test
    public void onlyMatchesTheLinkedPc() {
        assertTrue(CwtLibraryHelper.isSamePc("192.168.0.10", "PC", "Other", null, "192.168.0.10"));
        assertTrue(CwtLibraryHelper.isSamePc("192.168.0.10", "MY-PC", "my-pc", "100.64.0.1"));
        assertTrue(CwtLibraryHelper.isSamePc("192.168.0.10", "DESKTOP-ABCDEFG", "Desktop-ABCDEFGHIJ"));
        assertFalse(CwtLibraryHelper.isSamePc("192.168.0.10", "MY-PC", "MY-PC-2", "192.168.0.11", null));
        assertFalse(CwtLibraryHelper.isSamePc("", "", "", "", null));
        assertFalse(CwtLibraryHelper.isSamePc("192.168.0.10", "MY-PC", null));
    }

    private static Map<String, Object> body(String request) {
        return CwtJson.parseObject(request.substring(request.indexOf("\r\n\r\n") + 4));
    }

    private static CwtGame game(long id, String name, String sortName, boolean installed, boolean favorite) {
        return new CwtGame(id, name, sortName, "steam", installed, favorite, 0, 0, false);
    }
}
