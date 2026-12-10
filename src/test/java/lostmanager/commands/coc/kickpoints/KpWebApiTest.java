package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.TimeZone;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lostmanager.dbutil.DBUtil;
import lostmanager.webserver.api.ManagementApiHandler;

/** Kickpunkt-Pfade der Website-Verwaltung (ManagementApiHandler) über echtes HTTP, ohne Discord. */
class KpWebApiTest extends KpBasis {

	static final String TOKEN = "wegwerf-token-kp";
	static HttpServer server;
	final HttpClient client = HttpClient.newHttpClient();

	@BeforeAll
	static void starten() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/manage/", new ManagementApiHandler(TOKEN));
		server.start();
	}

	@AfterAll
	static void stoppen() {
		server.stop(0);
	}

	HttpResponse<String> post(String pfad, JSONObject rumpf) throws Exception {
		return client.send(HttpRequest.newBuilder(
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/manage/" + pfad))
				.header("Authorization", "Bearer " + TOKEN).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(rumpf.toString())).build(), HttpResponse.BodyHandlers.ofString());
	}

	static JSONObject j(Object... kv) {
		JSONObject o = new JSONObject();
		for (int i = 0; i < kv.length; i += 2) {
			o.put((String) kv[i], kv[i + 1]);
		}
		return o;
	}

	/** Beleg für den Zeitzonenfehler im Website-Weg (Server läuft in UTC). */
	@Test
	void hinzufuegenRechnetAblaufInBerlinerZeit() throws Exception {
		TimeZone vorher = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			HttpResponse<String> r = post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A,
					"reason", "Web", "amount", 2, "date", "10.12.2026"));
			assertEquals(200, r.statusCode(), r.body());
			long id = new JSONObject(r.body()).getLong("kickpointId");
			assertEquals(Instant.parse("2027-01-08T23:00:00Z").getEpochSecond(),
					zahl("SELECT extract(epoch FROM expires_at)::bigint FROM kickpoints WHERE id = ?", id));
			assertEquals(Instant.parse("2026-12-09T23:00:00Z").getEpochSecond(),
					zahl("SELECT extract(epoch FROM date)::bigint FROM kickpoints WHERE id = ?", id));
		} finally {
			TimeZone.setDefault(vorher);
		}
	}

	@Test
	void hinzufuegenRechteUndFehlerwege() throws Exception {
		assertEquals(403, post("kickpoints/add", j("discordUserId", VIZE_B, "playerTag", SPIELER_A, "reason", "x",
				"amount", 1, "date", "10.12.2026")).statusCode(), "Vize eines anderen Clans");
		assertEquals(403, post("kickpoints/add", j("discordUserId", MITGLIED_A, "playerTag", SPIELER_A, "reason", "x",
				"amount", 1)).statusCode());
		assertEquals(200, post("kickpoints/add", j("discordUserId", ADMIN, "playerTag", SPIELER_B, "reason", "x",
				"amount", 1)).statusCode(), "Admin darf überall; ohne Datum gilt heute");
		assertEquals(404, post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_OHNE_CLAN,
				"reason", "x", "amount", 1)).statusCode());
		assertEquals(400, post("kickpoints/add", j("discordUserId", ADMIN, "playerTag", SPIELER_OHNE, "reason", "x",
				"amount", 1)).statusCode(), "Clan ohne Einstellungen");
		assertEquals(400, post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A, "reason", "x",
				"amount", 1, "date", "kaputt")).statusCode());
		assertEquals(400, post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A,
				"reason", "x".repeat(101), "amount", 1)).statusCode());
		assertEquals(400, post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A)).statusCode());
		assertEquals(1, zahl("SELECT count(*) FROM kickpoints WHERE clan_tag LIKE '#KPT%'"));
	}

	@Test
	void hinzufuegenWarntBeiMaximum() throws Exception {
		HttpResponse<String> r = post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A, "reason",
				"viel", "amount", 6));
		assertEquals(200, r.statusCode(), r.body());
		assertTrue(new JSONObject(r.body()).getJSONArray("warnings").toString().contains("maximum"), r.body());
		HttpResponse<String> alt = post("kickpoints/add", j("discordUserId", VIZE_A, "playerTag", SPIELER_A, "reason",
				"alt", "amount", 1, "date", "01.01.2020"));
		assertTrue(alt.body().contains("expired"), alt.body());
	}

	@Test
	void bearbeitenUndLoeschenMitRechten() throws Exception {
		long id = KpBearbeitenTest.fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		JSONObject e = j("id", id, "reason", "Neu", "amount", 3, "date", "05.12.2026");
		assertEquals(403, post("kickpoints/edit", e.put("discordUserId", VIZE_B)).statusCode());
		assertEquals(200, post("kickpoints/edit", e.put("discordUserId", VIZE_A)).statusCode());
		assertEquals(Instant.parse("2027-01-03T23:00:00Z").getEpochSecond(),
				zahl("SELECT extract(epoch FROM expires_at)::bigint FROM kickpoints WHERE id = ?", id));
		assertEquals(404, post("kickpoints/edit", j("discordUserId", VIZE_A, "id", 99999999, "reason", "x", "amount", 1,
				"date", "05.12.2026")).statusCode());
		assertEquals(400, post("kickpoints/edit", j("discordUserId", VIZE_A, "id", id, "reason", "x", "amount", 1,
				"date", "nie")).statusCode());
		assertEquals(403, post("kickpoints/remove", j("discordUserId", VIZE_B, "id", id)).statusCode());
		assertEquals(200, post("kickpoints/remove", j("discordUserId", VIZE_A, "id", id)).statusCode());
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		assertEquals(404, post("kickpoints/remove", j("discordUserId", VIZE_A, "id", id)).statusCode());
	}

	@Test
	void spielerOhneClanNurAdmin() throws Exception {
		long id = KpBearbeitenTest.fest(SPIELER_OHNE_CLAN, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		assertEquals(403, post("kickpoints/remove", j("discordUserId", VIZE_A, "id", id)).statusCode());
		assertEquals(403, post("kickpoints/edit", j("discordUserId", VIZE_A, "id", id, "reason", "x", "amount", 1,
				"date", "05.12.2026")).statusCode());
		assertEquals(200, post("kickpoints/remove", j("discordUserId", ADMIN, "id", id)).statusCode());
	}

	@Test
	void gruendeUeberWebsite() throws Exception {
		assertEquals(403, post("kickpoint-reasons/add", j("discordUserId", VIZE_B, "clanTag", CLAN_A, "reason", "G",
				"amount", 1)).statusCode());
		assertEquals(200, post("kickpoint-reasons/add", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "reason", "G",
				"amount", 1)).statusCode());
		assertEquals(400, post("kickpoint-reasons/add", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "reason", "G",
				"amount", 1)).statusCode(), "doppelt");
		assertEquals(200, post("kickpoint-reasons/edit", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "reason", "G",
				"amount", 5)).statusCode());
		assertEquals(5, zahl("SELECT amount FROM kickpoint_reasons WHERE name = 'G' AND clan_tag = ?", CLAN_A));
		assertEquals(404, post("kickpoint-reasons/edit", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "reason", "Z",
				"amount", 5)).statusCode());
		assertEquals(403, post("kickpoint-reasons/remove", j("discordUserId", MITGLIED_A, "clanTag", CLAN_A,
				"reason", "G")).statusCode());
		assertEquals(200, post("kickpoint-reasons/remove", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "reason", "G"))
				.statusCode());
		assertEquals(0, zahl("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag = ?", CLAN_A));
	}

	@Test
	void clanconfigUeberWebsite() throws Exception {
		assertEquals(403, post("clanconfig", j("discordUserId", VIZE_B, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 9, "minSeasonWins", 9)).statusCode());
		assertEquals(200, post("clanconfig", j("discordUserId", ADMIN, "clanTag", CLAN_OHNE, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 12, "minSeasonWins", 9)).statusCode());
		assertEquals(12, zahl("SELECT kickpoints_expire_after_days::bigint FROM clan_settings WHERE clan_tag = ?", CLAN_OHNE));
		assertEquals(400, post("clanconfig", j("discordUserId", ADMIN, "clanTag", CLAN_A)).statusCode());
	}
}
