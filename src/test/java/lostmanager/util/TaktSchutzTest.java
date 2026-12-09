package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class TaktSchutzTest {

	private static int laeufe(Runnable aufgabe, AtomicInteger zaehler) throws Exception {
		ScheduledThreadPoolExecutor ex = new ScheduledThreadPoolExecutor(1);
		try {
			ScheduledFuture<?> f = ex.scheduleAtFixedRate(aufgabe, 0, 10, TimeUnit.MILLISECONDS);
			long bis = System.currentTimeMillis() + 2000;
			while (zaehler.get() < 3 && System.currentTimeMillis() < bis) {
				Thread.sleep(10);
			}
			Thread.sleep(50);
			f.cancel(false);
			return zaehler.get();
		} finally {
			ex.shutdownNow();
		}
	}

	/** So war es: catch (Exception) lässt den Error durch, der Takt stirbt nach Lauf 1. */
	@Test
	void ohneSchutzStirbtDerTaktAmError() throws Exception {
		AtomicInteger n = new AtomicInteger();
		Runnable alt = () -> {
			try {
				if (n.incrementAndGet() == 1) {
					throw new StackOverflowError("Probe");
				}
			} catch (Exception e) {
				// fängt keinen Error
			}
		};
		assertEquals(1, laeufe(alt, n));
	}

	@Test
	void mitSchutzLaeuftDerTaktWeiter() throws Exception {
		AtomicInteger n = new AtomicInteger();
		Runnable aufgabe = TaktSchutz.sicher("Probe", () -> {
			if (n.incrementAndGet() == 1) {
				throw new NoClassDefFoundError("Probe");
			}
		});
		assertTrue(laeufe(aufgabe, n) >= 3, "Takt ist nach dem Error stehen geblieben");
	}
}
