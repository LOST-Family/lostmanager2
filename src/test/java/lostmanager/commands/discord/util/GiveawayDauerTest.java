package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: riesige Dauern warfen ohne Antwort („Anwendung reagiert nicht“). */
class GiveawayDauerTest {

	@Test
	void gueltigeDauern() {
		assertEquals(30 * 60_000L, giveaway.parseDuration("30m"));
		assertEquals(2 * 3_600_000L, giveaway.parseDuration("2h"));
		assertEquals(5 * 86_400_000L, giveaway.parseDuration(" 5D "));
		assertEquals(366 * 86_400_000L, giveaway.parseDuration("366d"));
	}

	@Test
	void riesigeDauernWerfenNicht() {
		assertEquals(-1, giveaway.parseDuration("99999999999999999999m"));
		assertEquals(-1, giveaway.parseDuration("9999999999d"));
		assertEquals(-1, giveaway.parseDuration("999999d"));
		assertEquals(-1, giveaway.parseDuration("367d"));
		assertEquals(-1, giveaway.parseDuration("5w"));
	}

	/** setduration: Der alte Timer darf nicht auslosen, solange die (neue) Endzeit in der Zukunft liegt. */
	@Test
	void endzeitPruefungMitToleranz() {
		long jetzt = 1_000_000_000L;
		assertTrue(giveaway.endzeitErreicht(jetzt, jetzt), "genau jetzt");
		assertTrue(giveaway.endzeitErreicht(jetzt - 5_000, jetzt), "laengst vorbei");
		assertTrue(giveaway.endzeitErreicht(jetzt + 500, jetzt), "Rundung: knapp zu frueh darf nicht abbrechen");
		assertTrue(giveaway.endzeitErreicht(jetzt + giveaway.ENDZEIT_TOLERANZ_MS, jetzt), "Rand der Toleranz");
		assertFalse(giveaway.endzeitErreicht(jetzt + giveaway.ENDZEIT_TOLERANZ_MS + 1, jetzt), "verlaengert: abbrechen");
		assertFalse(giveaway.endzeitErreicht(jetzt + 3_600_000L, jetzt), "eine Stunde spaeter: abbrechen");
	}
}
