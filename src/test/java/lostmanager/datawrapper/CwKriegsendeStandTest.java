package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Letzter vollständiger Kriegsstand rund ums Kriegsende (12./13.11.2026): Wer bekommt
 * nach dem Krieg Kickpunkte, wenn der Clan direkt neu sucht und /currentwar nur noch
 * notInWar liefert? Nur, wenn der gemerkte Stand sicher alle Angriffe enthält.
 */
class CwKriegsendeStandTest {

	static final String CLAN = "#CLANTEST1";
	// 2026-11-13 08:00:00 UTC
	static final String ENDE = "20261113T080000.000Z";

	@BeforeEach
	@AfterEach
	void leeren() {
		CwKriegsendeStand.vergiss();
	}

	/** Attrappe von /currentwar: je Eintrag in angriffe ein Mitglied mit so vielen Angriffen. */
	static JSONObject krieg(String state, String endTime, int... angriffe) {
		JSONArray mitglieder = new JSONArray();
		for (int i = 0; i < angriffe.length; i++) {
			JSONObject m = new JSONObject().put("tag", "#M" + i).put("name", "Spieler" + i);
			if (angriffe[i] > 0) {
				JSONArray a = new JSONArray();
				for (int j = 0; j < angriffe[i]; j++) {
					a.put(new JSONObject().put("stars", 3));
				}
				m.put("attacks", a);
			}
			mitglieder.put(m);
		}
		JSONObject json = new JSONObject().put("state", state)
				.put("clan", new JSONObject().put("tag", CLAN).put("members", mitglieder));
		if (endTime != null) {
			json.put("endTime", endTime);
		}
		return json;
	}

	@Test
	void endzeitWirdAlsUtcGelesen() {
		assertEquals(java.time.Instant.parse("2026-11-13T08:00:00Z").toEpochMilli(),
				CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1)));
	}

	@Test
	void endzeitFehlendOderKaputtIstNull() {
		assertNull(CwKriegsendeStand.endTimeMillis(null));
		assertNull(CwKriegsendeStand.endTimeMillis(new JSONObject()));
		assertNull(CwKriegsendeStand.endTimeMillis(new JSONObject().put("endTime", JSONObject.NULL)));
		assertNull(CwKriegsendeStand.endTimeMillis(new JSONObject().put("endTime", "gestern")));
	}

	@Test
	void nurLaufenderOderBeendeterKriegMitMitgliedernIstVollstaendig() {
		assertTrue(CwKriegsendeStand.vollstaendig(krieg("inWar", ENDE, 1)));
		assertTrue(CwKriegsendeStand.vollstaendig(krieg("warEnded", ENDE, 1)));
		assertFalse(CwKriegsendeStand.vollstaendig(krieg("preparation", ENDE, 1)));
		assertFalse(CwKriegsendeStand.vollstaendig(new JSONObject().put("state", "notInWar")));
		assertFalse(CwKriegsendeStand.vollstaendig(null));
		// ohne Endzeit
		assertFalse(CwKriegsendeStand.vollstaendig(krieg("inWar", null, 1)));
		// ohne Mitgliederliste
		JSONObject ohne = krieg("warEnded", ENDE, 1);
		ohne.getJSONObject("clan").remove("members");
		assertFalse(CwKriegsendeStand.vollstaendig(ohne));
		// ohne Clan
		assertFalse(CwKriegsendeStand.vollstaendig(new JSONObject().put("state", "inWar").put("endTime", ENDE)));
	}

	@Test
	void gleicherKriegGenauBeiEinerStunde() {
		long h = 60L * 60 * 1000;
		assertTrue(CwKriegsendeStand.gleicherKrieg(0, h));
		assertTrue(CwKriegsendeStand.gleicherKrieg(h, 0));
		assertFalse(CwKriegsendeStand.gleicherKrieg(0, h + 1));
	}

	@Test
	void angriffeWerdenAusDenMitgliedernGezaehlt() {
		CwKriegsendeStand.Stand s = new CwKriegsendeStand.Stand(krieg("inWar", ENDE, 2, 0, 1, 2), "inWar", 0, 0);
		assertEquals(5, s.angriffe());
		assertFalse(s.beendet());
	}

	@Test
	void merkenIgnoriertUnvollstaendigeAntworten() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		CwKriegsendeStand.merke(CLAN, new JSONObject().put("state", "notInWar"), 1);
		CwKriegsendeStand.merke(null, krieg("inWar", ENDE, 1), 1);
		assertNull(CwKriegsendeStand.fuer(CLAN, ende));
		assertNull(CwKriegsendeStand.fuer(null, ende));
	}

	@Test
	void aelterenCacheStandNichtUeberschreiben() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		CwKriegsendeStand.merke(CLAN, krieg("inWar", ENDE, 3, 2), 100);
		// Cache liefert einen älteren Stand mit weniger Angriffen
		CwKriegsendeStand.merke(CLAN, krieg("inWar", ENDE, 3), 200);
		assertEquals(5, CwKriegsendeStand.fuer(CLAN, ende).angriffe());
		assertEquals(100, CwKriegsendeStand.fuer(CLAN, ende).abgerufenUm());
		// gleich viele: der neuere zählt
		CwKriegsendeStand.merke(CLAN, krieg("inWar", ENDE, 3, 2), 300);
		assertEquals(300, CwKriegsendeStand.fuer(CLAN, ende).abgerufenUm());
	}

	@Test
	void beendeterStandWirdNichtDurchInWarErsetzt() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		CwKriegsendeStand.merke(CLAN, krieg("warEnded", ENDE, 2, 2), 100);
		CwKriegsendeStand.merke(CLAN, krieg("inWar", ENDE, 2, 2, 2), 200);
		assertTrue(CwKriegsendeStand.fuer(CLAN, ende).beendet());
		assertEquals(4, CwKriegsendeStand.fuer(CLAN, ende).angriffe());
	}

	@Test
	void andererKriegErsetztDenStand() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		CwKriegsendeStand.merke(CLAN, krieg("warEnded", ENDE, 2, 2), 100);
		// nächster Krieg, zwei Tage später, noch ohne Angriffe
		CwKriegsendeStand.merke(CLAN, krieg("inWar", "20261115T080000.000Z", 0, 0), 200);
		assertNull(CwKriegsendeStand.fuer(CLAN, ende), "alter Krieg darf nicht mehr gefunden werden");
		assertNotNull(CwKriegsendeStand.fuer(CLAN, ende + 2 * 24 * 3600_000L));
	}

	@Test
	void standGehoertZumClan() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		CwKriegsendeStand.merke(CLAN, krieg("inWar", ENDE, 1), 100);
		assertNull(CwKriegsendeStand.fuer("#ANDERER", ende));
	}

	@Test
	void kriegslogAngriffeNurZumKriegMitDerEndzeit() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		JSONObject log = new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("endTime", "20261111T080000.000Z").put("clan", new JSONObject().put("attacks", 99)))
				.put(new JSONObject().put("endTime", "20261113T080030.000Z").put("clan", new JSONObject().put("attacks", 7))));
		assertEquals(7, CwKriegsendeStand.angriffeLautKriegslog(log, ende));
		assertNull(CwKriegsendeStand.angriffeLautKriegslog(log, ende + 5 * 24 * 3600_000L));
	}

	@Test
	void kriegslogOhneItemsOderOhneAttacksIstNull() {
		long ende = 1000;
		assertNull(CwKriegsendeStand.angriffeLautKriegslog(null, ende));
		assertNull(CwKriegsendeStand.angriffeLautKriegslog(new JSONObject(), ende));
		// privater Kriegslog: Eintrag ohne Endzeit / ohne clan / ohne attacks
		JSONObject log = new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("result", "win"))
				.put(new JSONObject().put("endTime", ENDE))
				.put(new JSONObject().put("endTime", ENDE).put("clan", new JSONObject().put("stars", 3))));
		assertNull(CwKriegsendeStand.angriffeLautKriegslog(log,
				CwKriegsendeStand.endTimeMillis(new JSONObject().put("endTime", ENDE))));
	}

	@Test
	void urteilKeinStandBeendetUndKriegslog() {
		CwKriegsendeStand.Stand laufend = new CwKriegsendeStand.Stand(krieg("inWar", ENDE, 2, 1), "inWar", 0, 0);
		CwKriegsendeStand.Stand beendet = new CwKriegsendeStand.Stand(krieg("warEnded", ENDE, 2, 1), "warEnded", 0, 0);
		assertEquals(CwKriegsendeStand.Urteil.KEIN_STAND, CwKriegsendeStand.beurteile(null, 3));
		// beendet: der Kriegslog ist egal
		assertEquals(CwKriegsendeStand.Urteil.ENDGUELTIG, CwKriegsendeStand.beurteile(beendet, null));
		assertEquals(CwKriegsendeStand.Urteil.ENDGUELTIG, CwKriegsendeStand.beurteile(beendet, 99));
		assertEquals(CwKriegsendeStand.Urteil.KRIEGSLOG_FEHLT, CwKriegsendeStand.beurteile(laufend, null));
		assertEquals(CwKriegsendeStand.Urteil.VOLLSTAENDIG_LAUT_KRIEGSLOG, CwKriegsendeStand.beurteile(laufend, 3));
		assertEquals(CwKriegsendeStand.Urteil.UNVOLLSTAENDIG, CwKriegsendeStand.beurteile(laufend, 4));
		// weniger im Log als im Stand: auch nicht vollständig bestätigt
		assertEquals(CwKriegsendeStand.Urteil.UNVOLLSTAENDIG, CwKriegsendeStand.beurteile(laufend, 2));
	}

	@Test
	void verarbeiteBeobachtungsende() {
		long ende = CwKriegsendeStand.endTimeMillis(krieg("inWar", ENDE, 1));
		// laufender Krieg: weiter beobachten, Stand gemerkt
		assertTrue(CwKriegsendeStand.verarbeite(CLAN, ende, krieg("inWar", ENDE, 1), 10));
		assertNotNull(CwKriegsendeStand.fuer(CLAN, ende));
		// warEnded: endgültig, Beobachtung aus
		assertFalse(CwKriegsendeStand.verarbeite(CLAN, ende, krieg("warEnded", ENDE, 2), 20));
		assertTrue(CwKriegsendeStand.fuer(CLAN, ende).beendet());
		// Clan sucht neu: aus, Stand bleibt
		assertFalse(CwKriegsendeStand.verarbeite(CLAN, ende, new JSONObject().put("state", "notInWar"), 30));
		assertTrue(CwKriegsendeStand.fuer(CLAN, ende).beendet());
		// schon der nächste Krieg: aus, und er verdrängt den alten Stand nicht
		assertFalse(CwKriegsendeStand.verarbeite(CLAN, ende, krieg("inWar", "20261115T080000.000Z", 0), 40));
		assertTrue(CwKriegsendeStand.fuer(CLAN, ende).beendet());
	}
}
