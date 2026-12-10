package lostmanager;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.datawrapper.ListeningEvent;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Backlog 16.11.2026, Frage 2, der Schritt im Poller: Saisonende-Kickpunkt-Event,
 * der Bot stand um Mitternacht. Wegwerf-DB (LEGEND_TEST_DB_URL); ausgeführt wird
 * nichts, der Scheduler ist eine Attrappe, die nur mitschreibt.
 */
class VerpassterAnlassTest {

	private static final long ID = 990_201L;
	private static final long MITTERNACHT = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant()
			.toEpochMilli();

	/** Nimmt Aufgaben an, führt sie aber nie aus. */
	static class Mitschreiber extends ScheduledThreadPoolExecutor {
		final List<Object> angenommen = new ArrayList<>();

		Mitschreiber() {
			super(1);
		}

		@Override
		public Future<?> submit(Runnable task) {
			angenommen.add(task);
			return new CompletableFuture<>();
		}

		@Override
		public <T> Future<T> submit(Callable<T> task) {
			angenommen.add(task);
			return new CompletableFuture<>();
		}
	}

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = ?", ID);
			Connection.getConnection().close();
		}
	}

	private static ListeningEvent saisonende(Long letztesZiel) {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS listening_events (id BIGINT PRIMARY KEY, "
				+ "last_fire_target BIGINT, last_fired_at BIGINT, last_fire_result TEXT)");
		DBUtil.executeUpdate("DELETE FROM listening_events WHERE id = ?", ID);
		DBUtil.executeUpdate("INSERT INTO listening_events (id, last_fire_target, last_fire_result) VALUES (?, ?, ?)",
				ID, letztesZiel, letztesZiel == null ? null : ListeningEvent.RESULT_FIRED);
		return new ListeningEvent(ID).setClanTag("#TESTVERPASST").setListeningType(ListeningEvent.LISTENINGTYPE.SEASONEND)
				.setDurationUntilEnd(0L);
	}

	private static <T> T mitAttrappe(Mitschreiber m, java.util.function.Supplier<T> lauf) {
		ScheduledExecutorService echt = Bot.schedulertasks;
		Bot.schedulertasks = m;
		try {
			return lauf.get();
		} finally {
			Bot.schedulertasks = echt;
			m.shutdownNow();
		}
	}

	@Test
	void verpassteMitternachtWirdNachgeholt() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		long oktober = ZonedDateTime.of(2026, 11, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();
		ListeningEvent le = saisonende(oktober);
		Mitschreiber m = new Mitschreiber();
		java.util.Set<Long> geplant = new java.util.HashSet<>();
		java.util.Map<Long, Long> zeiten = new java.util.HashMap<>();
		boolean erledigt = mitAttrappe(m,
				() -> Bot.verpasstenAnlassBehandeln(le, MITTERNACHT + 12 * 60_000L, geplant, zeiten));
		assertTrue(erledigt);
		assertEquals(1, m.angenommen.size(), "genau eine Ausführung eingeplant");
		assertTrue(geplant.contains(ID));
		assertEquals(MITTERNACHT, zeiten.get(ID), "für den verpassten Anlass, nicht den nächsten");
		assertEquals(oktober, le.getLastFireTarget(), "der Anspruch kommt erst in runAndRecord");
	}

	@Test
	void zuSpaetWirdSichtbarAusgelassen() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		ListeningEvent le = saisonende(MITTERNACHT - 31L * 86_400_000L);
		Mitschreiber m = new Mitschreiber();
		boolean erledigt = mitAttrappe(m, () -> Bot.verpasstenAnlassBehandeln(le, MITTERNACHT + 2 * 3_600_000L,
				new java.util.HashSet<>(), new java.util.HashMap<>()));
		assertFalse(erledigt);
		assertTrue(m.angenommen.isEmpty(), "nichts ausgeführt");
		assertEquals(MITTERNACHT, le.getLastFireTarget());
		assertEquals(ListeningEvent.RESULT_LATE_SKIPPED, le.getLastFireResult());
		// beim nächsten Durchlauf: schon vermerkt, nichts mehr zu tun
		assertFalse(Bot.verpasstenAnlassBehandeln(le, MITTERNACHT + 2 * 3_600_000L + 120_000L,
				new java.util.HashSet<>(), new java.util.HashMap<>()));
	}

	@Test
	void gelaufenerAnlassBleibtUnberuehrt() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		ListeningEvent le = saisonende(MITTERNACHT);
		Mitschreiber m = new Mitschreiber();
		assertFalse(mitAttrappe(m, () -> Bot.verpasstenAnlassBehandeln(le, MITTERNACHT + 10 * 60_000L,
				new java.util.HashSet<>(), new java.util.HashMap<>())));
		assertTrue(m.angenommen.isEmpty());
		assertEquals(ListeningEvent.RESULT_FIRED, le.getLastFireResult());
	}

	@Test
	void neuAngelegtesEventWertetDenVormonatNichtAus() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		ListeningEvent le = saisonende(null); // um 00:10 angelegt, nie gelaufen
		Mitschreiber m = new Mitschreiber();
		assertFalse(mitAttrappe(m, () -> Bot.verpasstenAnlassBehandeln(le, MITTERNACHT + 10 * 60_000L,
				new java.util.HashSet<>(), new java.util.HashMap<>())));
		assertTrue(m.angenommen.isEmpty(), "keine Kickpunkte für den Dezember von einem Event, das es da nicht gab");
		assertNull(le.getLastFireTarget());
	}
}
