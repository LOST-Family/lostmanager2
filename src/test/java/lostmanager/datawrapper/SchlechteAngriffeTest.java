package lostmanager.datawrapper;

import static lostmanager.datawrapper.KriegsFlussTest.*;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.ListeningEvent.ACTIONTYPE;
import lostmanager.dbutil.DBUtil;

/**
 * Schlechte Angriffe (starfails / starfails_kickpoint) in CW und CWL und die
 * Raid-Distrikt-Analyse (raidfails): wer steht in der Meldung, wer bekommt wie viele
 * Kickpunkte. Unterbau (API-Attrappe, Wegwerf-DB, Discord-Attrappe) aus
 * {@link KriegsFlussTest}; aufgerufen werden die privaten Nachprüfungen über Reflexion.
 */
class SchlechteAngriffeTest {

	static final String KRIEG_ENDE = KriegsFlussTest.ENDE;

	@BeforeAll
	static void start() throws Exception {
		KriegsFlussTest.start();
	}

	@AfterAll
	static void ende() throws Exception {
		KriegsFlussTest.ende();
	}

	@BeforeEach
	void aufbau() {
		new KriegsFlussTest().aufbau();
		API.put("/clans/#KTCLAN1", new JSONObject().put("tag", CLAN).put("name", "Kriegsclan").toString());
	}

	@AfterEach
	void abbau() {
		new KriegsFlussTest().abbau();
	}

	// ------------------------------------------------------------------ Hilfen

	/** Mitglied mit Angriffen; je Angriff die Sterne. */
	static JSONObject angreifer(String tag, int... sterne) {
		JSONObject m = new JSONObject().put("tag", tag).put("name", "Name" + tag.substring(1));
		JSONArray a = new JSONArray();
		for (int i = 0; i < sterne.length; i++) {
			a.put(new JSONObject().put("stars", sterne[i]).put("order", 10 + i).put("destructionPercentage", 40 + i));
		}
		if (sterne.length > 0) {
			m.put("attacks", a);
		}
		return m;
	}

	static JSONObject cwKrieg(String state, String ende, JSONObject... mitglieder) {
		JSONObject k = krieg(state, 20, 10, 2, mitglieder);
		k.put("endTime", ende);
		return k;
	}

	/** Event schlechte Angriffe: Grund (oder null), Ziel-Sterne, Modus, Einstellungen. */
	static ListeningEvent sternEvent(long id, ACTIONTYPE art, String grund, int sterne, Integer modus,
			ActionValue... einstellungen) {
		ArrayList<ActionValue> werte = new ArrayList<>();
		if (grund != null) {
			werte.add(new ActionValue(new KickpointReason(grund, CLAN)));
		}
		werte.add(new ActionValue((long) sterne));
		if (modus != null) {
			werte.add(new ActionValue((long) modus));
		}
		werte.addAll(List.of(einstellungen));
		return new ListeningEvent(id).setClanTag(CLAN).setActionType(art).setDurationUntilEnd(0L)
				.setChannelID(KANAL).setActionValues(werte);
	}

	static void cwNachpruefen(ListeningEvent e, String erwartetesEnde) throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("handleCWBadAttacksDelayedVerification", String.class,
				long.class, String.class, ListeningEvent.class, String.class, String.class);
		m.setAccessible(true);
		try {
			m.invoke(e, CLAN, 123L, KANAL, e, "ORIGINAL", erwartetesEnde);
		} catch (InvocationTargetException x) {
			throw new AssertionError("Nachprüfung warf (im Betrieb: keine Meldung, keine Kickpunkte)", x.getCause());
		}
	}

	static List<String> kpMitAnzahl() {
		return DBUtil.getArrayListFromSQL("SELECT player_tag || ':' || amount FROM kickpoints WHERE player_tag LIKE '#KT%' "
				+ "ORDER BY player_tag, id", String.class);
	}

	private void grund(String name, int anzahl) {
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES (?, ?, ?)", name, CLAN, anzahl);
	}

	// ------------------------------------------------------------------ CW

	@Test
	void cwModusEinsEinKickpunktJeSpieler() throws Exception {
		grund("Fehlangriff", 2);
		spieler("#KTA", CLAN, "member"); // zwei 0-Sterne-Angriffe
		spieler("#KTB", CLAN, "member"); // 0 und 2 Sterne
		spieler("#KTC", CLAN, "member"); // nur gute
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0, 0),
				angreifer("#KTB", 0, 2), angreifer("#KTC", 3, 3)).toString());
		cwNachpruefen(sternEvent(-9201, ACTIONTYPE.STARFAILS_KICKPOINT, "Fehlangriff", 0, 1), KRIEG_ENDE);
		assertEquals(List.of("#KTA:2", "#KTB:2"), kpMitAnzahl(), "Anzahl aus dem Grund, einmal je Spieler");
		String meldung = letzteBearbeitung();
		assertTrue(meldung.contains("Daten nach 5min überprüft"), meldung);
		assertTrue(meldung.contains("NameKTA (#KTA) – Angriff 10: 0 ★ (40%)"), meldung);
		assertTrue(meldung.contains("NameKTA (#KTA) – Angriff 11: 0 ★ (41%)"), meldung);
		assertFalse(meldung.contains("#KTC"), meldung);
	}

	@Test
	void cwModusZweiJederSchlechteAngriff() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar",
				cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 1, 1), angreifer("#KTB", 1, 3)).toString());
		cwNachpruefen(sternEvent(-9202, ACTIONTYPE.STARFAILS_KICKPOINT, null, 1, 2), KRIEG_ENDE);
		assertEquals(List.of("#KTA:1", "#KTA:1", "#KTB:1"), kpMitAnzahl(), "ohne Grund: je 1");
	}

	@Test
	void cwModusDreiNurWennAlleAngriffeSchlechtWaren() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		spieler("#KTD", CLAN, "member"); // nur ein Angriff gemacht, der war schlecht
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0, 0),
				angreifer("#KTB", 0, 2), angreifer("#KTD", 0)).toString());
		cwNachpruefen(sternEvent(-9203, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 3), KRIEG_ENDE);
		assertEquals(List.of("#KTA:1", "#KTA:1", "#KTD:1"), kpMitAnzahl());
		assertFalse(letzteBearbeitung().contains("#KTB"), "nicht alle schlecht: auch nicht gemeldet");
	}

	@Test
	void cwFreieFehlversucheZaehlenDieFruehestenAngriffe() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar",
				cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0, 0), angreifer("#KTB", 0, 3)).toString());
		cwNachpruefen(sternEvent(-9204, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 2,
				new ActionValue(ListeningEvent.SETTING_STARFAILS_FREE_HITS, 1L)), KRIEG_ENDE);
		assertEquals(List.of("#KTA:1"), kpMitAnzahl());
		String meldung = letzteBearbeitung();
		assertTrue(meldung.contains("Freie Fehlversuche pro Spieler in diesem Krieg: 1"), meldung);
		assertTrue(meldung.contains("Angriff 10: 0 ★ (40%) – *frei*"), meldung);
		assertFalse(meldung.contains("Angriff 11: 0 ★ (41%) – *frei*"), meldung);
	}

	@Test
	void cwAbgemeldeteUndVersteckteVizesStehenNichtInDerMeldung() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTC", CLAN, "member");
		spieler("#KTD", CLAN, "hiddencoleader");
		abmeldung("#KTC", -24, 24, false);
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0),
				angreifer("#KTC", 0), angreifer("#KTD", 0)).toString());
		cwNachpruefen(sternEvent(-9205, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of("#KTA:1"), kpMitAnzahl());
		String meldung = letzteBearbeitung();
		assertFalse(meldung.contains("#KTC") || meldung.contains("#KTD"), meldung);
	}

	@Test
	void cwNurInfoVergibtNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0)).toString());
		cwNachpruefen(sternEvent(-9206, ACTIONTYPE.STARFAILS, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of(), kpMitAnzahl());
		assertTrue(letzteBearbeitung().contains("#KTA"));
	}

	@Test
	void cwAndererKriegOderNochLaufendVergibtNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		// Neuer Krieg schon beendet, aber mit anderem Ende
		API.put("/clans/#KTCLAN1/currentwar",
				cwKrieg("warEnded", "20261115T080000.000Z", angreifer("#KTA", 0)).toString());
		cwNachpruefen(sternEvent(-9207, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of(), kpMitAnzahl());
		assertTrue(letzteBearbeitung().contains("nicht zuverlässig"));
		// Krieg läuft noch (inWar)
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("inWar", KRIEG_ENDE, angreifer("#KTA", 0)).toString());
		cwNachpruefen(sternEvent(-9208, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of(), kpMitAnzahl());
		// API weg
		API.remove("/clans/#KTCLAN1/currentwar");
		cwNachpruefen(sternEvent(-9209, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of(), kpMitAnzahl());
		assertTrue(letzteBearbeitung().contains("API nicht erreichbar"));
	}

	@Test
	void cwBrauchtKeinenZweitenAbrufFuerDenClannamen() throws Exception {
		// Wie 61871d0 bei verpassten Angriffen: /clans/{tag} fällt aus, /currentwar ist da.
		// Vorher NPE in Clan.getNameAPI -> keine Meldung, keine Kickpunkte für schlechte Angriffe.
		API.remove("/clans/#KTCLAN1");
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", cwKrieg("warEnded", KRIEG_ENDE, angreifer("#KTA", 0)).toString());
		cwNachpruefen(sternEvent(-9210, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, 1), KRIEG_ENDE);
		assertEquals(List.of("#KTA:1"), kpMitAnzahl());
		assertTrue(letzteBearbeitung().startsWith("## Kriegsclan Clankrieg"), letzteBearbeitung());
	}

	@Test
	void clannamenFuerMeldungskoepfeOhneApi() {
		// Auch die Köpfe eigener Nachrichten (CW/CWL) holten den Namen per getNameAPI.
		JSONObject seite = new JSONObject().put("tag", CLAN).put("name", "Aus dem Krieg");
		assertEquals("Aus dem Krieg", ListeningEvent.clanName(new Clan(CLAN), seite));
		assertEquals("Kriegsclan", ListeningEvent.clanName(new Clan(CLAN), null), "aus der API");
		API.remove("/clans/#KTCLAN1");
		assertEquals("Kriegsclan", ListeningEvent.clanName(new Clan(CLAN), new JSONObject()), "aus der Datenbank");
		assertEquals("#KTUNBEK", ListeningEvent.clanName(new Clan("#KTUNBEK"), null), "zuletzt der Tag");
	}

	// ------------------------------------------------------------------ CWL

	static JSONObject cwlKrieg(String state, JSONObject... mitglieder) {
		JSONArray ms = new JSONArray();
		for (JSONObject m : mitglieder) {
			ms.put(m);
		}
		return new JSONObject().put("state", state).put("endTime", KRIEG_ENDE)
				.put("clan", new JSONObject().put("tag", "#GEGNER").put("name", "Gegner").put("members", new JSONArray()))
				.put("opponent", new JSONObject().put("tag", CLAN).put("name", "Kriegsclan").put("members", ms));
	}

	static void cwlNachpruefen(ListeningEvent e, int runde, String kriegTag) throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("handleCWLDayBadAttacksDelayedVerification", String.class,
				int.class, String.class, long.class, String.class, ListeningEvent.class, String.class, long.class);
		m.setAccessible(true);
		try {
			assertTrue((boolean) m.invoke(e, CLAN, runde, kriegTag, 123L, KANAL, e, "ORIGINAL", spaeter()));
		} catch (InvocationTargetException x) {
			throw new AssertionError("Nachprüfung warf", x.getCause());
		}
	}

	@Test
	void cwlFreieFehlversucheGeltenFuerDieGanzeLiga() throws Exception {
		spieler("#KTA", CLAN, "member"); // Tag 1 schlecht, heute schlecht -> heute bestraft
		spieler("#KTB", CLAN, "member"); // nur heute schlecht -> frei
		API.put("/clans/#KTCLAN1/currentwar/leaguegroup", new JSONObject().put("state", "inWar")
				.put("rounds", new JSONArray().put(new JSONObject().put("warTags", new JSONArray().put("#0").put("#KTWAR0")))
						.put(new JSONObject().put("warTags", new JSONArray().put("#KTWAR1"))))
				.toString());
		API.put("/clanwarleagues/wars/#KTWAR0", cwlKrieg("warEnded", angreifer("#KTA", 1), angreifer("#KTB", 3)).toString());
		API.put("/clanwarleagues/wars/#KTWAR1", cwlKrieg("warEnded", angreifer("#KTA", 1), angreifer("#KTB", 1)).toString());
		cwlNachpruefen(sternEvent(-9220, ACTIONTYPE.STARFAILS_KICKPOINT, null, 1, null,
				new ActionValue(ListeningEvent.SETTING_STARFAILS_FREE_HITS, 1L)), 1, "#KTWAR1");
		assertEquals(List.of("#KTA:1"), kpMitAnzahl());
		String meldung = letzteBearbeitung();
		assertTrue(meldung.startsWith("## CWL Day 2"), meldung);
		assertTrue(meldung.contains("NameKTB (#KTB) – 1 ★ (40%) – *frei* (1./1)"), meldung);
		assertTrue(meldung.contains("Daten nach Kriegsende überprüft"), meldung);
	}

	@Test
	void cwlSpielerAusAnderemClanBekommtKeinenUndWirdMarkiert() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTF", ANDERER_CLAN, "member");
		API.put("/clanwarleagues/wars/#KTWAR1", cwlKrieg("warEnded", angreifer("#KTA", 0), angreifer("#KTF", 0)).toString());
		cwlNachpruefen(sternEvent(-9221, ACTIONTYPE.STARFAILS_KICKPOINT, null, 0, null), 3, "#KTWAR1");
		assertEquals(List.of("#KTA:1"), kpMitAnzahl());
		String meldung = letzteBearbeitung();
		assertTrue(meldung.contains("Kein Kickpunkt – gefunden in: Anderer Clan"), meldung);
	}

	// ------------------------------------------------------------------ Raid-Distrikte

	static JSONObject distrikt(String name, String... angreiferTags) {
		JSONArray a = new JSONArray();
		for (String t : angreiferTags) {
			a.put(new JSONObject().put("attacker", new JSONObject().put("tag", t).put("name", "Name" + t.substring(1))));
		}
		return new JSONObject().put("name", name).put("attacks", a);
	}

	static void raid(JSONObject... distrikte) {
		JSONArray ds = new JSONArray();
		for (JSONObject d : distrikte) {
			ds.put(d);
		}
		API.put("/clans/#KTCLAN1/capitalraidseasons", new JSONObject().put("items", new JSONArray().put(new JSONObject()
				.put("state", "ended").put("startTime", "20261204T070000.000Z").put("endTime", "20261207T070000.000Z")
				.put("attackLog", new JSONArray().put(new JSONObject().put("districts", ds))))).toString());
	}

	/** Ergebnis der Distrikt-Analyse: Meldung und bestrafte Spieler (Tags). */
	static Object[] distriktAnalyse(ListeningEvent e, int capitalPeak, int andere, int beide, boolean kickpunkte)
			throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("buildRaidDistrictAnalysisResult", Clan.class, int.class,
				int.class, int.class, boolean.class);
		m.setAccessible(true);
		Object r = m.invoke(e, new Clan(CLAN), capitalPeak, andere, beide, kickpunkte);
		if (r == null) {
			return null;
		}
		Field msg = r.getClass().getDeclaredField("message");
		Field faelle = r.getClass().getDeclaredField("penalizedPlayers");
		msg.setAccessible(true);
		faelle.setAccessible(true);
		List<String> tags = new ArrayList<>();
		for (Object f : (List<?>) faelle.get(r)) {
			Field p = f.getClass().getDeclaredField("player");
			p.setAccessible(true);
			tags.add(((Player) p.get(f)).getTag());
		}
		java.util.Collections.sort(tags);
		return new Object[] { msg.get(r), tags };
	}

	static ListeningEvent raidEvent(long id) {
		return new ListeningEvent(id).setClanTag(CLAN).setActionType(ACTIONTYPE.RAIDFAILS).setDurationUntilEnd(0L)
				.setChannelID(KANAL).setActionValues(new ArrayList<>());
	}

	@Test
	void raidDistriktUeberSchwelleTrifftDenMeistangreifer() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		raid(distrikt("Capital Peak", "#KTA", "#KTA", "#KTA", "#KTB"), // 4 > 3
				distrikt("Wizard Valley", "#KTA", "#KTB")); // 2 <= 2
		Object[] r = distriktAnalyse(raidEvent(-9230), 3, 2, 1, true);
		assertEquals(List.of("#KTA"), r[1]);
		String meldung = (String) r[0];
		assertTrue(meldung.contains("### Capital Peak"), meldung);
		assertTrue(meldung.contains("**Schwellenwert:** 3 – **Tatsächliche Angriffe:** 4"), meldung);
		assertFalse(meldung.contains("Wizard Valley"), meldung);
	}

	@Test
	void raidGleichstandNachEinstellung() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		raid(distrikt("Builder's Workshop", "#KTA", "#KTA", "#KTB", "#KTB"));
		assertEquals(List.of("#KTA", "#KTB"), distriktAnalyse(raidEvent(-9231), 10, 3, 1, true)[1],
				"Einstellung 1: beide bestrafen");
		Object[] keiner = distriktAnalyse(raidEvent(-9232), 10, 3, 2, true);
		assertEquals(List.of(), keiner[1], "Einstellung 2: niemanden");
		assertTrue(((String) keiner[0]).contains("keine Bestrafung gemäß Einstellung"));
	}

	@Test
	void raidNichtZuordenbareSpielerStehenMitGrundDrin() throws Exception {
		spieler("#KTF", ANDERER_CLAN, "member");
		raid(distrikt("Capital Peak", "#KTF", "#KTF"));
		Object[] r = distriktAnalyse(raidEvent(-9233), 1, 1, 1, true);
		assertEquals(List.of(), r[1]);
		assertTrue(((String) r[0]).contains("kein Kickpunkt:** nicht in der Clan-Datenbank"), (String) r[0]);
	}

	@Test
	void raidInfoModusZeigtAlleAngreiferOhneStrafe() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		raid(distrikt("Capital Peak", "#KTA", "#KTA", "#KTB"));
		Object[] r = distriktAnalyse(raidEvent(-9234), 2, 2, 1, false);
		assertEquals(List.of(), r[1]);
		String meldung = (String) r[0];
		assertTrue(meldung.contains("Alle Angreifer"), meldung);
		assertTrue(meldung.contains("NameKTA: 2 Angriffe") && meldung.contains("NameKTB: 1 Angriffe"), meldung);
	}

	@Test
	void raidOhneAngriffslogKeineAuswertung() throws Exception {
		API.put("/clans/#KTCLAN1/capitalraidseasons",
				new JSONObject().put("items", new JSONArray().put(new JSONObject().put("state", "ongoing"))).toString());
		assertNull(distriktAnalyse(raidEvent(-9235), 1, 1, 1, true));
		API.put("/clans/#KTCLAN1/capitalraidseasons", new JSONObject().put("items", new JSONArray()).toString());
		assertNull(distriktAnalyse(raidEvent(-9236), 1, 1, 1, true));
	}
}
