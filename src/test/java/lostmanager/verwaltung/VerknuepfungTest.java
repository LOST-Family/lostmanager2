package lostmanager.verwaltung;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lostmanager.apiutil.ApiUtil;
import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.DBUtil;
import lostmanager.verwaltung.Verknuepfung.Ergebnis;

/**
 * Prüfen und Verknüpfen ({@link Verknuepfung}) gegen die Wegwerf-Datenbank und eine
 * CoC-API-Attrappe über echtes HTTP (die echte Supercell-API wird nie gefragt).
 * Testdaten: Tags #9VVV…, Nutzer 9700000000000000xx.
 */
class VerknuepfungTest {

	static final String A = "970000000000000001";
	static final String B = "970000000000000002";
	static final String TAG_OK = "#9VVV2";
	static final String TAG_ZWEI = "#9VVV9";
	static final String TAG_404 = "#9VVV0";
	static final String TAG_503 = "#9VVV8";
	/** Gültiger Token der Attrappe – darf in keiner Ausgabe auftauchen. */
	static final String RICHTIG = "geheimTok7x";
	static final String FALSCH = "falschTok3q";

	static HttpServer coc;
	static final List<String> EMPFANGENE_TOKENS = new CopyOnWriteArrayList<>();
	static final AtomicInteger TOKEN_ABFRAGEN = new AtomicInteger();
	static final AtomicInteger PROFIL_ABFRAGEN = new AtomicInteger();
	/** Wenn gesetzt, warten Token-Prüfungen hier (Rennen zweier Verknüpfungen). */
	static volatile CyclicBarrier schranke;

	@BeforeAll
	static void attrappe() throws Exception {
		coc = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		coc.createContext("/", ex -> {
			String pfad = ex.getRequestURI().getPath().replaceFirst("^/v1", "");
			int status;
			String rumpf;
			if (pfad.endsWith("/verifytoken") && "POST".equals(ex.getRequestMethod())) {
				TOKEN_ABFRAGEN.incrementAndGet();
				String tok = new JSONObject(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
						.optString("token");
				EMPFANGENE_TOKENS.add(tok);
				CyclicBarrier s = schranke;
				if (s != null) {
					try {
						s.await(5, TimeUnit.SECONDS);
					} catch (Exception e) {
						// weiter
					}
				}
				String tag = pfad.substring("/players/".length(), pfad.length() - "/verifytoken".length());
				status = 200;
				// wie Supercell: der Token steht in der Antwort
				rumpf = new JSONObject().put("tag", tag).put("token", tok)
						.put("status", RICHTIG.equals(tok) ? "ok" : "invalid").toString();
			} else if ("GET".equals(ex.getRequestMethod()) && pfad.startsWith("/players/")) {
				PROFIL_ABFRAGEN.incrementAndGet();
				String tag = pfad.substring("/players/".length());
				if (tag.equals(TAG_404)) {
					status = 404;
					rumpf = "{\"reason\":\"notFound\"}";
				} else if (tag.equals(TAG_503)) {
					status = 503;
					rumpf = "{\"reason\":\"inMaintenance\"}";
				} else {
					status = 200;
					rumpf = new JSONObject().put("tag", tag).put("name", "Probe " + tag.substring(1))
							.put("townHallLevel", 16).toString();
				}
			} else {
				status = 404;
				rumpf = "{}";
			}
			byte[] b = rumpf.getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(status, b.length);
			ex.getResponseBody().write(b);
			ex.close();
		});
		coc.setExecutor(Executors.newCachedThreadPool());
		coc.start();
	}

	@AfterAll
	static void ende() throws Exception {
		coc.stop(0);
		ApiUtil.setzeBasisUrlFuerTests(null);
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	@BeforeEach
	void aufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + coc.getAddress().getPort() + "/v1");
		Verknuepfung.setzeApiFuerTests(null);
		ApiUtil.PAUSE.erfolg();
		schranke = null;
		EMPFANGENE_TOKENS.clear();
		TOKEN_ABFRAGEN.set(0);
		PROFIL_ABFRAGEN.set(0);
		weg();
	}

	@AfterEach
	void abbau() {
		ApiUtil.PAUSE.erfolg();
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			weg();
		}
	}

	static void weg() {
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#9VVV%'");
		DBUtil.executeUpdate("DELETE FROM achievements WHERE tag LIKE '#9VVV%'");
		DBUtil.executeUpdate("DELETE FROM achievement_data WHERE player_tag LIKE '#9VVV%'");
	}

	static String inhaber(String tag) {
		return DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, tag);
	}

	// ------------------------------------------------------------------ die Ergebnisse

	@Test
	void verknuepftNeu() {
		Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe("9vvv2", RICHTIG, A);
		assertEquals(Ergebnis.VERKNUEPFT, a.ergebnis());
		assertEquals(TAG_OK, a.tag());
		assertEquals("Probe 9VVV2", a.name());
		assertEquals(16, a.rathaus());
		assertEquals(1, a.anzahlKonten());
		assertEquals(A, inhaber(TAG_OK));
		assertEquals(16, DBUtil.getValueFromSQL("SELECT townhall FROM players WHERE coc_tag = ?", Integer.class, TAG_OK));
		assertEquals(List.of(RICHTIG), EMPFANGENE_TOKENS, "der Token geht als JSON-Rumpf an verifytoken");
	}

	@Test
	void zweiterAccountZaehltMit() {
		assertEquals(Ergebnis.VERKNUEPFT, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A).ergebnis());
		Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe(TAG_ZWEI, RICHTIG, A);
		assertEquals(Ergebnis.VERKNUEPFT, a.ergebnis());
		assertEquals(2, a.anzahlKonten());
	}

	@Test
	void schonDeinerOhneToken() {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, 'x')", TAG_OK, A);
		Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe(TAG_OK, "", A);
		assertEquals(Ergebnis.SCHON_DEINER, a.ergebnis());
		assertTrue(a.ergebnis().erfolg());
		assertEquals(0, TOKEN_ABFRAGEN.get(), "eigener Account: kein Token nötig");
	}

	@Test
	void andererNurMitRichtigemToken() {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, 'x')", TAG_OK, B);
		// falscher Token: nicht verraten, dass der Account jemandem gehört
		assertEquals(Ergebnis.TOKEN_FALSCH, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, FALSCH, A).ergebnis());
		Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A);
		assertEquals(Ergebnis.ANDERER, a.ergebnis());
		assertFalse(a.ergebnis().erfolg());
		assertEquals(B, a.verknuepftMit());
		assertEquals(B, inhaber(TAG_OK), "die bestehende Verknüpfung bleibt");
	}

	@Test
	void tokenFalsch() {
		Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe(TAG_OK, FALSCH, A);
		assertEquals(Ergebnis.TOKEN_FALSCH, a.ergebnis());
		assertNull(inhaber(TAG_OK));
	}

	@Test
	void unsinnigerTokenGehtGarNichtRaus() {
		for (String t : new String[] { "", "  ", "ab\"},\"x\":\"", "a b c d", "x".repeat(65) }) {
			assertEquals(Ergebnis.TOKEN_FALSCH, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, t, A).ergebnis(), t);
		}
		assertEquals(0, TOKEN_ABFRAGEN.get());
		assertNull(inhaber(TAG_OK));
	}

	@Test
	void tagUnbekannt() {
		assertEquals(Ergebnis.TAG_UNBEKANNT, Verknuepfung.pruefeUndVerknuepfe(TAG_404, RICHTIG, A).ergebnis());
		int vorher = PROFIL_ABFRAGEN.get();
		// Zeichen, die in keinen Tag gehören: gar keine Abfrage
		assertEquals(Ergebnis.TAG_UNBEKANNT, Verknuepfung.pruefeUndVerknuepfe("#ABC-DEF", RICHTIG, A).ergebnis());
		assertEquals(Ergebnis.TAG_UNBEKANNT, Verknuepfung.pruefeUndVerknuepfe("#9V/../x", RICHTIG, A).ergebnis());
		assertEquals(vorher, PROFIL_ABFRAGEN.get());
		assertEquals(0, TOKEN_ABFRAGEN.get());
	}

	@Test
	void apiGestoertUndPause() {
		assertEquals(Ergebnis.API_GESTOERT, Verknuepfung.pruefeUndVerknuepfe(TAG_503, RICHTIG, A).ergebnis());
		assertTrue(ApiUtil.PAUSE.aktiv(), "503 setzt die gemeinsame Pause");
		int vorher = PROFIL_ABFRAGEN.get();
		assertEquals(Ergebnis.API_GESTOERT, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A).ergebnis());
		assertEquals(vorher, PROFIL_ABFRAGEN.get(), "in der Pause wird nicht gefragt");
		assertNull(inhaber(TAG_OK));
	}

	@Test
	void apiNichtErreichbar() {
		ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:1/v1");
		assertEquals(Ergebnis.API_GESTOERT, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A).ergebnis());
		assertNull(inhaber(TAG_OK));
	}

	@Test
	void ungueltig() {
		assertEquals(Ergebnis.UNGUELTIG, Verknuepfung.pruefeUndVerknuepfe("", RICHTIG, A).ergebnis());
		assertEquals(Ergebnis.UNGUELTIG, Verknuepfung.pruefeUndVerknuepfe(null, RICHTIG, A).ergebnis());
		assertEquals(Ergebnis.UNGUELTIG, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, "abc").ergebnis());
		assertEquals(Ergebnis.UNGUELTIG, Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, null).ergebnis());
		assertEquals(0, PROFIL_ABFRAGEN.get());
	}

	@Test
	void tagWieBeiVerify() {
		assertEquals("#9VVV2", Verknuepfung.normalisiereTag(" 9vvv2 "));
		assertEquals("#2P0Q", Verknuepfung.normalisiereTag("#2poq"));
		assertEquals("#2P0Q", Verknuepfung.normalisiereTag("# 2 p o q"));
		assertEquals("", Verknuepfung.normalisiereTag(null));
	}

	@Test
	void rennenErgibtGenauEineZeile() throws Exception {
		schranke = new CyclicBarrier(2);
		var pool = Executors.newFixedThreadPool(2);
		try {
			Future<Verknuepfung.Antwort> fa = pool.submit(() -> Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A));
			Future<Verknuepfung.Antwort> fb = pool.submit(() -> Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, B));
			List<Ergebnis> e = new ArrayList<>(List.of(fa.get(20, TimeUnit.SECONDS).ergebnis(),
					fb.get(20, TimeUnit.SECONDS).ergebnis()));
			e.sort(null);
			assertEquals(List.of(Ergebnis.VERKNUEPFT, Ergebnis.ANDERER), e);
			assertEquals(1, DBUtil.getValueFromSQL("SELECT COUNT(*) FROM players WHERE coc_tag = ?", Long.class, TAG_OK));
		} finally {
			pool.shutdownNow();
			schranke = null;
		}
	}

	@Test
	void tokenStehtInKeinerAusgabe() {
		PrintStream out = System.out, err = System.err;
		ByteArrayOutputStream puffer = new ByteArrayOutputStream();
		PrintStream fang = new PrintStream(puffer, true, StandardCharsets.UTF_8);
		System.setOut(fang);
		System.setErr(fang);
		try {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, 'x')", TAG_ZWEI, B);
			Verknuepfung.pruefeUndVerknuepfe(TAG_OK, RICHTIG, A);
			Verknuepfung.pruefeUndVerknuepfe(TAG_OK, FALSCH, B);
			Verknuepfung.pruefeUndVerknuepfe(TAG_ZWEI, RICHTIG, A);
			Verknuepfung.pruefeUndVerknuepfe(TAG_404, RICHTIG, A);
			Verknuepfung.pruefeUndVerknuepfe(TAG_503, RICHTIG, A);
			ApiUtil.PAUSE.erfolg();
			ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:1/v1");
			Verknuepfung.pruefeUndVerknuepfe("#9VVVQ", RICHTIG, A);
		} finally {
			System.setOut(out);
			System.setErr(err);
		}
		String alles = puffer.toString(StandardCharsets.UTF_8);
		assertFalse(alles.contains(RICHTIG), "Token in der Ausgabe: " + alles);
		assertFalse(alles.contains(FALSCH), "Token in der Ausgabe: " + alles);
		assertEquals(0, DBUtil.getValueFromSQL(
				"SELECT COUNT(*) FROM players WHERE name LIKE ? OR name LIKE ?", Long.class, "%" + RICHTIG + "%",
				"%" + FALSCH + "%"));
	}
}
