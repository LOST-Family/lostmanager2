package lostmanager.commands.coc.util.jsonutils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/**
 * Clan-Regeln von /f2pcheck (NurClans, Bis). Geprüft wird die echte f2pcheck.json
 * aus dem Repo mit erfundenen Clan-Tags; ohne Netz und Datenbank.
 */
class F2PCheckClanRegelTest {

	private static final String CLAN = "#ABC123";
	/** 01.04.2027 00:00 in Berlin (Sommerzeit). */
	private static final Instant ERSTER_APRIL = Instant.parse("2027-03-31T22:00:00Z");
	private static final Clock LETZTER_TAG = uhr(ERSTER_APRIL.minusSeconds(1));

	private static Clock uhr(Instant i) {
		return Clock.fixed(i, ZoneOffset.UTC);
	}

	private static JSONObject datei() {
		try {
			return new JSONObject(Files.readString(Path.of("f2pcheck.json")));
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static JSONObject huettenCase(JSONObject regeln) {
		return regeln.getJSONArray("ClanConditions").getJSONObject(0).getJSONObject("Cases")
				.getJSONArray("CasesStrict").getJSONObject(0);
	}

	private static JSONObject regeln(String... clans) {
		JSONObject r = datei();
		// Eigene Regel statt der aus der Datei: Clans, Reihenfolge und Daten dort pflegt Keksi laufend.
		r.put("ClanConditions", new JSONArray("[{'Cases':{'name':'Bauhütten','CasesStrict':[{"
				+ "'name':'Hat 5 oder mehr Bauhütten','NurClans':[],'Bis':'2027-03-31',"
				+ "'IfMoreThan':{'type':'count','allowed':4,"
				+ "'elements':[{'type':'element','name':'Builders Hut','id':'1000015'}]}}]}}]"));
		huettenCase(r).put("NurClans", new JSONArray(List.of(clans)));
		return r;
	}

	private static Map<String, Integer> huetten(int anzahl) {
		return Map.of("1000015", anzahl);
	}

	private static boolean f2p(JSONObject regeln, int huetten, String clan, Clock uhr) {
		return F2PCheckAlgorithm.check(regeln, huetten(huetten), clan, uhr).isF2P();
	}

	@Test
	void giltBisEinschliesslich31Maerz() {
		assertFalse(f2p(regeln(CLAN), 5, CLAN, LETZTER_TAG));
		assertTrue(f2p(regeln(CLAN), 5, CLAN, uhr(ERSTER_APRIL)));
	}

	@Test
	void nurFuerEingetrageneClans() {
		assertFalse(f2p(regeln("#XYZ", CLAN), 5, CLAN, LETZTER_TAG));
		assertTrue(f2p(regeln("#XYZ"), 5, CLAN, LETZTER_TAG));
		assertTrue(f2p(regeln(CLAN), 5, null, LETZTER_TAG));
		assertTrue(f2p(regeln("", "#"), 5, null, LETZTER_TAG));
		assertTrue(f2p(regeln("", "#"), 5, "", LETZTER_TAG));
	}

	@Test
	void leereListeGreiftNie() {
		assertTrue(f2p(regeln(), 5, CLAN, LETZTER_TAG));
		assertTrue(f2p(regeln(), 5, null, LETZTER_TAG));
	}

	@Test
	void tagSchreibweiseIstEgal() {
		for (String s : List.of("abc123", "#abc123", " ABC123 ", "#ABC123"))
			assertFalse(f2p(regeln(s), 5, CLAN, LETZTER_TAG), s);
	}

	@Test
	void abFuenfHuetten() {
		assertTrue(f2p(regeln(CLAN), 4, CLAN, LETZTER_TAG));
		assertFalse(f2p(regeln(CLAN), 5, CLAN, LETZTER_TAG));
		assertFalse(f2p(regeln(CLAN), 6, CLAN, LETZTER_TAG));
	}

	/** So sehen echte Exporte aus: je Stufe ein Eintrag, beim Ausbau timer statt cnt; B.O.B hat eine eigene ID. */
	@Test
	void mehrereEintraegeWerdenSummiert() {
		String fuenf = "{'buildings':[{'data':1000015,'lvl':7,'cnt':3},{'data':1000015,'lvl':6,'cnt':1},"
				+ "{'data':1000015,'lvl':6,'timer':1000},{'data':1000064,'lvl':1,'cnt':1}]}";
		String vier = fuenf.replace("'cnt':3", "'cnt':2");
		assertEquals(5, gesammelt(fuenf).get("1000015"));
		assertFalse(F2PCheckAlgorithm.check(regeln(CLAN), gesammelt(fuenf), CLAN, LETZTER_TAG).isF2P());
		assertTrue(F2PCheckAlgorithm.check(regeln(CLAN), gesammelt(vier), CLAN, LETZTER_TAG).isF2P());
	}

	private static Map<String, Integer> gesammelt(String json) {
		Map<String, Integer> m = new HashMap<>();
		f2pcheck.collectDataIds(new JSONObject(json), m);
		return m;
	}

	@Test
	void unlesbareAngabenGreifenNicht() {
		for (Object bis : List.of("31.03.2027", "2027-02-30", "", 20270331, JSONObject.NULL)) {
			JSONObject r = regeln(CLAN);
			huettenCase(r).put("Bis", bis);
			assertTrue(f2p(r, 5, CLAN, LETZTER_TAG), String.valueOf(bis));
		}
		JSONObject r = regeln(CLAN);
		huettenCase(r).put("NurClans", CLAN);
		assertTrue(f2p(r, 5, CLAN, LETZTER_TAG));
	}

	@Test
	void ohneBisUnbefristet() {
		JSONObject r = regeln(CLAN);
		huettenCase(r).remove("Bis");
		assertFalse(f2p(r, 5, CLAN, uhr(ERSTER_APRIL)));
	}

	@Test
	void ausgabeNenntRegelMitZusatz() {
		assertEquals(List.of("Verstoß gegen Regelgruppe (Bauhütten): Hat 5 oder mehr Bauhütten; F2P Projekt Zusatz Regel"),
				F2PCheckAlgorithm.check(regeln("abc123"), huetten(5), CLAN, LETZTER_TAG).getReasons());
	}

	/** Alte Regeln: gleiches Ergebnis und gleicher Text, egal welcher Clan und welches Datum. */
	@Test
	void alteRegelnUnveraendert() {
		List<String> erwartet = List.of(
				"Verstoß gegen Regelgruppe (Alt): Hat mehr als 1 'Barbble Head Deco'");
		JSONObject alt = new JSONObject("{'Conditions':[{'Cases':{'name':'Alt','CasesStrict':[{"
				+ "'name':\"Hat mehr als 1 'Barbble Head Deco'\",'IfMoreThan':{'type':'count','allowed':1,"
				+ "'elements':[{'name':'Barbble Head','id':'18000209'}]}}]}}]}");
		for (Clock uhr : List.of(LETZTER_TAG, uhr(ERSTER_APRIL)))
			for (String clan : new String[] { null, CLAN }) {
				assertEquals(erwartet,
						F2PCheckAlgorithm.check(alt, Map.of("18000209", 2), clan, uhr).getReasons());
				assertTrue(F2PCheckAlgorithm.check(alt, Map.of("18000209", 1), clan, uhr).isF2P());
			}
	}

	/** Die echte Datei: jede Clan-Regel hat eine Clan-Liste und, falls befristet, ein gültiges Datum. */
	@Test
	void clanRegelnDerDateiSindLesbar() {
		for (Object g : datei().getJSONArray("ClanConditions"))
			for (Object c : ((JSONObject) g).getJSONObject("Cases").getJSONArray("CasesStrict")) {
				JSONObject regel = (JSONObject) c;
				assertTrue(regel.get("NurClans") instanceof JSONArray, regel.toString());
				if (regel.has("Bis"))
					java.time.LocalDate.parse(regel.getString("Bis"));
			}
	}

	/** Ein älteres Jar kennt NurClans nicht: In "Conditions" gälte die Regel dort für alle. */
	@Test
	void clanRegelnStehenNichtInConditions() {
		assertFalse(datei().get("Conditions").toString().contains("NurClans"));
	}

	/** Gruppenfeld "Ergebnis" ersetzt „NICHT F2P“ – aber nur, wenn sonst nichts anschlägt. */
	@Test
	void eigenesErgebnisNurWennAlleVerstoesseEsTragen() {
		String text = "nutzt einen zu alten Account für diesen Clan";
		String gruppe = "{%s'Cases':{'name':'G%s','CasesStrict':[{'name':'F%s','IfMoreThan':{'type':'count',"
				+ "'allowed':0,'elements':[{'type':'element','name':'E','id':'%s'}]}}]}}";
		String mit = "'Ergebnis':'" + text + "',";
		JSONObject r = new JSONObject("{'Conditions':[" + String.format(gruppe, mit, 1, 1, "91")
				+ "," + String.format(gruppe, mit, 2, 2, "92") + "," + String.format(gruppe, "", 3, 3, "93") + "]}");
		assertEquals(text, F2PCheckAlgorithm.check(r, Map.of("91", 1), null, LETZTER_TAG).getErgebnis());
		assertEquals(text, F2PCheckAlgorithm.check(r, Map.of("91", 1, "92", 1), null, LETZTER_TAG).getErgebnis());
		var beides = F2PCheckAlgorithm.check(r, Map.of("91", 1, "93", 1), null, LETZTER_TAG);
		assertFalse(beides.isF2P());
		assertEquals(null, beides.getErgebnis());
		assertEquals(null, F2PCheckAlgorithm.check(r, Map.of("93", 1), null, LETZTER_TAG).getErgebnis());
		assertEquals(null, F2PCheckAlgorithm.check(r, Map.of(), null, LETZTER_TAG).getErgebnis());
	}
}
