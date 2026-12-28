package lostmanager.legend;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import lostmanager.legend.LegendTexte.HuntZeile;
import lostmanager.legend.LegendTexte.PdZeile;

/** Das Format, das Stefan am 16.11.2026 abgesegnet hat. */
class LegendTexteTest {

	@Test
	void perfectDayWieAbgestimmt() {
		List<String> t = LegendTexte.perfectDay(List.of(new PdZeile("Spieler A", 393, 29, false),
				new PdZeile("Spieler B", 376, 28, false), new PdZeile("Spieler C", 372, 27, false),
				new PdZeile("Spieler D", 371, 26, false)), LocalDate.of(2026, 11, 17), false, false);
		assertEquals(1, t.size());
		String s = t.get(0);
		assertTrue(s.startsWith("# 🏆 LOST Family · Perfect Day Battle 🏆\n-# Punktestand 17.11.2026\n### 🏆 Rangliste\n"
				+ "> 🥇 **Spieler A** – 393 (+29)\n> 🥈 **Spieler B** – 376 (+28)\n"
				+ "> 🥉 **Spieler C** – 372 (+27)\n> 4. **Spieler D** – 371 (+26)\n"
				+ "-# Gesamtpunkte inklusive gestern, in der Klammer die Punkte von gestern. Nur Legend 1, "
				+ "Angriffspokale ÷ 10, abgerundet.\n"), s);
		assertTrue(s.endsWith("━━━━━━━━━━━━━━━━━━━━━━\nWeiter pushen und dranbleiben! ⚔️"));
		assertTrue(s.contains("Näherung"));
		assertFalse(s.contains("* = Tag"));
		assertTrue(s.contains("\n-# Automatisch ermittelt (Näherung), bitte Screenshots der Tagesübersicht aufheben.\n"), s);
	}

	@Test
	void perfectDayMarkiertTeilerfassungEndstandUndOhneBelohnung() {
		String s = String.join("\n", LegendTexte.perfectDay(List.of(new PdZeile("A_b*c", 10, 3, true)),
				LocalDate.of(2026, 11, 30), true, true));
		assertTrue(s.contains("Endstand der Legend-Saison · 30.11.2026"));
		assertTrue(s.contains("ohne Belohnung"));
		assertTrue(s.contains("– 10 (+3*)"));
		assertTrue(s.contains("**A\\_b\\*c**"), s);
		assertTrue(s.contains("-# Automatisch ermittelt (Näherung), bitte Screenshots der Tagesübersicht aufheben."
				+ " * = Tag nicht vollständig erfasst, fehlende Angriffe bitte per Screenshot melden."), s);
	}

	@Test
	void perfectDayMitBonusInKlammerUndFusszeile() {
		String s = String.join("\n", LegendTexte.perfectDay(List.of(new PdZeile("A", 70, 52, false, 20),
				new PdZeile("B", 30, 24, true, 0)), LocalDate.of(2026, 12, 1), false, false,
				LegendRegeln.Bonus.aus("", "").text()));
		assertTrue(s.contains("> 🥇 **A** – 70 (+52, davon +20 Bonus)\n"), s);
		assertTrue(s.contains("> 🥈 **B** – 30 (+24*)\n"), s);
		assertTrue(s.contains("-# Gesamtpunkte inklusive gestern, in der Klammer die Punkte von gestern samt Bonus. "
				+ "Nur Legend 1, Angriffspokale ÷ 10, abgerundet, dazu je Tag der Bonus der höchsten erreichten Stufe: "
				+ "ab 240 +2 · ab 260 +4 · ab 280 +7 · ab 300 +12 · ab 320 +20.\n"), s);
	}

	@Test
	void langeListenWerdenGeteiltNichtGekappt() {
		List<PdZeile> z = new ArrayList<>();
		for (int i = 0; i < 80; i++) {
			z.add(new PdZeile("Spieler mit langem Namen " + i, 400 - i, 20, false));
		}
		List<String> t = LegendTexte.perfectDay(z, LocalDate.of(2026, 11, 17), false, false);
		assertTrue(t.size() > 1);
		for (String n : t) {
			assertTrue(n.length() <= 2000);
		}
		String alles = String.join("\n", t);
		assertTrue(alles.contains("Spieler mit langem Namen 79"));
	}

	@Test
	void trophyHuntWieAbgestimmt() {
		String s = String.join("\n", LegendTexte.trophyHunt(List.of(new HuntZeile("Spieler A", 1100, false, false),
				new HuntZeile("Spieler B", 1040, false, false), new HuntZeile("Spieler C", 985, false, false),
				new HuntZeile("Spieler D", 940, false, false)), List.of(0), LocalDate.of(2026, 11, 16),
				LocalDate.of(2026, 11, 22), LocalDate.of(2026, 11, 29)));
		assertTrue(s.startsWith("# 🏆 LOST Family · Trophy Hunt Legend 2 🏆\n-# Auswertung Woche 16.–22.11.2026\n"
				+ "### 🥇 Gewinner: **Spieler A** mit 1100 Angriffspokalen\n> 🥈 **Spieler B** – 1040\n"
				+ "> 🥉 **Spieler C** – 985\n> 4. **Spieler D** – 940\n"
				+ "## 🎁 Gewinner\n> 🥇 Glückwunsch an **Spieler A**, du hast den **Gold Pass (GP)** gewonnen! 🎉\n"
				+ "> 🎫 Mach dafür bitte ein Orga-Ticket in <#1125390132007149701> auf.\n"
				+ "> ⛔ Als Gewinner bist du beim **nächsten** Trophy Hunt für den GP gesperrt und kannst erst beim "
				+ "**übernächsten** Event wieder gewinnen.\n"
				+ "-# Es zählen nur Angriffspokale, keine aus Verteidigungen. Einspruchsfrist bis 29.11.2026: "
				+ "Stimmen eure Werte nicht, schickt uns bis dahin Screenshots von eurer tatsächlichen Off.\n"), s);
		assertTrue(s.endsWith("━━━━━━━━━━━━━━━━━━━━━━\nDanke an alle fürs Mitmachen! 🎉 "
				+ "Wir sehen uns beim nächsten Trophy Hunt wieder. ⚔️"));
	}

	@Test
	void trophyHuntSperreUndGleichstand() {
		String s = String.join("\n", LegendTexte.trophyHunt(List.of(new HuntZeile("Alt", 1200, true, false),
				new HuntZeile("B", 1100, false, false), new HuntZeile("C", 1000, false, false)), List.of(1),
				LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 13)));
		assertTrue(s.contains("Woche 30.11.–06.12.2026"));
		assertTrue(s.contains("Gewinner: **B** mit 1100"));
		assertTrue(s.contains("> 🥇 **Alt** – 1200 · Vormonatssieger, für die Belohnung gesperrt"));
		assertTrue(s.contains("> 🥉 **C** – 1000"));
		s = String.join("\n", LegendTexte.trophyHunt(List.of(new HuntZeile("B", 1100, false, false),
				new HuntZeile("C", 1100, false, false)), List.of(0, 1), LocalDate.of(2026, 11, 16),
				LocalDate.of(2026, 11, 22), LocalDate.of(2026, 11, 29)));
		assertTrue(s.contains("Gleichstand: **B** und **C** mit 1100 Angriffspokalen – ein 1vs1 (Best of 3) entscheidet"));
		assertFalse(s.contains("Glückwunsch an den Gewinner"));
	}

	/** Die Season-1-Nachricht vom 30.11.2026 (1576903393224687657), Zeichen für Zeichen. */
	@Test
	void saisonAbschlussWieSeasonEins() {
		String[][] roh = { { "Vendetta", "761" }, { "LOST★stefan", "727" }, { "Pyro", "718" }, { "Paul", "716" },
				{ "Die Zerstörung", "685" }, { "ᗰöᒪᗰツ", "648" }, { "幸Relaxo走", "648" }, { "ᗰᑌᒪᗰッ", "632" },
				{ "KANE", "344" }, { "LOST★Nicholas", "335" }, { "NAKKEMANO", "309" }, { "Abendstern⚜️", "299" },
				{ "MAZE RUNNER", "293" }, { "rene", "256" }, { "Biercapitan", "168" }, { "not Sweaty", "136" },
				{ "ᗰᘎᒪᗰツ", "119" }, { "bankzy", "23" } };
		List<PdZeile> zeilen = new ArrayList<>();
		for (String[] r : roh) {
			zeilen.add(new PdZeile(r[0], Integer.parseInt(r[1]), 0, false));
		}
		List<String> t = LegendTexte.saisonAbschluss(List.of("111111", "222222"), 1, zeilen, List.of("Vendetta"),
				false, false, LegendRegeln.Bonus.aus("", "").pfeilText());
		assertEquals(1, t.size());
		String erwartet = "<@111111> <@222222>\n\n"
				+ "# 🏆 LOST FAMILY · Perfect Day Battle – Season 1 beendet\n"
				+ "-# Die 1. Season ist vorbei, hier ist der Endstand!\n\n"
				+ "## 📊 Rangliste\n"
				+ "> 🥇 **Vendetta** → **761**\n> 🥈 **LOST★stefan** → **727**\n> 🥉 **Pyro** → **718**\n"
				+ "> 4️⃣ Paul → 716\n> 5️⃣ Die Zerstörung → 685\n> 6️⃣ ᗰöᒪᗰツ → 648\n> 7️⃣ 幸Relaxo走 → 648\n"
				+ "> 8️⃣ ᗰᑌᒪᗰッ → 632\n> 9️⃣ KANE → 344\n> 🔟 LOST★Nicholas → 335\n> 11. NAKKEMANO → 309\n"
				+ "> 12. Abendstern⚜️ → 299\n> 13. MAZE RUNNER → 293\n> 14. rene → 256\n> 15. Biercapitan → 168\n"
				+ "> 16. not Sweaty → 136\n> 17. ᗰᘎᒪᗰツ → 119\n> 18. bankzy → 23\n\n"
				+ "## 🎁 Gewinner\n"
				+ "> 🥇 Glückwunsch an **Vendetta**, du hast den **Gold Pass (GP)** gewonnen! 🎉\n"
				+ "> 🎫 Mach dafür bitte ein Orga-Ticket in <#1125390132007149701> auf.\n"
				+ "> ⛔ Als Gewinner bist du in der **nächsten** Season für den GP gesperrt und kannst erst in der "
				+ "**übernächsten** wieder gewinnen.\n\n"
				+ "## 🔄 Season 2 startet jetzt\n"
				+ "> <:arrowBlue:1069305112452931786> Die nächste Season läuft ab sofort, alle starten wieder bei 0.\n"
				+ "> <:arrowBlue:1069305112452931786> Tagespunkte = Angriffspokale ÷ 10 + Bonuspunkte\n"
				+ "> 240 → +2 · 260 → +4 · 280 → +7 · 300 → +12 · 320 → +20\n\n"
				+ "━━━━━━━━━━━━━━━━━━━━━━\n\n"
				+ "Danke an alle, die mitgemacht haben! 💪 Weiter pushen und holt euch Season 2! "
				+ "<:Pepe_Love:1117480436608802976>";
		assertEquals(erwartet, t.get(0));
	}

	@Test
	void saisonAbschlussSperrhinweisNurVorDemGewinner() {
		List<PdZeile> zeilen = List.of(new PdZeile("Alt", 90, 0, false), new PdZeile("Neu", 80, 0, false),
				new PdZeile("Alt2", 70, 0, false));
		String s = String.join("\n", LegendTexte.saisonAbschluss(List.of(), 3, zeilen, List.of("Neu"), false, false,
				null, List.of(true, false, true)));
		assertTrue(s.contains("**Alt** → **90** · Vorsaison-Sieger, für den Gold Pass gesperrt"), s);
		assertTrue(s.contains("Glückwunsch an **Neu**"), s);
		// Gleichstand: kein Sperrsatz unter dem Gewinner
		s = String.join("\n", LegendTexte.saisonAbschluss(List.of(), 3, zeilen, List.of("Neu", "X"), false, false, null));
		assertFalse(s.contains("⛔"), s);
	}

	@Test
	void saisonAbschlussGleichstandOhneBelohnungUndVielePings() {
		List<PdZeile> zeilen = List.of(new PdZeile("A_b", 50, 0, false), new PdZeile("B", 50, 0, false));
		String s = String.join("\n", LegendTexte.saisonAbschluss(List.of("1"), 3, zeilen, List.of("A_b", "B"), false,
				true, null));
		assertTrue(s.contains("Gleichstand an der Spitze: **A\\_b** und **B**"), s);
		assertTrue(s.contains("Season 3 beendet") && s.contains("Season 4 startet jetzt"), s);
		assertTrue(s.contains("ohne Belohnung") && !s.contains("Bonuspunkte"), s);
		assertFalse(s.contains("Glückwunsch an"));

		// Abgeschlossene Season ohne Belohnung: kein Gewinner, kein Gold Pass.
		s = String.join("\n", LegendTexte.saisonAbschluss(List.of(), 2, zeilen, List.of("A_b"), true, false, null));
		assertFalse(s.contains("Gold Pass") || s.contains("Gewinner"), s);
		assertTrue(s.startsWith("# 🏆"), s);
		assertTrue(s.contains("Diese Season lief ohne Belohnung."));

		// 150 Pings: keine Nachricht über 2000 Zeichen, alle Pings oben, keiner fehlt.
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < 150; i++) {
			ids.add(String.valueOf(100000000000000000L + i));
		}
		List<String> t = LegendTexte.saisonAbschluss(ids, 1, zeilen, List.of("A_b"), false, false, null);
		for (String n : t) {
			assertTrue(n.length() <= 2000, "zu lang: " + n.length());
		}
		String alles = String.join("\n", t);
		for (String id : ids) {
			assertTrue(alles.indexOf("<@" + id + ">") < alles.indexOf("# 🏆"));
		}
	}
}
