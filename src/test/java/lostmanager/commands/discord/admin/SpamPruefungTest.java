package lostmanager.commands.discord.admin;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.util.PhishTrap;

/** /spam (11.12.2026): wen der Befehl treffen darf und was er zurückmeldet. */
class SpamPruefungTest {

	// zielIstBot, zielIstSelbst, zielIstAdmin, zielIstMitglied, ausfuehrerStehtUeber, botStehtUeber
	@Test
	void normalesMitgliedUnterBeidenDarf() {
		assertNull(spam.pruefeZiel(false, false, false, true, true, true));
	}

	@Test
	void botsNie() {
		assertNotNull(spam.pruefeZiel(true, false, false, true, true, true));
	}

	@Test
	void sichSelbstNie() {
		assertNotNull(spam.pruefeZiel(false, true, false, true, true, true));
	}

	@Test
	void adminsNie() {
		assertNotNull(spam.pruefeZiel(false, false, true, true, true, true));
	}

	@Test
	void gleicheOderHoehereRolleNie() {
		assertTrue(spam.pruefeZiel(false, false, false, true, false, true).contains("Rolle"));
	}

	@Test
	void ueberDemBotNie() {
		assertTrue(spam.pruefeZiel(false, false, false, true, true, false).contains("Bot"));
	}

	@Test
	void nichtMitgliedWirdNichtUngeprueftGeloescht() {
		assertNotNull(spam.pruefeZiel(false, false, false, false, false, false));
	}

	@Test
	void jedeEinzelneSperreGreiftAllein() {
		// Alle 64 Kombinationen: erlaubt genau dann, wenn keine Sperre zutrifft.
		for (int i = 0; i < 64; i++) {
			boolean bot = (i & 1) != 0, selbst = (i & 2) != 0, admin = (i & 4) != 0, mitglied = (i & 8) != 0,
					ueber = (i & 16) != 0, botUeber = (i & 32) != 0;
			boolean erlaubt = !bot && !selbst && !admin && mitglied && ueber && botUeber;
			assertEquals(erlaubt, spam.pruefeZiel(bot, selbst, admin, mitglied, ueber, botUeber) == null,
					"Kombination " + i);
		}
	}

	@Test
	void auditGrundOhneUndMitGrund() {
		assertEquals("Spam (/spam von pixel)", spam.auditGrund("pixel", null));
		assertEquals("Spam (/spam von pixel)", spam.auditGrund("pixel", "   "));
		assertEquals("Spam (/spam von pixel): Phishing-Link", spam.auditGrund("pixel", " Phishing-Link "));
	}

	@Test
	void auditGrundHaeltDiscordsGrenze() {
		assertEquals(512, spam.auditGrund("pixel", "x".repeat(2000)).length());
	}

	@Test
	void ergebnisNenntTimeoutUndAnzahl() {
		String text = spam.ergebnisText("spammer", true, new PhishTrap.SweepResult(7, 0, 0));
		assertTrue(text.contains("Timeout für 1 h"), text);
		assertTrue(text.contains("7 Nachricht(en) der letzten 30 Minuten"), text);
		assertFalse(text.contains("⚠️"), text);
	}

	@Test
	void ergebnisNenntFehlschlaege() {
		String text = spam.ergebnisText("spammer", false, new PhishTrap.SweepResult(2, 3, 4));
		assertTrue(text.contains("Timeout hat nicht geklappt"), text);
		assertTrue(text.contains("3 Nachricht(en) ließen sich nicht löschen"), text);
		assertTrue(text.contains("4 Kanal/Kanäle"), text);
		assertTrue(spam.ergebnisText("spammer", true, null).contains("nicht gelöscht"));
	}
}
