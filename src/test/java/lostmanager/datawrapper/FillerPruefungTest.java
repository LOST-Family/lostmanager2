package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Backlog 16.11.2026, Frage 3: scheitert die Profilabfrage eines Spielers beim
 * Kriegsstart, fehlte er in cw_fillers und bekäme als Filler am Kriegsende den
 * Kickpunkt. Am 18.11.2026 traf das nach einer API-Wartung zwölf Spieler.
 */
class FillerPruefungTest {

	private static final long[] PAUSEN = { 20_000L, 60_000L };

	/** Wirft für jeden Tag so oft, wie in {@code fehlschlaege} steht, danach die Antwort. */
	private static ListeningEvent.KriegsVorliebe vorliebe(Map<String, Boolean> antwort, Map<String, Integer> fehlschlaege,
			List<String> abfragen) {
		return tag -> {
			abfragen.add(tag);
			int rest = fehlschlaege.getOrDefault(tag, 0);
			if (rest > 0) {
				fehlschlaege.put(tag, rest - 1);
				throw new NullPointerException("kein JSON (503)");
			}
			return antwort.get(tag);
		};
	}

	@Test
	void ohneFehlerKeinWartenUndReihenfolgeDerAufstellung() {
		Map<String, Boolean> antwort = new HashMap<>(Map.of("#A", false, "#B", true, "#C", true, "#V", false));
		antwort.put("#V", null); // versteckter Vize
		List<Long> gewartet = new ArrayList<>();
		ListeningEvent.FillerPruefung p = ListeningEvent.fillerPruefen(List.of("#C", "#A", "#V", "#B"),
				vorliebe(antwort, new HashMap<>(), new ArrayList<>()), PAUSEN, gewartet::add);
		assertEquals(List.of("#C", "#B"), p.filler);
		assertTrue(p.unpruefbar.isEmpty());
		assertTrue(gewartet.isEmpty(), "kein Warten, wenn alles klappte");
	}

	@Test
	void gescheiterteAbfrageWirdWiederholt() {
		Map<String, Boolean> antwort = Map.of("#A", false, "#B", true, "#C", false);
		Map<String, Integer> fehler = new HashMap<>(Map.of("#B", 1, "#C", 2));
		List<String> abfragen = new ArrayList<>();
		List<Long> gewartet = new ArrayList<>();
		ListeningEvent.FillerPruefung p = ListeningEvent.fillerPruefen(List.of("#A", "#B", "#C"),
				vorliebe(antwort, fehler, abfragen), PAUSEN, gewartet::add);
		assertEquals(List.of("#B"), p.filler, "#B im zweiten Durchgang als Filler erkannt");
		assertTrue(p.unpruefbar.isEmpty(), "#C im dritten Durchgang gelesen");
		assertEquals(List.of(20_000L, 60_000L), gewartet);
		assertEquals(List.of("#A", "#B", "#C", "#B", "#C", "#C"), abfragen, "nur die offenen werden neu gefragt");
	}

	@Test
	void dauerhaftUnlesbarZaehltAlsNichtPruefbar() {
		Map<String, Integer> fehler = new HashMap<>(Map.of("#X", 99));
		ListeningEvent.FillerPruefung p = ListeningEvent.fillerPruefen(List.of("#A", "#X"),
				vorliebe(Map.of("#A", true), fehler, new ArrayList<>()), PAUSEN, ms -> {
				});
		assertEquals(List.of("#A"), p.filler);
		assertEquals(List.of("#X"), p.unpruefbar);
	}

	@Test
	void unterbrochenesWartenBeendetOhneVerlust() {
		Map<String, Integer> fehler = new HashMap<>(Map.of("#X", 99));
		ListeningEvent.FillerPruefung p = ListeningEvent.fillerPruefen(List.of("#X"),
				vorliebe(Map.of(), fehler, new ArrayList<>()), PAUSEN, ms -> {
					throw new InterruptedException();
				});
		assertEquals(List.of("#X"), p.unpruefbar, "bleibt als nicht prüfbar stehen");
		assertTrue(Thread.interrupted(), "Unterbrechung weitergereicht");
	}

	@Test
	void meldungWieBisherUndMitNichtPruefbaren() {
		Map<String, String> namen = new LinkedHashMap<>();
		namen.put("#A", "Anna");
		namen.put("#B", "Bob");
		namen.put("#X", null);
		ListeningEvent.FillerPruefung leer = new ListeningEvent.FillerPruefung();
		assertEquals("## Filler in LOST 3\n\nKeine Filler gefunden.", ListeningEvent.fillerMeldung("LOST 3", leer, namen));

		ListeningEvent.FillerPruefung p = new ListeningEvent.FillerPruefung();
		p.filler.add("#A");
		p.filler.add("#B");
		assertEquals("## Filler in LOST 3\n\n- Anna (#A)\n- Bob (#B)", ListeningEvent.fillerMeldung("LOST 3", p, namen),
				"Format wie vor dem Umbau (Name (Tag) je Zeile)");

		p.unpruefbar.add("#X");
		String m = ListeningEvent.fillerMeldung("LOST 3", p, namen);
		assertTrue(m.contains("Nicht prüfbar"), m);
		assertTrue(m.endsWith("- #X"), "ohne Namen der Tag: " + m);
	}
}
