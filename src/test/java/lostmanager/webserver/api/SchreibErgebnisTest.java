package lostmanager.webserver.api;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.util.Tuple;

/** Review 09.12.2026: SQL-Fehler (null) und 0 Zeilen gelten nicht als geschrieben. */
class SchreibErgebnisTest {

	@Test
	void nurEchteZeilenZaehlen() {
		assertFalse(ManagementApiHandler.geschrieben(null), "DBUtil schluckt SQL-Fehler -> null");
		assertFalse(ManagementApiHandler.geschrieben(new Tuple<>(null, 0)), "nichts getroffen");
		assertFalse(ManagementApiHandler.geschrieben(new Tuple<>(null, null)));
		assertTrue(ManagementApiHandler.geschrieben(new Tuple<>(null, 1)));
		assertTrue(ManagementApiHandler.geschrieben(new Tuple<>(7L, 1)));
	}
}
