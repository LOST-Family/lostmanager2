package lostmanager.commands.coc.f2pcwl;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: /f2pcwl config startzeit wurde nachsichtig umgerechnet statt abgelehnt. */
class StartzeitTest {

	@Test
	void timeValueOfIstNachsichtig() {
		// Der Anlass: kein Fehler, sondern eine andere Uhrzeit.
		assertDoesNotThrow(() -> java.sql.Time.valueOf("25:99:00"));
	}

	@Test
	void nurEchteUhrzeiten() {
		assertTrue(F2PCwlCommand.startzeitGueltig("18:00"));
		assertTrue(F2PCwlCommand.startzeitGueltig("00:00"));
		assertTrue(F2PCwlCommand.startzeitGueltig("23:59:30"));
		assertFalse(F2PCwlCommand.startzeitGueltig("25:99"));
		assertFalse(F2PCwlCommand.startzeitGueltig("24:00"));
		assertFalse(F2PCwlCommand.startzeitGueltig("8:00"));
		assertFalse(F2PCwlCommand.startzeitGueltig("18.00"));
		assertFalse(F2PCwlCommand.startzeitGueltig(null));
	}
}
