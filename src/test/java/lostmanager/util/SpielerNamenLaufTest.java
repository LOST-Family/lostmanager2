package lostmanager.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/** Eine Wartung der CoC-API darf den Namenslauf nicht mehr je Spieler eine Zeile kosten. */
class SpielerNamenLaufTest {

	private final List<String> log = new ArrayList<>();
	private final List<String> besucht = new ArrayList<>();
	private final AtomicBoolean pause = new AtomicBoolean(false);

	private static List<String> tags(int n) {
		List<String> l = new ArrayList<>();
		for (int i = 0; i < n; i++)
			l.add("#T" + i);
		return l;
	}

	@Test
	void ohnePauseAlleUndKeineZeile() {
		int n = SpielerNamenLauf.lauf(tags(5), pause::get, besucht::add, log::add);
		assertEquals(5, n);
		assertEquals(5, besucht.size());
		assertTrue(log.isEmpty());
	}

	@Test
	void wartungMittenImLaufEineZeileStattTausend() {
		// Wie am 11.12.: ab dem dritten Spieler antwortet die API nicht mehr, die Pause greift.
		int n = SpielerNamenLauf.lauf(tags(1900), pause::get, tag -> {
			besucht.add(tag);
			if (besucht.size() >= 3) {
				pause.set(true);
				throw new NullPointerException();
			}
		}, log::add);
		assertEquals(2, n);
		assertEquals(3, besucht.size(), "nach Beginn der Pause wird kein weiterer Spieler gefragt");
		assertEquals(List.of(SpielerNamenLauf.abbruchZeile(2, 1900)), log);
	}

	@Test
	void pauseSchonVorDemLaufNiemandWirdGefragt() {
		pause.set(true);
		int n = SpielerNamenLauf.lauf(tags(10), pause::get, besucht::add, log::add);
		assertEquals(0, n);
		assertTrue(besucht.isEmpty());
		assertEquals(1, log.size());
	}

	@Test
	void pauseBeimLetztenSpielerTrotzdemGenauEineZeile() {
		SpielerNamenLauf.lauf(tags(3), pause::get, tag -> {
			if (tag.equals("#T2")) {
				pause.set(true);
				throw new NullPointerException();
			}
		}, log::add);
		assertEquals(List.of(SpielerNamenLauf.abbruchZeile(2, 3)), log);
	}

	@Test
	void einzelfehlerOhnePauseWeiterJeTagGemeldet() {
		// Gelöschtes Konto (404) außerhalb einer Wartung: Zeile bleibt, der Lauf geht weiter.
		int n = SpielerNamenLauf.lauf(tags(4), pause::get, tag -> {
			if (tag.equals("#T1"))
				throw new NullPointerException();
		}, log::add);
		assertEquals(3, n);
		assertEquals(List.of("Fehler beim Namenupdate von Tag #T1; Exception: null"), log);
	}

	@Test
	void alteAusnahmeStringLengthBleibtStumm() {
		int n = SpielerNamenLauf.lauf(tags(2), pause::get, tag -> {
			throw new IllegalStateException("Cannot invoke \"String.length()\" because …");
		}, log::add);
		assertEquals(0, n);
		assertTrue(log.isEmpty());
	}

	@Test
	void pauseEndetNichtMittendrinNeuAnfangen() {
		// Geht die Pause während des Laufs wieder auf, ist der Lauf schon beendet – bewusst:
		// der Abbruch gilt für diesen Durchgang, kein halber Lauf mit Lücke.
		pause.set(true);
		SpielerNamenLauf.lauf(tags(3), () -> pause.getAndSet(false), besucht::add, log::add);
		assertTrue(besucht.isEmpty());
		assertEquals(1, log.size());
	}
}
