package lostmanager.verwaltung;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Roster und F2P-CWL-Aufstellung über die Website (lostmanager.verwaltung.Aufstellung).
 *
 * Gegen die WEGWERF-Datenbank (LEGEND_TEST_DB_URL, muss "legendtest" im Namen
 * tragen – nie die echte). Überspringt sich ohne. Tabellen, die es dort noch
 * nicht gibt, legt der Test im Aufbau der echten Datenbank an (pg_dump -s vom
 * 01.12.2026) und räumt sie danach wieder weg; die Legend-Tabellen
 * players/clans/clan_members bleiben stehen, nur die eigenen Zeilen gehen.
 */
class AufstellungTest {

	static final String ADMIN = "100000000000000101";
	static final String VIZE = "100000000000000102";
	static final String MITGLIED = "100000000000000103";
	static final String VERLINKT = "100000000000000104";

	static final String CLAN = "#VVVV2";
	static final String CLAN_FREMD = "#VVVV8";
	static final String SP_A = "#VVVV9Q"; // Mitglied im F2P-Clan, TH 17, verlinkt
	static final String SP_B = "#VVVV9R"; // ohne Clan, TH 12
	static final String SP_VIZE = "#VVVV9G"; // Account des Vize
	static final String SP_UNBEKANNT = "#VVVV9Y";

	static final String R1 = "Testroster Website 1";
	static final String R2 = "Testroster Website 2";
	static final String R_ZU = "Testroster Website zu";
	static final String SAISON = "2000-01";
	static final String SAISON_ALT = "2000-02";
	/** Vergangener Monat, dessen Zustand nie auf ABGESCHLOSSEN gesetzt wurde – wie echt 2026-09 bis -11. */
	static final String SAISON_VORBEI = "2001-05";

	/** Tabellen, die der Test selbst anlegt (und nur dann wieder löscht). */
	static final List<String> ANGELEGT = new ArrayList<>();

	static boolean verbinden() {
		String url = System.getenv("LEGEND_TEST_DB_URL");
		if (url == null || !url.contains("legendtest")) {
			return false;
		}
		Connection.url = url;
		Connection.user = System.getenv("LOST_MANAGER_DB_USER");
		Connection.password = System.getenv("LOST_MANAGER_DB_PASSWORD");
		try {
			Connection.getConnection().close();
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
			if (!ANGELEGT.contains(name)) {
				ANGELEGT.add(name);
			}
		}
	}

	@BeforeEach
	void anlegen() {
		assumeTrue(verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		tabelle("users", "CREATE TABLE users (discord_id varchar(30) PRIMARY KEY, name varchar(32), "
				+ "is_admin boolean NOT NULL DEFAULT false, avatar_url text)");
		tabelle("sideclans", "CREATE TABLE sideclans (clan_tag text PRIMARY KEY, name text, belongs_to text, "
				+ "index integer, belongs_to_2 text)");
		tabelle("rosters", "CREATE TABLE rosters (name varchar(255) PRIMARY KEY, clan varchar(255), min_th integer, "
				+ "delete_at timestamp, only_signoff boolean, is_closed boolean DEFAULT false)");
		tabelle("roster_participants", "CREATE TABLE roster_participants (roster_name varchar(255) NOT NULL "
				+ "REFERENCES rosters(name) ON DELETE CASCADE, discord_id varchar(19), account_tag varchar(100) NOT NULL, "
				+ "status varchar(50), th_level integer, PRIMARY KEY (roster_name, account_tag))");
		tabelle("roster_clans", "CREATE TABLE roster_clans (roster_name varchar(255) NOT NULL REFERENCES rosters(name) "
				+ "ON DELETE CASCADE, clan_tag text NOT NULL, PRIMARY KEY (roster_name, clan_tag))");
		tabelle("f2pcwl_seasons", "CREATE TABLE f2pcwl_seasons (season text PRIMARY KEY, state text NOT NULL DEFAULT "
				+ "'PLANUNG', signup_roster varchar(255), created_at timestamp DEFAULT CURRENT_TIMESTAMP, "
				+ "closed_at timestamp, dry_run boolean NOT NULL DEFAULT true)");
		tabelle("f2pcwl_teams", "CREATE TABLE f2pcwl_teams (team_no smallint PRIMARY KEY, host_clan_tag text NOT NULL, "
				+ "role_id text, chat_channel_id text, plan_channel_id text, start_time time, size_target smallint "
				+ "NOT NULL DEFAULT 15, default_soll_stars smallint NOT NULL DEFAULT 3, manager_discord_id text, "
				+ "min_th smallint NOT NULL DEFAULT 1, max_roster smallint NOT NULL DEFAULT 16, vize_channel_id text)");
		tabelle("f2pcwl_roster", "CREATE TABLE f2pcwl_roster (season text NOT NULL REFERENCES f2pcwl_seasons(season) "
				+ "ON DELETE CASCADE, player_tag text NOT NULL, team_no smallint NOT NULL REFERENCES f2pcwl_teams(team_no), "
				+ "slot smallint, origin text NOT NULL DEFAULT 'ANMELDUNG', home_clan_tag text, prev_team_no smallint, "
				+ "soll_stars smallint, strat text, note text, PRIMARY KEY (season, player_tag))");
		tabelle("f2pcwl_roster_geloescht", "CREATE TABLE f2pcwl_roster_geloescht (season text NOT NULL, "
				+ "player_tag text NOT NULL, team_no smallint NOT NULL, slot smallint, origin text NOT NULL, "
				+ "home_clan_tag text, prev_team_no smallint, soll_stars smallint, strat text, note text, "
				+ "geloescht_am timestamptz DEFAULT now(), grund text)");
		tabelle("f2pcwl_player_season", "CREATE TABLE f2pcwl_player_season (player_tag text NOT NULL, season text "
				+ "NOT NULL REFERENCES f2pcwl_seasons(season) ON DELETE CASCADE, team_no smallint, attacks smallint "
				+ "NOT NULL DEFAULT 0, stars smallint NOT NULL DEFAULT 0, hitrate numeric(4,3), days_missed numeric(3,1), "
				+ "bonus_eligible boolean NOT NULL DEFAULT false, bonus_awarded boolean NOT NULL DEFAULT false, "
				+ "bank_days numeric(3,1) NOT NULL DEFAULT 0, PRIMARY KEY (player_tag, season))");

		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO users (discord_id, name, is_admin) VALUES (?, 'admin', true), "
				+ "(?, 'vize', false), (?, 'mitglied', false), (?, 'verlinkt', false)", ADMIN, VIZE, MITGLIED, VERLINKT);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name) VALUES (?, 'Test F2P'), (?, 'Test Fremd')", CLAN, CLAN_FREMD);
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES "
				+ "(?, ?, 'Anna', 17), (?, NULL, 'Bert', 12), (?, ?, 'Vizekonto', 16)", SP_A, VERLINKT, SP_B, SP_VIZE,
				VIZE);
		DBUtil.executeUpdate("INSERT INTO clan_members (clan_tag, player_tag, clan_role) VALUES (?, ?, 'member'), "
				+ "(?, ?, 'coLeader')", CLAN, SP_A, CLAN_FREMD, SP_VIZE);
		DBUtil.executeUpdate("INSERT INTO rosters (name, clan, min_th, is_closed, only_signoff) VALUES "
				+ "(?, ?, 14, false, false), (?, ?, 1, false, false), (?, ?, 1, true, false)", R1, CLAN, R2, CLAN, R_ZU,
				CLAN);
		DBUtil.executeUpdate("INSERT INTO f2pcwl_seasons (season, state, dry_run) VALUES (?, 'ANMELDUNG', true), "
				+ "(?, 'ABGESCHLOSSEN', true), (?, 'ANMELDUNG', false)", SAISON, SAISON_ALT, SAISON_VORBEI);
		// Teams 91-93: weit weg von echten Teamnummern, falls die Tabelle schon Zeilen hat.
		DBUtil.executeUpdate("INSERT INTO f2pcwl_teams (team_no, host_clan_tag, size_target, max_roster, min_th) "
				+ "VALUES (91, ?, 15, 1, 16), (92, ?, 15, 17, 1), (93, ?, 15, 17, 1)", CLAN, CLAN_FREMD, CLAN_FREMD);
	}

	@AfterEach
	void danach() {
		if (verbinden()) {
			aufraeumen();
		}
	}

	static void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM f2pcwl_roster_geloescht WHERE season IN (?, ?, ?)", SAISON, SAISON_ALT,
				SAISON_VORBEI);
		DBUtil.executeUpdate("DELETE FROM f2pcwl_roster WHERE season = ?", SAISON_VORBEI);
		DBUtil.executeUpdate("DELETE FROM f2pcwl_seasons WHERE season IN (?, ?, ?)", SAISON, SAISON_ALT,
				SAISON_VORBEI);
		DBUtil.executeUpdate("DELETE FROM f2pcwl_teams WHERE team_no IN (91, 92, 93)");
		DBUtil.executeUpdate("DELETE FROM rosters WHERE name IN (?, ?, ?)", R1, R2, R_ZU);
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE clan_tag IN (?, ?)", CLAN, CLAN_FREMD);
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag IN (?, ?)", CLAN, CLAN_FREMD);
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag IN (?, ?, ?, ?)", SP_A, SP_B, SP_VIZE, SP_UNBEKANNT);
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id IN (?, ?, ?, ?)", ADMIN, VIZE, MITGLIED, VERLINKT);
	}

	@AfterAll
	static void tabellenWeg() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") == null || !verbinden()) {
			return;
		}
		// Abhängige zuerst.
		for (String t : List.of("roster_participants", "roster_clans", "rosters", "f2pcwl_roster",
				"f2pcwl_roster_geloescht", "f2pcwl_player_season", "f2pcwl_teams", "f2pcwl_seasons", "sideclans",
				"users")) {
			if (ANGELEGT.contains(t)) {
				DBUtil.executeUpdate("DROP TABLE IF EXISTS " + t);
			}
		}
		Connection.getConnection().close();
	}

	// ------------------------------------------------------------------

	static JSONObject los(String wer, String aktion, Object... kv) {
		JSONObject j = new JSONObject().put("discordUserId", wer);
		for (int i = 0; i < kv.length; i += 2) {
			j.put((String) kv[i], kv[i + 1]);
		}
		return Aufstellung.ausfuehren(aktion, j);
	}

	static void ok(JSONObject r) {
		assertTrue(r.optBoolean("success"), () -> "erwartet Erfolg, war: " + r);
	}

	static void status(int code, JSONObject r) {
		assertFalse(r.optBoolean("success"), () -> "erwartet Fehler " + code + ", war: " + r);
		assertEquals(code, r.optInt("statusCode"), () -> r.toString());
	}

	static String rosterStatus(String roster, String tag) {
		return DBUtil.getValueFromSQL("SELECT status FROM roster_participants WHERE roster_name = ? AND account_tag = ?",
				String.class, roster, tag);
	}

	static Integer team(String season, String tag) {
		return DBUtil.getValueFromSQL("SELECT team_no::int FROM f2pcwl_roster WHERE season = ? AND player_tag = ?",
				Integer.class, season, tag);
	}

	// ------------------------------------------------------------------
	// Rechte
	// ------------------------------------------------------------------

	@Test
	void mitgliedDarfWederLesenNochSchreiben() {
		for (String aktion : Aufstellung.alleAktionen()) {
			status(403, los(MITGLIED, aktion, "name", R1, "tag", SP_A, "status", "signup"));
		}
		assertNull(rosterStatus(R1, SP_A));
	}

	@Test
	void ohneOderMitKaputterIdAbgewiesen() {
		status(400, Aufstellung.ausfuehren("roster/uebersicht", new JSONObject()));
		status(400, Aufstellung.ausfuehren("roster/uebersicht", new JSONObject().put("discordUserId", "1 OR 1=1")));
	}

	@Test
	void vizeUndAdminDuerfen() {
		ok(los(VIZE, "roster/uebersicht"));
		ok(los(ADMIN, "roster/uebersicht"));
		ok(los(VIZE, "f2pcwl/uebersicht", "season", SAISON));
	}

	// ------------------------------------------------------------------
	// Roster
	// ------------------------------------------------------------------

	@Test
	void rosterEintragenWieForceSignup() {
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", "vvvv9q", "status", "signup"));
		assertEquals("signup", rosterStatus(R1, SP_A));
		// Discord-ID ist die verlinkte des Spielers, nicht die des Vize
		assertEquals(VERLINKT, DBUtil.getValueFromSQL(
				"SELECT discord_id FROM roster_participants WHERE roster_name = ? AND account_tag = ?", String.class, R1,
				SP_A));
		// Ohne Verlinkung: die des Handelnden (wie force_signup)
		ok(los(VIZE, "roster/eintragen", "name", R2, "tag", SP_B, "status", "signup"));
		assertEquals(VIZE, DBUtil.getValueFromSQL(
				"SELECT discord_id FROM roster_participants WHERE roster_name = ? AND account_tag = ?", String.class, R2,
				SP_B));

		// Zweimal eintragen: kein stilles Umschalten wie beim Knopf, sondern 409
		JSONObject doppelt = los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "signoff");
		status(409, doppelt);
		assertTrue(doppelt.optBoolean("konflikt"));
		assertEquals("signup", rosterStatus(R1, SP_A));
	}

	@Test
	void rosterPruefungen() {
		status(400, los(VIZE, "roster/eintragen", "name", R1, "tag", SP_B, "status", "signup")); // TH 12 < 14
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_B, "status", "signoff")); // Abmelden geht
		status(404, los(VIZE, "roster/eintragen", "name", R1, "tag", SP_UNBEKANNT, "status", "signup"));
		status(400, los(VIZE, "roster/eintragen", "name", R_ZU, "tag", SP_A, "status", "signup")); // geschlossen
		status(404, los(VIZE, "roster/eintragen", "name", "gibt es nicht", "tag", SP_A, "status", "signup"));
		status(400, los(VIZE, "roster/eintragen", "name", R1, "tag", "#OOOO", "status", "signup")); // O statt 0
		status(400, los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "vielleicht"));
		status(400, los(VIZE, "roster/status", "name", R1, "tag", SP_B, "von", "signoff", "nach", "signup"));
		assertEquals("signoff", rosterStatus(R1, SP_B));
	}

	@Test
	void rosterStatusUndEntfernenNurVomGesehenenStand() {
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "signup"));
		// Jemand sah noch "abgemeldet": 409, nichts geändert
		status(409, los(VIZE, "roster/status", "name", R1, "tag", SP_A, "von", "signoff", "nach", "signup"));
		ok(los(VIZE, "roster/status", "name", R1, "tag", SP_A, "von", "signup", "nach", "signoff"));
		assertEquals("signoff", rosterStatus(R1, SP_A));
		status(409, los(VIZE, "roster/entfernen", "name", R1, "tag", SP_A, "von", "signup"));
		assertEquals("signoff", rosterStatus(R1, SP_A));
		ok(los(VIZE, "roster/entfernen", "name", R1, "tag", SP_A, "von", "signoff"));
		assertNull(rosterStatus(R1, SP_A));
		// Schon weg: 409 statt Erfolg
		JSONObject weg = los(VIZE, "roster/entfernen", "name", R1, "tag", SP_A, "von", "signoff");
		status(409, weg);
		assertTrue(weg.getString("error").contains("nicht mehr"));
	}

	@Test
	void rosterVerschieben() {
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "signup"));
		ok(los(VIZE, "roster/verschieben", "name", R1, "tag", SP_A, "von", "signup", "ziel", R2));
		assertNull(rosterStatus(R1, SP_A));
		assertEquals("signup", rosterStatus(R2, SP_A));
		assertEquals(VERLINKT, DBUtil.getValueFromSQL(
				"SELECT discord_id FROM roster_participants WHERE roster_name = ? AND account_tag = ?", String.class, R2,
				SP_A));
		// Ziel hat ihn schon: 409, Quelle bleibt unberührt
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "signoff"));
		status(409, los(VIZE, "roster/verschieben", "name", R1, "tag", SP_A, "von", "signoff", "ziel", R2));
		assertEquals("signoff", rosterStatus(R1, SP_A));
		assertEquals("signup", rosterStatus(R2, SP_A));
		// In einen geschlossenen Roster nicht
		status(400, los(VIZE, "roster/verschieben", "name", R1, "tag", SP_A, "von", "signoff", "ziel", R_ZU));
		// Mindest-Rathaus des Ziels gilt für Angemeldete
		ok(los(VIZE, "roster/eintragen", "name", R2, "tag", SP_B, "status", "signup"));
		status(400, los(VIZE, "roster/verschieben", "name", R2, "tag", SP_B, "von", "signup", "ziel", R1));
		assertEquals("signup", rosterStatus(R2, SP_B));
		status(400, los(VIZE, "roster/verschieben", "name", R2, "tag", SP_B, "von", "signup", "ziel", R2));
	}

	@Test
	void rosterLesen() {
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_A, "status", "signup"));
		ok(los(VIZE, "roster/eintragen", "name", R1, "tag", SP_B, "status", "signoff"));
		JSONObject l = los(VIZE, "roster/liste", "name", R1);
		ok(l);
		JSONArray t = l.getJSONArray("teilnehmer");
		assertEquals(2, t.length());
		assertEquals("Anna", t.getJSONObject(0).getString("name"));
		assertEquals("Test F2P", t.getJSONObject(0).getString("clan"));
		assertEquals(14, l.getJSONObject("roster").getInt("minTh"));

		JSONObject u = los(VIZE, "roster/uebersicht");
		JSONObject r1 = null;
		for (Object o : u.getJSONArray("rosters")) {
			if (R1.equals(((JSONObject) o).getString("name"))) {
				r1 = (JSONObject) o;
			}
		}
		assertNotNull(r1);
		assertEquals(1, r1.getInt("dabei"));
		assertEquals(1, r1.getInt("abgemeldet"));
		assertEquals("Test F2P", r1.getJSONArray("clans").getJSONObject(0).getString("name"));
	}

	@Test
	void spielerSuche() {
		JSONArray s = los(VIZE, "spieler/suche", "q", "ann").getJSONArray("spieler");
		assertEquals(1, s.length());
		assertEquals(SP_A, s.getJSONObject(0).getString("tag"));
		assertEquals(1, los(VIZE, "spieler/suche", "q", "vvvv9r").getJSONArray("spieler").length());
		assertEquals(0, los(VIZE, "spieler/suche", "q", "a").getJSONArray("spieler").length()); // zu kurz
		// LIKE-Zeichen sind keine Platzhalter
		assertEquals(0, los(VIZE, "spieler/suche", "q", "%%").getJSONArray("spieler").length());
	}

	// ------------------------------------------------------------------
	// F2P-CWL
	// ------------------------------------------------------------------

	@Test
	void f2pHinzufuegenMitHerkunft() {
		JSONObject a = los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 92);
		ok(a);
		assertEquals(92, team(SAISON, SP_A));
		assertEquals("ANMELDUNG", DBUtil.getValueFromSQL(
				"SELECT origin FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", String.class, SAISON, SP_A));
		assertEquals(CLAN, DBUtil.getValueFromSQL(
				"SELECT home_clan_tag FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", String.class, SAISON,
				SP_A));
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_B, "team", 92));
		assertEquals("GAST", DBUtil.getValueFromSQL(
				"SELECT origin FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", String.class, SAISON, SP_B));

		JSONObject doppelt = los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 93);
		status(409, doppelt);
		assertTrue(doppelt.getString("error").contains("Team 92"));
		assertEquals(92, team(SAISON, SP_A));
	}

	/** Ein vergangener Monat ist zu, auch wenn sein Zustand nie auf ABGESCHLOSSEN kam. */
	@Test
	void f2pVergangeneSaisonBleibt() {
		DBUtil.executeUpdate(
				"INSERT INTO f2pcwl_roster (season, player_tag, team_no, origin) VALUES (?, ?, 92, 'ANMELDUNG')",
				SAISON_VORBEI, SP_A);
		status(400, los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON_VORBEI, "tag", SP_B, "team", 92));
		status(400, los(VIZE, "f2pcwl/verschieben", "season", SAISON_VORBEI, "tag", SP_A, "von", 92, "nach", 93));
		status(400, los(VIZE, "f2pcwl/entfernen", "season", SAISON_VORBEI, "tag", SP_A, "von", 92));
		assertEquals(92, team(SAISON_VORBEI, SP_A));
		assertNull(team(SAISON_VORBEI, SP_B));
		JSONObject u = los(VIZE, "f2pcwl/uebersicht", "season", SAISON_VORBEI);
		ok(u);
		assertEquals(false, u.getBoolean("bearbeitbar"));
		assertEquals("ABGESCHLOSSEN", u.getString("state"));
		// Probe-Saison, laufender und kommender Monat bleiben offen
		java.time.YearMonth jetzt = java.time.YearMonth.now(java.time.ZoneOffset.UTC);
		assertEquals(false, Aufstellung.vorbei(Aufstellung.PROBE_SAISON));
		assertEquals(false, Aufstellung.vorbei(jetzt.toString()));
		assertEquals(false, Aufstellung.vorbei(jetzt.plusMonths(1).toString()));
		assertEquals(true, Aufstellung.vorbei(jetzt.minusMonths(1).toString()));
	}

	@Test
	void f2pPruefungen() {
		status(400, los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 99)); // kein Team
		status(400, los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON_ALT, "tag", SP_A, "team", 92)); // abgeschlossen
		status(404, los(VIZE, "f2pcwl/hinzufuegen", "season", "2000-03", "tag", SP_A, "team", 92));
		status(400, los(VIZE, "f2pcwl/hinzufuegen", "season", "2000-13", "tag", SP_A, "team", 92));
		status(404, los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_UNBEKANNT, "team", 92));
		assertNull(team(SAISON, SP_A));
	}

	@Test
	void f2pVerschiebenNurVomGesehenenTeam() {
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 92));
		JSONObject alt = los(VIZE, "f2pcwl/verschieben", "season", SAISON, "tag", SP_A, "von", 93, "nach", 91);
		status(409, alt);
		assertTrue(alt.getString("error").contains("Team 92"));
		assertEquals(92, team(SAISON, SP_A));

		JSONObject r = los(VIZE, "f2pcwl/verschieben", "season", SAISON, "tag", SP_A, "von", 92, "nach", 93);
		ok(r);
		assertEquals(93, team(SAISON, SP_A));
		// Herkunft und Vorteam bleiben (wie /f2pcwl verschiebe)
		assertEquals("ANMELDUNG", DBUtil.getValueFromSQL(
				"SELECT origin FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", String.class, SAISON, SP_A));
		status(400, los(VIZE, "f2pcwl/verschieben", "season", SAISON, "tag", SP_A, "von", 93, "nach", 99));
	}

	@Test
	void f2pHinweiseKaderRathausScharf() {
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 91));
		JSONObject r = los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_B, "team", 91);
		ok(r);
		String h = r.getJSONArray("hinweise").toString();
		assertTrue(h.contains("mehr als der Kader fasst"), h); // max_roster 1
		assertTrue(h.contains("Rathaus 12"), h); // min_th 16
		assertFalse(h.contains("scharf"), h); // Trockenlauf

		DBUtil.executeUpdate("UPDATE f2pcwl_seasons SET dry_run = false WHERE season = ?", SAISON);
		JSONObject s = los(VIZE, "f2pcwl/verschieben", "season", SAISON, "tag", SP_B, "von", 91, "nach", 92);
		assertTrue(s.getJSONArray("hinweise").toString().contains("/f2pcwl uebernehmen"));
	}

	@Test
	void f2pEntfernenLandetImPapierkorb() {
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 92));
		status(409, los(VIZE, "f2pcwl/entfernen", "season", SAISON, "tag", SP_A, "von", 93, "grund", "x"));
		assertEquals(92, team(SAISON, SP_A));
		ok(los(VIZE, "f2pcwl/entfernen", "season", SAISON, "tag", SP_A, "von", 92, "grund",
				"will\nnicht\n[2026-12-01] gefälschte Zeile"));
		assertNull(team(SAISON, SP_A));
		String grund = DBUtil.getValueFromSQL(
				"SELECT grund FROM f2pcwl_roster_geloescht WHERE season = ? AND player_tag = ?", String.class, SAISON,
				SP_A);
		assertNotNull(grund);
		assertTrue(grund.startsWith("Website <@" + VIZE + ">"), grund);
		assertFalse(grund.contains("\n"), grund);
	}

	@Test
	void f2pUebersicht() {
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 92));
		JSONObject u = los(VIZE, "f2pcwl/uebersicht", "season", SAISON);
		ok(u);
		assertTrue(u.getBoolean("trockenlauf"));
		assertTrue(u.getBoolean("bearbeitbar"));
		assertEquals(1, u.getJSONArray("spieler").length());
		JSONObject sp = u.getJSONArray("spieler").getJSONObject(0);
		assertEquals("Anna", sp.getString("name"));
		assertEquals(92, sp.getInt("team"));
		assertEquals("Test F2P", sp.getString("heimatclan"));
		assertTrue(sp.getBoolean("verlinkt"));
		assertFalse(los(VIZE, "f2pcwl/uebersicht", "season", SAISON_ALT).getBoolean("bearbeitbar"));
		status(404, los(VIZE, "f2pcwl/uebersicht", "season", "2000-03"));
	}

	/** Zwei Vize schieben gleichzeitig denselben Spieler: genau einer gewinnt, der andere sieht 409. */
	@Test
	void gleichzeitigGewinntNichtsStillschweigend() throws Exception {
		ok(los(VIZE, "f2pcwl/hinzufuegen", "season", SAISON, "tag", SP_A, "team", 91));
		for (int runde = 0; runde < 10; runde++) {
			int von = team(SAISON, SP_A);
			int z1 = von == 92 ? 93 : 92;
			int z2 = von == 91 ? 93 : 91;
			CountDownLatch start = new CountDownLatch(1);
			JSONObject[] erg = new JSONObject[2];
			Thread a = new Thread(() -> {
				try {
					start.await();
				} catch (InterruptedException e) {
					return;
				}
				erg[0] = los(VIZE, "f2pcwl/verschieben", "season", SAISON, "tag", SP_A, "von", von, "nach", z1);
			});
			Thread b = new Thread(() -> {
				try {
					start.await();
				} catch (InterruptedException e) {
					return;
				}
				erg[1] = los(ADMIN, "f2pcwl/verschieben", "season", SAISON, "tag", SP_A, "von", von, "nach", z2);
			});
			a.start();
			b.start();
			start.countDown();
			a.join();
			b.join();
			int erfolge = (erg[0].optBoolean("success") ? 1 : 0) + (erg[1].optBoolean("success") ? 1 : 0);
			assertEquals(1, erfolge, erg[0] + " / " + erg[1]);
			JSONObject gewinner = erg[0].optBoolean("success") ? erg[0] : erg[1];
			JSONObject verlierer = gewinner == erg[0] ? erg[1] : erg[0];
			assertEquals(409, verlierer.getInt("statusCode"));
			int erwartet = gewinner == erg[0] ? z1 : z2;
			assertEquals(erwartet, team(SAISON, SP_A));
		}
	}
}
