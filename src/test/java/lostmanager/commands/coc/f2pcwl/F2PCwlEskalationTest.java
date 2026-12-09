package lostmanager.commands.coc.f2pcwl;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: bei API-Ausfall pingte die Erinnerung mit zwei Stunden altem Stand. */
class F2PCwlEskalationTest {

	@Test
	void frischeDatenErinnernSofort() {
		assertTrue(F2PCwlNotifier.eskalationMitStand(true, 29 * 60_000L));
	}

	@Test
	void alterStandWartetBisKurzVorSchluss() {
		assertFalse(F2PCwlNotifier.eskalationMitStand(false, 29 * 60_000L));
		assertFalse(F2PCwlNotifier.eskalationMitStand(false, 13 * 60_000L));
		assertTrue(F2PCwlNotifier.eskalationMitStand(false, 12 * 60_000L));
		assertTrue(F2PCwlNotifier.eskalationMitStand(false, 60_000L));
	}
}
