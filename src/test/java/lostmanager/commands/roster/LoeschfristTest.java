package lostmanager.commands.roster;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: /roster create delete_after ohne Grenzen. */
class LoeschfristTest {

	@Test
	void grenzen() {
		assertTrue(RosterCommand.loeschfristGueltig(-1));
		assertTrue(RosterCommand.loeschfristGueltig(1));
		assertTrue(RosterCommand.loeschfristGueltig(60));
		assertTrue(RosterCommand.loeschfristGueltig(3650));
		assertFalse(RosterCommand.loeschfristGueltig(0));
		assertFalse(RosterCommand.loeschfristGueltig(-5), "läge in der Vergangenheit -> sofort gelöscht");
		assertFalse(RosterCommand.loeschfristGueltig(Integer.MAX_VALUE));
	}
}
