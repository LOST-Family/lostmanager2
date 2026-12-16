package lostmanager.util;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Der zweistündliche Lauf, der Namen und Rathaus aller Spieler aus der CoC-API nachzieht.
 *
 * Anlass 16.12.2026: Bei jeder Wartung der API (08.12. und 11.12.) schrieb der Lauf für
 * JEDEN der rund 1900 Spieler eine Zeile "Fehler beim Namenupdate von Tag … Exception: null"
 * – binnen einer Sekunde, weil die API-Pause sofort ohne Antwort zurückkehrt. Die Zeilen
 * gingen auch in den Log-Spiegel nach Discord. Aussichtslos war der Rest des Laufs ohnehin.
 *
 * Regel: Ist die API-Pause aktiv, bricht der Lauf mit EINER Zeile ab; der nächste Lauf in
 * zwei Stunden holt nach. Einzelne Fehler außerhalb einer Pause werden weiter je Tag gemeldet.
 */
public final class SpielerNamenLauf {

	/** Zieht einen Spieler nach; darf werfen. */
	public interface Schritt {
		void fuer(String tag) throws Exception;
	}

	private SpielerNamenLauf() {
	}

	/** @return Zahl der nachgezogenen Spieler */
	public static int lauf(List<String> tags, BooleanSupplier pausiert, Schritt schritt, Consumer<String> log) {
		int erledigt = 0;
		for (String tag : tags) {
			if (pausiert.getAsBoolean()) {
				log.accept(abbruchZeile(erledigt, tags.size()));
				return erledigt;
			}
			try {
				schritt.fuer(tag);
				erledigt++;
			} catch (final Exception e) {
				if (pausiert.getAsBoolean()) {
					// Dieser Tag hat die Pause ausgelöst oder ist in sie gelaufen: keine eigene
					// Zeile, die Schleife bricht beim nächsten Durchgang mit der Sammelzeile ab.
					continue;
				}
				String msg = e.getMessage();
				if (msg != null && msg.contains("String.length()")) {
					continue;
				}
				log.accept("Fehler beim Namenupdate von Tag " + tag + "; Exception: " + msg);
			}
		}
		if (erledigt < tags.size() && pausiert.getAsBoolean()) {
			// Die Pause begann beim letzten Tag – auch dann genau eine Zeile.
			log.accept(abbruchZeile(erledigt, tags.size()));
		}
		return erledigt;
	}

	static String abbruchZeile(int erledigt, int gesamt) {
		return "Namenupdate der Spieler abgebrochen: CoC-API pausiert (" + erledigt + " von " + gesamt
				+ " nachgezogen, nächster Lauf in 2 h).";
	}
}
