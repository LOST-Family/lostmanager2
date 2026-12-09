package lostmanager.commands.coc.util.playerutils;

import static org.junit.jupiter.api.Assertions.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: /missinghits zeigte die Clan Games nie an (Ende lag im Vormonat). */
class MissinghitsClanGamesTest {

	private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	private static final ZonedDateTime START = ZonedDateTime.of(2026, 12, 22, 7, 0, 0, 0, BERLIN);

	@Test
	void fensterIstWaehrendDerClanGamesOffen() {
		assertEquals(ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, BERLIN), missinghits.clanGamesEnde(START));
		assertTrue(missinghits.clanGamesLaeuft(START, ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, BERLIN)));
		assertTrue(missinghits.clanGamesLaeuft(START, ZonedDateTime.of(2026, 12, 28, 11, 59, 0, 0, BERLIN)));
	}

	@Test
	void ausserhalbGeschlossen() {
		assertFalse(missinghits.clanGamesLaeuft(START, ZonedDateTime.of(2026, 12, 28, 12, 1, 0, 0, BERLIN)));
		// 05.01.: getPrevious22thAt7am liefert den 22.12. – längst vorbei.
		assertFalse(missinghits.clanGamesLaeuft(START, ZonedDateTime.of(2027, 1, 5, 10, 0, 0, 0, BERLIN)));
	}

	@Test
	void apiAusfallIstKeineEntwarnung() {
		var e = missinghits.antwort(false, "", true);
		assertFalse(e.getDescription().contains("keine fehlenden Angriffe"));
		assertTrue(missinghits.antwort(false, "", false).getDescription().contains("keine fehlenden Angriffe"));
		assertTrue(missinghits.antwort(true, "### A\n", true).getDescription().contains("unvollständig"));
	}

	@Test
	void langeListeBleibtUnterDerEmbedGrenze() {
		var bloecke = new java.util.ArrayList<String>();
		for (int i = 0; i < 40; i++) {
			bloecke.add("### Account " + i + " (LOST " + i + ")\n• **CW:** 1/2 Angriffe (5h 3m verbleibend)\n"
					+ "• **CWL:** 0/1 Angriffe (2h verbleibend)\n• **Raid:** Noch nicht angegriffen (1d 2h verbleibend)\n");
		}
		StringBuilder bericht = new StringBuilder();
		lostmanager.util.LangeListe.anhaengen(bericht, bloecke, lostmanager.util.LangeListe.BESCHREIBUNG_WEICH);
		assertTrue(String.join("", bloecke).length() > 4096, "Probe ist wirklich zu lang");
		assertDoesNotThrow(() -> missinghits.antwort(true, bericht.toString(), true));
	}
}
