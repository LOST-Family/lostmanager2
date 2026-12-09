package lostmanager.apiutil;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: 403 wegen Key/IP ist ein Ausfall, privater Kriegslog nicht. */
class ZugangsfehlerTest {

	@Test
	void keyOderIpFalschIstAusfall() {
		assertTrue(ApiUtil.istZugangsfehler(403, "{\"reason\":\"accessDenied.invalidIp\",\"message\":"
				+ "\"Invalid authorization: API key does not allow access from IP 1.2.3.4\"}"));
		assertTrue(ApiUtil.istZugangsfehler(403, "{\"reason\":\"accessDenied\",\"message\":\"Invalid authorization\"}"));
	}

	@Test
	void privaterKriegslogIstEchteAntwort() {
		assertFalse(ApiUtil.istZugangsfehler(403,
				"{\"reason\":\"accessDenied\",\"message\":\"Access denied, clan war log is private.\"}"));
		assertFalse(ApiUtil.istZugangsfehler(404, "{\"reason\":\"notFound\"}"));
		assertFalse(ApiUtil.istZugangsfehler(403, null));
	}
}
