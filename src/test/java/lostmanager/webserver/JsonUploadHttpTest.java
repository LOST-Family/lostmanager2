package lostmanager.webserver;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;

/**
 * Einmal-Link zum JSON-Upload über echtes HTTP auf 127.0.0.1 gegen die Wegwerf-DB:
 * Sitzungsprüfung (fehlend, falsch, abgelaufen), Methoden, Körperprüfung, Verbrauch des Links.
 */
class JsonUploadHttpTest {

	static JsonUploadServer server;
	static int port;
	static final String NUTZER = "940000000000000001";
	final HttpClient client = HttpClient.newHttpClient();

	@BeforeAll
	static void starten() throws Exception {
		try (ServerSocket frei = new ServerSocket(0)) {
			port = frei.getLocalPort();
		}
		server = new JsonUploadServer(port);
		server.start();
	}

	@AfterAll
	static void stoppen() throws Exception {
		server.stop();
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	@BeforeEach
	void daten() {
		assumeTrue(lostmanager.datawrapper.F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS upload_sessions (session_key text PRIMARY KEY, userid text NOT NULL, "
				+ "expires_at timestamp NOT NULL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS userjsons (userid TEXT NOT NULL, tag TEXT NOT NULL, json JSONB NOT NULL, "
				+ "timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (userid, tag))");
		weg();
	}

	@AfterEach
	void weg() {
		if (lostmanager.datawrapper.F2PCwlNachtragTest.verbinden()) {
			DBUtil.executeUpdate("DELETE FROM upload_sessions WHERE userid = ?", NUTZER);
			DBUtil.executeUpdate("DELETE FROM userjsons WHERE userid = ?", NUTZER);
		}
	}

	HttpResponse<String> get(String pfad) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pfad)).GET().build(),
				HttpResponse.BodyHandlers.ofString());
	}

	HttpResponse<String> post(String pfad, String body) throws Exception {
		return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pfad))
				.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void sitzungWirdErzeugtUndGeprueft() throws Exception {
		String key = JsonUploadServer.createUploadSession(NUTZER);
		assertEquals(36, key.length());
		HttpResponse<String> a = get("/upload?key=" + key);
		assertEquals(200, a.statusCode());
		assertTrue(a.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
		assertTrue(a.body().contains(key));
	}

	@Test
	void uploadSeiteFehlerfaelle() throws Exception {
		assertEquals(400, get("/upload").statusCode());
		assertEquals(400, get("/upload?x=1").statusCode());
		assertEquals(400, get("/upload?key").statusCode());
		assertEquals(403, get("/upload?key=").statusCode(), "leerer Schluessel");
		assertEquals(403, get("/upload?key=gibtsnicht").statusCode());
		assertEquals(403, get("/upload?key=%27%20OR%20%271%27%3D%271").statusCode(), "SQL-Muster");
		String abgelaufen = "abgelaufen-" + System.nanoTime();
		DBUtil.executeUpdate("INSERT INTO upload_sessions (session_key, userid, expires_at) VALUES (?, ?, ?)", abgelaufen, NUTZER,
				Timestamp.from(Instant.now().minusSeconds(5)));
		assertEquals(403, get("/upload?key=" + abgelaufen).statusCode());
		String fehler = get("/upload?key=nope").body();
		assertFalse(fehler.contains("nope"), "der falsche Schluessel wird nicht in die Seite gespiegelt");
		assertEquals(405, client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/upload?key=x"))
				.POST(HttpRequest.BodyPublishers.ofString("")).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
	}

	@Test
	void schluesselMitUrlKodierung() throws Exception {
		String key = JsonUploadServer.createUploadSession(NUTZER);
		String kodiert = key.replace("-", "%2D");
		assertEquals(200, get("/upload?key=" + kodiert).statusCode());
		assertEquals(200, get("/upload?a=1&key=" + key + "&b=2").statusCode());
	}

	@Test
	void abgabeSpeichertUndVerbrauchtDenLink() throws Exception {
		String key = JsonUploadServer.createUploadSession(NUTZER);
		HttpResponse<String> a = post("/submit?key=" + key, "{\"tag\":\"#UPH1\",\"name\":\"Ümlaut\"}");
		assertEquals(200, a.statusCode(), a.body());
		assertTrue(new JSONObject(a.body()).getBoolean("success"));
		assertEquals("Ümlaut", DBUtil.getValueFromSQL("SELECT json->>'name' FROM userjsons WHERE userid = ? AND tag = '#UPH1'",
				String.class, NUTZER));
		assertEquals(403, post("/submit?key=" + key, "{\"tag\":\"#UPH1\"}").statusCode(), "Einmal-Link");
		assertEquals(403, get("/upload?key=" + key).statusCode());
	}

	@Test
	void abgabeFehlerfaelle() throws Exception {
		assertEquals(405, get("/submit?key=x").statusCode());
		assertEquals(400, post("/submit", "{}").statusCode());
		assertEquals(403, post("/submit?key=falsch", "{\"tag\":\"#A\"}").statusCode());
		String key = JsonUploadServer.createUploadSession(NUTZER);
		for (String body : new String[] { "", "   ", "kein json", "[1]", "{}", "{\"tag\":5}", "{\"tag\":null}", "{\"tag\":" }) {
			HttpResponse<String> a = post("/submit?key=" + key, body);
			assertEquals(400, a.statusCode(), body + " -> " + a.body());
			assertFalse(new JSONObject(a.body()).getBoolean("success"));
		}
		assertEquals(0, DBUtil.getValueFromSQL("SELECT count(*) FROM userjsons WHERE userid = ?", Long.class, NUTZER));
		assertEquals(200, get("/upload?key=" + key).statusCode(), "Fehlversuche verbrauchen den Link nicht");
	}

	@Test
	void abgelehntesJsonBehaeltDenLink() throws Exception {
		String key = JsonUploadServer.createUploadSession(NUTZER);
		HttpResponse<String> a = post("/submit?key=" + key, "{\"tag\":\"#UPH2\",\"x\":\"\\u0000\"}");
		assertEquals(500, a.statusCode(), a.body());
		assertFalse(new JSONObject(a.body()).getBoolean("success"));
		assertEquals(200, get("/upload?key=" + key).statusCode(), "Link bleibt gueltig");
		assertEquals(200, post("/submit?key=" + key, "{\"tag\":\"#UPH2\"}").statusCode());
	}

	@Test
	void ueberlangeAbgabeWirdVorDemLesenAbgewiesen() throws Exception {
		String key = JsonUploadServer.createUploadSession(NUTZER);
		try (Socket s = new Socket("127.0.0.1", port)) {
			s.setSoTimeout(5000);
			String kopf = "POST /submit?key=" + key + " HTTP/1.1\r\nHost: x\r\nContent-Length: 999999999999\r\n"
					+ "Connection: close\r\n\r\n";
			s.getOutputStream().write(kopf.getBytes(StandardCharsets.US_ASCII));
			s.getOutputStream().flush();
			java.io.BufferedReader in = new java.io.BufferedReader(
					new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
			String antwort = in.readLine();
			assertEquals("HTTP/1.1 413 Request Entity Too Large", antwort);
		}
		assertEquals(200, get("/upload?key=" + key).statusCode(), "Link bleibt gueltig");
	}

	@Test
	void serverUeberlebtEineKaputteAnfrage() throws Exception {
		try (Socket s = new Socket("127.0.0.1", port)) {
			s.getOutputStream().write("MUELL\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
			s.getOutputStream().flush();
		}
		assertEquals(400, get("/upload").statusCode());
	}
}
