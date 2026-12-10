package lostmanager;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.datawrapper.ListeningEvent;
import lostmanager.datawrapper.ListeningEvent.ACTIONTYPE;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Backlog 16.11.2026, Frage 3: Start-Auslöser (Filler, CW-Spender) für einen
 * Krieg, dessen Beginn der Bot nicht gesehen hat (Neustart in der Minute, in der
 * die Vorbereitung begann), werden nachgeholt - genau einmal je Krieg.
 */
class StartNachholenTest {

	private static final long STD = 3_600_000L;
	private static final long ENDE = 1_796_000_000_000L;
	private static final long VORHER = ENDE - 2 * 24 * STD; // Ende des vorigen Kriegs

	@Test
	void fillerWirdInVorbereitungUndKampftagNachgeholt() {
		assertTrue(Bot.startNachholen(ACTIONTYPE.FILLER, "preparation", VORHER, ENDE));
		assertTrue(Bot.startNachholen(ACTIONTYPE.FILLER, "inWar", VORHER, ENDE),
				"auch am Kampftag: sonst Kickpunkt am Kriegsende");
		assertFalse(Bot.startNachholen(ACTIONTYPE.FILLER, "warEnded", VORHER, ENDE));
		assertFalse(Bot.startNachholen(ACTIONTYPE.FILLER, "notInWar", VORHER, ENDE));
	}

	@Test
	void spenderNurInDerVorbereitung() {
		assertTrue(Bot.startNachholen(ACTIONTYPE.CWDONATOR, "preparation", VORHER, ENDE));
		assertFalse(Bot.startNachholen(ACTIONTYPE.CWDONATOR, "inWar", VORHER, ENDE));
	}

	@Test
	void schonGelaufenOderOhneVermerkNie() {
		assertFalse(Bot.startNachholen(ACTIONTYPE.FILLER, "preparation", ENDE, ENDE), "für diesen Krieg gelaufen");
		assertFalse(Bot.startNachholen(ACTIONTYPE.FILLER, "preparation", ENDE + 4 * 60_000L, ENDE),
				"API hat das Ende um Minuten verschoben");
		assertFalse(Bot.startNachholen(ACTIONTYPE.CWDONATOR, "preparation", null, ENDE),
				"ohne Vermerk (vor der Änderung/neu angelegt): nie, sonst lost der Spender nach dem Ausliefern neu aus");
	}

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = 990301");
			Connection.getConnection().close();
		}
	}

	/** Der Vermerk je Krieg: derselbe Krieg einmal, der nächste wieder. */
	@Test
	void vermerkJeKriegGegenEchteDatenbank() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS listening_events (id BIGINT PRIMARY KEY, "
				+ "last_fire_target BIGINT, last_fired_at BIGINT, last_fire_result TEXT)");
		DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = 990301");
		DBUtil.executeUpdate("INSERT INTO listening_events (id) VALUES (990301)");
		ListeningEvent le = new ListeningEvent(990301);
		assertTrue(le.claimFiring(VORHER, Bot.SAME_OCCASION_TOLERANCE), "voriger Krieg");
		assertTrue(Bot.startNachholen(ACTIONTYPE.FILLER, "preparation", le.getLastFireTarget(), ENDE),
				"neuer Krieg, Beginn nicht gesehen: nachholen");
		assertTrue(le.claimFiring(ENDE, Bot.SAME_OCCASION_TOLERANCE), "Nachholen beansprucht den neuen Krieg");
		assertFalse(le.claimFiring(ENDE + 60_000L, Bot.SAME_OCCASION_TOLERANCE),
				"zweiter Poller/zweiter Weg: kein zweites Feuern");
		assertFalse(Bot.startNachholen(ACTIONTYPE.FILLER, "inWar", le.getLastFireTarget(), ENDE),
				"nächster Poll: erledigt");
	}
}
