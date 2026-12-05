package lostmanager.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Signal des DM-Assistenten: wer es ausloest, Zeilenformat, Flutschutz. */
class AssistentDmTest {

	private static final String FREMD = "111222333444555666";

	@Test
	void jonasLoestNichtsAus() {
		assertFalse(AssistentDm.betrifft(false, false, false, JonasDm.JONAS));
	}

	@Test
	void keksiHatSeinenEigenenWeg() {
		if (System.getenv("KLINGEL_ERLAUBT") == null) {
			assertFalse(AssistentDm.betrifft(false, false, false, "362260317071343630"));
		}
	}

	@Test
	void botGuildAusUndKeineIdLoesenNichtsAus() {
		assertFalse(AssistentDm.betrifft(false, false, true, FREMD));
		assertFalse(AssistentDm.betrifft(false, true, false, FREMD));
		assertFalse(AssistentDm.betrifft(true, false, false, FREMD));
		assertFalse(AssistentDm.betrifft(false, false, false, null));
	}

	@Test
	void fremdeDirektnachrichtLoestAus() {
		assertTrue(AssistentDm.betrifft(false, false, false, FREMD));
	}

	@Test
	void zeilenformatNurZiffern() {
		final String z = AssistentDm.zeile("12\n3", "4a5", "6 7;8", Instant.parse("2026-12-05T10:20:30Z"));
		assertEquals("2026-12-05 10:20:30 | DM-Assistent, nutzer 123, kanal 45, id 678", z);
		assertFalse(z.contains("\n"));
	}

	@Test
	void flutschutzZehnProMinute() {
		final String nutzer = "999000111";
		final long t = 1_000_000L;
		for (int i = 0; i < AssistentDm.HOECHSTENS_JE_MINUTE; i++) {
			assertTrue(AssistentDm.innerhalbGrenze(nutzer, t + i));
		}
		assertFalse(AssistentDm.innerhalbGrenze(nutzer, t + 100));
		assertFalse(AssistentDm.innerhalbGrenze(nutzer, t + 59_000));
		assertTrue(AssistentDm.innerhalbGrenze(nutzer, t + 60_000));
	}

	@Test
	void flutschutzGiltJeNutzer() {
		final long t = 5_000_000L;
		for (int i = 0; i < 12; i++) {
			AssistentDm.innerhalbGrenze("777", t);
		}
		assertTrue(AssistentDm.innerhalbGrenze("888", t));
	}
}
