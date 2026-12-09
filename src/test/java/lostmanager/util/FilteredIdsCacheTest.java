package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONArray;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Review 09.12.2026: vorher ein GitHub-Download je isFiltered-Aufruf. */
class FilteredIdsCacheTest {

	private final AtomicInteger abrufe = new AtomicInteger();
	private final AtomicLong zeit = new AtomicLong(1_000_000L);
	private volatile JSONArray antwort = new JSONArray("[4000001, 4000002]");

	@BeforeEach
	void vorher() {
		FilteredIdsCache.zuruecksetzen();
		FilteredIdsCache.uhr = zeit::get;
		FilteredIdsCache.lader = () -> {
			abrufe.incrementAndGet();
			return antwort;
		};
	}

	@AfterEach
	void nachher() {
		FilteredIdsCache.zuruecksetzen();
		FilteredIdsCache.uhr = System::currentTimeMillis;
	}

	@Test
	void vieleAbfragenEinDownload() {
		for (int i = 0; i < 1000; i++) {
			assertTrue(FilteredIdsCache.isFiltered("4000001"));
			assertFalse(FilteredIdsCache.isFiltered("4000003"));
		}
		assertEquals(1, abrufe.get());
		zeit.addAndGet(FilteredIdsCache.CACHE_TTL_MILLIS + 1);
		FilteredIdsCache.isFiltered("4000001");
		assertEquals(2, abrufe.get());
	}

	@Test
	void ausfallBehaeltLetztenStand() {
		assertTrue(FilteredIdsCache.isFiltered("4000002"));
		antwort = null;
		zeit.addAndGet(FilteredIdsCache.CACHE_TTL_MILLIS + 1);
		for (int i = 0; i < 100; i++) {
			assertTrue(FilteredIdsCache.isFiltered("4000002"), "letzter guter Stand gilt weiter");
		}
		assertEquals(2, abrufe.get(), "nach dem Fehlschlag 30 s Ruhe");
	}

	@Test
	void ausfallOhneStandLaedtNichtBeiJedemAufruf() {
		antwort = null;
		for (int i = 0; i < 100; i++) {
			assertFalse(FilteredIdsCache.isFiltered("4000002"));
		}
		assertEquals(1, abrufe.get());
		zeit.addAndGet(FilteredIdsCache.FEHLER_PAUSE_MILLIS + 1);
		antwort = new JSONArray("[4000002]");
		assertTrue(FilteredIdsCache.isFiltered("4000002"));
	}
}
