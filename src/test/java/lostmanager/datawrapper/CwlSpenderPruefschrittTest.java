package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CWL-Spender-Event: In den Kanal nur, wenn wirklich ausgelost wird. „Kein Krieg in
 * Vorbereitung“ (letzter CWL-Tag) steht nach der Nachfrist nur im Journal
 * (Jonas, 09.12.2026: die Kanalmeldung war „ziemlich unnötig“).
 */
class CwlSpenderPruefschrittTest {

	static final String TAG = "#2J8LYGUP0";

	final List<ArrayList<Player>> ausgelost = new ArrayList<>();
	final List<String> journal = new ArrayList<>();

	boolean schritt(ArrayList<Player> aufstellung, long jetzt, long frist) {
		return ListeningEvent.cwlSpenderPruefschritt(TAG, () -> aufstellung, ausgelost::add, jetzt, frist,
				journal::add);
	}

	@Test
	void mitAufstellungWirdAusgelost() {
		ArrayList<Player> liste = new ArrayList<>();
		assertTrue(schritt(liste, 1_000, 2_000));
		assertEquals(1, ausgelost.size());
		assertSame(liste, ausgelost.get(0));
		assertTrue(journal.isEmpty());
	}

	@Test
	void auchNachDerFristWirdNochAusgelostWennDerKriegDaIst() {
		assertTrue(schritt(new ArrayList<>(), 3_000, 2_000));
		assertEquals(1, ausgelost.size());
	}

	@Test
	void vorDerFristOhneKriegWeiterNachfragenUndSchweigen() {
		assertFalse(schritt(null, 1_000, 2_000));
		assertTrue(ausgelost.isEmpty());
		assertTrue(journal.isEmpty());
	}

	@Test
	void nachDerFristOhneKriegNurJournalNichtsAusgelost() {
		assertTrue(schritt(null, 2_000, 2_000));
		assertTrue(ausgelost.isEmpty());
		assertEquals(List.of("CWL-Spender " + TAG + ": " + ListeningEvent.CWL_SPENDER_KEIN_KRIEG), journal);
	}

	@Test
	void fehlerBeimAbrufWerdenNichtVerschluckt() {
		// Der Aufrufer (cwlNachpruefen) schreibt sie nach System.err; der Schritt
		// darf sie nicht still abfangen.
		RuntimeException e = assertThrows(RuntimeException.class, () -> ListeningEvent.cwlSpenderPruefschritt(TAG,
				() -> { throw new RuntimeException("API weg"); }, ausgelost::add, 0, 1, journal::add));
		assertEquals("API weg", e.getMessage());
		assertTrue(ausgelost.isEmpty());
		assertTrue(journal.isEmpty());
	}

	@Test
	void kanalTextIstWeg() {
		// Die alte Kanalmeldung darf nicht wieder auftauchen.
		assertFalse(ListeningEvent.CWL_SPENDER_KEIN_KRIEG.startsWith("CWL-Spender: Kein Krieg"));
	}
}
