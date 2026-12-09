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
		long t0 = 1_000_000_000L;
		assertTrue(Bot.startzustandMerken(tag, "notInWar", t0), "erster Start trägt ein");
		Bot.cwZustandGesehen(tag, t0 + 100 * 60_000L); // der Poll bestätigt ihn laufend
		// Neuaufbau, inzwischen hat der Krieg begonnen:
		assertFalse(Bot.startzustandMerken(tag, "preparation", t0 + 101 * 60_000L));
		assertEquals("notInWar", Bot.cwZustand(tag));
		assertTrue(lostmanager.util.KriegsstartErkennung.istKriegsstart(Bot.cwZustand(tag), "preparation", null, 0L),
				"der nächste Poll erkennt den Start");
	}

	/**
	 * Zweitprüfung 09.12.2026: Clans OHNE Start-Auslöser frischt der Poll nie auf.
	 * Ihr Zustand vom Bot-Start darf beim Neuaufbau (etwa weil gerade ein
	 * Start-Auslöser angelegt wurde) nicht stehen bleiben – sonst feuert der neue
	 * Auslöser für einen Krieg, der seit Stunden läuft.
	 */
	@Test
	void veralteterZustandWirdErsetzt() {
		String tag = "#TESTSTART2";
		long t0 = 2_000_000_000L;
		assertTrue(Bot.startzustandMerken(tag, "notInWar", t0));
		// Stunden später, nie gepollt (kein Start-Auslöser), Krieg läuft längst:
		long spaeter = t0 + 5 * 60 * 60_000L;
		assertTrue(Bot.startzustandMerken(tag, "inWar", spaeter), "veraltet: durch den aktuellen ersetzt");
		assertEquals("inWar", Bot.cwZustand(tag));
		assertFalse(lostmanager.util.KriegsstartErkennung.istKriegsstart(Bot.cwZustand(tag), "inWar", null, 0L),
				"kein falscher Kriegsstart");
	}

	@Test
	void ohneBestaetigungGiltDerAufbauSelbstAlsStand() {
		String tag = "#TESTSTART3";
		long t0 = 3_000_000_000L;
		assertTrue(Bot.startzustandMerken(tag, "notInWar", t0));
		// zweiter Aufbau kurz danach (noch vor dem ersten Poll), Krieg hat begonnen:
		assertFalse(Bot.startzustandMerken(tag, "preparation", t0 + 60_000L));
		assertEquals("notInWar", Bot.cwZustand(tag));
		// genau an der Grenze noch frisch, danach veraltet
		assertFalse(Bot.startzustandMerken(tag, "preparation", t0 + Bot.CW_ZUSTAND_FRISCH_MS));
		assertTrue(Bot.startzustandMerken(tag, "preparation", t0 + Bot.CW_ZUSTAND_FRISCH_MS + 1));
	}
}
