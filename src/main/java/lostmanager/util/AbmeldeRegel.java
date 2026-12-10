package lostmanager.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Wann eine Abmeldung von einer Monatsauswertung (Season Wins, CW-Anzahl,
 * Clanspiele) ausnimmt.
 *
 * Backlog 16.11.2026, Frage 1: Bisher zählt nur, ob jemand im Augenblick der
 * Auswertung abgemeldet ist. Wer drei Wochen weg war und am 30. zurückkommt, wird
 * am 1. für den ganzen Monat gewertet (01.12.2026: 3 Kickpunkte „Weniger als 2
 * CWs“ für 16.–30.11. abgemeldet; 01.09.2026: 2 Kickpunkte Season Wins für
 * 09.–16.08. abgemeldet). Wer sich am letzten Tag abmeldet, entgeht allem.
 *
 * Die Regel entscheiden die Vize. Ohne Einstellung bleibt es beim Stichtag; mit
 * {@code signoff_min_days} = n am Event nimmt eine Abmeldung genau dann aus, wenn
 * sie (ohne Pings) mindestens n Tage des gewerteten Zeitraums abdeckt.
 */
public final class AbmeldeRegel {

	public static final long TAG_MS = 24L * 60 * 60 * 1000;

	private AbmeldeRegel() {
	}

	/** Ein Abmeldezeitraum, Ende null = unbefristet. */
	public record Zeitraum(long start, Long ende) {
	}

	/**
	 * Wie lange die Zeiträume zusammen [von, bis) abdecken; Überlappungen zählen
	 * einmal.
	 */
	public static long abgedeckt(List<Zeitraum> zeitraeume, long von, long bis) {
		if (bis <= von || zeitraeume == null || zeitraeume.isEmpty()) {
			return 0;
		}
		List<long[]> teile = new ArrayList<>();
		for (Zeitraum z : zeitraeume) {
			long a = Math.max(z.start(), von);
			long b = Math.min(z.ende() == null ? Long.MAX_VALUE : z.ende(), bis);
			if (b > a) {
				teile.add(new long[] { a, b });
			}
		}
		teile.sort(Comparator.comparingLong(t -> t[0]));
		long summe = 0;
		long laufA = -1;
		long laufB = -1;
		for (long[] t : teile) {
			if (laufB < 0 || t[0] > laufB) {
				summe += laufB - laufA;
				laufA = t[0];
				laufB = t[1];
			} else {
				laufB = Math.max(laufB, t[1]);
			}
		}
		return summe + (laufB - laufA);
	}

	/**
	 * @param mindestTage     Einstellung {@code signoff_min_days}, null = Stichtag (wie bisher)
	 * @param jetztAbgemeldet im Augenblick der Auswertung abgemeldet (ohne Pings)
	 * @param abgedecktMs     {@link #abgedeckt} über den gewerteten Zeitraum
	 */
	public static boolean ausgenommen(Long mindestTage, boolean jetztAbgemeldet, long abgedecktMs) {
		if (mindestTage == null || mindestTage <= 0) {
			return jetztAbgemeldet;
		}
		return abgedecktMs >= mindestTage * TAG_MS;
	}
}
