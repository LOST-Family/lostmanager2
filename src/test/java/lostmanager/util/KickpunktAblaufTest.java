package lostmanager.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

class KickpunktAblaufTest {

	private static OffsetDateTime t(String s) {
		return OffsetDateTime.parse(s);
	}

	@Test
	void jahresTippfehlerWandertMit() {
		// der echte Fall: als 07.12.2026 angelegt (Ablauf 06.02.2027), auf 2025 korrigiert
		OffsetDateTime neu = KickpunktAblauf.mitDatumVerschoben(t("2026-12-06T23:00:00Z"), t("2027-02-06T00:00:00Z"),
				LocalDate.of(2025, 12, 7));
		assertEquals(t("2026-02-06T00:00:00Z"), neu);
	}

	@Test
	void gleicherTagAendertNichts() {
		OffsetDateTime ablauf = t("2026-10-20T00:00:00Z");
		assertEquals(ablauf,
				KickpunktAblauf.mitDatumVerschoben(t("2026-08-30T22:00:00Z"), ablauf, LocalDate.of(2026, 8, 31)));
	}

	@Test
	void einTagZurueckUndVor() {
		assertEquals(t("2026-10-19T00:00:00Z"), KickpunktAblauf.mitDatumVerschoben(t("2026-08-30T22:00:00Z"),
				t("2026-10-20T00:00:00Z"), LocalDate.of(2026, 8, 30)));
		assertEquals(t("2026-10-23T00:00:00Z"), KickpunktAblauf.mitDatumVerschoben(t("2026-08-30T22:00:00Z"),
				t("2026-10-20T00:00:00Z"), LocalDate.of(2026, 9, 3)));
	}

	@Test
	void zeitumstellungVerrutschtDieUhrzeitNicht() {
		// Ablauf 20.10. 02:00 Berlin (Sommerzeit) -> 10 Tage später liegt in der Winterzeit,
		// soll aber wieder 02:00 Berliner Zeit sein (= 01:00 UTC)
		OffsetDateTime neu = KickpunktAblauf.mitDatumVerschoben(t("2026-08-31T22:00:00Z"), t("2026-10-20T00:00:00Z"),
				LocalDate.of(2026, 9, 11));
		assertEquals(t("2026-10-30T01:00:00Z"), neu);
	}

	@Test
	void automatischerKickpunktMitUhrzeit() {
		// Automatik legt mit Uhrzeit an; der Tag zählt, die Uhrzeit des Ablaufs bleibt
		OffsetDateTime neu = KickpunktAblauf.mitDatumVerschoben(t("2026-12-01T18:30:00Z"), t("2026-12-31T18:30:00Z"),
				LocalDate.of(2026, 11, 29));
		assertEquals(t("2026-12-29T18:30:00Z"), neu);
	}

	@Test
	void fehlendeWerteBleiben() {
		assertNull(KickpunktAblauf.mitDatumVerschoben(t("2026-12-01T18:30:00Z"), null, LocalDate.of(2026, 11, 29)));
		OffsetDateTime ablauf = t("2026-12-31T18:30:00Z");
		assertEquals(ablauf, KickpunktAblauf.mitDatumVerschoben(null, ablauf, LocalDate.of(2026, 11, 29)));
		assertEquals(ablauf, KickpunktAblauf.mitDatumVerschoben(t("2026-12-01T18:30:00Z"), ablauf, null));
	}

	/** Neuer Kickpunkt: Ablauf liegt auf Berliner Mitternacht, egal in welcher Zone die JVM läuft. */
	@Test
	void neuerAblaufBerlinerMitternachtUnabhaengigVonJvmZone() {
		java.util.TimeZone vorher = java.util.TimeZone.getDefault();
		try {
			for (String zone : new String[] { "UTC", "Europe/Berlin", "America/New_York" }) {
				java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone));
				// Winter: 10.12.2026 + 30 Tage = 09.01.2027 00:00 Berlin = 08.01. 23:00 UTC
				assertEquals(java.time.Instant.parse("2027-01-08T23:00:00Z"),
						KickpunktAblauf.ablauf(LocalDate.of(2026, 12, 10), 30).toInstant(), zone);
				// über die Umstellung auf Winterzeit (25.10.2026): trotzdem Mitternacht
				assertEquals(java.time.Instant.parse("2026-11-13T23:00:00Z"),
						KickpunktAblauf.ablauf(LocalDate.of(2026, 10, 15), 30).toInstant(), zone);
				assertEquals(java.time.Instant.parse("2026-08-13T22:00:00Z"),
						KickpunktAblauf.ablauf(LocalDate.of(2026, 7, 15), 30).toInstant(), zone);
			}
		} finally {
			java.util.TimeZone.setDefault(vorher);
		}
	}
}
