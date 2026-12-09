package lostmanager;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Review 09.12.2026: restartAllEvents (jede Event-Änderung) überschrieb den
 * bekannten Kriegszustand mit dem aktuellen. Begann seit dem letzten Poll ein
 * Krieg, stand danach schon „preparation“ da – der Start wurde nie erkannt.
 */
class StartzustandTest {

	@Test
	void bekannterZustandBleibtBeimNeuaufbau() {
		String tag = "#TESTSTART1";
		assertTrue(Bot.startzustandMerken(tag, "notInWar"), "erster Start trägt ein");
		// Neuaufbau, inzwischen hat der Krieg begonnen:
		assertFalse(Bot.startzustandMerken(tag, "preparation"));
		assertEquals("notInWar", Bot.cwZustand(tag));
		assertTrue(lostmanager.util.KriegsstartErkennung.istKriegsstart(Bot.cwZustand(tag), "preparation", null, 0L),
				"der nächste Poll erkennt den Start");
	}
}
