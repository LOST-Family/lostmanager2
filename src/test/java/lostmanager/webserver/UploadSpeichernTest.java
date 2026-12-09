package lostmanager.webserver;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Timestamp;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Review 09.12.2026: /submit meldete „gespeichert“ und verbrannte den Einmal-Link,
 * auch wenn die Datenbank das JSON ablehnte. Gegen die WEGWERF-Datenbank.
 */
class UploadSpeichernTest {

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			Connection.getConnection().close();
		}
	}

	@Test
	void abgelehntesJsonIstNichtGespeichert() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("DROP TABLE IF EXISTS userjsons");
		DBUtil.executeUpdate("CREATE TABLE userjsons (userid TEXT NOT NULL, tag TEXT NOT NULL, json JSONB NOT NULL, "
				+ "timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (userid, tag))");
		Timestamp jetzt = new Timestamp(System.currentTimeMillis());

		assertTrue(JsonUploadServer.speichern("1", "#UP1", "{\"tag\":\"#UP1\",\"a\":1}", jetzt));
		assertTrue(JsonUploadServer.speichern("1", "#UP1", "{\"tag\":\"#UP1\",\"a\":2}", jetzt), "UPSERT");
		// jsonb nimmt \u0000 nicht an – der JSON-Parser des Bots schon.
		assertFalse(JsonUploadServer.speichern("1", "#UP1", "{\"tag\":\"#UP1\",\"a\":\"\\u0000\"}", jetzt));
		assertEquals("2", DBUtil.getValueFromSQL("SELECT json->>'a' FROM userjsons WHERE tag = '#UP1'", String.class),
				"alter Stand bleibt");

		DBUtil.executeUpdate("DROP TABLE userjsons");
		assertFalse(JsonUploadServer.speichern("1", "#UP1", "{\"tag\":\"#UP1\"}", jetzt), "DB-Fehler");
	}
}
