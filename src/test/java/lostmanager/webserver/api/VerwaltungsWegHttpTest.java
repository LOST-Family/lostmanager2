package lostmanager.webserver.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lostmanager.dbutil.DBUtil;

/**
 * Zweitprüfung 09.12.2026 (lmpruef): der Website-Verwaltungsweg über echtes HTTP.
 *
 * Der Handler läuft auf einem Wegwerf-Port gegen die WEGWERF-Datenbank
 * (LEGEND_TEST_DB_URL, „legendtest“), ohne Discord. Ein Schreibfehler wird mit
 * einem Trigger erzwungen, der genau für die Testzeilen eine Ausnahme wirft –
 * das ist der Fall, den DBUtil.executeUpdate schluckt (liefert null). Vorher
 * meldete die Website dann „erledigt“ (200), obwohl nichts geschrieben war.
 * Erwartet: 500 mit „Database write failed“, Zeile unverändert, und Discord wird
 * gar nicht erst angefasst (ohne JDA gäbe es sonst eine NPE → „Internal Server Error“).
 */
class VerwaltungsWegHttpTest {

	static final String TOKEN = "wegwerf-token-verwaltungsweg";
	static final String ADMIN = "100000000000000111";
	static final String VERLINKT = "100000000000000112";
	static final String CLAN = "#VWHT2";
	static final String SPIELER = "#VWHT9Q";
	static final String GRUND = "Testgrund Verwaltungsweg";

	static HttpServer server;
	static final List<String> ANGELEGT = new ArrayList<>();
	final HttpClient client = HttpClient.newHttpClient();

	static boolean verbinden() {
		String url = System.getenv("LEGEND_TEST_DB_URL");
		if (url == null || !url.contains("legendtest")) {
			return false;
		}
		lostmanager.dbutil.Connection.url = url;
		lostmanager.dbutil.Connection.user = System.getenv("LOST_MANAGER_DB_USER");
		lostmanager.dbutil.Connection.password = System.getenv("LOST_MANAGER_DB_PASSWORD");
		try {
			lostmanager.dbutil.Connection.getConnection().close();
			String db = DBUtil.getValueFromSQL("SELECT current_database()", String.class);
			if (db == null || !db.contains("legendtest")) {
				throw new IllegalStateException("Test hängt an der falschen Datenbank: " + db);
			}
		} catch (java.sql.SQLException e) {
			return false;
		}
		return true;
	}

	static void tabelle(String name, String ddl) {
		Boolean da = DBUtil.getValueFromSQL("SELECT to_regclass(?) IS NOT NULL", Boolean.class, "public." + name);
		if (!Boolean.TRUE.equals(da)) {
			DBUtil.executeUpdate(ddl);
			ANGELEGT.add(name);
		}
	}

	@BeforeAll
	static void starten() throws Exception {
		if (!verbinden()) {
			return;
		}
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/manage/", new ManagementApiHandler(TOKEN));
		server.start();
	}

	@AfterAll
	static void stoppen() {
		if (server != null) {
			server.stop(0);
		}
		if (verbinden()) {
			for (String t : ANGELEGT) {
				DBUtil.executeUpdate("DROP TABLE IF EXISTS " + t + " CASCADE");
			}
		}
	}

	@BeforeEach
	void anlegen() {
		assumeTrue(verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		tabelle("users", "CREATE TABLE users (discord_id varchar(30) PRIMARY KEY, name varchar(32), "
				+ "is_admin boolean NOT NULL DEFAULT false, avatar_url text)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS clans (tag TEXT PRIMARY KEY, name TEXT, index BIGINT, "
				+ "badgeurl TEXT, description TEXT)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS players (coc_tag TEXT PRIMARY KEY, discord_id TEXT, "
				+ "name TEXT, townhall INT)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS clan_members (clan_tag TEXT, player_tag TEXT PRIMARY KEY, "
				+ "clan_role TEXT, added_by_discord_id TEXT, joined_at TIMESTAMP)");
		tabelle("kickpoint_reasons", "CREATE TABLE kickpoint_reasons (name text NOT NULL, clan_tag text NOT NULL, "
				+ "amount bigint, PRIMARY KEY (name, clan_tag))");
		tabelle("clan_settings", "CREATE TABLE clan_settings (clan_tag varchar(12) PRIMARY KEY, max_kickpoints "
				+ "bigint DEFAULT 6 NOT NULL, min_season_wins bigint DEFAULT 80 NOT NULL, kickpoints_expire_after_days "
				+ "smallint DEFAULT 45 NOT NULL, updated_at timestamptz, updated_by_discord_id text)");
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO users (discord_id, name, is_admin) VALUES (?, 'admin', true), "
				+ "(?, 'verlinkt', false)", ADMIN, VERLINKT);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name) VALUES (?, 'Test Verwaltungsweg')", CLAN);
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, 'Vera', 15)",
				SPIELER, VERLINKT);
		DBUtil.executeUpdate("INSERT INTO clan_members (clan_tag, player_tag, clan_role) VALUES (?, ?, 'member')",
				CLAN, SPIELER);
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES (?, ?, 1)", GRUND, CLAN);
		DBUtil.executeUpdate("INSERT INTO clan_settings (clan_tag, max_kickpoints, kickpoints_expire_after_days, "
				+ "min_season_wins) VALUES (?, 6, 45, 80)", CLAN);
		// Schreibfehler nur für die Testzeilen: alle anderen Tests auf dieser Datenbank bleiben unberührt.
		DBUtil.executeUpdate("CREATE OR REPLACE FUNCTION vwht_sperre() RETURNS trigger AS $$ BEGIN "
				+ "IF current_setting('vwht.an', true) = 'ja' OR EXISTS (SELECT 1 FROM vwht_schalter) THEN "
				+ "RAISE EXCEPTION 'vwht: Schreibfehler erzwungen'; END IF; RETURN COALESCE(NEW, OLD); END $$ "
				+ "LANGUAGE plpgsql");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS vwht_schalter (an boolean)");
		DBUtil.executeUpdate("DELETE FROM vwht_schalter");
		for (String t : List.of("kickpoint_reasons", "clan_members", "clan_settings")) {
			String spalte = t.equals("clan_members") ? "player_tag" : "clan_tag";
			String wert = t.equals("clan_members") ? SPIELER : CLAN;
			DBUtil.executeUpdate("DROP TRIGGER IF EXISTS vwht_" + t + " ON " + t);
			DBUtil.executeUpdate("CREATE TRIGGER vwht_" + t + " BEFORE UPDATE OR DELETE ON " + t
					+ " FOR EACH ROW WHEN (OLD." + spalte + " = '" + wert + "') EXECUTE FUNCTION vwht_sperre()");
		}
	}

	@AfterEach
	void danach() {
		if (verbinden()) {
			aufraeumen();
		}
	}

	static void aufraeumen() {
		DBUtil.executeUpdate("DROP TABLE IF EXISTS vwht_schalter");
		for (String t : List.of("kickpoint_reasons", "clan_members", "clan_settings")) {
			DBUtil.executeUpdate("DROP TRIGGER IF EXISTS vwht_" + t + " ON " + t);
		}
		DBUtil.executeUpdate("DROP FUNCTION IF EXISTS vwht_sperre()");
		DBUtil.executeUpdate("DELETE FROM kickpoint_reasons WHERE clan_tag = ?", CLAN);
		DBUtil.executeUpdate("DELETE FROM clan_settings WHERE clan_tag = ?", CLAN);
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag = ?", SPIELER);
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag = ?", SPIELER);
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag = ?", CLAN);
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id IN (?, ?)", ADMIN, VERLINKT);
	}

	static void schreibfehlerAn() {
		DBUtil.executeUpdate("INSERT INTO vwht_schalter VALUES (true)");
	}

	HttpResponse<String> post(String pfad, JSONObject rumpf) throws Exception {
		HttpRequest anfrage = HttpRequest.newBuilder(
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/manage/" + pfad))
				.header("Authorization", "Bearer " + TOKEN).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(rumpf.toString())).build();
		return client.send(anfrage, HttpResponse.BodyHandlers.ofString());
	}

	static void schreibfehler(HttpResponse<String> antwort) {
		assertEquals(500, antwort.statusCode(), antwort.body());
		JSONObject j = new JSONObject(antwort.body());
		assertFalse(j.getBoolean("success"));
		assertEquals("Database write failed", j.getString("error"), "eigene Meldung, nicht die NPE-Fangschicht");
		assertFalse(j.has("statusCode"), "statusCode wird vor dem Senden entfernt");
	}

	@Test
	void grundBearbeitenKlapptOhneFehler() throws Exception {
		HttpResponse<String> a = post("kickpoint-reasons/edit", new JSONObject().put("discordUserId", ADMIN)
				.put("clanTag", CLAN).put("reason", GRUND).put("amount", 3));
		assertEquals(200, a.statusCode(), a.body());
		assertEquals(3L, DBUtil.getValueFromSQL("SELECT amount FROM kickpoint_reasons WHERE name = ? AND clan_tag = ?",
				Long.class, GRUND, CLAN));
	}

	/** Bearbeiten ohne inhaltliche Änderung: Postgres zählt die Zeile trotzdem – kein falscher 500er. */
	@Test
	void unveraenderteWerteSindKeinFehler() throws Exception {
		assertEquals(200, post("kickpoint-reasons/edit", new JSONObject().put("discordUserId", ADMIN)
				.put("clanTag", CLAN).put("reason", GRUND).put("amount", 1)).statusCode());
		assertEquals(200, post("clanconfig", new JSONObject().put("discordUserId", ADMIN).put("clanTag", CLAN)
				.put("maxKickpoints", 6).put("kickpointsExpireAfterDays", 45).put("minSeasonWins", 80)).statusCode());
	}

	@Test
	void grundBearbeitenMitSchreibfehlerGibt500() throws Exception {
		schreibfehlerAn();
		HttpResponse<String> a = post("kickpoint-reasons/edit", new JSONObject().put("discordUserId", ADMIN)
				.put("clanTag", CLAN).put("reason", GRUND).put("amount", 4));
		schreibfehler(a);
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT amount FROM kickpoint_reasons WHERE name = ? AND clan_tag = ?",
				Long.class, GRUND, CLAN));
	}

	@Test
	void grundLoeschenMitSchreibfehlerGibt500() throws Exception {
		schreibfehlerAn();
		schreibfehler(post("kickpoint-reasons/remove",
				new JSONObject().put("discordUserId", ADMIN).put("clanTag", CLAN).put("reason", GRUND)));
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag = ?",
				Long.class, CLAN));
	}

	@Test
	void clanEinstellungenMitSchreibfehlerGibt500() throws Exception {
		schreibfehlerAn();
		schreibfehler(post("clanconfig", new JSONObject().put("discordUserId", ADMIN).put("clanTag", CLAN)
				.put("maxKickpoints", 9).put("kickpointsExpireAfterDays", 30).put("minSeasonWins", 70)));
		assertEquals(6L, DBUtil.getValueFromSQL("SELECT max_kickpoints FROM clan_settings WHERE clan_tag = ?",
				Long.class, CLAN));
	}

	@Test
	void mitgliedRolleMitSchreibfehlerGibt500() throws Exception {
		schreibfehlerAn();
		schreibfehler(post("members/edit",
				new JSONObject().put("discordUserId", ADMIN).put("playerTag", SPIELER).put("role", "admin")));
		assertEquals("member", DBUtil.getValueFromSQL("SELECT clan_role FROM clan_members WHERE player_tag = ?",
				String.class, SPIELER));
	}

	@Test
	void mitgliedEntfernenMitSchreibfehlerGibt500() throws Exception {
		schreibfehlerAn();
		schreibfehler(post("members/remove", new JSONObject().put("discordUserId", ADMIN).put("playerTag", SPIELER)));
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM clan_members WHERE player_tag = ?", Long.class,
				SPIELER), "Mitglied bleibt, Discord-Rollen wurden nicht angefasst");
	}

	@Test
	void zuLangerGrundWirdAbgewiesen() throws Exception {
		HttpResponse<String> a = post("kickpoint-reasons/add", new JSONObject().put("discordUserId", ADMIN)
				.put("clanTag", CLAN).put("reason", "x".repeat(101)).put("amount", 1));
		assertEquals(400, a.statusCode(), a.body());
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag = ?",
				Long.class, CLAN));
	}

	/**
	 * 10.12.2026 (lmablauf): ein über die Website angelegter Kickpunkt läuft um
	 * Berliner Mitternacht ab, auch über die Zeitumstellung und wenn die JVM in
	 * UTC läuft (wie auf dem Server). Vorher 01:00 bzw. 02:00 Berliner Zeit.
	 */
	@Test
	void kickpunktAblaufBerlinerMitternacht() throws Exception {
		tabelle("kickpoints", "CREATE TABLE kickpoints (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, player_tag varchar(19) NOT NULL, "
				+ "clan_tag varchar(19) NOT NULL, date timestamptz NOT NULL, amount bigint NOT NULL, "
				+ "description varchar(100), created_by_discord_id varchar(19) NOT NULL, "
				+ "updated_by_discord_id varchar(19), created_at timestamptz, updated_at timestamptz, "
				+ "expires_at timestamptz)");
		tabelle("member_signoffs", "CREATE TABLE member_signoffs (id bigserial PRIMARY KEY, player_tag text UNIQUE "
				+ "NOT NULL, start_date timestamp, end_date timestamp, reason text, created_by_discord_id text, "
				+ "created_at timestamp DEFAULT NOW(), receive_pings boolean DEFAULT false)");
		java.util.TimeZone vorher = java.util.TimeZone.getDefault();
		try {
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
			// 15.10. (Sommerzeit) + 45 Tage = 29.11. (Winterzeit) 00:00 Berlin = 28.11. 23:00 UTC
			HttpResponse<String> a = post("kickpoints/add", new JSONObject().put("discordUserId", ADMIN)
					.put("playerTag", SPIELER).put("reason", GRUND).put("amount", 1).put("date", "15.10.2026"));
			assertEquals(200, a.statusCode(), a.body());
			assertEquals(java.time.Instant.parse("2026-11-28T23:00:00Z"),
					DBUtil.getDateFromSQL("SELECT expires_at FROM kickpoints WHERE player_tag = ?", SPIELER).toInstant());
			assertEquals(java.time.Instant.parse("2026-10-14T22:00:00Z"),
					DBUtil.getDateFromSQL("SELECT date FROM kickpoints WHERE player_tag = ?", SPIELER).toInstant());
		} finally {
			java.util.TimeZone.setDefault(vorher);
			DBUtil.executeUpdate("DELETE FROM kickpoints WHERE player_tag = ?", SPIELER);
		}
	}
}
