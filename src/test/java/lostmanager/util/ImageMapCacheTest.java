package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Review 09.12.2026: nach einem gescheiterten Download nicht bei jedem Aufruf neu laden. */
class ImageMapCacheTest {

	private final java.util.function.Supplier<JSONObject> alterLader = ImageMapCache.lader;
	private final java.util.function.LongSupplier alteUhr = ImageMapCache.uhr;

	@AfterEach
	void zuruecksetzen() {
		ImageMapCache.lader = alterLader;
		ImageMapCache.uhr = alteUhr;
		ImageMapCache.invalidate();
	}

	@Test
	void fehlschlagSperrtEineMinute() {
		AtomicInteger versuche = new AtomicInteger();
		AtomicLong jetzt = new AtomicLong(1_000_000);
		ImageMapCache.uhr = jetzt::get;
		ImageMapCache.lader = () -> {
			versuche.incrementAndGet();
			return null;
		};
		ImageMapCache.invalidate();

		for (int i = 0; i < 30; i++) {
			assertNull(ImageMapCache.karteFuerTest());
		}
		assertEquals(1, versuche.get(), "30 Aufrufe, ein Download-Versuch");

		jetzt.addAndGet(ImageMapCache.FEHLSCHLAG_PAUSE_MILLIS + 1);
		JSONObject karte = new JSONObject().put("x", 1);
		ImageMapCache.lader = () -> {
			versuche.incrementAndGet();
			return karte;
		};
		assertSame(karte, ImageMapCache.karteFuerTest());
		assertEquals(2, versuche.get());
		assertSame(karte, ImageMapCache.karteFuerTest(), "danach aus dem Cache");
		assertEquals(2, versuche.get());
	}
}
