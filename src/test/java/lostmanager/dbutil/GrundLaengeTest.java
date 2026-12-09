package lostmanager.dbutil;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import net.dv8tion.jda.api.interactions.commands.Command;

/**
 * Review 09.12.2026: Kickpunkt-Gründe hatten keine Höchstlänge. JDA wirft bei
 * einem Autocomplete-Vorschlag über 100 Zeichen – dann fiel die ganze
 * Vorschlagsliste des Clans aus.
 */
class GrundLaengeTest {

	@Test
	void jdaGrenzeIstGrundMax() {
		String grenze = "x".repeat(DBManager.GRUND_MAX);
		assertDoesNotThrow(() -> new Command.Choice(grenze, grenze));
		String zuLang = grenze + "x";
		assertThrows(IllegalArgumentException.class, () -> new Command.Choice(zuLang, zuLang));
	}
}
