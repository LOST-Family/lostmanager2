package lostmanager.util;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Ablaufdatum eines Kickpunkts: beim Anlegen ({@link #ablauf}, {@link #ablaufAb})
 * und wenn sein Datum nachträglich geändert wird ({@link #mitDatumVerschoben}).
 * Gerechnet wird immer in Berliner Zeit, nie in der Zeitzone der JVM.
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
	 * Ablauf eines von Hand angelegten Kickpunkts (/kpadd, Website): Berliner
	 * Mitternacht des Tages {@code datum} plus {@code tage}.
	 *
	 * Das Datum wird als Berliner Mitternacht gespeichert; der Ablauf wurde bis
	 * 10.12.2026 dagegen mit {@code Timestamp.valueOf(LocalDateTime)} in der
	 * Zeitzone der JVM gerechnet (Server: UTC) und lag damit 1 h (Winter) bzw.
	 * 2 h (Sommer) zu spät. Unabhängig von der JVM-Zone.
	 */
	public static Timestamp ablauf(LocalDate datum, int tage) {
		return Timestamp.from(datum.plusDays(tage).atStartOfDay(BERLIN).toInstant());
	}

	/**
	 * Ablauf eines automatisch vergebenen Kickpunkts (Listening-Event): dieselbe
	 * Berliner Uhrzeit {@code tage} Tage nach {@code jetzt}.
	 *
	 * Vorher wurde in der JVM-Zone (UTC) gerechnet: liegt eine Zeitumstellung
	 * dazwischen, verrutschte der Ablauf in Berliner Zeit um eine Stunde.
	 */
	public static Timestamp ablaufAb(Instant jetzt, int tage) {
		return Timestamp.from(jetzt.atZone(BERLIN).plusDays(tage).toInstant());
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
