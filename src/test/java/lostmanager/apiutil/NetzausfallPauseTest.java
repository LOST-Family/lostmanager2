package lostmanager.apiutil;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.Clan;

/**
 * Review 09.12.2026: Die Pause griff nur bei 5xx. Bei hartem Netz-/Proxyausfall
 * (Verbindung abgelehnt, Zeitüberschreitung) lief jede Abfrage alle Versuche
 * durch, ohne dass die übrigen Threads pausierten.
 */
class NetzausfallPauseTest {

	@AfterEach
	void aufraeumen() {
		ApiUtil.PAUSE.erfolg();
	}

	@Test
	void verbindungAbgelehntStartetPause() throws Exception {
		ApiUtil.PAUSE.erfolg();
		assertFalse(ApiUtil.PAUSE.aktiv());
		Method m = Clan.class.getDeclaredMethod("performHttpRequestWithRetry", String.class, int.class);
		m.setAccessible(true);
		// Port 1 auf localhost: sofort „Connection refused“, keine echte API.
		Object antwort = m.invoke(new Clan("#2TESTPAUSE"), "http://127.0.0.1:1/clans/x", 0);
		assertNull(antwort);
		assertTrue(ApiUtil.PAUSE.aktiv(), "nach erschöpften Versuchen mit Netzfehler pausieren");
	}
}
