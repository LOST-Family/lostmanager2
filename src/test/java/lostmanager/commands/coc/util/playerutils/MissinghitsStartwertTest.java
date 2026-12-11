package lostmanager.commands.coc.util.playerutils;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Timestamp;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.DBUtil;

/**
 * /missinghits, Clan Games: Startwert aus achievement_data (Wegwerf-DB). Der Nachtrag
 * {@code Bot.backfillClanGamesBaselines} schreibt Startwerte mit der Uhrzeit des
 * Nachtrags, nicht mit 22. 07:00 – auch die müssen zählen.
 */
class MissinghitsStartwertTest {

	static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	static final ZonedDateTime START = ZonedDateTime.of(2026, 12, 22, 7, 0, 0, 0, BERLIN);
	static final String TAG = "#MHSTART1";

	@BeforeEach
	void db() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		weg();
	}

	@AfterEach
	void weg() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			DBUtil.executeUpdate("DELETE FROM achievement_data WHERE player_tag LIKE '#MHSTART%'");
		}
	}

	static void schnappschuss(ZonedDateTime wann, int punkte) {
		DBUtil.executeUpdate("INSERT INTO achievement_data (player_tag, type, time, data) VALUES (?, 'CLANGAMES_POINTS', ?, ?::jsonb)",
				TAG, Timestamp.from(wann.toInstant()), String.valueOf(punkte));
	}

	@Test
	void puenktlicherStartwert() {
		schnappschuss(START, 100000);
		assertEquals(100000, missinghits.clanGamesStartwert(TAG, START));
	}

	@Test
	void nachgetragenerStartwertZaehlt() {
		// Bot über den Start neu gestartet: Nachtrag zwei Stunden später
		schnappschuss(START.plusHours(2), 100500);
		// Die alte Abfrage (time = Start) fand ihn nicht – Clan Games fehlten in /missinghits
		assertNull(DBUtil.getValueFromSQL("SELECT data::text::integer FROM achievement_data WHERE player_tag = ? "
				+ "AND type = 'CLANGAMES_POINTS' AND time = ?", Integer.class, TAG, Timestamp.from(START.toInstant())));
		assertEquals(100500, missinghits.clanGamesStartwert(TAG, START));
	}

	@Test
	void endstandDerVorigenSpieleIstStartwert() {
		schnappschuss(ZonedDateTime.of(2026, 11, 28, 12, 0, 0, 0, BERLIN), 99000);
		assertEquals(99000, missinghits.clanGamesStartwert(TAG, START));
	}

	@Test
	void fruehesterGewinnt() {
		schnappschuss(START.plusHours(4), 101000);
		schnappschuss(START, 100000);
		assertEquals(100000, missinghits.clanGamesStartwert(TAG, START));
	}

	@Test
	void aelteresUndSpaeteresZaehltNicht() {
		schnappschuss(ZonedDateTime.of(2026, 11, 28, 11, 0, 0, 0, BERLIN), 90000); // vor Ende der vorigen Spiele
		schnappschuss(ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, BERLIN), 104000); // Endstand dieser Spiele
		assertNull(missinghits.clanGamesStartwert(TAG, START));
	}
}
