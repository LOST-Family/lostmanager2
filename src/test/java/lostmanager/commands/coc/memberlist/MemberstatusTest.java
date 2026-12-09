package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.apiutil.ApiNichtErreichbarException;
import lostmanager.apiutil.ApiUtil;
import lostmanager.datawrapper.Clan;

/**
 * Review 09.12.2026: /memberstatus hing bei API-Ausfall ewig („denkt nach…“),
 * weil getPlayersAPI mit einer NPE im Thread starb; lange Listen sprengten das
 * Embed (4096 Zeichen).
 */
class MemberstatusTest {

	@Test
	void apiAusfallIstEigeneAusnahmeMitVerstaendlicherAntwort() {
		ApiUtil.PAUSE.ausfall(503); // Pause: jeder Abruf liefert sofort null, ohne Netz
		try {
			ApiNichtErreichbarException e = assertThrows(ApiNichtErreichbarException.class,
					() -> new Clan("#2PQQY0UJ9").getPlayersAPI());
			assertTrue(memberstatus.fehlertext(e).contains("API"), memberstatus.fehlertext(e));
		} finally {
			ApiUtil.PAUSE.erfolg();
		}
		assertTrue(memberstatus.fehlertext(new NullPointerException()).contains("NullPointerException"));
	}

	@Test
	void langeBeschreibungWirdGekuerzt() {
		String kurz = "## Clan\nZeile\n";
		assertSame(kurz, memberstatus.kuerzen(kurz));
		String lang = "Spieler #ABCDEFGH (Name)\n".repeat(400); // ~10000 Zeichen
		String k = memberstatus.kuerzen(lang);
		assertTrue(k.length() <= 4096, "Länge " + k.length());
		assertTrue(k.endsWith("(gekürzt, Liste zu lang)"));
	}
}
