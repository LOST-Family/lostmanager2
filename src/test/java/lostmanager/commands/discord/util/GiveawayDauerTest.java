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
}
