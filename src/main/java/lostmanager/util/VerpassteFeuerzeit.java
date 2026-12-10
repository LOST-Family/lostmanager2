package lostmanager.util;

/**
 * Entscheidet, was mit dem letzten, schon vergangenen Anlass eines Events
 * geschieht, wenn {@code getTimestamp()} schon zum nächsten gesprungen ist.
 *
 * Backlog 16.11.2026, Frage 2: Bei CWL-Tag, Saisonende, Clanspielen und Raid
 * zeigt die berechnete Feuerzeit gleich nach dem Anlass auf den nächsten. Lief
 * der Bot in den fünf Minuten davor nicht, sah der Poller den verpassten Anlass
 * nie als überfällig. Die 30-Minuten-Toleranz griff nicht, und die Auswertung
 * fiel aus, ohne dass irgendwo etwas stand. Jetzt gilt für ihn dieselbe Regel wie
 * für jedes überfällige Event: innerhalb der Toleranz nachholen, sonst als
 * ausgelassen vermerken (Log und {@code /listeningevent list}).
 *
 * Ohne DB und API, damit sich die Regel prüfen lässt.
 */
public final class VerpassteFeuerzeit {

	public enum Aktion {
		/** Kein vergangener Anlass, schon erledigt oder zu lange her. */
		NICHTS,
		/** Innerhalb der Toleranz: jetzt ausführen. */
		NACHHOLEN,
		/** Zu spät für eine sinnvolle Auswertung: nur als ausgelassen vermerken. */
		AUSLASSEN
	}

	private VerpassteFeuerzeit() {
	}

	/**
	 * @param vorige          Feuerzeit des letzten vergangenen Anlasses, null wenn keiner
	 * @param letztesZiel     {@code last_fire_target} des Events, null wenn es nie lief
	 *                        (dann nie nachholen)
	 * @param jetzt           aktuelle Zeit (ms)
	 * @param toleranz        wie spät das Event noch nachgeholt werden darf
	 *                        ({@code Bot.latenessToleranceFor})
	 * @param gleicherAnlass  Abstand, unter dem zwei Feuerzeiten denselben Anlass
	 *                        meinen ({@code Bot.SAME_OCCASION_TOLERANCE}); zugleich
	 *                        das Höchstalter, bis zu dem ein verpasster Anlass noch
	 *                        als ausgelassen vermerkt wird
	 */
	public static Aktion pruefe(Long vorige, Long letztesZiel, long jetzt, long toleranz, long gleicherAnlass) {
		if (vorige == null || vorige > jetzt) {
			return Aktion.NICHTS;
		}
		if (letztesZiel == null) {
			// Nie gelaufen = neu angelegt (oder „verschoben“: gelöscht und neu angelegt).
			// Ein solches Event darf keinen Anlass auswerten, der vor ihm lag - sonst
			// vergäbe ein um 00:10 angelegtes Saisonende-Event sofort Kickpunkte für den
			// Vormonat, ein neu angelegtes CWL-Event ein zweites Mal für denselben Tag
			// (Zweitprüfung 10.12.2026). Es beginnt mit dem nächsten Anlass, wie bisher.
			return Aktion.NICHTS;
		}
		if (Math.abs(letztesZiel - vorige) < gleicherAnlass) {
			return Aktion.NICHTS; // gelaufen, beansprucht oder schon als ausgelassen vermerkt
		}
		long spaet = jetzt - vorige;
		if (spaet > gleicherAnlass) {
			// Länger her: nicht nachträglich vermerken. Sonst bekäme beim Ausliefern jedes
			// Event, das seinen letzten Anlass aus anderem Grund nicht hatte (neu angelegt,
			// bearbeitet), einen Eintrag „ausgelassen“ für etwas Wochen Altes.
			return Aktion.NICHTS;
		}
		return spaet <= toleranz ? Aktion.NACHHOLEN : Aktion.AUSLASSEN;
	}
}
