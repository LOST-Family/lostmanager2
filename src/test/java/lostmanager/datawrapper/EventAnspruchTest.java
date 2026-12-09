package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Review 09.12.2026: claimFiring meldete einen Datenbankfehler als „schon
 * beansprucht“ – das Event endete still. Wegwerf-DB (LEGEND_TEST_DB_URL).
 */
class EventAnspruchTest {

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			Connection.getConnection().close();
		}
	}

	@Test
	void anspruchGenauEinmalUndDbFehlerIstKeinAnspruch() throws Exception {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS listening_events (id BIGINT PRIMARY KEY, "
				+ "last_fire_target BIGINT, last_fired_at BIGINT, last_fire_result TEXT)");
		DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = 990001");
		DBUtil.executeUpdate("INSERT INTO listening_events (id) VALUES (990001)");
		ListeningEvent le = new ListeningEvent(990001);
		assertTrue(le.claimFiring(1_000_000L, 1000));
		assertFalse(le.claimFiring(1_000_000L, 1000), "zweiter Anspruch derselben Feuerzeit");

		String url = Connection.url;
		int versuche = ListeningEvent.ANSPRUCH_VERSUCHE;
		long pause = ListeningEvent.ANSPRUCH_PAUSE_MS;
		try {
			Connection.getConnection().close();
			Connection.url = "jdbc:postgresql://127.0.0.1:1/gibtsnicht_legendtest";
			ListeningEvent.ANSPRUCH_VERSUCHE = 2;
			ListeningEvent.ANSPRUCH_PAUSE_MS = 10;
			assertThrows(IllegalStateException.class, () -> le.claimFiring(9_000_000L, 1000),
					"Datenbankfehler darf nicht wie „schon beansprucht“ aussehen");
		} finally {
			Connection.url = url;
			ListeningEvent.ANSPRUCH_VERSUCHE = versuche;
			ListeningEvent.ANSPRUCH_PAUSE_MS = pause;
		}
		DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = 990001");
	}
}
