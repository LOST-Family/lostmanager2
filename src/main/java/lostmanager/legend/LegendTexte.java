package lostmanager.legend;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;


/**
 * Die Posts in ⭐┋perfect-day-results und 🏆┋trophy-hunt-results, im Format,
 * das Stefan am 16.11.2026 um 14:56 UTC im Kanal trophy-hunt-planung abgesegnet hat
 * („die nachrichten sind jetzt sehr gut“), ergänzt um die Näherungszeile.
 */
public final class LegendTexte {

	static final DateTimeFormatter DATUM = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	static final DateTimeFormatter TAG_MONAT = DateTimeFormatter.ofPattern("dd.MM.");
	private static final int DISCORD_GRENZE = 2000;
	static final String TRENNER = "━━━━━━━━━━━━━━━━━━━━━━";

	private LegendTexte() {
	}

	/** Eine Zeile der Perfect-Day-Rangliste. */
	public record PdZeile(String name, int gesamt, int gestern, boolean gesternUnvollstaendig, int bonusGestern) {
		/** Ohne Bonus (Season 1). */
		public PdZeile(String name, int gesamt, int gestern, boolean gesternUnvollstaendig) {
			this(name, gesamt, gestern, gesternUnvollstaendig, 0);
		}
	}

	/** Eine Zeile der Trophy-Hunt-Auswertung. */
	public record HuntZeile(String name, int pokale, boolean gesperrt, boolean unvollstaendig) {
	}

	static String rangZeichen(int platz) {
		return switch (platz) {
		case 1 -> "🥇";
		case 2 -> "🥈";
		case 3 -> "🥉";
		default -> platz + ".";
		};
	}

	static String name(String roh) {
		// Selbst maskieren: MarkdownSanitizer lässt einzelne * und _ stehen, die dann
		// mit dem Fettdruck um den Namen zusammen Unsinn ergeben.
		String n = roh == null || roh.isBlank() ? "?" : roh;
		return n.replaceAll("([\\\\*_~`|])", "\\\\$1");
	}

	/**
	 * Perfect-Day-Rangliste, sortiert übergeben.
	 *
	 * @param stand       Datum, unter dem der Stand steht (der Tag des Posts)
	 * @param endstand    letzter Tag der Saison – dann „Endstand“
	 * @param ohneBelohnung Saison läuft ohne Belohnung weiter
	 */
	public static List<String> perfectDay(List<PdZeile> zeilen, LocalDate stand, boolean endstand,
			boolean ohneBelohnung) {
		return perfectDay(zeilen, stand, endstand, ohneBelohnung, null);
	}

	/**
	 * @param bonusStufen Stufen für die Fußzeile ({@link LegendRegeln.Bonus#text()}),
	 *                    {@code null} = ohne Bonus (Season 1: Text wie bisher)
	 */
	public static List<String> perfectDay(List<PdZeile> zeilen, LocalDate stand, boolean endstand,
			boolean ohneBelohnung, String bonusStufen) {
		List<String> kopf = new ArrayList<>();
		kopf.add("# 🏆 LOST Family · Perfect Day Battle 🏆");
		kopf.add("-# " + (endstand ? "Endstand der Legend-Saison · " : "Punktestand ") + stand.format(DATUM));
		if (ohneBelohnung) {
			kopf.add("-# Diese Legend-Saison wird weiter gezählt, aber ohne Belohnung.");
		}
		kopf.add("### 🏆 Rangliste");

		List<String> liste = new ArrayList<>();
		boolean stern = false;
		for (int i = 0; i < zeilen.size(); i++) {
			PdZeile z = zeilen.get(i);
			String gestern = (z.gestern() >= 0 ? "+" : "") + z.gestern() + (z.gesternUnvollstaendig() ? "*" : "")
					+ (z.bonusGestern() > 0 ? ", davon +" + z.bonusGestern() + " Bonus" : "");
			stern |= z.gesternUnvollstaendig();
			liste.add("> " + rangZeichen(i + 1) + " **" + name(z.name()) + "** – " + z.gesamt() + " (" + gestern + ")");
		}

		List<String> fuss = new ArrayList<>();
		if (bonusStufen == null || bonusStufen.isBlank()) {
			fuss.add("-# Gesamtpunkte inklusive gestern, in der Klammer die Punkte von gestern. Nur Legend 1, "
					+ "Angriffspokale ÷ 10, abgerundet.");
		} else {
			fuss.add("-# Gesamtpunkte inklusive gestern, in der Klammer die Punkte von gestern samt Bonus. Nur Legend 1, "
					+ "Angriffspokale ÷ 10, abgerundet, dazu je Tag der Bonus der höchsten erreichten Stufe: "
					+ bonusStufen + ".");
		}
		fuss.add("-# Automatisch ermittelt (Näherung), bitte Screenshots der Tagesübersicht aufheben."
				+ (stern ? " * = Tag nicht vollständig erfasst, fehlende Angriffe bitte per Screenshot melden." : ""));
		fuss.add(TRENNER);
		fuss.add("Weiter pushen und dranbleiben! ⚔️");
		return zerlegen(kopf, liste, fuss);
	}

	/**
	 * Trophy-Hunt-Auswertung. {@code zeilen} sortiert (meiste Pokale zuerst),
	 * höchstens zehn. {@code sieger} = Indizes der Gewinner in {@code zeilen}: einer
	 * = Gewinner, mehrere = Gleichstand (1vs1 entscheidet), keiner = niemand
	 * teilnahmeberechtigt.
	 */
	public static List<String> trophyHunt(List<HuntZeile> zeilen, List<Integer> sieger, LocalDate wocheVon,
			LocalDate wocheBis, LocalDate einspruchBis) {
		return trophyHunt(zeilen, sieger, wocheVon, wocheBis, einspruchBis, "");
	}

	/** Wie oben, mit Ping der Rolle {@code rolle} in einer Zeile ganz oben (leer = ohne). */
	public static List<String> trophyHunt(List<HuntZeile> zeilen, List<Integer> sieger, LocalDate wocheVon,
			LocalDate wocheBis, LocalDate einspruchBis, String rolle) {
		List<String> kopf = new ArrayList<>();
		if (!rolle.isEmpty()) {
			kopf.add("<@&" + rolle + ">");
		}
		kopf.add("# 🏆 LOST Family · Trophy Hunt Legend 2 🏆");
		String von = wocheVon.getMonth() == wocheBis.getMonth() ? wocheVon.getDayOfMonth() + "."
				: wocheVon.format(TAG_MONAT);
		kopf.add("-# Auswertung Woche " + von + "–" + wocheBis.format(DATUM));
		boolean stern = false;
		if (sieger.size() == 1) {
			HuntZeile s = zeilen.get(sieger.get(0));
			stern |= s.unvollstaendig();
			kopf.add("### 🥇 Gewinner: **" + name(s.name()) + "** mit " + s.pokale() + " Angriffspokalen"
					+ (s.unvollstaendig() ? "*" : ""));
		} else if (sieger.size() > 1) {
			List<String> namen = new ArrayList<>();
			for (int i : sieger) {
				namen.add("**" + name(zeilen.get(i).name()) + "**");
			}
			kopf.add("### 🥇 Gleichstand: " + String.join(" und ", namen) + " mit " + zeilen.get(sieger.get(0)).pokale()
					+ " Angriffspokalen – ein 1vs1 (Best of 3) entscheidet");
		}

		List<String> liste = new ArrayList<>();
		for (int i = 0; i < zeilen.size(); i++) {
			if (sieger.size() == 1 && sieger.get(0) == i) {
				continue;
			}
			HuntZeile z = zeilen.get(i);
			stern |= z.unvollstaendig();
			liste.add("> " + rangZeichen(i + 1) + " **" + name(z.name()) + "** – " + z.pokale()
					+ (z.unvollstaendig() ? "*" : "")
					+ (z.gesperrt() ? " · Vormonatssieger, für die Belohnung gesperrt" : ""));
		}

		List<String> fuss = new ArrayList<>();
		if (sieger.size() == 1) {
			// Wortlaut wie Stefans November-Ergebnis (24.11.2026)
			fuss.add("## 🎁 Gewinner");
			fuss.add("> 🥇 Glückwunsch an **" + name(zeilen.get(sieger.get(0)).name())
					+ "**, du hast den **Gold Pass (GP)** gewonnen! 🎉");
			fuss.add("> 🎫 Mach dafür bitte ein Orga-Ticket in " + ORGA_TICKET + " auf.");
			fuss.add("> ⛔ Als Gewinner bist du beim **nächsten** Trophy Hunt für den GP gesperrt und kannst erst beim "
					+ "**übernächsten** Event wieder gewinnen.");
		} else if (sieger.size() > 1) {
			fuss.add("## 🎁 Gewinn");
			fuss.add("> 🥇 Wer das 1vs1 gewinnt, bekommt den **Gold Pass (GP)**. Macht dafür bitte ein Orga-Ticket in "
					+ ORGA_TICKET + " auf.");
		}
		fuss.add("-# Es zählen nur Angriffspokale, keine aus Verteidigungen. Einspruchsfrist bis "
				+ einspruchBis.format(DATUM)
				+ ": Stimmen eure Werte nicht, schickt uns bis dahin Screenshots von eurer tatsächlichen Off.");
		fuss.add("-# Automatisch aus dem Pokalverlauf ermittelt (Näherung)." + (stern ? " * nicht vollständig erfasst." : ""));
		fuss.add(TRENNER);
		fuss.add("Danke an alle fürs Mitmachen! 🎉 Wir sehen uns beim nächsten Trophy Hunt wieder. ⚔️");
		return zerlegen(kopf, liste, fuss);
	}

	static final String PFEIL = "<:arrowBlue:1069305112452931786>";
	static final String PEPE = "<:Pepe_Love:1117480436608802976>";
	static final String ORGA_TICKET = "<#1125390132007149701>";
	private static final String[] ZIFFERN = { "1️⃣", "2️⃣", "3️⃣", "4️⃣", "5️⃣", "6️⃣", "7️⃣", "8️⃣", "9️⃣", "🔟" };

	/**
	 * Season-Abschluss im Perfect-Day-Kanal, im Format der Season-1-Nachricht
	 * (1576903393224687657, von Stefan am 30.11.2026 freigegeben).
	 *
	 * @param pings         Discord-IDs, gepingt in einer Zeile ganz oben
	 * @param nummer        Nummer der abgeschlossenen Season
	 * @param zeilen        Endstand, sortiert
	 * @param sieger        Namen auf Platz 1 (mehrere = echter Gleichstand nach
	 *                      Punkten, Perfect Days und Angriffspokalen)
	 * @param ohneBelohnung die abgeschlossene Season lief ohne Belohnung – dann
	 *                      kein Gewinner, kein Gold Pass
	 * @param neuOhne       die neue Season läuft ohne Belohnung
	 * @param neuBonus      Bonusstufen der neuen Season ({@code 240 → +2 · …}),
	 *                      {@code null} = ohne Bonus
	 */
	public static List<String> saisonAbschluss(List<String> pings, int nummer, List<PdZeile> zeilen,
			List<String> sieger, boolean ohneBelohnung, boolean neuOhne, String neuBonus) {
		return saisonAbschluss(pings, nummer, zeilen, sieger, ohneBelohnung, neuOhne, neuBonus, List.of());
	}

	/**
	 * Wie oben; {@code gesperrt} (je Zeile, darf kürzer sein) markiert Vorsaison-Sieger,
	 * die vor dem Gewinner stehen und für den Gold Pass gesperrt sind.
	 */
	public static List<String> saisonAbschluss(List<String> pings, int nummer, List<PdZeile> zeilen,
			List<String> sieger, boolean ohneBelohnung, boolean neuOhne, String neuBonus, List<Boolean> gesperrt) {
		List<String> kopf = new ArrayList<>();
		StringBuilder ping = new StringBuilder();
		for (String id : pings) {
			String p = "<@" + id + ">";
			if (ping.length() > 0 && ping.length() + 1 + p.length() > DISCORD_GRENZE - 100) {
				kopf.add(ping.toString());
				ping.setLength(0);
			}
			ping.append(ping.length() > 0 ? " " : "").append(p);
		}
		if (ping.length() > 0) {
			kopf.add(ping.toString());
			kopf.add("");
		}
		kopf.add("# 🏆 LOST FAMILY · Perfect Day Battle – Season " + nummer + " beendet");
		kopf.add("-# Die " + nummer + ". Season ist vorbei, hier ist der Endstand!"
				+ (ohneBelohnung ? " Diese Season lief ohne Belohnung." : ""));
		kopf.add("");
		kopf.add("## 📊 Rangliste");

		List<String> liste = new ArrayList<>();
		for (int i = 0; i < zeilen.size(); i++) {
			PdZeile z = zeilen.get(i);
			String sperre = i < gesperrt.size() && gesperrt.get(i)
					? " · Vorsaison-Sieger, für den Gold Pass gesperrt" : "";
			if (i < 3) {
				liste.add("> " + rangZeichen(i + 1) + " **" + name(z.name()) + "** → **" + z.gesamt() + "**" + sperre);
			} else {
				liste.add("> " + (i < ZIFFERN.length ? ZIFFERN[i] : (i + 1) + ".") + " " + name(z.name()) + " → "
						+ z.gesamt() + sperre);
			}
		}

		List<String> fuss = new ArrayList<>();
		if (!ohneBelohnung && !sieger.isEmpty()) {
			fuss.add("");
			fuss.add("## 🎁 Gewinner");
			if (sieger.size() == 1) {
				fuss.add("> 🥇 Glückwunsch an **" + name(sieger.get(0))
						+ "**, du hast den **Gold Pass (GP)** gewonnen! 🎉");
				fuss.add("> 🎫 Mach dafür bitte ein Orga-Ticket in " + ORGA_TICKET + " auf.");
				fuss.add("> ⛔ Als Gewinner bist du in der **nächsten** Season für den GP gesperrt und kannst erst in der "
						+ "**übernächsten** wieder gewinnen.");
			} else {
				List<String> namen = new ArrayList<>();
				for (String n : sieger) {
					namen.add("**" + name(n) + "**");
				}
				fuss.add("> 🥇 Gleichstand an der Spitze: " + String.join(" und ", namen)
						+ " – gleich viele Punkte, Perfect Days und Angriffspokale! 🎉");
				fuss.add("> 🎫 Macht bitte ein Orga-Ticket in " + ORGA_TICKET
						+ " auf, die Orga klärt dort, wie der **Gold Pass (GP)** vergeben wird.");
			}
		}
		fuss.add("");
		fuss.add("## 🔄 Season " + (nummer + 1) + " startet jetzt");
		fuss.add("> " + PFEIL + " Die nächste Season läuft ab sofort, alle starten wieder bei 0.");
		if (neuBonus != null && !neuBonus.isBlank()) {
			fuss.add("> " + PFEIL + " Tagespunkte = Angriffspokale ÷ 10 + Bonuspunkte");
			fuss.add("> " + neuBonus);
		}
		if (neuOhne) {
			fuss.add("> " + PFEIL + " Diese Season wird gezählt, aber ohne Belohnung.");
		}
		fuss.add("");
		fuss.add(TRENNER);
		fuss.add("");
		fuss.add("Danke an alle, die mitgemacht haben! 💪 Weiter pushen und holt euch Season " + (nummer + 1) + "! "
				+ PEPE);
		return zerlegen(kopf, liste, fuss);
	}

	/** Teilt auf mehrere Nachrichten auf, statt etwas abzuschneiden. */
	static List<String> zerlegen(List<String> kopf, List<String> liste, List<String> fuss) {
		List<String> alle = new ArrayList<>(kopf);
		alle.addAll(liste);
		alle.addAll(fuss);
		List<String> nachrichten = new ArrayList<>();
		StringBuilder aktuell = new StringBuilder();
		for (String zeile : alle) {
			if (aktuell.length() > 0 && aktuell.length() + 1 + zeile.length() > DISCORD_GRENZE) {
				nachrichten.add(aktuell.toString());
				aktuell.setLength(0);
			}
			if (aktuell.length() > 0) {
				aktuell.append('\n');
			}
			aktuell.append(zeile);
		}
		if (aktuell.length() > 0) {
			nachrichten.add(aktuell.toString());
		}
		return nachrichten;
	}
}
