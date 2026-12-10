package lostmanager.util;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Ablaufdatum eines Kickpunkts, wenn sein Datum nachträglich geändert wird.
 *
 * Beim Anlegen gilt Ablauf = Datum + Tage aus der Clan-Einstellung. Beim
 * Bearbeiten blieb der Ablauf früher stehen: ein Tippfehler im Jahr
 * (07.12.2026 statt 07.12.2025), danach korrigiert, ließ den Kickpunkt ein
 * Jahr zu lange aktiv. Der Ablauf wandert deshalb um genauso viele Tage mit
 * wie das Datum – so bleibt die Frist erhalten, mit der er angelegt wurde,
 * auch wenn die Clan-Einstellung inzwischen anders lautet.
 */
public final class KickpunktAblauf {

	private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

	private KickpunktAblauf() {
	}

	/**
	 * Ablauf eines neuen Kickpunkts: Berliner Mitternacht des Tages {@code datum}
	 * plus {@code tage}. Das Datum selbst wird als Berliner Mitternacht gespeichert;
	 * der Ablauf wurde bis 10.12.2026 dagegen mit {@code Timestamp.valueOf(LocalDateTime)}
	 * in der Zeitzone der JVM gerechnet (Server: UTC) und lag damit 1-2 Stunden zu spaet.
	 */
	public static java.sql.Timestamp ablauf(LocalDate datum, int tage) {
		return java.sql.Timestamp.from(datum.plusDays(tage).atStartOfDay(BERLIN).toInstant());
	}

	/**
	 * @return der mitgewanderte Ablauf; unverändert, wenn sich der Tag nicht
	 *         ändert oder ein alter Wert fehlt
	 */
	public static OffsetDateTime mitDatumVerschoben(OffsetDateTime altesDatum, OffsetDateTime alterAblauf,
			LocalDate neuerTag) {
		if (altesDatum == null || alterAblauf == null || neuerTag == null) {
			return alterAblauf;
		}
		LocalDate alterTag = altesDatum.atZoneSameInstant(BERLIN).toLocalDate();
		long tage = ChronoUnit.DAYS.between(alterTag, neuerTag);
		if (tage == 0) {
			return alterAblauf;
		}
		// über Berliner Ortszeit rechnen, damit eine Zeitumstellung dazwischen
		// den Ablauf nicht um eine Stunde verrutscht
		return alterAblauf.atZoneSameInstant(BERLIN).plusDays(tage).toOffsetDateTime()
				.withOffsetSameInstant(alterAblauf.getOffset());
	}
}
