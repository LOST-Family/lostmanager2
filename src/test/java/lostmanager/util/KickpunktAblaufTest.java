package lostmanager.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.TimeZone;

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

	// ---- Ablauf beim Anlegen (10.12.2026): Berliner Zeit statt JVM-Zone ----

	private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	private static final String[] JVM_ZONEN = { "UTC", "Europe/Berlin", "America/New_York", "Asia/Tokyo" };

	private static Instant mitternacht(int j, int m, int t) {
		return LocalDate.of(j, m, t).atStartOfDay(BERLIN).toInstant();
	}

	/** Führt den Prüfblock einmal je JVM-Zone aus; die Zone der JVM darf nichts ändern. */
	private static void inJederZone(Runnable pruefung) {
		TimeZone vorher = TimeZone.getDefault();
		try {
			for (String z : JVM_ZONEN) {
				TimeZone.setDefault(TimeZone.getTimeZone(z));
				pruefung.run();
			}
		} finally {
			TimeZone.setDefault(vorher);
		}
	}

	@Test
	void ablaufLiegtAufBerlinerMitternacht() {
		inJederZone(() -> {
			// Winter (UTC+1): Mitternacht = 23:00 UTC des Vortags
			assertEquals(Instant.parse("2026-12-24T23:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 11, 25), 30).toInstant());
			// Sommer (UTC+2): Mitternacht = 22:00 UTC des Vortags
			assertEquals(Instant.parse("2026-08-13T22:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 7, 15), 30).toInstant());
		});
	}

	@Test
	void ablaufUeberDieZeitumstellung() {
		inJederZone(() -> {
			// Sommer -> Winter (25.10.2026): Datum mit UTC+2, Ablauf mit UTC+1
			assertEquals(mitternacht(2026, 11, 29), KickpunktAblauf.ablauf(LocalDate.of(2026, 10, 15), 45).toInstant());
			assertEquals(Instant.parse("2026-11-28T23:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 10, 15), 45).toInstant());
			// Winter -> Sommer (29.03.2026)
			assertEquals(Instant.parse("2026-04-08T22:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 3, 10), 30).toInstant());
			// Ablauf genau am Umstellungstag: Mitternacht liegt vor 02:00/03:00, also normal
			assertEquals(Instant.parse("2026-03-28T23:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 2, 27), 30).toInstant());
			assertEquals(Instant.parse("2026-10-24T22:00:00Z"), KickpunktAblauf.ablauf(LocalDate.of(2026, 9, 25), 30).toInstant());
			// 0 Tage: läuft zu Beginn des Tages selbst ab
			assertEquals(mitternacht(2026, 1, 1), KickpunktAblauf.ablauf(LocalDate.of(2026, 1, 1), 0).toInstant());
		});
	}

	/** Der alte Weg (Timestamp.valueOf in der JVM-Zone) lag auf dem Server genau 1 bzw. 2 h daneben. */
	@Test
	void alterWegLagInUtcZuSpaet() {
		TimeZone vorher = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			Instant alt = java.sql.Timestamp.valueOf(LocalDate.of(2026, 11, 25).atStartOfDay().plusDays(30)).toInstant();
			assertEquals(3600, alt.getEpochSecond() - KickpunktAblauf.ablauf(LocalDate.of(2026, 11, 25), 30).toInstant().getEpochSecond());
			alt = java.sql.Timestamp.valueOf(LocalDate.of(2026, 7, 15).atStartOfDay().plusDays(30)).toInstant();
			assertEquals(7200, alt.getEpochSecond() - KickpunktAblauf.ablauf(LocalDate.of(2026, 7, 15), 30).toInstant().getEpochSecond());
		} finally {
			TimeZone.setDefault(vorher);
		}
	}

	@Test
	void automatischerKickpunktBehaeltDieBerlinerUhrzeit() {
		inJederZone(() -> {
			// ohne Umstellung: genau n * 24 h
			Instant jetzt = Instant.parse("2026-12-01T05:00:00Z"); // 06:00 Berlin
			assertEquals(Instant.parse("2026-12-31T05:00:00Z"), KickpunktAblauf.ablaufAb(jetzt, 30).toInstant());
			// Sommer -> Winter: 06:00 Berlin bleibt 06:00 Berlin (UTC-Abstand 30 Tage + 1 h)
			jetzt = Instant.parse("2026-10-01T04:00:00Z"); // 06:00 Berlin (UTC+2)
			Instant ab = KickpunktAblauf.ablaufAb(jetzt, 30).toInstant();
			assertEquals(LocalDateTime.of(2026, 10, 31, 6, 0), LocalDateTime.ofInstant(ab, BERLIN));
			// Winter -> Sommer: ebenso
			jetzt = Instant.parse("2026-03-01T05:00:00Z"); // 06:00 Berlin (UTC+1)
			ab = KickpunktAblauf.ablaufAb(jetzt, 30).toInstant();
			assertEquals(LocalDateTime.of(2026, 3, 31, 6, 0), LocalDateTime.ofInstant(ab, BERLIN));
			// Saisonende-Kickpunkt um Mitternacht Berlin bleibt auf Mitternacht
			jetzt = mitternacht(2026, 10, 1);
			assertEquals(mitternacht(2026, 11, 15), KickpunktAblauf.ablaufAb(jetzt, 45).toInstant());
		});
	}

	/** Uhrzeit in der übersprungenen Stunde (29.03. 02:30): Java schiebt sie auf 03:30, kein Fehler. */
	@Test
	void automatischerKickpunktInDerUebersprungenenStunde() {
		Instant jetzt = Instant.parse("2026-02-27T01:30:00Z"); // 02:30 Berlin
		Instant ab = KickpunktAblauf.ablaufAb(jetzt, 30).toInstant();
		assertEquals(LocalDateTime.of(2026, 3, 29, 3, 30), LocalDateTime.ofInstant(ab, BERLIN));
	}
}
