package lostmanager.util;

import static lostmanager.util.VerpassteFeuerzeit.Aktion.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Backlog 16.11.2026, Frage 2: ein verpasster Anlass (CWL-Tag, Saisonende,
 * Clanspiele, Raid) wird nachgeholt oder als ausgelassen vermerkt, statt still zu
 * verschwinden.
 */
class VerpassteFeuerzeitTest {

	private static final long MIN = 60_000L;
	private static final long STD = 60 * MIN;
	private static final long TOL = 30 * MIN;
	private static final long GLEICH = 6 * STD;
	private static final long T = 1_796_000_000_000L;

	@Test
	void innerhalbDerToleranzWirdNachgeholt() {
		assertEquals(NACHHOLEN, VerpassteFeuerzeit.pruefe(T, T - 24 * STD, T + 10 * MIN, TOL, GLEICH));
		assertEquals(NACHHOLEN, VerpassteFeuerzeit.pruefe(T, T - 24 * STD, T + TOL, TOL, GLEICH),
				"letzter Lauf war der Vortag: dieser Anlass ist offen, genau an der Grenze noch nachholen");
	}

	@Test
	void spaeterWirdAlsAusgelassenVermerkt() {
		assertEquals(AUSLASSEN, VerpassteFeuerzeit.pruefe(T, T - 24 * STD, T + TOL + 1, TOL, GLEICH));
		assertEquals(AUSLASSEN, VerpassteFeuerzeit.pruefe(T, T - 24 * STD, T + 5 * STD, TOL, GLEICH));
	}

	@Test
	void erledigterAnlassBleibtUnberuehrt() {
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, T, T + 10 * MIN, TOL, GLEICH), "gelaufen");
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, T + 3 * MIN, T + 10 * MIN, TOL, GLEICH),
				"API hat das Ende um Minuten verschoben: derselbe Anlass");
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, T - 2 * STD, T + 10 * MIN, TOL, GLEICH),
				"zwei Stunden daneben ist noch derselbe Anlass");
	}

	@Test
	void altesUndKuenftigesWirdNichtAngefasst() {
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(null, null, T, TOL, GLEICH));
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T + MIN, T - 24 * STD, T, TOL, GLEICH), "liegt noch vorn");
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, T - 24 * STD, T + GLEICH + 1, TOL, GLEICH),
				"älter als sechs Stunden: nicht nachträglich vermerken");
	}

	@Test
	void raidErinnerungNachDemEndeFeuertNie() {
		// Erinnerung 12 h vor Raid-Ende, Bot erst nach dem Ende wieder da: Toleranz 30 min
		long ende = T;
		long vorige = ende - 12 * STD;
		assertNotEquals(NACHHOLEN, VerpassteFeuerzeit.pruefe(vorige, ende - 7 * 24 * STD - 12 * STD,
				ende + 5 * MIN, TOL, GLEICH));
	}

	/**
	 * Zweitprüfung 10.12.2026: ein neu angelegtes (oder gelöscht und neu angelegtes)
	 * Event wertet nie einen Anlass aus, der vor ihm lag - sonst Kickpunkte für den
	 * Vormonat bzw. zweimal für denselben CWL-Tag.
	 */
	@Test
	void neuesEventHoltNieNach() {
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, null, T + 10 * MIN, TOL, GLEICH));
		assertEquals(NICHTS, VerpassteFeuerzeit.pruefe(T, null, T + 2 * STD, TOL, GLEICH), "auch kein Vermerk");
	}
}
