package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

/**
 * Backlog 16.11.2026, Frage 2: welcher Anlass gerade hinter einem Event liegt.
 * Ohne DB und API (Typ und Dauer gesetzt, Clan als Attrappe).
 */
class VorigeFeuerzeitTest {

	private static long utc(int j, int m, int t, int h, int min) {
		return ZonedDateTime.of(j, m, t, h, min, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli();
	}

	private static ListeningEvent event(ListeningEvent.LISTENINGTYPE typ, long dauer) {
		return new ListeningEvent(1).setListeningType(typ).setDurationUntilEnd(dauer);
	}

	@Test
	void saisonendeIstDerLetzteMonatsanfang() {
		long jetzt = utc(2026, 12, 1, 0, 20);
		assertEquals(utc(2026, 12, 1, 0, 0),
				event(ListeningEvent.LISTENINGTYPE.SEASONEND, 0).getVorigeFeuerzeit(jetzt));
		// Erinnerung eine Woche vor Saisonende: voriger Anlass ist der 24.11.
		assertEquals(utc(2026, 11, 24, 0, 0),
				event(ListeningEvent.LISTENINGTYPE.SEASONEND, 7 * 86_400_000L).getVorigeFeuerzeit(jetzt));
	}

	@Test
	void clanspieleSindDerLetzte28Um13Uhr() {
		ZonedDateTime vorher = ZonedDateTime.of(2026, 11, 28, 12, 59, 0, 0, ZoneOffset.UTC);
		ZonedDateTime genau = vorher.withHour(13).withMinute(0);
		ZonedDateTime danach = vorher.withHour(13).withMinute(20);
		assertEquals(utc(2026, 10, 28, 13, 0), Clan.cgEndeVoriges(vorher));
		assertEquals(utc(2026, 11, 28, 13, 0), Clan.cgEndeVoriges(genau));
		assertEquals(utc(2026, 11, 28, 13, 0), Clan.cgEndeVoriges(danach));
		// das Gegenstück, wie getTimestamp() es nimmt: unverändert gegenüber vorher
		assertEquals(utc(2026, 11, 28, 13, 0), Clan.cgEndeNaechstes(vorher));
		assertEquals(utc(2026, 12, 28, 13, 0), Clan.cgEndeNaechstes(genau));
		assertEquals(utc(2027, 1, 28, 13, 0), Clan.cgEndeNaechstes(ZonedDateTime.of(2026, 12, 30, 9, 0, 0, 0,
				ZoneOffset.UTC)), "Jahreswechsel");
		assertEquals(utc(2026, 12, 28, 13, 0), Clan.cgEndeVoriges(ZonedDateTime.of(2027, 1, 5, 9, 0, 0, 0,
				ZoneOffset.UTC)), "Jahreswechsel rückwärts");
	}

	@Test
	void cwlTagNimmtDasEndeDesLetztenBeendetenKampftags() {
		long tagesende = utc(2026, 12, 7, 19, 30);
		Clan attrappe = new Clan("#2J8LYGUP0") {
			@Override
			public Long getCWLLetztesTagesendeMillis() {
				return tagesende;
			}
		};
		assertEquals(tagesende, event(ListeningEvent.LISTENINGTYPE.CWLDAY, 0).withCachedClan(attrappe)
				.getVorigeFeuerzeit(tagesende + 600_000L));
		assertEquals(tagesende - 3_600_000L, event(ListeningEvent.LISTENINGTYPE.CWLDAY, 3_600_000L)
				.withCachedClan(attrappe).getVorigeFeuerzeit(tagesende + 600_000L));
		Clan ersterTag = new Clan("#2J8LYGUP0") {
			@Override
			public Long getCWLLetztesTagesendeMillis() {
				return null;
			}
		};
		assertNull(event(ListeningEvent.LISTENINGTYPE.CWLDAY, 0).withCachedClan(ersterTag)
				.getVorigeFeuerzeit(tagesende), "erster Kampftag: kein voriger Anlass");
	}

	@Test
	void andereTypenUndStartausloeserHabenKeinen() {
		long jetzt = utc(2026, 12, 10, 12, 0);
		assertNull(event(ListeningEvent.LISTENINGTYPE.CW, 0).getVorigeFeuerzeit(jetzt),
				"CW: der beendete Krieg bleibt als warEnded stehen, normale Toleranz");
		assertNull(event(ListeningEvent.LISTENINGTYPE.FIXTIMEINTERVAL, 0).getVorigeFeuerzeit(jetzt));
		assertNull(event(ListeningEvent.LISTENINGTYPE.SEASONEND, -1).getVorigeFeuerzeit(jetzt), "Start-Auslöser");
	}
}
