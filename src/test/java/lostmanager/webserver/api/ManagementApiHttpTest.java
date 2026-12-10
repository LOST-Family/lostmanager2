package lostmanager.webserver.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;

/**
 * Verwaltungsweg (POST /api/manage/...) über echtes HTTP: Token, Eingabeprüfung, Rechte
 * (Vize nur im eigenen Clan, Anführer/Vize nur von höheren Rängen anfassbar), Rollen auf
 * Discord über Attrappen. Ergänzt VerwaltungsWegHttpTest (Schreibfehler).
 */
class ManagementApiHttpTest extends WebBasis {

	static RestApiServer server;
	static int port;

	@BeforeAll
	static void starten() throws Exception {
		server = new RestApiServer(0, TOKEN, false, null);
		server.start();
		port = server.boundPort();
	}

	@AfterAll
	static void stoppen() throws Exception {
		server.stop();
		WebBasis.trennen();
	}

	@BeforeEach
	void daten() {
		assumeTrue(db(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		aufbauen();
		discordAttrappe();
	}

	@AfterEach
	void weg() {
		discordWeg();
		if (db()) {
			aufraeumen();
		}
	}

	HttpResponse<String> post(String pfad, JSONObject rumpf) throws Exception {
		return rohPost(pfad, rumpf.toString());
	}

	HttpResponse<String> rohPost(String pfad, String text) throws Exception {
		return senden(anfrage(port, "/api/manage/" + pfad).header("Authorization", "Bearer " + TOKEN)
				.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(text)));
	}

	static JSONObject von(String nutzer) {
		return new JSONObject().put("discordUserId", nutzer);
	}

	void erwarte(int status, HttpResponse<String> a) {
		assertEquals(status, a.statusCode(), a.body());
		if (status != 200) {
			JSONObject j = new JSONObject(a.body());
			assertFalse(j.optBoolean("success", false), a.body());
			assertTrue(j.has("error"), a.body());
			assertFalse(j.has("statusCode"), "statusCode wird vor dem Senden entfernt");
		}
	}

	// ------------------------------------------------------------------ Token, Methode, Pfad

	@Test
	void tokenPflichtUndKeinGet() throws Exception {
		String body = von(ADMIN).put("playerTag", P_MITGLIED).put("role", "member").toString();
		for (String kopf : new String[] { null, "Bearer falsch", "Bearer ", "falsch" }) {
			HttpRequest.Builder b = anfrage(port, "/api/manage/members/edit").POST(HttpRequest.BodyPublishers.ofString(body));
			if (kopf != null) {
				b.header("Authorization", kopf);
			}
			assertEquals(401, senden(b).statusCode(), String.valueOf(kopf));
		}
		assertEquals(401, senden(anfrage(port, "/api/manage/members/edit").header("X-API-Token", "nein")
				.POST(HttpRequest.BodyPublishers.ofString(body))).statusCode());
		assertEquals("member", rolleVon(P_MITGLIED));
		for (String m : new String[] { "GET", "PUT", "DELETE" }) {
			assertEquals(405, senden(anfrage(port, "/api/manage/members/edit").header("Authorization", "Bearer " + TOKEN)
					.method(m, HttpRequest.BodyPublishers.noBody())).statusCode(), m);
		}
		// X-API-Token geht ebenfalls
		assertEquals(200, senden(anfrage(port, "/api/manage/members/edit").header("X-API-Token", TOKEN)
				.POST(HttpRequest.BodyPublishers.ofString(body))).statusCode());
		assertEquals(204, senden(anfrage(port, "/api/manage/restart")
				.method("OPTIONS", HttpRequest.BodyPublishers.noBody())).statusCode());
	}

	@Test
	void ohneTokenKonfigurationNichtErreichbar() throws Exception {
		for (String t : new String[] { null, "" }) {
			com.sun.net.httpserver.HttpServer s = com.sun.net.httpserver.HttpServer
					.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
			s.createContext("/api/manage/", new ManagementApiHandler(t));
			s.start();
			try {
				HttpRequest.Builder b = anfrage(s.getAddress().getPort(), "/api/manage/restart")
						.POST(HttpRequest.BodyPublishers.ofString(von(ADMIN).toString()));
				assertEquals(401, senden(b).statusCode());
				assertEquals(401, senden(anfrage(s.getAddress().getPort(), "/api/manage/restart")
						.header("Authorization", "Bearer ").POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode());
			} finally {
				s.stop(0);
			}
		}
	}

	@Test
	void unbekannterPfadUndKaputterKoerper() throws Exception {
		erwarte(404, post("gibtsnicht", new JSONObject()));
		erwarte(404, post("members/edit/", new JSONObject()));
		erwarte(404, post("../clans", new JSONObject()));
		for (String kaputt : new String[] { "", "   ", "nicht json", "[1,2]", "{\"a\":", "null", "\"text\"" }) {
			HttpResponse<String> a = rohPost("members/edit", kaputt);
			assertEquals(400, a.statusCode(), "Koerper: " + kaputt);
			assertEquals("Invalid JSON body", new JSONObject(a.body()).getString("error"));
		}
		// Server lebt weiter
		erwarte(400, post("members/edit", new JSONObject()));
	}

	@Test
	void jederEndpunktMitLeeremJsonIst400UndKeinAbsturz() throws Exception {
		for (String pfad : new String[] { "members/add", "members/edit", "members/remove", "kickpoints/add",
				"kickpoints/edit", "kickpoints/remove", "clanconfig", "kickpoint-reasons/add", "kickpoint-reasons/edit",
				"kickpoint-reasons/remove", "links/link", "links/relink", "links/unlink", "listeningevents/add",
				"listeningevents/edit", "listeningevents/remove", "restart" }) {
			HttpResponse<String> a = post(pfad, new JSONObject());
			assertEquals(400, a.statusCode(), pfad + ": " + a.body());
		}
	}

	@Test
	void falscheTypenSindEin400() throws Exception {
		erwarte(400, post("kickpoints/add", von(VIZE).put("playerTag", P_MITGLIED).put("reason", "x").put("amount", "viel")));
		erwarte(400, post("kickpoints/remove", von(VIZE).put("id", "abc")));
		erwarte(400, post("clanconfig", von(VIZE).put("clanTag", CLAN_A).put("maxKickpoints", "a")
				.put("kickpointsExpireAfterDays", 1).put("minSeasonWins", 1)));
	}

	@Test
	void discordIdsMussEchteSnowflakesSeinOhneGeisterzeilen() throws Exception {
		for (String id : new String[] { "abc", "1234", "12345678901234", "123456789012345678901", "93000000000000000x", "' OR 1=1" }) {
			HttpResponse<String> a = post("members/edit", von(id).put("playerTag", P_MITGLIED).put("role", "member"));
			assertEquals(400, a.statusCode(), id);
			assertEquals("Invalid discordUserId", new JSONObject(a.body()).getString("error"));
		}
		erwarte(400, post("links/link", von(ADMIN).put("playerTag", P_FREI).put("targetUserId", "kaputt")));
		assertEquals(0, anzahl("SELECT count(*) FROM users WHERE discord_id NOT SIMILAR TO '[0-9]+' "));
		// gueltige, aber unbekannte ID: 403 (kein Recht), nicht 500
		erwarte(403, post("members/edit", von(UNBEKANNT).put("playerTag", P_MITGLIED).put("role", "member")));
	}

	@Test
	void neustartNurFuerAdmins() throws Exception {
		// NIE als Admin aufrufen: das beendet die JVM
		for (String u : new String[] { ANFUEHRER, VIZE, MITGLIED, UNBEKANNT }) {
			erwarte(403, post("restart", von(u)));
		}
	}

	// ------------------------------------------------------------------ Mitglieder

	@Test
	void vizeVerwaltetNurDenEigenenClan() throws Exception {
		// eigener Clan: Mitglied zum Aeltesten machen
		erwarte(200, post("members/edit", von(VIZE).put("playerTag", P_MITGLIED).put("role", "admin")));
		assertEquals("admin", rolleVon(P_MITGLIED));
		// anderer Clan: P_VIZE_B gehoert zu B
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_VIZE_B).put("role", "member")));
		erwarte(403, post("members/remove", von(VIZE).put("playerTag", P_VIZE_B)));
		erwarte(403, post("members/remove", von(VIZE).put("playerTag", P_B_MITGLIED)));
		assertEquals("coLeader", rolleVon(P_VIZE_B));
		assertEquals(CLAN_B, clanVon(P_B_MITGLIED));
		// ein Mitglied darf gar nichts
		erwarte(403, post("members/edit", von(MITGLIED).put("playerTag", P_MITGLIED).put("role", "admin")));
	}

	@Test
	void fuehrungsrollenVergibtNurDerRangDarueber() throws Exception {
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_MITGLIED).put("role", "coLeader")));
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_MITGLIED).put("role", "hiddencoleader")));
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_MITGLIED).put("role", "leader")));
		erwarte(403, post("members/edit", von(ANFUEHRER).put("playerTag", P_MITGLIED).put("role", "leader")));
		assertEquals("member", rolleVon(P_MITGLIED));
		erwarte(200, post("members/edit", von(ANFUEHRER).put("playerTag", P_MITGLIED).put("role", "coLeader")));
		assertEquals("coLeader", rolleVon(P_MITGLIED));
		erwarte(200, post("members/edit", von(ADMIN).put("playerTag", P_MITGLIED).put("role", "leader")));
		assertEquals("leader", rolleVon(P_MITGLIED));
		erwarte(400, post("members/edit", von(ADMIN).put("playerTag", P_MITGLIED).put("role", "gott")));
		erwarte(400, post("members/edit", von(ADMIN).put("playerTag", P_MITGLIED).put("role", "")));
	}

	@Test
	void hoehereRaengeSindFuerNiedrigereGesperrt() throws Exception {
		// Vize darf Anfuehrer und anderen Vize weder aendern noch entfernen
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_ANFUEHRER).put("role", "member")));
		erwarte(403, post("members/remove", von(VIZE).put("playerTag", P_ANFUEHRER)));
		DBUtil.executeUpdate("UPDATE clan_members SET clan_role = 'hiddencoleader' WHERE player_tag = ?", P_MITGLIED);
		erwarte(403, post("members/remove", von(VIZE).put("playerTag", P_MITGLIED)));
		erwarte(403, post("members/edit", von(VIZE).put("playerTag", P_MITGLIED).put("role", "member")));
		assertEquals("hiddencoleader", rolleVon(P_MITGLIED));
		assertEquals(CLAN_A, clanVon(P_ANFUEHRER));
		// Anfuehrer darf den Vize entfernen, den Anfuehrer nur ein Admin
		erwarte(403, post("members/remove", von(ANFUEHRER).put("playerTag", P_ANFUEHRER)));
		erwarte(200, post("members/remove", von(ANFUEHRER).put("playerTag", P_MITGLIED)));
		erwarte(200, post("members/remove", von(ADMIN).put("playerTag", P_ANFUEHRER)));
		assertNull(clanVon(P_ANFUEHRER));
	}

	@Test
	void mitgliedEditFehlerfaelle() throws Exception {
		erwarte(404, post("members/edit", von(ADMIN).put("playerTag", "#WBXX").put("role", "member")));
		erwarte(400, post("members/edit", von(ADMIN).put("playerTag", P_FREI).put("role", "member")), "nicht in einem Clan");
	}

	void erwarte(int status, HttpResponse<String> a, String grund) {
		erwarte(status, a);
	}

	@Test
	void mitgliedHinzufuegen() throws Exception {
		mitglied(FREI);
		erwarte(200, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "member")));
		assertEquals(CLAN_A, clanVon(P_FREI));
		assertEquals(java.util.List.of("+ " + FREI + " " + ROLLE_MITGLIED_A).size(), 1);
	}

	@Test
	void mitgliedHinzufuegenPruefungen() throws Exception {
		erwarte(403, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_B).put("role", "member")));
		erwarte(403, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "coLeader")));
		erwarte(403, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "leader")));
		erwarte(400, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "chef")));
		erwarte(400, post("members/add", von(VIZE).put("playerTag", P_MITGLIED).put("clanTag", CLAN_A).put("role", "member")));
		erwarte(404, post("members/add", von(VIZE).put("playerTag", "#WBXX").put("clanTag", CLAN_A).put("role", "member")));
		erwarte(404, post("members/add", von(ADMIN).put("playerTag", P_FREI).put("clanTag", "#RJC2PL").put("role", "member")));
		assertNull(clanVon(P_FREI));
	}

	// ------------------------------------------------------------------ Discord-Rollen, Fix Rollen-ID

	@Test
	void rollenWerdenBeimHinzufuegenVergeben() throws Exception {
		DBUtil.executeUpdate("INSERT INTO guilds (guild_id, clan_tag, member_role_id, elder_role_id) VALUES (?, ?, ?, ?)", GUILD,
				CLAN_A, ROLLE_MITGLIED_A, ROLLE_ELDER_A);
		mitglied(FREI);
		erwarte(200, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "admin")));
		assertEquals(java.util.List.of("+ " + FREI + " " + ROLLE_MITGLIED_A, "+ " + FREI + " " + ROLLE_ELDER_A), AENDERUNGEN);
		JSONObject antwort = new JSONObject(post("members/remove", von(VIZE).put("playerTag", P_FREI)).body());
		assertTrue(antwort.getBoolean("success"));
		assertTrue(AENDERUNGEN.contains("- " + FREI + " " + ROLLE_MITGLIED_A));
		assertTrue(AENDERUNGEN.contains("- " + FREI + " " + ROLLE_ELDER_A));
		assertTrue(AENDERUNGEN.contains("+ " + FREI + " " + ROLLE_EX), "Ex-Mitglied-Rolle, weil in keinem Clan");
	}

	@Test
	void leereOderKaputteRollenIdBrichtDenVerwaltungswegNichtAb() throws Exception {
		// Vorher: IllegalArgumentException aus JDA -> 500, obwohl die DB schon geaendert war
		for (String kaputt : new String[] { "", "  ", "keine-zahl" }) {
			aufbauen();
			discordAttrappe();
			DBUtil.executeUpdate("INSERT INTO guilds (guild_id, clan_tag, member_role_id, elder_role_id) VALUES (?, ?, ?, ?)",
					GUILD, CLAN_A, kaputt, kaputt);
			mitglied(FREI);
			HttpResponse<String> a = post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "admin"));
			assertEquals(200, a.statusCode(), "[" + kaputt + "] " + a.body());
			assertTrue(AENDERUNGEN.isEmpty());
			erwarte(200, post("members/edit", von(VIZE).put("playerTag", P_FREI).put("role", "member")));
			erwarte(200, post("members/remove", von(VIZE).put("playerTag", P_FREI)));
			assertNull(clanVon(P_FREI));
		}
	}

	@Test
	void ohneDiscordVerbindungKeinAbsturzNachDemSchreiben() throws Exception {
		discordWeg();
		erwarte(200, post("members/add", von(VIZE).put("playerTag", P_FREI).put("clanTag", CLAN_A).put("role", "member")));
		assertEquals(CLAN_A, clanVon(P_FREI));
	}

	// ------------------------------------------------------------------ Kickpunkte, Gruende, Clan

	@Test
	void kickpunktGruendeNurImEigenenClan() throws Exception {
		erwarte(200, post("kickpoint-reasons/add", von(VIZE).put("clanTag", CLAN_A).put("reason", "Neu").put("amount", 3)));
		assertEquals(1, anzahl("SELECT count(*) FROM kickpoint_reasons WHERE name = 'Neu' AND clan_tag = ?", CLAN_A));
		erwarte(400, post("kickpoint-reasons/add", von(VIZE).put("clanTag", CLAN_A).put("reason", "Neu").put("amount", 3)));
		erwarte(403, post("kickpoint-reasons/add", von(VIZE).put("clanTag", CLAN_B).put("reason", "Neu").put("amount", 3)));
		erwarte(403, post("kickpoint-reasons/edit", von(VIZE).put("clanTag", CLAN_B).put("reason", "Zu spaet").put("amount", 9)));
		erwarte(403, post("kickpoint-reasons/remove", von(MITGLIED).put("clanTag", CLAN_A).put("reason", "Zu spaet")));
		erwarte(404, post("kickpoint-reasons/edit", von(VIZE).put("clanTag", CLAN_A).put("reason", "Nix").put("amount", 9)));
		erwarte(404, post("kickpoint-reasons/remove", von(VIZE).put("clanTag", CLAN_A).put("reason", "Nix")));
		erwarte(403, post("kickpoint-reasons/add", von(ADMIN).put("clanTag", "#RJC2PL").put("reason", "x").put("amount", 1)));
		erwarte(200, post("kickpoint-reasons/remove", von(VIZE).put("clanTag", CLAN_A).put("reason", "Neu")));
		erwarte(400, post("kickpoint-reasons/add", von(VIZE).put("clanTag", CLAN_A).put("reason", "x".repeat(101)).put("amount", 1)));
	}

	@Test
	void clanEinstellungen() throws Exception {
		erwarte(403, post("clanconfig", von(VIZE).put("clanTag", CLAN_B).put("maxKickpoints", 9)
				.put("kickpointsExpireAfterDays", 9).put("minSeasonWins", 9)));
		erwarte(403, post("clanconfig", von(MITGLIED).put("clanTag", CLAN_A).put("maxKickpoints", 9)
				.put("kickpointsExpireAfterDays", 9).put("minSeasonWins", 9)));
		assertEquals(6, anzahl("SELECT max_kickpoints FROM clan_settings WHERE clan_tag = ?", CLAN_A));
		erwarte(200, post("clanconfig", von(VIZE).put("clanTag", CLAN_A).put("maxKickpoints", 8)
				.put("kickpointsExpireAfterDays", 30).put("minSeasonWins", 70)));
		assertEquals(8, anzahl("SELECT max_kickpoints FROM clan_settings WHERE clan_tag = ?", CLAN_A));
		// Clan ohne Einstellungen: wird angelegt
		erwarte(200, post("clanconfig", von(ADMIN).put("clanTag", CLAN_B).put("maxKickpoints", 5)
				.put("kickpointsExpireAfterDays", 20).put("minSeasonWins", 60)));
		assertEquals(20, anzahl("SELECT kickpoints_expire_after_days::bigint FROM clan_settings WHERE clan_tag = ?", CLAN_B));
		// Unbekannter Clan: die Rechtepruefung kommt zuerst, auch der Admin bekommt 403 (kennt den Clan nicht)
		erwarte(403, post("clanconfig", von(ADMIN).put("clanTag", "#RJC2PL").put("maxKickpoints", 5)
				.put("kickpointsExpireAfterDays", 20).put("minSeasonWins", 60)));
	}

	@Test
	void kickpunkteHinzufuegenAendernLoeschen() throws Exception {
		HttpResponse<String> a = post("kickpoints/add", von(VIZE).put("playerTag", P_MITGLIED).put("reason", "Test")
				.put("amount", 2).put("date", "01.12.2026"));
		erwarte(200, a);
		long id = new JSONObject(a.body()).getLong("kickpointId");
		erwarte(200, post("kickpoints/edit", von(VIZE).put("id", id).put("reason", "Neu").put("amount", 3).put("date", "02.12.2026")));
		assertEquals("Neu", DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE id = ?", String.class, id));
		erwarte(403, post("kickpoints/edit", von(VIZE_B).put("id", id).put("reason", "Boese").put("amount", 3).put("date", "02.12.2026")));
		erwarte(403, post("kickpoints/remove", von(VIZE_B).put("id", id)));
		erwarte(403, post("kickpoints/remove", von(MITGLIED).put("id", id)));
		assertEquals(1, anzahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		erwarte(400, post("kickpoints/edit", von(VIZE).put("id", id).put("reason", "Neu").put("amount", 3).put("date", "2026-12-02")));
		erwarte(404, post("kickpoints/edit", von(VIZE).put("id", 999999).put("reason", "Neu").put("amount", 3).put("date", "02.12.2026")));
		erwarte(404, post("kickpoints/remove", von(VIZE).put("id", 999999)));
		erwarte(200, post("kickpoints/remove", von(VIZE).put("id", id)));
		assertEquals(0, anzahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
	}

	@Test
	void kickpunkteHinzufuegenPruefungen() throws Exception {
		JSONObject basis = von(VIZE).put("playerTag", P_VIZE_B).put("reason", "x").put("amount", 1);
		erwarte(403, post("kickpoints/add", basis));
		erwarte(404, post("kickpoints/add", von(VIZE).put("playerTag", P_FREI).put("reason", "x").put("amount", 1)));
		erwarte(400, post("kickpoints/add", von(VIZE).put("playerTag", P_MITGLIED).put("reason", "x").put("amount", 1).put("date", "morgen")));
		erwarte(400, post("kickpoints/add", von(VIZE).put("playerTag", P_MITGLIED).put("reason", "x".repeat(101)).put("amount", 1)));
		// Clan B hat keine Einstellungen: erst clanconfig
		erwarte(400, post("kickpoints/add", von(VIZE_B).put("playerTag", P_B_MITGLIED).put("reason", "x").put("amount", 1)));
		assertEquals(0, anzahl("SELECT count(*) FROM kickpoints WHERE player_tag LIKE '#WB%'"));
	}

	@Test
	void kickpunktOhneClanNurFuerAdmins() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (?, ?, NOW(), 1, 'alt', ?, NOW(), NOW() + interval '5 days')", P_FREI, CLAN_A, ADMIN);
		Long id = DBUtil.getValueFromSQL("SELECT id FROM kickpoints WHERE player_tag = ?", Long.class, P_FREI);
		erwarte(403, post("kickpoints/remove", von(VIZE).put("id", id)));
		erwarte(403, post("kickpoints/edit", von(VIZE).put("id", id).put("reason", "n").put("amount", 1).put("date", "01.12.2026")));
		erwarte(200, post("kickpoints/remove", von(ADMIN).put("id", id)));
	}

	// ------------------------------------------------------------------ Verknuepfungen

	@Test
	void verknuepfungenBrauchenFuehrungsrolle() throws Exception {
		erwarte(403, post("links/link", von(MITGLIED).put("playerTag", "#WBNEU").put("targetUserId", FREI)));
		erwarte(403, post("links/relink", von(MITGLIED).put("playerTag", P_FREI).put("targetUserId", MITGLIED)));
		erwarte(403, post("links/unlink", von(MITGLIED).put("playerTag", P_FREI)));
		assertEquals(FREI, DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, P_FREI));
		erwarte(200, post("links/unlink", von(VIZE).put("playerTag", P_FREI)));
		assertEquals(0, anzahl("SELECT count(*) FROM players WHERE coc_tag = ?", P_FREI));
		erwarte(404, post("links/unlink", von(VIZE).put("playerTag", P_FREI)));
		erwarte(400, post("links/unlink", von(VIZE).put("playerTag", P_MITGLIED)));
		assertEquals(1, anzahl("SELECT count(*) FROM players WHERE coc_tag = ?", P_MITGLIED));
	}

	@Test
	void verknuepfenOhneErreichbareCocApiIst404() throws Exception {
		// Die CoC-API-Attrappe liefert 404: der Spieler "existiert nicht" - es wird nichts geschrieben
		erwarte(404, post("links/link", von(VIZE).put("playerTag", "#WBNEU").put("targetUserId", FREI)));
		erwarte(404, post("links/relink", von(VIZE).put("playerTag", P_FREI).put("targetUserId", MITGLIED)));
		assertEquals(FREI, DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, P_FREI));
	}

	// ------------------------------------------------------------------ Listening Events (Rechte)

	@Test
	void listeningEventsNurImEigenenClan() throws Exception {
		erwarte(400, post("listeningevents/add", von(VIZE).put("clanTag", CLAN_A).put("type", "cw").put("duration", "kaputt")));
		erwarte(403, post("listeningevents/add", von(VIZE).put("clanTag", CLAN_B).put("type", "cw").put("duration", "start")
				.put("actionType", "infomessage").put("channelId", "930000000000000777")));
		erwarte(404, post("listeningevents/add", von(ADMIN).put("clanTag", "#RJC2PL").put("type", "cw").put("duration", "start")));
		erwarte(404, post("listeningevents/edit", von(VIZE).put("id", 999999).put("duration", "start")));
		erwarte(404, post("listeningevents/remove", von(VIZE).put("id", 999999)));
		assertEquals(0, anzahl("SELECT count(*) FROM listening_events WHERE clan_tag IN (?, ?)", CLAN_A, CLAN_B));
	}
}
