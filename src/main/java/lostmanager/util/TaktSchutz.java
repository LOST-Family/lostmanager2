package lostmanager.util;

/**
 * Hülle für periodische Aufgaben (scheduleAtFixedRate/WithFixedDelay): JEDE
 * ungefangene Throwable beendet dort still alle Folgeläufe – auch ein Error
 * (StackOverflowError, NoClassDefFoundError, OutOfMemoryError), den
 * catch (Exception) nicht fängt. Review 09.12.2026: der Listening-Event-Takt
 * (Bot.startEventPolling) und der Spieler-Event-Takt fingen nur Exception.
 */
public final class TaktSchutz {

	private TaktSchutz() {
	}

	public static Runnable sicher(String name, Runnable aufgabe) {
		return () -> {
			try {
				aufgabe.run();
			} catch (Throwable t) {
				System.err.println("Fehler im Takt " + name + " (Takt läuft weiter): " + t);
			}
		};
	}
}
