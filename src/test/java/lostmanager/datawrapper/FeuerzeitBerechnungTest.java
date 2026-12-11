package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;

/**
 * Feuerzeit eines Listening Events ({@link ListeningEvent#getTimestamp(long)}) je Typ,
 * mit fester Uhr: Krieg, CWL-Tag, Raid (Ende aus der API, hier eine Clan-Attrappe),
 * Clanspiele (28. 13:00 in der JVM-Zone) und Saisonende (Monatsanfang UTC), über
 * Monats- und Jahresgrenzen und beide Zeitumstellungen. Ohne DB und API.
 */
class FeuerzeitBerechnungTest {

	private static final long STUNDE = 3_600_000L;
	private static final long TAG = 24 * STUNDE;

	private static long utc(int j, int m, int t, int h, int min) {
		return ZonedDateTime.of(j, m, t, h, min, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();
	}

	private static long berlin(int j, int m, int t, int h, int min) {
		return ZonedDateTime.of(j, m, t, h, min, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli();
	}

	/** Clan-Attrappe mit festen API-Endzeiten (null = gibt es gerade nicht). */
	private static Clan clan(Long cwEnde, Long cwlTagEnde, boolean raidLaeuft, Long raidEnde) {
		return new Clan("#FZCLAN1") {
			@Override
			public Long getCWEndTimeMillis() {
				return cwEnde;
			}

			@Override
			public Long getCWLDayEndTimeMillis() {
				return cwlTagEnde;
			}

			@Override
			public boolean RaidActive() {
				return raidLaeuft;
			}

			@Override
			public Long getRaidEndTimeMillis() {
				return raidEnde;
			}
		};
	}

	private static ListeningEvent event(ListeningEvent.LISTENINGTYPE typ, long dauer, Clan c) {
		return new ListeningEvent(1).setListeningType(typ).setDurationUntilEnd(dauer).setClanTag("#FZCLAN1")
				.withCachedClan(c);
	}

	private static ListeningEvent event(ListeningEvent.LISTENINGTYPE typ, long dauer) {
		return event(typ, dauer, clan(null, null, false, null));
	}

	/** Führt {@code r} mit einer anderen Standard-Zeitzone der JVM aus (Server: UTC). */
	private static void inZone(String zone, Runnable r) {
		TimeZone vorher = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone(zone));
			r.run();
		} finally {
			TimeZone.setDefault(vorher);
		}
	}

	@Test
	void kriegCwlTagUndRaidRechnenVomEndeDerApiZurueck() {
		long ende = utc(2026, 11, 13, 8, 0);
		Clan c = clan(ende, ende + TAG, true, ende + 2 * TAG);
		long jetzt = ende - 2 * TAG;
		assertEquals(ende, event(ListeningEvent.LISTENINGTYPE.CW, 0, c).getTimestamp(jetzt));
		assertEquals(ende - 2 * STUNDE, event(ListeningEvent.LISTENINGTYPE.CW, 2 * STUNDE, c).getTimestamp(jetzt));
		assertEquals(ende + TAG - 15 * 60_000L,
				event(ListeningEvent.LISTENINGTYPE.CWLDAY, 15 * 60_000L, c).getTimestamp(jetzt));
		assertEquals(ende + 2 * TAG - TAG, event(ListeningEvent.LISTENINGTYPE.RAID, TAG, c).getTimestamp(jetzt));
	}

	@Test
	void ohneLaufendenAnlassKeineFeuerzeit() {
		long jetzt = utc(2026, 12, 11, 12, 0);
		Clan nichts = clan(null, null, false, utc(2026, 12, 8, 7, 0));
		assertEquals(Long.MAX_VALUE, event(ListeningEvent.LISTENINGTYPE.CW, 0, nichts).getTimestamp(jetzt));
		assertEquals(Long.MAX_VALUE, event(ListeningEvent.LISTENINGTYPE.CWLDAY, 0, nichts).getTimestamp(jetzt));
		// Raid vorbei: das Ende des letzten Wochenendes darf nicht als "Tage überfällig" zählen
		assertEquals(Long.MAX_VALUE, event(ListeningEvent.LISTENINGTYPE.RAID, 0, nichts).getTimestamp(jetzt));
		// Raid läuft, aber die API liefert kein Ende
		assertEquals(Long.MAX_VALUE,
				event(ListeningEvent.LISTENINGTYPE.RAID, 0, clan(null, null, true, null)).getTimestamp(jetzt));
	}

	@Test
	void startausloeserHatKeineFeuerzeit() {
		long jetzt = utc(2026, 12, 11, 12, 0);
		Clan c = clan(jetzt + STUNDE, null, false, null);
		assertEquals(Long.MAX_VALUE, event(ListeningEvent.LISTENINGTYPE.CW, -1, c).getTimestamp(jetzt));
	}

	@Test
	void festerZeitpunktIstDieDauerSelbst() {
		long ziel = utc(2027, 1, 1, 0, 0);
		assertEquals(ziel, event(ListeningEvent.LISTENINGTYPE.FIXTIMEINTERVAL, ziel).getTimestamp(ziel - TAG));
	}

	@Test
	void cwlEndeHatKeineFeuerzeit() {
		// Stand 11.12.2026: getTimestamp kennt für CWLEND keinen Fall (Clan.getCWLEndTimeMillis
		// gäbe es), fireEvent auch nicht. Über die Website (ListeningEventService) lässt sich so
		// ein Event trotzdem anlegen; es feuert nie. Im Bericht unter „Nur gemeldet“.
		long cwlEnde = utc(2026, 12, 10, 8, 0);
		Clan c = new Clan("#FZCLAN1") {
			@Override
			public Long getCWLEndTimeMillis() {
				return cwlEnde;
			}
		};
		assertEquals(Long.MAX_VALUE, event(ListeningEvent.LISTENINGTYPE.CWLEND, 0, c).getTimestamp(cwlEnde - TAG));
	}

	@Test
	void feuerzeitWirdJeObjektNurEinmalBerechnet() {
		long ende = utc(2026, 11, 13, 8, 0);
		Clan c = clan(ende, null, false, null);
		ListeningEvent le = event(ListeningEvent.LISTENINGTYPE.CW, 0, c);
		assertEquals(ende, le.getTimestamp(ende - TAG));
		// Spätere Abfragen liefern den gemerkten Wert, auch wenn sich das Kriegsende verschoben hätte
		le.withCachedClan(clan(ende + STUNDE, null, false, null));
		assertEquals(ende, le.getTimestamp(ende - TAG));
		le.refreshData().setListeningType(ListeningEvent.LISTENINGTYPE.CW).setDurationUntilEnd(0L)
				.withCachedClan(clan(ende + STUNDE, null, false, null));
		assertEquals(ende + STUNDE, le.getTimestamp(ende - TAG), "refreshData vergisst die Feuerzeit");
	}

	// ---------------------------------------------------------------- Saisonende (UTC)

	@Test
	void saisonendeIstDerNaechsteMonatsanfangInUtc() {
		ListeningEvent.LISTENINGTYPE s = ListeningEvent.LISTENINGTYPE.SEASONEND;
		assertEquals(utc(2027, 1, 1, 0, 0), event(s, 0).getTimestamp(utc(2026, 12, 31, 23, 59)), "Jahreswechsel");
		assertEquals(utc(2027, 2, 1, 0, 0), event(s, 0).getTimestamp(utc(2027, 1, 1, 0, 0)),
				"genau am Monatsanfang zählt schon der nächste");
		// Berliner Neujahr 00:30 ist in UTC noch der 31.12.: die Saison ist dort noch nicht um
		assertEquals(utc(2027, 1, 1, 0, 0), event(s, 0).getTimestamp(berlin(2027, 1, 1, 0, 30)));
		// Eine Woche vorher, Februar mit 28 und 29 Tagen
		assertEquals(utc(2027, 2, 22, 0, 0), event(s, 7 * TAG).getTimestamp(utc(2027, 2, 10, 12, 0)));
		assertEquals(utc(2028, 2, 23, 0, 0), event(s, 7 * TAG).getTimestamp(utc(2028, 2, 10, 12, 0)));
	}

	@Test
	void saisonendeHaengtNichtAnDerJvmZone() {
		long jetzt = utc(2026, 10, 25, 1, 30); // Nacht der Zeitumstellung
		long[] ergebnis = new long[2];
		inZone("UTC", () -> ergebnis[0] = event(ListeningEvent.LISTENINGTYPE.SEASONEND, TAG).getTimestamp(jetzt));
		inZone("Europe/Berlin",
				() -> ergebnis[1] = event(ListeningEvent.LISTENINGTYPE.SEASONEND, TAG).getTimestamp(jetzt));
		assertEquals(utc(2026, 10, 31, 0, 0), ergebnis[0]);
		assertEquals(ergebnis[0], ergebnis[1]);
	}

	// ---------------------------------------------------------------- Clanspiele (JVM-Zone)

	@Test
	void clanspieleAmServerInUtc() {
		inZone("UTC", () -> {
			ListeningEvent.LISTENINGTYPE cs = ListeningEvent.LISTENINGTYPE.CS;
			assertEquals(utc(2026, 10, 28, 13, 0), event(cs, 0).getTimestamp(utc(2026, 10, 27, 10, 0)));
			assertEquals(utc(2026, 11, 28, 13, 0), event(cs, 0).getTimestamp(utc(2026, 10, 28, 13, 0)),
					"ab 13:00 gilt der Folgemonat");
			assertEquals(utc(2027, 1, 28, 13, 0), event(cs, 0).getTimestamp(utc(2026, 12, 29, 0, 0)), "Jahreswechsel");
			assertEquals(utc(2026, 10, 27, 13, 0), event(cs, TAG).getTimestamp(utc(2026, 10, 20, 0, 0)));
			// Februar: der 28. ist auch dort der letzte gemeinsame Tag
			assertEquals(utc(2027, 2, 28, 13, 0), event(cs, 0).getTimestamp(utc(2027, 2, 27, 0, 0)));
		});
	}

	@Test
	void clanspieleUeberDieZeitumstellungMitBerlinerJvm() {
		// Läuft die JVM in Berlin, ist es 13:00 Berliner Zeit, in beiden Hälften des Jahres.
		inZone("Europe/Berlin", () -> {
			ListeningEvent.LISTENINGTYPE cs = ListeningEvent.LISTENINGTYPE.CS;
			// 28.03.2027 ist selbst der Tag der Umstellung auf Sommerzeit (02:00 -> 03:00)
			assertEquals(berlin(2027, 3, 28, 13, 0), event(cs, 0).getTimestamp(utc(2027, 3, 1, 0, 0)));
			assertEquals(utc(2027, 3, 28, 11, 0), event(cs, 0).getTimestamp(utc(2027, 3, 1, 0, 0)));
			// Oktober 2026: Umstellung am 25., der 28. ist schon Winterzeit
			assertEquals(utc(2026, 10, 28, 12, 0), event(cs, 0).getTimestamp(utc(2026, 10, 1, 0, 0)));
			// Eine Dauer ist eine Dauer: 3 Tage vor dem 28.03. 13:00 MESZ ist 25.03. 12:00 MEZ
			assertEquals(berlin(2027, 3, 25, 12, 0), event(cs, 3 * TAG).getTimestamp(utc(2027, 3, 1, 0, 0)));
		});
	}

	@Test
	void clanspielZeitpunktLiegtNachDemFensterEnde() {
		// Die Auswertung (handleClanGamesEvent) nimmt das Fenster aus ClanGamesWindow (28. 12:00
		// Berlin). Der Feuerzeitpunkt mit Dauer 0 muss in jeder JVM-Zone danach liegen, sonst
		// würde ein laufendes Fenster ausgewertet.
		for (String zone : new String[] { "UTC", "Europe/Berlin" }) {
			inZone(zone, () -> {
				for (int monat = 1; monat <= 12; monat++) {
					long jetzt = utc(2027, monat, 1, 0, 0);
					long feuer = event(ListeningEvent.LISTENINGTYPE.CS, 0).getTimestamp(jetzt);
					lostmanager.util.ClanGamesWindow fenster = lostmanager.util.ClanGamesWindow
							.currentOrPrevious(feuer);
					assertTrue(feuer >= fenster.getEndMillis(), zone + " Monat " + monat);
					assertEquals(String.format("2027-%02d", monat), fenster.getKey(), zone + " Monat " + monat);
				}
			});
		}
	}

	@Test
	void clanspielErinnerungMitLangemVorlaufWertetNichtDenVormonatAus() {
		// Erinnerung 7 Tage vor dem 28. 13:00: feuert am 21. 13:00 UTC, vor Fensterbeginn
		// (22. 07:00 Berlin). Vorher bekam sie das Fenster des Vormonats - schon vorbei, also
		// lief sie als dessen Endauswertung (Kickpunkt-Event: zweite Strafe für den Vormonat).
		inZone("UTC", () -> {
			for (long dauer : new long[] { 7 * TAG, 6 * TAG + 9 * STUNDE, 10 * TAG }) {
				long feuer = event(ListeningEvent.LISTENINGTYPE.CS, dauer).getTimestamp(utc(2026, 11, 1, 0, 0));
				lostmanager.util.ClanGamesWindow f = ListeningEvent.clanGamesFenster(feuer, dauer);
				assertEquals("2026-11", f.getKey(), "Dauer " + dauer);
				assertEquals("2026-10", lostmanager.util.ClanGamesWindow.currentOrPrevious(feuer).getKey(),
						"der alte Weg (currentOrPrevious(jetzt)) traf den Vormonat");
				assertTrue(feuer < f.getEndMillis(), "Erinnerung, keine Endauswertung");
			}
			// Dauer 0 (und kurze Vorläufe) unverändert: das Fenster des Monats, schon beendet
			long feuer = event(ListeningEvent.LISTENINGTYPE.CS, 0).getTimestamp(utc(2026, 11, 1, 0, 0));
			assertEquals("2026-11", ListeningEvent.clanGamesFenster(feuer, 0).getKey());
			assertTrue(feuer >= ListeningEvent.clanGamesFenster(feuer, 0).getEndMillis());
			assertEquals(lostmanager.util.ClanGamesWindow.currentOrPrevious(feuer - STUNDE).getKey(),
					ListeningEvent.clanGamesFenster(feuer - STUNDE, STUNDE).getKey());
		});
	}

	@Test
	void saisonErinnerungAmMonatsanfangWertetNichtDenVormonatAus() {
		// 30d vor dem Ende eines 30-Tage-Monats = 1. 00:00 UTC, mitten in der 12-h-Nachfrist
		// des Saisonwechsels. Vorher: Vormonat, schon vorbei -> dessen Endauswertung.
		ListeningEvent.LISTENINGTYPE s = ListeningEvent.LISTENINGTYPE.SEASONEND;
		long[][] faelle = { { 30 * TAG, utc(2026, 11, 2, 0, 0) }, { 28 * TAG, utc(2027, 2, 3, 0, 0) },
				{ 30 * TAG + 18 * STUNDE, utc(2026, 12, 5, 0, 0) } };
		String[] erwartet = { "2026-11", "2027-02", "2026-12" };
		for (int i = 0; i < faelle.length; i++) {
			long dauer = faelle[i][0];
			long feuer = event(s, dauer).getTimestamp(faelle[i][1]);
			java.time.YearMonth saison = ListeningEvent.saisonFuer(feuer, dauer);
			assertEquals(erwartet[i], saison.toString(), "Dauer " + dauer);
			assertTrue(feuer < lostmanager.util.SeasonUtil.seasonEnd(saison).getTime(), "Erinnerung, Saison läuft");
			assertNotEquals(erwartet[i], lostmanager.util.SeasonUtil.evaluatedSeason(feuer).toString(),
					"der alte Weg traf den Vormonat");
		}
		// Dauer 0 am Monatsanfang (auch 30 min verspätet nachgeholt) bleibt die beendete Saison
		assertEquals("2026-11", ListeningEvent.saisonFuer(utc(2026, 12, 1, 0, 30), 0).toString());
		assertEquals("2026-11", ListeningEvent.saisonFuer(utc(2026, 11, 24, 0, 0), 7 * TAG).toString());
	}

	@Test
	void vorigeUndNaechsteFeuerzeitSindNachbarn() {
		// Über ein ganzes Jahr stündlich: der vorige Anlass liegt nie in der Zukunft, der nächste
		// nie in der Vergangenheit (Dauer 0), und zwischen beiden liegt genau ein Monat.
		for (String zone : new String[] { "UTC", "Europe/Berlin" }) {
			inZone(zone, () -> {
				for (long jetzt = utc(2026, 1, 1, 0, 0); jetzt < utc(2027, 1, 1, 0, 0); jetzt += STUNDE) {
					for (ListeningEvent.LISTENINGTYPE typ : new ListeningEvent.LISTENINGTYPE[] {
							ListeningEvent.LISTENINGTYPE.CS, ListeningEvent.LISTENINGTYPE.SEASONEND }) {
						long naechste = event(typ, 0).getTimestamp(jetzt);
						long vorige = event(typ, 0).getVorigeFeuerzeit(jetzt);
						String wo = zone + " " + typ + " " + Instant.ofEpochMilli(jetzt);
						assertTrue(vorige <= jetzt, wo);
						assertTrue(naechste > jetzt, wo);
						ZonedDateTime v = Instant.ofEpochMilli(vorige).atZone(ZoneId.systemDefault());
						ZonedDateTime n = Instant.ofEpochMilli(naechste).atZone(ZoneId.systemDefault());
						if (typ == ListeningEvent.LISTENINGTYPE.CS) {
							assertEquals(v.plusMonths(1).toInstant(), n.toInstant(), wo);
						} else {
							assertEquals(v.withZoneSameInstant(ZoneOffset.UTC).plusMonths(1).toInstant(),
									n.toInstant(), wo);
						}
					}
				}
			});
		}
	}
}
