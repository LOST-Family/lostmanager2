package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import lostmanager.util.AbmeldeRegel.Zeitraum;

/**
 * Backlog 16.11.2026, Frage 1, mit den echten Fällen aus der Datenbank.
 */
class AbmeldeRegelTest {

	private static long utc(int m, int t) {
		return ZonedDateTime.of(2026, m, t, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();
	}

	private static final long NOV = utc(11, 1);
	private static final long DEZ = utc(12, 1);
	private static final long TAG = AbmeldeRegel.TAG_MS;

	@Test
	void abgedecktZaehltUeberlappungEinmal() {
		assertEquals(14 * TAG, AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(11, 16), utc(11, 30))), NOV, DEZ));
		assertEquals(5 * TAG, AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(10, 20), utc(11, 6))), NOV, DEZ),
				"nur der Teil im Monat");
		assertEquals(2 * TAG, AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(11, 29), null)), NOV, DEZ),
				"unbefristet bis Monatsende");
		assertEquals(10 * TAG, AbmeldeRegel.abgedeckt(
				List.of(new Zeitraum(utc(11, 5), utc(11, 12)), new Zeitraum(utc(11, 10), utc(11, 15))), NOV, DEZ),
				"überlappende Zeiträume nicht doppelt");
		assertEquals(4 * TAG, AbmeldeRegel.abgedeckt(
				List.of(new Zeitraum(utc(11, 20), utc(11, 22)), new Zeitraum(utc(11, 2), utc(11, 4))), NOV, DEZ),
				"getrennte Zeiträume, unsortiert");
		assertEquals(0, AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(12, 3), null)), NOV, DEZ));
		assertEquals(0, AbmeldeRegel.abgedeckt(List.of(), NOV, DEZ));
	}

	@Test
	void ohneEinstellungBleibtEsBeimStichtag() {
		assertTrue(AbmeldeRegel.ausgenommen(null, true, 0));
		assertFalse(AbmeldeRegel.ausgenommen(null, false, 30 * TAG));
		assertTrue(AbmeldeRegel.ausgenommen(0L, true, 0), "0 = aus");
	}

	/** #99VC0L89, 16.–30.11.2026 abgemeldet, am 01.12. 3 Kickpunkte „Weniger als 2 CWs“. */
	@Test
	void echterFallDezember() {
		long abgedeckt = AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(11, 16), utc(11, 30))), NOV, DEZ);
		assertFalse(AbmeldeRegel.ausgenommen(null, false, abgedeckt), "heute: gewertet");
		assertTrue(AbmeldeRegel.ausgenommen(7L, false, abgedeckt), "mit 7 Tagen: ausgenommen");
		assertFalse(AbmeldeRegel.ausgenommen(15L, false, abgedeckt), "mit 15 Tagen: gewertet");
	}

	/** Am letzten Tag abgemeldet: heute ausgenommen, mit Zeitraum-Regel nicht mehr. */
	@Test
	void abmeldungAmLetztenTag() {
		long abgedeckt = AbmeldeRegel.abgedeckt(List.of(new Zeitraum(utc(11, 30), null)), NOV, DEZ);
		assertEquals(TAG, abgedeckt);
		assertTrue(AbmeldeRegel.ausgenommen(null, true, abgedeckt));
		assertFalse(AbmeldeRegel.ausgenommen(7L, true, abgedeckt));
	}
}
