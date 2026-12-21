package lostmanager.commands.coc.f2pcwl;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * 21.12.2026: Seit da510a4 heißt das Anmelde-Roster „F2P-CWL JJJJ-MM“. Die Saison 2027-01 war
 * da schon mit „CWL 2027-01“ eröffnet (32 Anmeldungen) – ein zweites /f2pcwl start hätte ein
 * leeres zweites Roster angelegt und die Saison darauf umgehängt.
 */
class AnmeldeRosterTest {

	@Test
	void neueSaisonBekommtDenNeuenNamen() {
		assertEquals("F2P-CWL 2027-02", F2PCwlCommand.anmeldeRoster("2027-02", null, false));
		assertEquals("F2P-CWL 2027-02", F2PCwlCommand.anmeldeRoster("2027-02", " ", true));
	}

	@Test
	void schonVerknuepftesRosterBleibt() {
		assertEquals("CWL 2027-01", F2PCwlCommand.anmeldeRoster("2027-01", "CWL 2027-01", true));
		assertEquals("F2P-CWL 12-26", F2PCwlCommand.anmeldeRoster("2026-12", "F2P-CWL 12-26", true));
	}

	@Test
	void geloeschtesRosterWirdNeuAngelegt() {
		// Roster laufen nach 90 Tagen ab; die Verknüpfung zeigt dann ins Leere.
		assertEquals("F2P-CWL 2026-11", F2PCwlCommand.anmeldeRoster("2026-11", "CWL 2026-11", false));
	}
}
