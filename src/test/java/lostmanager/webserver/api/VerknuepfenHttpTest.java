package lostmanager.webserver.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;

import lostmanager.apiutil.ApiResponse;
import lostmanager.dbutil.DBUtil;
import lostmanager.verwaltung.Verknuepfung;

/**
 * {@code POST /api/verknuepfen} über echtes HTTP am RestApiServer: Geheimnis, Methoden,
 * Größe, Bremse, Datei fehlt/zu offen, nur Schleife – und dass weder der Spieler-Token
 * noch der bisherige Inhaber eines Accounts nach außen geht.
 */
class VerknuepfenHttpTest extends WebBasis {

	static final String GEHEIM = "g".repeat(20) + "VerknuepfenProbe0123456789";
	static final String SPIELER_TOKEN = "spielerTok42";
	static final String A = "970000000000000011";
	static final String B = "970000000000000012";
	static final String TAG = "#9VVVP";

	static RestApiServer server;
	static int port;
	static Path ordner;
	static final AtomicInteger PRUEFUNGEN = new AtomicInteger();

	@BeforeAll
	static void starten() throws Exception {
		ordner = Files.createTempDirectory("verknuepfen-test");
		Path datei = ordner.resolve("geheimnis");
		Files.writeString(datei, GEHEIM + "\n");
		Files.setPosixFilePermissions(datei, PosixFilePermissions.fromString("rw-------"));
		// Startwert der Wins (Player.addAchievementDataToDB) fragt die gewöhnliche API: Attrappe mit 404, nie die echte
		cocAttrappeStarten();
		server = new RestApiServer(0, TOKEN, false, null);
		server.verknuepfenDatei = datei;
		server.start();
		port = server.boundPort();
		Verknuepfung.setzeApiFuerTests(STANDARD);
	}

	/** CoC-Attrappe: jeder Tag ist ein Account, nur {@link #SPIELER_TOKEN} passt. */
	static final Verknuepfung.Api STANDARD = new Verknuepfung.Api() {
			@Override
			public ApiResponse spieler(String tag) {
				return new ApiResponse(200, new JSONObject().put("tag", tag).put("name", "Probe").put("townHallLevel", 15)
						.toString());
			}

			@Override
			public ApiResponse tokenPruefen(String tag, String token) {
				PRUEFUNGEN.incrementAndGet();
				return new ApiResponse(200, new JSONObject().put("token", token)
						.put("status", SPIELER_TOKEN.equals(token) ? "ok" : "invalid").toString());
			}
		};

	@AfterAll
	static void stoppen() throws Exception {
		server.stop();
		Verknuepfung.setzeApiFuerTests(null);
		WebBasis.trennen();
	}

	@BeforeEach
	void daten() {
		assumeTrue(db(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#9VVV%'");
		PRUEFUNGEN.set(0);
		cocAttrappeStarten();
		lostmanager.apiutil.ApiUtil.PAUSE.erfolg();
	}

	@AfterEach
	void weg() {
		if (db()) {
			DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#9VVV%'");
			DBUtil.executeUpdate("DELETE FROM achievements WHERE tag LIKE '#9VVV%'");
			DBUtil.executeUpdate("DELETE FROM achievement_data WHERE player_tag LIKE '#9VVV%'");
		}
	}

	static String rumpf(String tag, String token, String id) {
		return new JSONObject().put("tag", tag).put("token", token).put("discord_id", id).toString();
	}

	HttpResponse<String> post(String geheim, String json) throws Exception {
		HttpRequest.Builder b = anfrage(port, "/api/verknuepfen").header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json));
		if (geheim != null) {
			b.header("Authorization", "Bearer " + geheim);
		}
		return senden(b);
	}

	@Test
	void ohneOderMitFalschemGeheimnis401() throws Exception {
		assertEquals(401, post(null, rumpf(TAG, SPIELER_TOKEN, A)).statusCode());
		assertEquals(401, post("falsch", rumpf(TAG, SPIELER_TOKEN, A)).statusCode());
		assertEquals(401, post(GEHEIM + "x", rumpf(TAG, SPIELER_TOKEN, A)).statusCode());
		// der Token der Website-API öffnet diesen Weg nicht
		assertEquals(401, post(TOKEN, rumpf(TAG, SPIELER_TOKEN, A)).statusCode());
		assertEquals(0, PRUEFUNGEN.get());
		assertNull(DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, TAG));
	}

	@Test
	void nurPost() throws Exception {
		HttpResponse<String> r = senden(anfrage(port, "/api/verknuepfen").header("Authorization", "Bearer " + GEHEIM).GET());
		assertEquals(405, r.statusCode());
		assertEquals(404, senden(anfrage(port, "/api/verknuepfen/x").header("Authorization", "Bearer " + GEHEIM)
				.POST(HttpRequest.BodyPublishers.ofString(rumpf(TAG, SPIELER_TOKEN, A)))).statusCode());
	}

	@Test
	void zuGrosserRumpf413() throws Exception {
		String gross = new JSONObject().put("tag", TAG).put("token", SPIELER_TOKEN).put("discord_id", A)
				.put("polster", "x".repeat(5000)).toString();
		assertEquals(413, post(GEHEIM, gross).statusCode());
		assertEquals(400, post(GEHEIM, "kein json").statusCode());
		assertEquals(400, post(GEHEIM, rumpf(TAG, SPIELER_TOKEN, "123")).statusCode());
	}

	@Test
	void verknuepftUndAntwortetMitNameUndRathaus() throws Exception {
		HttpResponse<String> r = post(GEHEIM, rumpf("9vvvp", SPIELER_TOKEN, A));
		assertEquals(200, r.statusCode());
		JSONObject j = new JSONObject(r.body());
		assertEquals("VERKNUEPFT", j.getString("ergebnis"));
		assertEquals(TAG, j.getString("tag"));
		assertEquals("Probe", j.getString("name"));
		assertEquals(15, j.getInt("rathaus"));
		assertEquals(A, DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, TAG));
		assertFalse(r.body().contains(SPIELER_TOKEN));
		// noch einmal: schon deiner
		assertEquals("SCHON_DEINER", new JSONObject(post(GEHEIM, rumpf(TAG, "", A)).body()).getString("ergebnis"));
	}

	@Test
	void andererInhaberWirdNieGenannt() throws Exception {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, 'x')", TAG, B);
		HttpResponse<String> r = post(GEHEIM, rumpf(TAG, SPIELER_TOKEN, A));
		assertEquals(200, r.statusCode());
		assertEquals("ANDERER", new JSONObject(r.body()).getString("ergebnis"));
		assertFalse(r.body().contains(B), "Antwort verrät den Inhaber: " + r.body());
		assertEquals(B, DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, TAG));
	}

	@Test
	void bremseJeNutzer() throws Exception {
		AtomicLong uhr = new AtomicLong(1_000_000);
		VerknuepfenHandler h = new VerknuepfenHandler(server.verknuepfenDatei, uhr::get);
		for (int i = 0; i < VerknuepfenHandler.MAX_VERSUCHE; i++) {
			assertEquals(200, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, "falsch" + i, A)).status);
		}
		assertEquals(429, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
		// ein anderer Nutzer ist nicht betroffen
		assertEquals(200, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf("#9VVVL", "falsch", B)).status);
		uhr.addAndGet(VerknuepfenHandler.FENSTER_MS);
		assertEquals(200, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
	}

	@Test
	void nurVonDerSchleife() throws Exception {
		VerknuepfenHandler h = new VerknuepfenHandler(server.verknuepfenDatei);
		assertEquals(403, aufruf(h, "192.168.178.50", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
		assertEquals(403, aufruf(h, "10.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
		assertEquals(0, PRUEFUNGEN.get());
		assertEquals(200, aufruf(h, "::1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
	}

	@Test
	void geheimnisdateiFehltOderZuOffen() throws Exception {
		VerknuepfenHandler fehlt = new VerknuepfenHandler(ordner.resolve("gibtsnicht"));
		assertEquals(503, aufruf(fehlt, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, A)).status);
		Path offen = ordner.resolve("offen");
		Files.writeString(offen, GEHEIM);
		Files.setPosixFilePermissions(offen, PosixFilePermissions.fromString("rw-r--r--"));
		assertEquals(503, aufruf(new VerknuepfenHandler(offen), "127.0.0.1", "POST", GEHEIM,
				rumpf(TAG, SPIELER_TOKEN, A)).status);
		Path kurz = ordner.resolve("kurz");
		Files.writeString(kurz, "zukurz");
		Files.setPosixFilePermissions(kurz, PosixFilePermissions.fromString("rw-------"));
		assertEquals(503, aufruf(new VerknuepfenHandler(kurz), "127.0.0.1", "POST", "zukurz",
				rumpf(TAG, SPIELER_TOKEN, A)).status);
		Path schreibbar = ordner.resolve("schreibbar");
		Files.writeString(schreibbar, GEHEIM);
		Files.setPosixFilePermissions(schreibbar, PosixFilePermissions.fromString("rw--w----"));
		assertEquals(503, aufruf(new VerknuepfenHandler(schreibbar), "127.0.0.1", "POST", GEHEIM,
				rumpf(TAG, SPIELER_TOKEN, A)).status, "für die Gruppe schreibbar reicht schon");
		assertEquals(0, PRUEFUNGEN.get());
	}

	@Test
	void hoechstensDreiGleichzeitig() throws Exception {
		final java.util.concurrent.CountDownLatch drin = new java.util.concurrent.CountDownLatch(VerknuepfenHandler.GLEICHZEITIG);
		final java.util.concurrent.CountDownLatch los = new java.util.concurrent.CountDownLatch(1);
		Verknuepfung.setzeApiFuerTests(new Verknuepfung.Api() {
			@Override
			public ApiResponse spieler(String tag) {
				drin.countDown();
				try {
					los.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return new ApiResponse(404, "{}");
			}

			@Override
			public ApiResponse tokenPruefen(String tag, String token) {
				return new ApiResponse(400, "{}");
			}
		});
		try {
			final VerknuepfenHandler h = new VerknuepfenHandler(ordner.resolve("geheimnis"));
			final java.util.List<Thread> faeden = new java.util.ArrayList<>();
			final java.util.List<Integer> stati = new java.util.concurrent.CopyOnWriteArrayList<>();
			for (int i = 0; i < VerknuepfenHandler.GLEICHZEITIG; i++) {
				final String id = "9700000000000001" + (10 + i);
				faeden.add(Thread.ofPlatform().start(() -> {
					try {
						stati.add(aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, id)).status);
					} catch (Exception e) {
						stati.add(-1);
					}
				}));
			}
			assertTrue(drin.await(10, java.util.concurrent.TimeUnit.SECONDS));
			assertEquals(503, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, B)).status,
					"der vierte wartet nicht, er bekommt 503");
			los.countDown();
			for (Thread f : faeden) {
				f.join();
			}
			assertEquals(java.util.List.of(200, 200, 200), stati);
			assertEquals(200, aufruf(h, "127.0.0.1", "POST", GEHEIM, rumpf(TAG, SPIELER_TOKEN, B)).status,
					"danach wieder frei");
		} finally {
			Verknuepfung.setzeApiFuerTests(STANDARD);
		}
	}

	@Test
	void tokenImTagFeldLandetNichtImJournal() throws Exception {
		PrintStream out = System.out, err = System.err;
		ByteArrayOutputStream puffer = new ByteArrayOutputStream();
		PrintStream fang = new PrintStream(puffer, true, StandardCharsets.UTF_8);
		System.setOut(fang);
		System.setErr(fang);
		try {
			post(GEHEIM, rumpf("abcd9876zz", "egal", A)); // Token versehentlich ins Tag-Feld
		} finally {
			System.setOut(out);
			System.setErr(err);
		}
		String alles = puffer.toString(StandardCharsets.UTF_8).toUpperCase();
		assertFalse(alles.contains("ABCD9876ZZ"), "Tag-Feld im Journal: " + alles);
		assertTrue(alles.contains("<TAG NICHT GEPRÜFT>"), alles);
	}

	@Test
	void spielerTokenInKeinerAusgabe() throws Exception {
		PrintStream out = System.out, err = System.err;
		ByteArrayOutputStream puffer = new ByteArrayOutputStream();
		PrintStream fang = new PrintStream(puffer, true, StandardCharsets.UTF_8);
		System.setOut(fang);
		System.setErr(fang);
		try {
			post(GEHEIM, rumpf(TAG, SPIELER_TOKEN, A));
			post(GEHEIM, rumpf("#9VVVL", SPIELER_TOKEN + "x", A));
			post(null, rumpf(TAG, SPIELER_TOKEN, B));
			post(GEHEIM, "{\"tag\":\"" + TAG + "\",\"token\":\"" + SPIELER_TOKEN + "\""); // kaputtes JSON
			post(GEHEIM, rumpf(TAG, SPIELER_TOKEN, "kaputt"));
		} finally {
			System.setOut(out);
			System.setErr(err);
		}
		String alles = puffer.toString(StandardCharsets.UTF_8);
		assertFalse(alles.contains(SPIELER_TOKEN), "Token in der Ausgabe: " + alles);
		assertFalse(alles.contains(GEHEIM), "Geheimnis in der Ausgabe: " + alles);
		assertTrue(alles.contains("Verknüpfung über Ticket-Bot: Nutzer " + A + ", " + TAG + " → VERKNUEPFT"), alles);
	}

	// ------------------------------------------------------------- Handler direkt

	record Ergebnis(int status, String rumpf) {
	}

	/** Ruft den Handler mit einer erfundenen Gegenstelle auf (echtes HTTP kommt nur von der Schleife). */
	static Ergebnis aufruf(VerknuepfenHandler h, String von, String methode, String geheim, String json)
			throws Exception {
		Austausch ex = new Austausch(new InetSocketAddress(InetAddress.getByName(von), 40000), methode, json);
		if (geheim != null) {
			ex.anfrageKoepfe.add("Authorization", "Bearer " + geheim);
		}
		h.handle(ex);
		return new Ergebnis(ex.status, ex.aus.toString(StandardCharsets.UTF_8));
	}

	static final class Austausch extends HttpExchange {
		final InetSocketAddress von;
		final String methode;
		final InputStream ein;
		final Headers anfrageKoepfe = new Headers();
		final Headers antwortKoepfe = new Headers();
		final ByteArrayOutputStream aus = new ByteArrayOutputStream();
		int status = -1;

		Austausch(InetSocketAddress von, String methode, String json) {
			this.von = von;
			this.methode = methode;
			this.ein = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
		}

		@Override public Headers getRequestHeaders() { return anfrageKoepfe; }
		@Override public Headers getResponseHeaders() { return antwortKoepfe; }
		@Override public URI getRequestURI() { return URI.create("/api/verknuepfen"); }
		@Override public String getRequestMethod() { return methode; }
		@Override public HttpContext getHttpContext() { return null; }
		@Override public void close() { }
		@Override public InputStream getRequestBody() { return ein; }
		@Override public OutputStream getResponseBody() { return aus; }
		@Override public void sendResponseHeaders(int rCode, long responseLength) { status = rCode; }
		@Override public InetSocketAddress getRemoteAddress() { return von; }
		@Override public int getResponseCode() { return status; }
		@Override public InetSocketAddress getLocalAddress() { return null; }
		@Override public String getProtocol() { return "HTTP/1.1"; }
		@Override public Object getAttribute(String name) { return null; }
		@Override public void setAttribute(String name, Object value) { }
		@Override public void setStreams(InputStream i, OutputStream o) { }
		@Override public HttpPrincipal getPrincipal() { return null; }
	}
}
