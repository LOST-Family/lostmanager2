package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.AbmeldeRegel;

/**
 * Backlog 16.11.2026, Frage 1: der Abmeldeverlauf. Wegwerf-DB (LEGEND_TEST_DB_URL).
 */
class AbmeldeVerlaufTest {

	private static final String T = "#VERLAUF1";
	private static final String P = "#VERLAUF2";

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			DBUtil.executeUpdate("DROP TABLE IF EXISTS " + MemberSignoff.VERLAUF);
			DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag IN (?, ?)", T, P);
			MemberSignoff.verlaufVergessen();
			Connection.getConnection().close();
		}
	}

	private static Timestamp tage(long n) {
		return Timestamp.from(Instant.now().plus(n, ChronoUnit.DAYS));
	}

	private static long zeilen(String tag) {
		return DBUtil.getValueFromSQL("SELECT count(*) FROM " + MemberSignoff.VERLAUF + " WHERE player_tag = ?",
				Long.class, tag);
	}

	@Test
	void verlaufHaeltJedenZeitraumFest() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, player_tag text UNIQUE NOT NULL, "
				+ "start_date timestamp, end_date timestamp, reason text, created_by_discord_id text, "
				+ "created_at timestamp DEFAULT NOW(), receive_pings boolean DEFAULT false)");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag IN (?, ?)", T, P);
		DBUtil.executeUpdate("DROP TABLE IF EXISTS " + MemberSignoff.VERLAUF);
		MemberSignoff.verlaufVergessen();

		// Bestand vor dem Verlauf: eine abgelaufene Abmeldung (vor 20 bis vor 6 Tagen)
		DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, end_date, created_by_discord_id) "
				+ "VALUES (?, ?, ?, 'test')", T, tage(-20), tage(-6));

		// Neue Abmeldung ersetzt sie (ON CONFLICT) - die alte bleibt im Verlauf
		assertTrue(MemberSignoff.create(T, tage(-1), null, "Urlaub", "test", false));
		assertEquals(2, zeilen(T), "übernommener Bestand + neue");

		Timestamp von = tage(-30);
		Timestamp bis = tage(0);
		List<AbmeldeRegel.Zeitraum> z = MemberSignoff.zeitraeume(T, von, bis);
		assertEquals(2, z.size());
		long abgedeckt = AbmeldeRegel.abgedeckt(z, von.getTime(), bis.getTime());
		assertEquals(15.0, abgedeckt / (double) AbmeldeRegel.TAG_MS, 0.01, "14 Tage alt + 1 Tag neu");

		// Verlängern wirkt auf den offenen Zeitraum
		assertTrue(new MemberSignoff(T).update(tage(3)));
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM " + MemberSignoff.VERLAUF
				+ " WHERE player_tag = ? AND NOT abgeschlossen AND end_date > NOW()", Long.class, T));

		// Vorzeitig beenden: endet jetzt, nicht erst in drei Tagen
		assertTrue(MemberSignoff.remove(T));
		assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM " + MemberSignoff.VERLAUF
				+ " WHERE player_tag = ? AND (NOT abgeschlossen OR end_date > NOW())", Long.class, T));
		assertEquals(2, zeilen(T), "nichts verloren");
	}

	@Test
	void geplanteNieBegonneneAbmeldungVerschwindetUndPingsZaehlenNicht() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, player_tag text UNIQUE NOT NULL, "
				+ "start_date timestamp, end_date timestamp, reason text, created_by_discord_id text, "
				+ "created_at timestamp DEFAULT NOW(), receive_pings boolean DEFAULT false)");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag = ?", P);
		MemberSignoff.verlaufSicherstellen();
		DBUtil.executeUpdate("DELETE FROM " + MemberSignoff.VERLAUF + " WHERE player_tag = ?", P);

		assertTrue(MemberSignoff.create(P, tage(2), tage(5), null, "test", false));
		assertTrue(MemberSignoff.remove(P));
		assertEquals(0, zeilen(P), "nie begonnen: hat es nicht gegeben");

		assertTrue(MemberSignoff.create(P, tage(-4), tage(4), null, "test", true));
		assertTrue(MemberSignoff.zeitraeume(P, tage(-10), tage(0)).isEmpty(),
				"mit Pings nimmt sie heute schon nicht aus - im Verlauf genauso");
	}

	/** Ohne Einstellung genau wie bisher, mit signoff_min_days über den Zeitraum. */
	@Test
	void eventEinstellungWaehltDieRegel() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, player_tag text UNIQUE NOT NULL, "
				+ "start_date timestamp, end_date timestamp, reason text, created_by_discord_id text, "
				+ "created_at timestamp DEFAULT NOW(), receive_pings boolean DEFAULT false)");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag = ?", T);
		MemberSignoff.verlaufSicherstellen();
		DBUtil.executeUpdate("DELETE FROM " + MemberSignoff.VERLAUF + " WHERE player_tag = ?", T);
		// zwei Wochen abgemeldet, seit vorgestern zurück (der Fall vom 01.12.2026)
		assertTrue(MemberSignoff.create(T, tage(-16), tage(-2), null, "test", false));

		long von = tage(-30).getTime();
		long bis = tage(0).getTime() + 60_000L;
		ListeningEvent stichtag = new ListeningEvent(1).setActionValues(new java.util.ArrayList<>());
		assertFalse(stichtag.abmeldungNimmtAus(T, von, bis), "ohne Einstellung: heute nicht abgemeldet, also gewertet");

		java.util.ArrayList<ActionValue> sieben = new java.util.ArrayList<>();
		sieben.add(new ActionValue(ListeningEvent.SETTING_SIGNOFF_MIN_DAYS, 7L));
		assertTrue(new ListeningEvent(1).setActionValues(sieben).abmeldungNimmtAus(T, von, bis),
				"mit 7 Tagen: ausgenommen");

		// am letzten Tag abgemeldet
		assertTrue(MemberSignoff.create(T, tage(-1), null, null, "test", false));
		assertTrue(stichtag.abmeldungNimmtAus(T, von, bis), "Stichtag: ausgenommen");
		java.util.ArrayList<ActionValue> zwanzig = new java.util.ArrayList<>();
		zwanzig.add(new ActionValue(ListeningEvent.SETTING_SIGNOFF_MIN_DAYS, 20L));
		assertFalse(new ListeningEvent(1).setActionValues(zwanzig).abmeldungNimmtAus(T, von, bis),
				"mit 20 Tagen: 14 + 1 reichen nicht");
		MemberSignoff.remove(T);
	}
}
