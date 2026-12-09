package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Zweitprüfung 09.12.2026: Senden und Bearbeiten der Kriegsende-Meldung kürzen
 * beide auf Discords Grenze. Das Bearbeiten kürzt ein zweites Mal – das darf
 * schon passenden Text nicht verändern.
 */
class MeldungKuerzenTest {

	@Test
	void langeMeldungPasstDanach() {
		String lang = "x".repeat(5000);
		String gekuerzt = ListeningEvent.truncateForDiscord(lang);
		assertTrue(gekuerzt.length() <= 2000, "Länge " + gekuerzt.length());
		assertTrue(gekuerzt.endsWith("*… gekürzt*"));
	}

	@Test
	void zweitesKuerzenAendertNichts() {
		String mitFuss = ListeningEvent.truncateForDiscord("y".repeat(3000), "\n-# geprüft");
		assertEquals(mitFuss, ListeningEvent.truncateForDiscord(mitFuss));
		assertTrue(mitFuss.endsWith("\n-# geprüft"));
	}

	@Test
	void kurzeMeldungBleibt() {
		assertEquals("kurz", ListeningEvent.truncateForDiscord("kurz"));
	}
}
