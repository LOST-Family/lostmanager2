package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Ein API-Ausfall darf nicht wie „niemand hat geraidet“ aussehen. */
class RaidDatenFehlenTest {

	@Test
	void ersatzantwortBeiAusfallWirdErkannt() {
		assertTrue(ListeningEvent.raidDatenFehlen(new JSONObject("{\"items\":[{\"state\":\"ended\"}]}")));
		assertTrue(ListeningEvent.raidDatenFehlen(null));
	}

	@Test
	void echterRaidGiltAlsVorhanden() {
		assertFalse(ListeningEvent.raidDatenFehlen(new JSONObject(
				"{\"items\":[{\"state\":\"ongoing\",\"startTime\":\"20261113T070000.000Z\",\"endTime\":\"20261116T070000.000Z\",\"members\":[]}]}")));
		assertFalse(ListeningEvent.raidDatenFehlen(new JSONObject(
				"{\"items\":[{\"state\":\"ended\",\"startTime\":\"20261106T070000.000Z\",\"endTime\":\"20261109T070000.000Z\"}]}")));
	}

	@Test
	void clanOhneRaidsIstKeinAusfall() {
		assertFalse(ListeningEvent.raidDatenFehlen(new JSONObject("{\"items\":[]}")));
		assertFalse(ListeningEvent.raidDatenFehlen(new JSONObject("{}")));
	}

	@Test
	void fillerAufraeumenLoeschtNieDenLaufendenKrieg() {
		// Nur Älteres als 24 h vor dem Kriegsende; kein „+ INTERVAL“ mehr, das den eigenen Krieg träfe.
		assertTrue(ListeningEvent.CW_FILLER_AUFRAEUMEN.contains("war_end_time < ?::timestamp - INTERVAL '24 hours'"));
		assertFalse(ListeningEvent.CW_FILLER_AUFRAEUMEN.contains("+ INTERVAL"));
	}

	@Test
	void raidEventWirftBeiAusfallStattStillZuEnden() {
		// Review 09.12.2026: die Ersatzantwort las sich als „Raid beendet“, die
		// District-Analyse fand kein attackLog, das Event endete ohne Kickpunkte als fired.
		Clan ausfall = new Clan("#2RUJPG9JC") {
			@Override
			public JSONObject getRaidJsonFull() {
				return new JSONObject("{\"items\":[{\"state\":\"ended\"}]}");
			}
		};
		ListeningEvent le = new ListeningEvent(-1).setClanTag("#2RUJPG9JC")
				.setListeningType(ListeningEvent.LISTENINGTYPE.RAID)
				.setActionType(ListeningEvent.ACTIONTYPE.RAIDFAILS).setDurationUntilEnd(0L)
				.setActionValues(new java.util.ArrayList<>());
		org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> le.handleRaidEvent(ausfall));
	}

	@Test
	void nachpruefungOhneGesendeteMeldung() {
		// Review 09.12.2026: ohne gesendete Meldung entfiel die Nachprüfung samt Kickpunkten.
		org.junit.jupiter.api.Assertions.assertEquals(0L, ListeningEvent.nachpruefNachrichtId(null));
	}
}
