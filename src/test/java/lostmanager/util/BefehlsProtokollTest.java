package lostmanager.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class BefehlsProtokollTest {

	@Test
	void zeileMitServerUndOptionen() {
		assertEquals("Befehl /cwdonator von 1 auf 2 in 3 [clan, exclude_leaders]",
				BefehlsProtokoll.zeile("cwdonator", "1", "2", "3", List.of("clan", "exclude_leaders")));
	}

	@Test
	void zeileOhneOptionenPerDm() {
		assertEquals("Befehl /kpclan list von 1 per DM in 3",
				BefehlsProtokoll.zeile("kpclan list", "1", null, "3", List.of()));
		assertEquals("Befehl /restart von 1 auf 2 in 3", BefehlsProtokoll.zeile("restart", "1", "2", "3", null));
	}
}
