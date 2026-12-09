package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Review 09.12.2026: Scheiterte der Abruf des heutigen CWL-Kriegs, wertete das
 * CWL-Day-Event den beendeten Krieg von gestern (24 h neben dem Ziel) aus und
 * vergab dessen Kickpunkte ein zweites Mal.
 */
class CwlRundenWahlTest {

	static final long MIN = 60_000L, STD = 60 * MIN;

	@Test
	void heutigerKriegPasst() {
		assertNull(ListeningEvent.cwlRundenWahlPruefen(3, 2 * MIN, false, "#A"));
		// höchstens 30 min zu spät gefeuert, dazu Endzeit-Schwankungen der API
		assertNull(ListeningEvent.cwlRundenWahlPruefen(3, 40 * MIN, true, "#A"));
	}

	@Test
	void gesternGewaehltWeilHeuteNichtAbrufbarWirft() {
		assertThrows(IllegalStateException.class, () -> ListeningEvent.cwlRundenWahlPruefen(2, 24 * STD, true, "#A"));
		assertThrows(IllegalStateException.class, () -> ListeningEvent.cwlRundenWahlPruefen(-1, Long.MAX_VALUE, true, "#A"));
	}

	@Test
	void andererKampftagOhneAusfallWirdNichtAusgewertet() {
		assertNotNull(ListeningEvent.cwlRundenWahlPruefen(2, 24 * STD, false, "#A"));
		assertNotNull(ListeningEvent.cwlRundenWahlPruefen(-1, Long.MAX_VALUE, false, "#A"));
	}
}
