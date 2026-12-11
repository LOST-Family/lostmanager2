package lostmanager.commands.coc.util.clanutils;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.Player;

/**
 * /cwdonator in der CWL: Aufstellung des eigenen Clans am aktuellen Kriegstag,
 * Kartenplätze lückenlos 1..N (die API liefert in der CWL Lücken).
 */
class CwdonatorCwlTest {

	static final String WIR = "#LOST";

	static JSONObject seite(String tag, int... plaetze) {
		JSONArray m = new JSONArray();
		for (int p : plaetze) {
			m.put(new JSONObject().put("tag", tag + "-" + p).put("name", "N" + p).put("mapPosition", p));
		}
		return new JSONObject().put("tag", tag).put("members", m);
	}

	static JSONObject krieg(String state, JSONObject clan, JSONObject gegner) {
		return new JSONObject().put("state", state).put("clan", clan).put("opponent", gegner);
	}

	static JSONObject liga(String state, List<List<String>> runden) {
		JSONArray r = new JSONArray();
		for (List<String> tags : runden) {
			r.put(new JSONObject().put("warTags", new JSONArray(tags)));
		}
		return new JSONObject().put("state", state).put("rounds", r);
	}

	static List<Integer> plaetze(ArrayList<Player> l) {
		List<Integer> p = new ArrayList<>();
		for (Player x : l)
			p.add(x.getWarMapPosition());
		return p;
	}

	@Test
	void vorbereitungstagGehtVorLaufendemKrieg() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("warEnded", seite("#X"), seite(WIR, 1, 2, 3)));
		kriege.put("#A2", krieg("inWar", seite(WIR, 1, 2, 3), seite("#Y")));
		kriege.put("#A3", krieg("preparation", seite("#Z"), seite(WIR, 18, 1, 4, 2, 9)));
		kriege.put("#B3", krieg("preparation", seite("#Q", 1), seite("#R", 1)));
		JSONObject l = liga("inWar", List.of(List.of("#A1"), List.of("#A2"), List.of("#B3", "#A3"),
				List.of("#0", "#0")));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung(WIR, l, kriege::get);
		assertNotNull(a);
		assertEquals(5, a.size());
		assertEquals(List.of(1, 2, 3, 4, 5), plaetze(a));
		// Reihenfolge nach der echten mapPosition: 1, 2, 4, 9, 18
		assertEquals(WIR + "-1", a.get(0).getTag());
		assertEquals(WIR + "-4", a.get(2).getTag());
		assertEquals(WIR + "-18", a.get(4).getTag());
	}

	@Test
	void letzterTagNimmtDenLaufendenKrieg() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A6", krieg("warEnded", seite(WIR, 1, 2), seite("#X")));
		kriege.put("#A7", krieg("inWar", seite("#X"), seite(WIR, 3, 7)));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung("lost", liga("inWar",
				List.of(List.of("#A6"), List.of("#A7"))), kriege::get);
		assertEquals(List.of(1, 2), plaetze(a));
	}

	@Test
	void nachDemLetztenKriegNichtsMehr() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A7", krieg("warEnded", seite(WIR, 1, 2), seite("#X")));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, liga("inWar", List.of(List.of("#A7"))), kriege::get));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, liga("ended", List.of(List.of("#A7"))), kriege::get));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, new JSONObject().put("state", "notInWar"), kriege::get));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, null, kriege::get));
	}

	@Test
	void fehlenderKriegWirdUebersprungen() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("inWar", seite(WIR, 1, 2, 3), seite("#X")));
		// #A2 liefert die API gerade nicht (null) -> zurück zur Runde davor
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung(WIR, liga("inWar",
				List.of(List.of("#A1"), List.of("#A2"))), kriege::get);
		assertEquals(3, a.size());
	}

	/** Das automatische cwlday-Event: nur der Vorbereitungstag, am letzten Tag nichts. */
	@Test
	void eventNimmtNurDenVorbereitungstag() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A2", krieg("inWar", seite(WIR, 1, 2, 3), seite("#Y")));
		kriege.put("#A3", krieg("preparation", seite("#Z"), seite(WIR, 5, 1, 2)));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung(WIR, liga("inWar",
				List.of(List.of("#A2"), List.of("#A3"))), kriege::get, true);
		assertEquals(List.of(1, 2, 3), plaetze(a));
		assertEquals(WIR + "-5", a.get(2).getTag());

		Map<String, JSONObject> letzter = new HashMap<>();
		letzter.put("#A6", krieg("warEnded", seite(WIR, 1, 2), seite("#X")));
		letzter.put("#A7", krieg("inWar", seite("#X"), seite(WIR, 3, 7)));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, liga("inWar",
				List.of(List.of("#A6"), List.of("#A7"))), letzter::get, true));
	}
	/**
	 * Event genau zum Tagesende (Dauer 0): Die API zeigt oft noch den alten Stand,
	 * der Krieg, der gerade beginnt, steht noch als "preparation" da. Für den ist
	 * Spenden zu spät – dann null, das Event fragt später nochmal.
	 */
	@Test
	void eventNimmtKeinenKriegDerGleichBeginnt() {
		long jetzt = java.time.Instant.parse("2026-12-07T12:00:00Z").toEpochMilli();
		long frueh = jetzt + 5 * 60 * 1000;
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A2", krieg("inWar", seite(WIR, 1, 2, 3), seite("#Y")));
		kriege.put("#A3", krieg("preparation", seite("#Z"), seite(WIR, 5, 1, 2)).put("startTime",
				"20261207T120030.000Z"));
		JSONObject l = liga("inWar", List.of(List.of("#A2"), List.of("#A3"), List.of("#0")));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, l, kriege::get, true, frueh));

		// Nach dem Umschalten: #A3 läuft, #A4 ist neu in Vorbereitung und beginnt morgen
		kriege.put("#A3", krieg("inWar", seite("#Z"), seite(WIR, 5, 1, 2)));
		kriege.put("#A4", krieg("preparation", seite(WIR, 7, 3), seite("#V")).put("startTime",
				"20261208T120000.000Z"));
		l = liga("inWar", List.of(List.of("#A2"), List.of("#A3"), List.of("#A4")));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung(WIR, l, kriege::get, true, frueh);
		assertEquals(List.of(1, 2), plaetze(a));
		assertEquals(WIR + "-7", a.get(1).getTag());

		// Ohne Frist (Slash-Befehl, frühe Events) bleibt alles wie bisher
		kriege.put("#A3", krieg("preparation", seite("#Z"), seite(WIR, 5, 1, 2)).put("startTime",
				"20261207T120030.000Z"));
		l = liga("inWar", List.of(List.of("#A2"), List.of("#A3"), List.of("#0")));
		assertEquals(3, cwdonator.cwlTagesaufstellung(WIR, l, kriege::get, true).size());
		// Fehlt startTime, wird nicht geraten
		kriege.put("#A3", krieg("preparation", seite("#Z"), seite(WIR, 5, 1, 2)));
		assertEquals(3, cwdonator.cwlTagesaufstellung(WIR, l, kriege::get, true, frueh).size());
	}

	@Test
	void kriegsbeginnLiestApiFormat() {
		assertEquals(java.time.Instant.parse("2026-12-08T12:00:00Z").toEpochMilli(),
				cwdonator.kriegsbeginn(new JSONObject().put("startTime", "20261208T120000.000Z")));
		assertNull(cwdonator.kriegsbeginn(new JSONObject()));
		assertNull(cwdonator.kriegsbeginn(new JSONObject().put("startTime", "morgen")));
	}

	@Test
	void tagVergleichOhneRauteUndGrossKlein() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("preparation", seite("#lost", 2, 1), seite("#X")));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung("LOST", liga("inWar", List.of(List.of("#A1"))),
				kriege::get);
		assertNotNull(a);
		assertEquals(List.of(1, 2), plaetze(a));
		assertEquals("#lost-1", a.get(0).getTag());
	}

	@Test
	void ohneMitgliederlisteNichts() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("preparation", new JSONObject().put("tag", WIR), seite("#X")));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, liga("inWar", List.of(List.of("#A1"))), kriege::get));
	}

	@Test
	void mitgliedOhneKartenplatzKommtAnsEnde() {
		JSONArray m = new JSONArray();
		m.put(new JSONObject().put("tag", "#OHNE").put("name", "Ohne"));
		m.put(new JSONObject().put("tag", "#ZWEI").put("name", "Zwei").put("mapPosition", 2));
		m.put(new JSONObject().put("tag", "#EINS").put("name", "Eins").put("mapPosition", 1));
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("preparation", new JSONObject().put("tag", WIR).put("members", m), seite("#X")));
		ArrayList<Player> a = cwdonator.cwlTagesaufstellung(WIR, liga("inWar", List.of(List.of("#A1"))), kriege::get);
		assertEquals(List.of("#EINS", "#ZWEI", "#OHNE"), List.of(a.get(0).getTag(), a.get(1).getTag(), a.get(2).getTag()));
		assertEquals(List.of(1, 2, 3), plaetze(a));
	}

	@Test
	void rundeOhneKriegsliste() {
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("preparation", seite(WIR, 1), seite("#X")));
		JSONObject l = liga("inWar", List.of(List.of("#A1")));
		l.getJSONArray("rounds").put(new JSONObject()); // nächste Runde noch ohne warTags
		assertEquals(1, cwdonator.cwlTagesaufstellung(WIR, l, kriege::get).size());
		assertNull(cwdonator.cwlTagesaufstellung(WIR, new JSONObject().put("state", "inWar"), kriege::get),
				"ohne rounds nichts");
		assertNull(cwdonator.cwlTagesaufstellung(WIR, new JSONObject().put("state", "groupNotFound")
				.put("rounds", new JSONArray()), kriege::get));
	}

	@Test
	void spaetesteRundeEntscheidetAuchWennFruehereVorbereitetWirkt() {
		// Die späteste Runde mit eigenem Krieg ist beendet: nichts mehr einzuteilen, auch
		// wenn eine frühere (veraltete) Antwort noch „preparation“ zeigt.
		Map<String, JSONObject> kriege = new HashMap<>();
		kriege.put("#A1", krieg("preparation", seite(WIR, 1), seite("#X")));
		kriege.put("#A2", krieg("warEnded", seite(WIR, 1), seite("#Y")));
		assertNull(cwdonator.cwlTagesaufstellung(WIR, liga("inWar", List.of(List.of("#A1"), List.of("#A2"))),
				kriege::get));
	}
}
