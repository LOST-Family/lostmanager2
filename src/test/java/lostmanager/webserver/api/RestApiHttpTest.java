package lostmanager.webserver.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;

/**
 * Die lesende Website-API (RestApiServer) über echtes HTTP auf 127.0.0.1 gegen die Wegwerf-DB:
 * Token-Prüfung, Methoden, Pfadprüfung, Form der Antworten (DTOs).
 */
class RestApiHttpTest extends WebBasis {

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
	}

	@AfterEach
	void weg() {
		discordWeg();
		if (db()) {
			aufraeumen();
		}
	}

	HttpResponse<String> get(String pfad) throws Exception {
		return senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN).GET());
	}

	// ------------------------------------------------------------------ Bindung, Token

	@Test
	void lauschtNurAufDerSchleife() {
		assertTrue(server.boundPort() > 0);
		// bindAdresse(): ohne LOSTMANAGER_API_BIND die Schleife
		if (System.getenv("LOSTMANAGER_API_BIND") == null) {
			try {
				assertTrue(RestApiServer.bindAdresse().isLoopbackAddress());
			} catch (java.net.UnknownHostException e) {
				fail(e);
			}
		}
	}

	@Test
	void alleEndpunkteVerlangenEinToken() throws Exception {
		for (String pfad : new String[] { "/api/clans", "/api/clans/" + CLAN_A.replace("#", "%23"),
				"/api/clans/%23RJC2P8/members", "/api/sideclans", "/api/players/%23WBP1", "/api/users/" + MITGLIED,
				"/api/guild", "/api/guild/channels" }) {
			HttpResponse<String> a = senden(anfrage(port, pfad).GET());
			assertEquals(401, a.statusCode(), pfad);
			assertTrue(new JSONObject(a.body()).has("error"), pfad);
			assertFalse(a.body().contains(TOKEN));
		}
	}

	@Test
	void tokenVarianten() throws Exception {
		String pfad = "/api/sideclans";
		assertEquals(200, senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN).GET()).statusCode());
		assertEquals(200, senden(anfrage(port, pfad).header("Authorization", TOKEN).GET()).statusCode(),
				"ohne Bearer-Vorsatz");
		assertEquals(200, senden(anfrage(port, pfad).header("X-API-Token", TOKEN).GET()).statusCode());
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "Bearer ").GET()).statusCode(), "leer");
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "").GET()).statusCode(), "leer ohne Bearer");
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN + "x").GET()).statusCode());
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN.substring(1)).GET())
				.statusCode(), "Teilstueck");
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN.toUpperCase()).GET())
				.statusCode(), "Gross-/Kleinschreibung zaehlt");
		assertEquals(401, senden(anfrage(port, pfad).header("X-API-Token", "falsch").GET()).statusCode());
		// Ein falscher Authorization-Kopf gewinnt gegen einen richtigen X-API-Token (festgenagelt)
		assertEquals(401, senden(anfrage(port, pfad).header("Authorization", "Bearer falsch")
				.header("X-API-Token", TOKEN).GET()).statusCode());
	}

	@Test
	void ohneTokenKonfigurationWirdAllesAbgelehntUndNurDerSchalterOeffnet() throws Exception {
		for (String token : new String[] { null, "" }) {
			RestApiServer zu = new RestApiServer(0, token, false, null);
			zu.start();
			try {
				int p = zu.boundPort();
				assertEquals(401, senden(anfrage(p, "/api/sideclans").GET()).statusCode());
				assertEquals(401, senden(anfrage(p, "/api/sideclans").header("Authorization", "Bearer ").GET())
						.statusCode(), "leeres Token darf nicht zum leeren Kopf passen");
			} finally {
				zu.stop();
			}
		}
		RestApiServer offen = new RestApiServer(0, null, true, null);
		offen.start();
		try {
			assertEquals(200, senden(anfrage(offen.boundPort(), "/api/sideclans").GET()).statusCode());
		} finally {
			offen.stop();
		}
	}

	@Test
	void optionsOhneTokenUndCorsKoepfe() throws Exception {
		HttpResponse<String> a = senden(anfrage(port, "/api/clans").method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
		assertEquals(204, a.statusCode());
		assertEquals("*", a.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
		RestApiServer eng = new RestApiServer(0, TOKEN, false, "https://lost-family.de");
		eng.start();
		try {
			HttpResponse<String> b = senden(anfrage(eng.boundPort(), "/api/sideclans").header("X-API-Token", TOKEN).GET());
			assertEquals("https://lost-family.de", b.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
		} finally {
			eng.stop();
		}
	}

	@Test
	void schreibendeMethodenSindVerboten() throws Exception {
		for (String pfad : new String[] { "/api/clans", "/api/clans/%23RJC2P8", "/api/sideclans", "/api/players/%23WBP1",
				"/api/users/" + MITGLIED, "/api/guild", "/api/guild/channels" }) {
			for (String m : new String[] { "POST", "PUT", "DELETE" }) {
				HttpResponse<String> a = senden(anfrage(port, pfad).header("Authorization", "Bearer " + TOKEN)
						.method(m, HttpRequest.BodyPublishers.ofString("{}")));
				assertEquals(405, a.statusCode(), m + " " + pfad);
			}
		}
		// Methode wird vor dem Token geprueft: auch ohne Token 405, nicht 401
		assertEquals(405, senden(anfrage(port, "/api/clans").POST(HttpRequest.BodyPublishers.noBody())).statusCode());
	}

	// ------------------------------------------------------------------ Clans

	@Test
	void clanListeUndEinzelnerClan() throws Exception {
		JSONArray liste = new JSONArray(get("/api/clans").body());
		boolean gefunden = false;
		for (int i = 0; i < liste.length(); i++) {
			if (CLAN_A.equals(liste.getJSONObject(i).getString("tag"))) {
				gefunden = true;
			}
		}
		assertTrue(gefunden);

		HttpResponse<String> a = get("/api/clans/%23RJC2P8");
		assertEquals(200, a.statusCode(), a.body());
		assertTrue(a.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
		JSONObject c = new JSONObject(a.body());
		assertEquals(CLAN_A, c.getString("tag"));
		assertEquals("Web Eins", c.getString("nameDB"));
		assertEquals(6, c.getInt("maxKickpoints"));
		assertEquals(80, c.getInt("minSeasonWins"));
		assertEquals(45, c.getInt("kickpointsExpireAfterDays"));
		assertEquals("Zu spaet", c.getJSONArray("kickpointReasons").getJSONObject(0).getString("name"));
		// keine internen Felder
		assertEquals(java.util.Set.of("tag", "index", "nameDB", "badgeUrl", "description", "maxKickpoints", "minSeasonWins",
				"kickpointsExpireAfterDays", "kickpointReasons"), c.keySet());
	}

	@Test
	void clanTagMitOderOhneRaute() throws Exception {
		assertEquals(200, get("/api/clans/RJC2P8").statusCode(), "ohne # wird normalisiert");
		assertEquals(200, get("/api/clans/rjc2p8").statusCode(), "Kleinbuchstaben");
		assertEquals(200, get("/api/clans/%23rjc2p8").statusCode());
		assertEquals(CLAN_A, new JSONObject(get("/api/clans/rjc2p8").body()).getString("tag"));
	}

	@Test
	void unbekannterClanUndKaputtePfade() throws Exception {
		assertEquals(404, get("/api/clans/%23RJC2PL").statusCode());
		assertEquals(404, get("/api/clans/%27%3B%20DROP%20TABLE%20clans%3B--").statusCode(), "SQL-Muster ist nur ein Tag");
		assertEquals(404, get("/api/clans/%23RJC2P8/gibtsnicht").statusCode());
		assertEquals(400, get("/api/clans/").statusCode(), "Tag fehlt");
		assertEquals(404, get("/api/clans/%23RJC2PL/members").statusCode());
		assertEquals(1, anzahl("SELECT count(*) FROM clans WHERE tag = ?", CLAN_A), "Tabelle noch da");
	}

	@Test
	void mitgliederUndKickpunktGruende() throws Exception {
		JSONArray m = new JSONArray(get("/api/clans/%23RJC2P8/members").body());
		assertEquals(3, m.length());
		JSONArray gruende = new JSONArray(get("/api/clans/%23RJC2P8/kickpoint-reasons").body());
		assertEquals(1, gruende.length());
		assertEquals(2, gruende.getJSONObject(0).getInt("amount"));
		assertEquals("[]", get("/api/clans/%23RJC2P9/kickpoint-reasons").body());
		assertEquals("[]", get("/api/clans/%23RJC2P8/listeningevents").body());
	}

	@Test
	void spielerEinesClansHabenKeinePrivatenFelder() throws Exception {
		JSONArray m = new JSONArray(get("/api/clans/%23RJC2P8/members").body());
		for (int i = 0; i < m.length(); i++) {
			assertEquals(java.util.Set.of("tag", "nameDB", "userId", "roleInClan", "isHidden", "clanDB", "totalKickpoints",
					"activeKickpoints", "monthlyWins", "monthlyWinsHasWarning"), m.getJSONObject(i).keySet());
		}
		assertFalse(get("/api/clans/%23RJC2P8/members").body().contains("is_admin"));
	}

	// ------------------------------------------------------------------ Spieler, Nutzer

	@Test
	void spielerAbfrage() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at) VALUES (?, ?, NOW(), 2, 'Test', ?, NOW(), NOW() + interval '10 days')",
				P_MITGLIED, CLAN_A, VIZE);
		HttpResponse<String> a = get("/api/players/%23WBP3");
		assertEquals(200, a.statusCode(), a.body());
		JSONObject p = new JSONObject(a.body());
		assertEquals(P_MITGLIED, p.getString("tag"));
		assertEquals(MITGLIED, p.getString("userId"));
		assertEquals("MEMBER", p.getString("roleInClan"));
		assertEquals(2, p.getInt("totalKickpoints"));
		JSONObject kp = p.getJSONArray("activeKickpoints").getJSONObject(0);
		assertEquals(java.util.Set.of("id", "description", "amount", "date", "givenDate", "expirationDate", "givenByUserId"),
				kp.keySet());
		assertEquals(CLAN_A, p.getJSONObject("clanDB").getString("tag"));
		JSONObject frei = new JSONObject(get("/api/players/%23WBP5").body());
		assertEquals("NOTINCLAN", frei.getString("roleInClan"));
		assertTrue(frei.isNull("clanDB"));
	}

	@Test
	void spielerFehlerfaelle() throws Exception {
		assertEquals(404, get("/api/players/%23WBXX").statusCode());
		assertEquals(404, get("/api/players/WBP3").statusCode(), "ohne # kein Treffer (Tags werden hier nicht normalisiert)");
		assertEquals(400, get("/api/players/").statusCode());
		assertEquals(404, get("/api/players/%27%20OR%201%3D1--").statusCode());
	}

	@Test
	void nutzerAbfrage() throws Exception {
		discordAttrappe();
		mitglied(VIZE);
		HttpResponse<String> a = get("/api/users/" + VIZE);
		assertEquals(200, a.statusCode(), a.body());
		JSONObject u = new JSONObject(a.body());
		assertFalse(u.getBoolean("isAdmin"));
		assertEquals("COLEADER", u.getString("highestRole"));
		assertEquals(P_VIZE, u.getJSONArray("linkedPlayers").getString(0));
		// "admin" kommt zusaetzlich durch den Getter isAdmin() (Jackson); die Website liest isAdmin
		assertEquals(java.util.Set.of("isAdmin", "admin", "linkedPlayers", "highestRole", "nickname"), u.keySet());
		// Mitglied in zwei Clans: hoechster Rang ist die Basis der Seiten-Sichtbarkeit
		assertEquals("Nick" + VIZE.substring(15), u.getString("nickname"));
		assertEquals("MEMBER", new JSONObject(get("/api/users/" + MITGLIED).body()).getString("highestRole"));
		assertTrue(new JSONObject(get("/api/users/" + ADMIN).body()).getBoolean("isAdmin"), "Admin ohne Spieler: 200");
		assertEquals("ADMIN", new JSONObject(get("/api/users/" + ADMIN).body()).getString("highestRole"));
	}

	@Test
	void nutzerIdPruefungUndKeineGeisterzeilen() throws Exception {
		discordAttrappe();
		for (String id : new String[] { "abc", "12345678901234", "123456789012345678901", "93000000000000000x", "%20", "1%202" }) {
			assertEquals(404, get("/api/users/" + id).statusCode(), id);
		}
		assertEquals(400, get("/api/users/").statusCode());
		assertEquals(0, anzahl("SELECT count(*) FROM users WHERE name = 'abc' OR discord_id = 'abc'"));
		// bekannte ID ohne Verknuepfung und ohne Adminrecht: 404
		user("930000000000000050", false);
		assertEquals(404, get("/api/users/930000000000000050").statusCode());
	}

	@Test
	void unbekannteNutzerIdMitGueltigerFormBleibtEinFehler404() throws Exception {
		discordAttrappe();
		// 15 bis 20 Ziffern sind gueltig; ohne Verknuepfungen ist das ein 404, kein 500
		assertEquals(404, get("/api/users/" + UNBEKANNT).statusCode());
		assertEquals(404, get("/api/users/123456789012345").statusCode());
		assertEquals(404, get("/api/users/12345678901234567890").statusCode());
	}

	// ------------------------------------------------------------------ Nebenclans, Gilde

	@Test
	void nebenclans() throws Exception {
		DBUtil.executeUpdate("INSERT INTO sideclans (clan_tag, name, belongs_to, index) VALUES ('#WBSIDE', 'Neben', ?, 7)", CLAN_A);
		JSONArray l = new JSONArray(get("/api/sideclans").body());
		JSONObject o = null;
		for (int i = 0; i < l.length(); i++) {
			if (l.getJSONObject(i).getString("clan_tag").equals("#WBSIDE")) {
				o = l.getJSONObject(i);
			}
		}
		assertNotNull(o);
		assertEquals(CLAN_A, o.getString("belongs_to"));
		assertEquals(7, o.getInt("index"));
		assertEquals(java.util.Set.of("clan_tag", "name", "belongs_to", "index"), o.keySet());
	}

	@Test
	void gildeOhneDiscordVerbindungMeldetFehlerOhneAbsturz() throws Exception {
		lostmanager.Bot.setJda(null);
		assertEquals(500, get("/api/guild").statusCode());
		assertEquals(200, get("/api/guild/channels").statusCode(), "ohne JDA leere Liste");
		assertEquals("[]", get("/api/guild/channels").body());
		// Server lebt weiter
		assertEquals(200, get("/api/clans").statusCode());
	}

	@Test
	void gildeMitAttrappe() throws Exception {
		net.dv8tion.jda.api.JDA jda = org.mockito.Mockito.mock(net.dv8tion.jda.api.JDA.class);
		net.dv8tion.jda.api.entities.Guild g = org.mockito.Mockito.mock(net.dv8tion.jda.api.entities.Guild.class);
		org.mockito.Mockito.when(g.getMemberCount()).thenReturn(321);
		org.mockito.Mockito.when(jda.getGuildById("930000000000009999")).thenReturn(g);
		String alt = lostmanager.Bot.guild_id;
		lostmanager.Bot.guild_id = "930000000000009999";
		lostmanager.Bot.setJda(jda);
		try {
			assertEquals(321, new JSONObject(get("/api/guild").body()).getInt("membercount"));
			assertEquals("[]", get("/api/guild/channels").body(), "keine Kanaele vorhanden");
		} finally {
			lostmanager.Bot.setJda(null);
			lostmanager.Bot.guild_id = alt;
		}
	}
}
