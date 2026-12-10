package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Test;

import lostmanager.dbutil.Connection;

/**
 * /memberstatus gegen echte Datenbank (nur lesend) und echte CoC-API, ohne
 * Discord. Überspringt sich ohne LOST_MANAGER_DB_URL und wenn die CoC-API nicht
 * erreichbar ist (Testlauf mit umgelenkter Basisadresse).
 */
class MemberstatusEchteDatenTest {

	@Test
	void lost5TrenntFehlendeNachOrt() {
		String url = System.getenv("LOST_MANAGER_DB_URL");
		assumeTrue(url != null && !url.isBlank(), "keine Datenbank konfiguriert");
		Connection.url = url + (url.contains("?") ? "&" : "?") + "options=-c%20default_transaction_read_only=on";
		Connection.user = System.getenv("LOST_MANAGER_DB_USER");
		Connection.password = System.getenv("LOST_MANAGER_DB_PASSWORD");

		MitgliedOrt.Familie f = MitgliedOrt.Familie.ausDatenbank();
		assertEquals("#2QC0QQPQ2", f.gehoertZu().get("#2R8082GYC"), "Lost 5 CWL 2 gehört zu LOST 5");
		assertTrue(f.namen().containsKey("#2RUJPG9JC"), "Hauptclans stehen mit drin");

		String text;
		try {
			text = new memberstatus().beschreibung("#2QC0QQPQ2", true);
		} catch (lostmanager.apiutil.ApiNichtErreichbarException e) {
			// Die Suite läuft sonst mit COC_API_BASE_URL auf einem toten Port (nie die echte API) –
			// dann ist das hier kein Fehlschlag, sondern nicht prüfbar.
			assumeTrue(false, "CoC-API nicht erreichbar: " + e.getMessage());
			return;
		}
		System.out.println(text);
		assertTrue(text.contains("**Mitglied, ingame nicht im Clan:**"), text);
		assertFalse(text.contains("Profil nicht abrufbar:"), "API lieferte alle Profile: " + text);
	}
}
