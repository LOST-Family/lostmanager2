package lostmanager.legend;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import lostmanager.legend.LegendRegeln.Kampf;
import lostmanager.legend.LegendRegeln.Zuordnung;

class LegendRegelnTest {

	private static Kampf angriff(int sterne, int prozent, String zeit) {
		return new Kampf(true, sterne, prozent, Instant.parse(zeit));
	}

	private static Kampf verteidigung(int sterne, int prozent, String zeit) {
		return new Kampf(false, sterne, prozent, Instant.parse(zeit));
	}

	@Test
	void bonusStufenAbSeasonZweiOhneAchtAngriffe() {
		LegendRegeln.Bonus b = LegendRegeln.Bonus.aus("", "");
		LocalDate s1 = LocalDate.of(2026, 11, 29), s2 = LocalDate.of(2026, 11, 30);
		// Season 1 bleibt ohne Bonus, auch der letzte Tag.
		assertFalse(b.gilt(s1));
		assertEquals(0, b.punkte(s1, 320));
		// Höchste erreichte Stufe, nicht kumulativ.
		assertTrue(b.gilt(s2));
		assertEquals(0, b.punkte(s2, 239));
		assertEquals(2, b.punkte(s2, 240));
		assertEquals(4, b.punkte(s2, 260));
		assertEquals(7, b.punkte(s2, 299));
		assertEquals(12, b.punkte(s2, 300));
		assertEquals(20, b.punkte(s2, 320));
		assertEquals(20, b.punkte(s2, 335));
		assertEquals(0, b.punkte(s2, 0));
		assertEquals("ab 240 +2 · ab 260 +4 · ab 280 +7 · ab 300 +12 · ab 320 +20", b.text());
	}

	@Test
	void bonusStufenAusDerKonfiguration() {
		LocalDate s2 = LocalDate.of(2026, 11, 30);
		LegendRegeln.Bonus b = LegendRegeln.Bonus.aus("250=3; 300:+10, quatsch, 320=", "2026-12-01");
		assertEquals(Map.of(250, 3, 300, 10), b.stufen());
		assertEquals(0, b.punkte(s2, 320)); // erst ab 01.12.
		assertEquals(10, b.punkte(s2.plusDays(1), 320));
		assertEquals(3, b.punkte(s2.plusDays(1), 299));
		LegendRegeln.Bonus aus = LegendRegeln.Bonus.aus("aus", "");
		assertFalse(aus.gilt(s2));
		assertEquals(0, aus.punkte(s2, 320));
		// Unlesbares Datum: Standard (Season 2)
		assertEquals(LocalDate.of(2026, 11, 30), LegendRegeln.Bonus.aus("", "morgen").ab());
	}

	@Test
	void legendTagWechseltUmFuenfUhrUtc() {
		assertEquals(LocalDate.of(2026, 11, 16), LegendRegeln.legendTag(Instant.parse("2026-11-17T04:59:59Z")));
		assertEquals(LocalDate.of(2026, 11, 17), LegendRegeln.legendTag(Instant.parse("2026-11-17T05:00:00Z")));
		assertEquals(Instant.parse("2026-11-17T05:00:00Z"), LegendRegeln.tagesbeginn(LocalDate.of(2026, 11, 17)));
	}

	@Test
	void punkteSindAbgerundetesZehntel() {
		assertEquals(30, LegendRegeln.punkte(309));
		assertEquals(30, LegendRegeln.punkte(301));
		assertEquals(31, LegendRegeln.punkte(311));
		assertEquals(32, LegendRegeln.punkte(320));
		assertEquals(0, LegendRegeln.punkte(-5));
	}

	@Test
	void huntIstDieLigawocheAbDemDrittenMontag() {
		// Stefan: im November 16.–22.11.
		assertEquals(Instant.parse("2026-11-16T05:00:00Z"), LegendRegeln.huntStart(YearMonth.of(2026, 11)));
		assertEquals(Instant.parse("2026-11-23T05:00:00Z"), LegendRegeln.huntEnde(YearMonth.of(2026, 11)));
		assertEquals(Instant.parse("2026-12-21T05:00:00Z"), LegendRegeln.huntStart(YearMonth.of(2026, 12)));
		assertEquals(Instant.parse("2027-01-18T05:00:00Z"), LegendRegeln.huntStart(YearMonth.of(2027, 1)));
		assertTrue(LegendRegeln.laufenderHunt(Instant.parse("2026-11-16T15:00:00Z")).isPresent());
		assertTrue(LegendRegeln.laufenderHunt(Instant.parse("2026-11-23T04:59:00Z")).isPresent());
		assertFalse(LegendRegeln.laufenderHunt(Instant.parse("2026-11-23T05:00:00Z")).isPresent());
		assertFalse(LegendRegeln.laufenderHunt(Instant.parse("2026-11-16T04:59:00Z")).isPresent());
	}

	@Test
	void huntSaisonErkennen() {
		assertTrue(LegendWertung.istHuntSaison(1794805200L)); // 16.11.2026 05:00 UTC
		assertFalse(LegendWertung.istHuntSaison(1794200400L)); // 09.11.2026
		assertFalse(LegendWertung.istHuntSaison(0));
	}

	@Test
	void ausschlussGiltNurFuerDenGenanntenTag() {
		String k = "2026-11-16=#YP2JVC882, l8cu829q ;2026-11-20=#ABC";
		assertEquals(java.util.Set.of("#YP2JVC882", "#L8CU829Q"), LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 16), k));
		assertEquals(java.util.Set.of("#ABC"), LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 20), k));
		assertTrue(LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 17), k).isEmpty());
		assertTrue(LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 16), "").isEmpty());
		assertTrue(LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 16), "kaputt").isEmpty());
	}

	@Test
	void ausschlussMitSternGiltJedenTag() {
		String k = "*=#22Y2ULG9U, 8vpp22u2;2026-11-16=#ABC";
		assertEquals(java.util.Set.of("#22Y2ULG9U", "#8VPP22U2", "#ABC"), LegendRegeln.ausgeschlossen(LocalDate.of(2026, 11, 16), k));
		assertEquals(java.util.Set.of("#22Y2ULG9U", "#8VPP22U2"), LegendRegeln.ausgeschlossen(LocalDate.of(2026, 12, 1), k));
	}

	@Test
	void ohneBelohnungStandardregelUndKonfiguration() {
		LocalDate nov = LocalDate.of(2026, 11, 30), dez = LocalDate.of(2026, 12, 28);
		assertTrue(LegendRegeln.ohneBelohnung(nov, nov.plusDays(28), ""));
		assertFalse(LegendRegeln.ohneBelohnung(dez, dez.plusDays(28), ""));
		assertFalse(LegendRegeln.ohneBelohnung(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 30), null));
		assertTrue(LegendRegeln.ohneBelohnung(dez, dez.plusDays(28), "2026-12-28"));
		assertFalse(LegendRegeln.ohneBelohnung(nov, nov.plusDays(28), "2026-12-28"));
		assertFalse(LegendRegeln.ohneBelohnung(nov, nov.plusDays(28), "keine"));
	}

	@Test
	void reineAngriffeZaehlenVoll() {
		Zuordnung z = LegendRegeln.zuordnen(78, List.of(angriff(3, 100, "2026-11-16T12:49:00Z"),
				angriff(2, 98, "2026-11-16T12:52:00Z")), false, LegendRegeln.GROB);
		assertEquals(78, z.angriffspokale());
		assertEquals(2, z.angriffe());
		assertFalse(z.unsicher());
		assertEquals(-1, z.lernSterne());
	}

	@Test
	void einzelnerAngriffWirdStichprobe() {
		Zuordnung z = LegendRegeln.zuordnen(33, List.of(angriff(2, 93, "2026-11-16T12:49:00Z")), false,
				LegendRegeln.GROB);
		assertEquals(33, z.angriffspokale());
		assertEquals(2, z.lernSterne());
		assertEquals(93, z.lernProzent());
		assertEquals(33, z.lernPokale());
	}

	@Test
	void verteidigungZaehltNie() {
		// Legend I: Verteidigung kostet
		Zuordnung z = LegendRegeln.zuordnen(-16, List.of(verteidigung(2, 76, "2026-11-16T12:49:00Z")), false,
				LegendRegeln.GROB);
		assertEquals(0, z.angriffspokale());
		assertEquals(16, z.lernPokale()); // so viel hat der Angreifer bekommen
		// Legend II: Verteidigung bringt dem Verteidiger 40 minus Angreiferanteil
		z = LegendRegeln.zuordnen(9, List.of(verteidigung(2, 90, "2026-11-16T12:49:00Z")), true, LegendRegeln.GROB);
		assertEquals(0, z.angriffspokale());
		assertEquals(31, z.lernPokale());
	}

	@Test
	void gemischtesFensterWirdGeschaetztUndMarkiert() {
		LegendRegeln.Schaetzer fest = (ranked, sterne, prozent) -> 30;
		// Legend II: +40 Angriff, +10 Verteidigung (Angreifer bekam 30) = +50
		Zuordnung z = LegendRegeln.zuordnen(50, List.of(angriff(3, 100, "2026-11-16T12:49:00Z"),
				verteidigung(2, 95, "2026-11-16T12:50:00Z")), true, fest);
		assertEquals(40, z.angriffspokale());
		assertTrue(z.unsicher());
		// Legend I: +40 Angriff, -30 Verteidigung = +10
		z = LegendRegeln.zuordnen(10, List.of(angriff(3, 100, "2026-11-16T12:49:00Z"),
				verteidigung(2, 95, "2026-11-16T12:50:00Z")), false, fest);
		assertEquals(40, z.angriffspokale());
	}

	@Test
	void unplausibleWerteWerdenBegrenzt() {
		Zuordnung z = LegendRegeln.zuordnen(500, List.of(angriff(3, 100, "2026-11-16T12:49:00Z")), false,
				LegendRegeln.GROB);
		assertEquals(40, z.angriffspokale());
		assertTrue(z.unsicher());
		z = LegendRegeln.zuordnen(-20, List.of(angriff(0, 30, "2026-11-16T12:49:00Z")), false, LegendRegeln.GROB);
		assertEquals(0, z.angriffspokale());
	}

	@Test
	void angriffeUeberDenTageswechselWerdenAufgeteilt() {
		LegendRegeln.Schaetzer fest = (ranked, sterne, prozent) -> 40;
		Map<LocalDate, Integer> t = LegendRegeln.aufTageVerteilen(80,
				List.of(angriff(3, 100, "2026-11-17T04:58:00Z"), angriff(3, 100, "2026-11-17T05:02:00Z")), false,
				fest);
		assertEquals(40, t.get(LocalDate.of(2026, 11, 16)));
		assertEquals(40, t.get(LocalDate.of(2026, 11, 17)));
		t = LegendRegeln.aufTageVerteilen(37, List.of(angriff(3, 100, "2026-11-16T20:00:00Z")), false, fest);
		assertEquals(Map.of(LocalDate.of(2026, 11, 16), 37), t);
	}

	@Test
	void rolleWirdNurInVorwocheUndHuntWocheAbgeglichen() {
		// November 2026: Hunt 16.11. 05:00 bis 23.11. 05:00 UTC, Vorwoche ab 09.11. 05:00.
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2026-11-09T04:59:59Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-11-09T05:30:00Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-11-16T05:30:00Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-11-22T05:30:00Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-11-23T04:59:59Z")));
		// Der Abgleich am Montag nach dem Hunt (05:30) fällt weg – darum geht es.
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2026-11-23T05:00:00Z")));
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2026-11-23T05:30:00Z")));
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2026-12-14T04:59:59Z")));
		// Dezember: Hunt 21.–28.12., Vorwoche ab 14.12.
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-12-14T05:30:00Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2026-12-27T12:00:00Z")));
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2026-12-28T05:30:00Z")));
		// Über den Jahreswechsel: Januar-Hunt 18.–25.01.2027, Vorwoche ab 11.01.
		assertFalse(LegendRegeln.rollenFenster(Instant.parse("2027-01-01T12:00:00Z")));
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2027-01-11T05:30:00Z")));
		// Vorwoche, die im Vormonat beginnt: Hunt März 2027 ab 15.03.; Juni 2026 ab 15.06.
		assertTrue(LegendRegeln.rollenFenster(Instant.parse("2027-03-08T05:30:00Z")));
		// Jeder Tag eines Jahres: genau 14 Tage je Monat liegen im Fenster.
		int tage = 0;
		for (Instant t = Instant.parse("2027-01-01T05:30:00Z"); t.isBefore(Instant.parse("2028-01-01T00:00:00Z")); t = t
				.plusSeconds(86400)) {
			if (LegendRegeln.rollenFenster(t)) {
				tage++;
			}
		}
		assertEquals(12 * 14, tage);
	}

	@Test
	void rollenAusnahmenNehmenNurDiscordIds() {
		assertEquals(java.util.Set.of(), LegendRegeln.rollenAusnahmen(""));
		assertEquals(java.util.Set.of(), LegendRegeln.rollenAusnahmen(null));
		assertEquals(java.util.Set.of("516665333671788547"),
				LegendRegeln.rollenAusnahmen("516665333671788547 (Marc)"));
		assertEquals(java.util.Set.of("516665333671788547", "1283191994767642715"),
				LegendRegeln.rollenAusnahmen("516665333671788547,1283191994767642715; 516665333671788547"));
		// Zu kurze Zahlen oder Spieler-Tags sind keine Discord-IDs.
		assertEquals(java.util.Set.of(), LegendRegeln.rollenAusnahmen("12345, #2PP, 123456789012345678901"));
	}

	@Test
	void pdStandWartetAmMoeglichenSaisonendeAufDieNeueSaison() {
		long s1 = 1793595600L, s2 = 1796014800L; // Season 1 ab 02.11.2026, Season 2 ab 30.11.2026 (je 05:00 UTC)
		LocalDate letzter = LocalDate.of(2026, 11, 29);
		// So war es am 30.11.2026 um 05:08: Mehrheit noch in Season 1 -> jetzt warten statt „Punktestand“.
		assertEquals(LegendRegeln.PdStand.WARTEN,
				LegendRegeln.pdStand(s1, s1, letzter, Instant.parse("2026-11-30T05:08:00Z")));
		assertEquals(LegendRegeln.PdStand.WARTEN,
				LegendRegeln.pdStand(s1, null, letzter, Instant.parse("2026-11-30T06:29:59Z")));
		// Neue Saison erkannt: Endstand, egal wann.
		assertEquals(LegendRegeln.PdStand.ENDSTAND,
				LegendRegeln.pdStand(s1, s2, letzter, Instant.parse("2026-11-30T05:08:00Z")));
		assertEquals(LegendRegeln.PdStand.ENDSTAND,
				LegendRegeln.pdStand(s1, s2, letzter, Instant.parse("2026-11-30T05:40:00Z")));
		// Kommt sie in 90 Minuten nicht (Saison läuft länger, API träge): wie bisher Punktestand.
		assertEquals(LegendRegeln.PdStand.PUNKTESTAND,
				LegendRegeln.pdStand(s1, s1, letzter, Instant.parse("2026-11-30T06:30:00Z")));
		// Gewöhnliche Tage warten nie: mitten in der Woche, und volle Wochen vor der vierten.
		assertEquals(LegendRegeln.PdStand.PUNKTESTAND,
				LegendRegeln.pdStand(s1, s1, LocalDate.of(2026, 11, 28), Instant.parse("2026-11-29T05:08:00Z")));
		assertEquals(LegendRegeln.PdStand.PUNKTESTAND,
				LegendRegeln.pdStand(s1, s1, LocalDate.of(2026, 11, 22), Instant.parse("2026-11-23T05:08:00Z")));
		assertEquals(LegendRegeln.PdStand.PUNKTESTAND,
				LegendRegeln.pdStand(s2, s2, LocalDate.of(2026, 12, 5), Instant.parse("2026-12-06T05:08:00Z")));
		// Season 2: letzter Tag 27.12., Post am 28.12. – und eine fünfte Woche würde erneut warten.
		assertEquals(LegendRegeln.PdStand.WARTEN,
				LegendRegeln.pdStand(s2, s2, LocalDate.of(2026, 12, 27), Instant.parse("2026-12-28T05:08:00Z")));
		assertEquals(LegendRegeln.PdStand.WARTEN,
				LegendRegeln.pdStand(s2, s2, LocalDate.of(2027, 1, 3), Instant.parse("2027-01-04T05:08:00Z")));
	}
}
