package lostmanager.commands.discord.util;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lostmanager.commands.discord.util.GiveawayTeilnahme.Ergebnis;
import lostmanager.datawrapper.Giveaway;
import lostmanager.datawrapper.GiveawayEntry;
import lostmanager.datawrapper.GiveawayRegel;
import lostmanager.datawrapper.GiveawayRegel.Art;
import lostmanager.datawrapper.GiveawayRegel.Eintrag;
import lostmanager.datawrapper.GiveawayRegel.Regeln;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.interactions.components.selections.EntitySelectMenu;
import net.dv8tion.jda.api.interactions.components.selections.EntitySelectMenu.SelectTarget;

/**
 * {@code /giveaway restrict} und {@code block}: Auswahlmenü, Vorschau vor jedem Rauswurf, Setzen.
 *
 * Anlass (31.12.2026): Ein Host wollte mehrere Rollen erlauben, gab die erste an – und 166 von
 * 186 Teilnehmern waren sofort und endgültig draußen. Darum: alle Einträge in einem Zug, vor
 * einem Rauswurf fragen, Entfernte merken und zurückholen, sobald sie wieder dürfen.
 */
final class GiveawayAuswahl {

	private GiveawayAuswahl() {
	}

	enum Modus {
		RESTRICT("restrict", Art.ERLAUBT_NUTZER, Art.ERLAUBT_ROLLE), BLOCK("block", Art.SPERRE_NUTZER, Art.SPERRE_ROLLE);

		final String name;
		final Art nutzer;
		final Art rolle;

		Modus(String name, Art nutzer, Art rolle) {
			this.name = name;
			this.nutzer = nutzer;
			this.rolle = rolle;
		}
	}

	/** customId: giveaway_regelwahl_&lt;modus&gt;_&lt;giveaway&gt;_&lt;aufrufer&gt; */
	static final String MENUE = "giveaway_regelwahl_";
	private static final Pattern MENUE_ID = Pattern.compile("^" + MENUE + "(restrict|block)_(\\d{1,19})_(\\d{1,20})$");
	/** customId: Vorsatz + Kennung der Vorschau (die IDs selbst passten nicht in 100 Zeichen). */
	static final String JA = "giveaway_regelja_";
	static final String NEIN = "giveaway_regelnein_";

	/**
	 * Eine angezeigte, noch nicht bestätigte Änderung.
	 *
	 * @param geprueft alle, die beim Anzeigen teilnahmen
	 * @param gezeigt  davon die, die entfernt würden
	 */
	private record Vorschau(long giveawayId, String userId, Modus modus, List<Eintrag> eintraege, Regeln regeln,
			Set<String> geprueft, Set<String> gezeigt, long bis, AtomicBoolean verbraucht) {
	}

	/** Nur im Speicher: Nach einem Neustart gilt eine offene Vorschau als abgelaufen, gespeichert ist dann nichts. */
	private static final Map<String, Vorschau> OFFEN = new ConcurrentHashMap<>();
	static long gueltigMs = 15 * 60 * 1000L;

	private static final Object[] SCHLOESSER = new Object[32];
	static {
		for (int i = 0; i < SCHLOESSER.length; i++) {
			SCHLOESSER[i] = new Object();
		}
	}

	/** Regeländerungen desselben Giveaways nacheinander, damit Entfernen und Zurückholen sich nicht überholen. */
	static Object schloss(long giveawayId) {
		return SCHLOESSER[Math.floorMod(giveawayId, SCHLOESSER.length)];
	}

	// ─── Einstiege ──────────────────────────────────────────────────

	/** Nach deferReply und vorpruefen: Kurzweg über die Optionen, ohne Angabe das Menü. */
	static void starten(SlashCommandInteractionEvent event, Giveaway g, Modus modus) {
		OptionMapping nutzer = event.getOption("nutzer");
		OptionMapping rolle = event.getOption("rolle");
		String userId = event.getUser().getId();
		if (nutzer == null && rolle == null) {
			giveaway.antworten(event.getHook(), menueText(g, modus, event.getJDA()),
					menue(g.getId(), modus, userId));
			return;
		}
		weiter(event.getHook(), g, modus, userId, rolle != null ? List.of(rolle.getAsRole()) : List.of(),
				nutzer != null ? List.of(nutzer.getAsUser()) : List.of(), event.getJDA());
	}

	static ActionRow menue(long giveawayId, Modus modus, String userId) {
		return ActionRow.of(EntitySelectMenu
				.create(MENUE + modus.name + "_" + giveawayId + "_" + userId, EnumSet.of(SelectTarget.ROLE, SelectTarget.USER))
				.setPlaceholder(modus == Modus.RESTRICT ? "Wer darf teilnehmen?" : "Wer darf nicht teilnehmen?")
				.setRequiredRange(1, EntitySelectMenu.OPTIONS_MAX_AMOUNT).build());
	}

	private static String menueText(Giveaway g, Modus modus, JDA jda) {
		String text = modus == Modus.RESTRICT
				? "Wer darf bei **" + g.getPrize() + "** (ID " + g.getId() + ") teilnehmen?\n"
						+ "Wähle **alle** Rollen und Nutzer zusammen aus (bis 25). Teilnehmen darf dann, wer eine der Rollen hat oder selbst ausgewählt ist."
				: "Wen möchtest du bei **" + g.getPrize() + "** (ID " + g.getId() + ") sperren?\n"
						+ "Wähle alle Rollen und Nutzer zusammen aus (bis 25).";
		Regeln regeln = GiveawayRegel.laden(g.getId());
		if (modus == Modus.RESTRICT && regeln != null && regeln.beschraenkt()) {
			text += "\nSchon erlaubt: " + giveaway.erlaubteText(regeln, giveaway.guildVon(g, jda), jda, 600)
					+ " – deine Auswahl kommt dazu.";
		}
		return text + "\nWürde das jemanden aus der Teilnahme entfernen, frage ich vorher nach.";
	}

	/** Auswahl im Menü abgeschickt. */
	static void gewaehlt(EntitySelectInteractionEvent event) {
		Matcher m = MENUE_ID.matcher(event.getComponentId());
		if (!m.matches()) {
			event.reply("❌ Ungültiges Menü.").setEphemeral(true).queue();
			return;
		}
		Modus modus = m.group(1).equals(Modus.RESTRICT.name) ? Modus.RESTRICT : Modus.BLOCK;
		String userId = event.getUser().getId();
		if (!userId.equals(m.group(3))) {
			event.reply("❌ Das kann nur, wer den Befehl aufgerufen hat.").setEphemeral(true).queue();
			return;
		}
		long giveawayId = Long.parseLong(m.group(2));
		event.deferEdit().queue();
		InteractionHook hook = event.getHook();
		giveaway.imHintergrund(hook, () -> {
			Giveaway g = giveaway.vorpruefen(hook, userId, event.getMember(), giveawayId);
			if (g != null) {
				weiter(hook, g, modus, userId, event.getMentions().getRoles(), event.getMentions().getUsers(), event.getJDA());
			}
		});
	}

	/** „Ja, entfernen“ oder „Abbrechen“ unter der Vorschau. */
	static void knopf(ButtonInteractionEvent event) {
		boolean ja = event.getComponentId().startsWith(JA);
		Vorschau v = OFFEN.get(event.getComponentId().substring((ja ? JA : NEIN).length()));
		String userId = event.getUser().getId();
		if (v != null && !v.userId().equals(userId)) {
			event.reply("❌ Das kann nur, wer den Befehl aufgerufen hat.").setEphemeral(true).queue();
			return;
		}
		event.deferEdit().queue();
		InteractionHook hook = event.getHook();
		if (v == null || v.bis() < System.currentTimeMillis() && !v.verbraucht().get()) {
			giveaway.antworten(hook, "⌛ Diese Vorschau ist abgelaufen. Es wurde nichts geändert – ruf den Befehl einfach neu auf.");
			return;
		}
		if (!v.verbraucht().compareAndSet(false, true)) {
			return; // Doppelklick: der erste Klick schreibt die Antwort
		}
		giveaway.imHintergrund(hook, () -> {
			Giveaway g = giveaway.vorpruefen(hook, userId, event.getMember(), v.giveawayId());
			if (g == null) {
				return;
			}
			if (ja) {
				setzen(hook, g, v.modus(), userId, v.eintraege(), v, event.getJDA());
			} else {
				giveaway.antworten(hook, "Abgebrochen – es wurde nichts geändert, alle Teilnehmer sind noch dabei.");
			}
		});
	}

	private static void weiter(InteractionHook hook, Giveaway g, Modus modus, String userId, List<Role> rollen,
			List<User> nutzer, JDA jda) {
		Guild guild = giveaway.guildVon(g, jda);
		Set<Eintrag> eintraege = new LinkedHashSet<>();
		for (Role r : rollen) {
			String problem = giveaway.rollenProblem(r, guild, modus == Modus.RESTRICT);
			if (problem != null) {
				giveaway.antworten(hook, problem + "\nEs wurde nichts gespeichert. Wähle hier neu aus:",
						menue(g.getId(), modus, userId));
				return;
			}
			eintraege.add(new Eintrag(modus.rolle, r.getId()));
		}
		nutzer.forEach(u -> eintraege.add(new Eintrag(modus.nutzer, u.getId())));
		if (eintraege.isEmpty()) {
			giveaway.antworten(hook, "❌ Nichts ausgewählt. Wähle hier neu aus:", menue(g.getId(), modus, userId));
			return;
		}
		setzen(hook, g, modus, userId, List.copyOf(eintraege), null, jda);
	}

	// ─── Prüfen, fragen, setzen ─────────────────────────────────────

	/** Teilnehmer nach (künftigen) Regeln geprüft. Unbekannte zählen nicht als unpassend. */
	record Lage(Map<String, Ergebnis> ergebnisse) {
		List<String> unpassend() {
			return ergebnisse.entrySet().stream().filter(e -> !e.getValue().darf() && e.getValue() != Ergebnis.UNBEKANNT)
					.map(Map.Entry::getKey).toList();
		}

		int unbekannt() {
			return GiveawayTeilnahme.mit(ergebnisse, Ergebnis.UNBEKANNT).size();
		}
	}

	static Lage pruefen(Giveaway g, Regeln regeln, List<String> ids, JDA jda) {
		Guild guild = regeln.brauchtRollen() ? giveaway.guildVon(g, jda) : null;
		return new Lage(GiveawayTeilnahme.pruefeAlle(regeln, ids, id -> GiveawayTeilnahme.ausDiscord(guild, id)));
	}

	/**
	 * Setzt alle Einträge auf einmal und räumt danach einmal auf. Träfe das bestehende Teilnehmer,
	 * wird ohne Bestätigung NICHTS gespeichert, sondern gefragt.
	 *
	 * @param ja die bestätigte Vorschau oder null
	 */
	private static void setzen(InteractionHook hook, Giveaway g, Modus modus, String userId,
			List<Eintrag> eintraege, Vorschau ja, JDA jda) {
		long id = g.getId();
		Guild guild = giveaway.guildVon(g, jda);
		synchronized (schloss(id)) {
			Regeln vorher = GiveawayRegel.laden(id);
			List<String> teilnehmer = GiveawayEntry.laden(id);
			if (vorher == null || teilnehmer == null) {
				giveaway.antworten(hook, "❌ Die Datenbank antwortet gerade nicht. Nichts geändert – bitte erneut versuchen.");
				return;
			}
			Regeln neu = vorher.mit(eintraege);
			Lage lage = pruefen(g, neu, teilnehmer, jda);
			List<String> unpassend = lage.unpassend();

			// Nach der Bestätigung nur neu fragen, wenn jemand anders inzwischen Regeln geändert hat
			// und es dadurch weitere träfe.
			boolean fragen = ja == null ? !unpassend.isEmpty()
					: !vorher.equals(ja.regeln()) && !ja.gezeigt().containsAll(unpassend);
			if (fragen) {
				vorschauZeigen(hook, g, modus, userId, eintraege, vorher, neu, teilnehmer, lage, ja != null, guild, jda);
				return;
			}

			Set<Eintrag> eingetragen = GiveawayRegel.hinzufuegenAlle(id, eintraege, userId);
			if (eingetragen == null) {
				giveaway.antworten(hook, "❌ Fehler beim Speichern. Nichts geändert – bitte erneut versuchen.");
				return;
			}
			if (eingetragen.isEmpty()) {
				Giveaway jetzt = Giveaway.getById(id);
				if (jetzt == null || jetzt.isEnded()) {
					giveaway.antworten(hook, "❌ Das Giveaway ist gerade eben zu Ende gegangen. Nichts geändert.");
					return;
				}
			}

			// Kein Rauswurf ohne Vorschau: Wer schon dabei war, aber nicht angezeigt wurde (Rolle in der
			// Zwischenzeit verloren), bleibt eingetragen – die Auslosung prüft ohnehin jeden.
			Set<String> raus = new LinkedHashSet<>(unpassend);
			if (ja != null) {
				raus.removeIf(t -> ja.geprueft().contains(t) && !ja.gezeigt().contains(t));
			}
			int offen = lage.unbekannt() + unpassend.size() - raus.size();
			// Wer zwischen Prüfen und Speichern beitrat, kannte die Regel nicht (sonst greift beitreten()).
			List<String> danach = GiveawayEntry.laden(id);
			if (danach != null) {
				List<String> neue = new ArrayList<>(danach);
				neue.removeAll(lage.ergebnisse().keySet());
				Lage nachzuegler = pruefen(g, neu, neue, jda);
				raus.addAll(nachzuegler.unpassend());
				offen += nachzuegler.unbekannt();
			}
			List<String> entfernt = GiveawayEntry.entfernenUndMerken(id, raus);

			StringBuilder sb = new StringBuilder(gesetztText(modus, eintraege, eingetragen, vorher, neu, guild, jda));
			if (entfernt == null) {
				sb.append("\n⚠️ Die unpassenden Teilnehmer ließen sich gerade nicht austragen – die Auslosung lässt sie trotzdem aus.");
			} else if (entfernt.isEmpty()) {
				sb.append("\nKein bisheriger Teilnehmer wurde entfernt.");
			} else {
				sb.append("\nAus der Teilnahme entfernt (").append(entfernt.size()).append("): ")
						.append(giveaway.namensliste(entfernt, guild, jda, 600)).append("\nSie kommen mit ihrer alten Teilnahme zurück, sobald die Regeln sie wieder zulassen (`/giveaway ")
						.append(modus == Modus.BLOCK ? "unblock" : "unrestrict").append("`).");
			}
			sb.append(offenText(offen));
			Rueckkehr zurueck = modus == Modus.RESTRICT ? zurueckholen(g, jda) : Rueckkehr.NIEMAND;
			String z = zurueck.text(guild, jda, false);
			if (!z.isEmpty()) {
				sb.append("\n").append(z);
			}
			if (modus == Modus.BLOCK) {
				sb.append("\nDie Sperre sieht nur, wer das Giveaway verwaltet; Gesperrte erfahren es erst beim Klick auf „Teilnehmen“.");
			}
			giveaway.antworten(hook, sb.toString());
			if (modus == Modus.RESTRICT || entfernt != null && !entfernt.isEmpty()) {
				giveaway.editGiveawayMessage(g, jda, null);
			}
		}
	}

	private static void vorschauZeigen(InteractionHook hook, Giveaway g, Modus modus, String userId,
			List<Eintrag> eintraege, Regeln vorher, Regeln neu, List<String> teilnehmer, Lage lage, boolean erneut,
			Guild guild, JDA jda) {
		long jetzt = System.currentTimeMillis();
		OFFEN.values().removeIf(v -> v.bis() < jetzt);
		List<String> raus = lage.unpassend();
		String kennung = UUID.randomUUID().toString();
		OFFEN.put(kennung, new Vorschau(g.getId(), userId, modus, eintraege, vorher, Set.copyOf(teilnehmer),
				Set.copyOf(raus), jetzt + gueltigMs, new AtomicBoolean()));

		StringBuilder sb = new StringBuilder();
		if (erneut) {
			sb.append("ℹ️ Die Regeln wurden inzwischen von jemand anderem geändert, darum noch einmal:\n");
		}
		sb.append("⚠️ **Das entfernt ").append(raus.size()).append(" von ").append(teilnehmer.size())
				.append(" Teilnehmern:** ").append(giveaway.namensliste(raus, guild, jda, 900)).append("\n");
		if (modus == Modus.RESTRICT) {
			sb.append("Teilnehmen dürfte dann nur noch: ").append(giveaway.erlaubteText(neu, guild, jda, 400));
		} else {
			sb.append("Gesperrt würde: ").append(namen(eintraege, guild, jda, 400));
		}
		sb.append(offenText(lage.unbekannt()));
		sb.append("\n\n**Noch ist nichts gespeichert.**");
		if (modus == Modus.RESTRICT) {
			sb.append(" Fehlt noch eine Rolle? Brich ab und ruf `/giveaway restrict` ohne Rolle auf, dort wählst du alle auf einmal.");
		}
		giveaway.antworten(hook, sb.toString(),
				ActionRow.of(Button.danger(JA + kennung, "Ja, entfernen"), Button.secondary(NEIN + kennung, "Abbrechen")));
	}

	// ─── Zurückholen ────────────────────────────────────────────────

	/**
	 * @param wieder     zurückgeholt
	 * @param draussen   gemerkt, dürfen nach den geltenden Regeln aber noch nicht
	 * @param ungeprueft gemerkt, Rollen gerade nicht ladbar
	 */
	record Rueckkehr(List<String> wieder, int draussen, int ungeprueft, boolean fehler) {
		static final Rueckkehr NIEMAND = new Rueckkehr(List.of(), 0, 0, false);

		/** @param immer auch dann etwas sagen, wenn niemand zurückkam */
		String text(Guild guild, JDA jda, boolean immer) {
			if (fehler) {
				return "⚠️ Früher entfernte Teilnehmer ließen sich gerade nicht zurückholen; sie können selbst wieder auf „Teilnehmen“ klicken.";
			}
			List<String> zeilen = new ArrayList<>();
			if (!wieder.isEmpty()) {
				zeilen.add("↩️ Wieder dabei (" + wieder.size() + "): " + giveaway.namensliste(wieder, guild, jda, 500));
			} else if (immer) {
				zeilen.add("Von früher entfernten Teilnehmern kam niemand zurück.");
			}
			if (immer && draussen > 0) {
				zeilen.add(draussen + (draussen == 1 ? " Entfernter darf" : " Entfernte dürfen")
						+ " nach den übrigen Regeln weiter nicht teilnehmen.");
			}
			if (ungeprueft > 0) {
				zeilen.add("⚠️ " + ungeprueft + (ungeprueft == 1 ? " Entfernter ließ" : " Entfernte ließen")
						+ " sich gerade nicht prüfen und " + (ungeprueft == 1 ? "bleibt" : "bleiben")
						+ " vorerst draußen; ein eigener Klick auf „Teilnehmen“ geht jederzeit.");
			}
			return String.join("\n", zeilen);
		}
	}

	/** Holt alle durch Regeln Entfernten zurück, die nach den JETZT geltenden Regeln teilnehmen dürfen. */
	static Rueckkehr zurueckholen(Giveaway g, JDA jda) {
		Regeln regeln = GiveawayRegel.laden(g.getId());
		List<String> entfernte = GiveawayEntry.entfernte(g.getId());
		if (regeln == null || entfernte == null) {
			return new Rueckkehr(List.of(), 0, 0, true);
		}
		Lage lage = pruefen(g, regeln, entfernte, jda);
		List<String> wieder = GiveawayEntry.zurueckholen(g.getId(), GiveawayTeilnahme.berechtigte(lage.ergebnisse()));
		return wieder == null ? new Rueckkehr(List.of(), 0, 0, true)
				: new Rueckkehr(wieder, lage.unpassend().size(), lage.unbekannt(), false);
	}

	// ─── Texte ──────────────────────────────────────────────────────

	private static String offenText(int n) {
		return n <= 0 ? "" : "\n⚠️ " + n + (n == 1 ? " Teilnehmer ließ" : " Teilnehmer ließen")
				+ " sich nicht sicher prüfen und " + (n == 1 ? "bleibt" : "bleiben") + " eingetragen; die Auslosung prüft erneut.";
	}

	private static String gesetztText(Modus modus, List<Eintrag> eintraege, Set<Eintrag> eingetragen, Regeln vorher,
			Regeln neu, Guild guild, JDA jda) {
		List<Eintrag> schonDa = new ArrayList<>(eintraege);
		schonDa.removeAll(eingetragen);
		List<String> zeilen = new ArrayList<>();
		if (!eingetragen.isEmpty()) {
			String namen = namen(eingetragen, guild, jda, 350);
			zeilen.add(modus == Modus.BLOCK ? "✅ Gesperrt: " + namen
					: vorher.beschraenkt() ? "✅ Zur Erlaubt-Liste hinzugefügt: " + namen
							: "✅ Teilnahme ab jetzt nur für: " + namen);
		}
		if (!schonDa.isEmpty()) {
			zeilen.add((modus == Modus.BLOCK ? "ℹ️ Schon gesperrt: " : "ℹ️ Schon auf der Erlaubt-Liste: ")
					+ namen(schonDa, guild, jda, 250));
		}
		if (modus == Modus.RESTRICT) {
			if (vorher.beschraenkt()) {
				zeilen.add("Teilnehmen dürfen jetzt: " + giveaway.erlaubteText(neu, guild, jda, 300));
			}
			List<Eintrag> gesperrt = eintraege.stream().filter(e -> neu.gesperrteRollen().contains(e.zielId())
					|| neu.gesperrteNutzer().contains(e.zielId())).toList();
			if (!gesperrt.isEmpty()) {
				zeilen.add("⚠️ Zugleich gesperrt, und die Sperre geht vor: " + namen(gesperrt, guild, jda, 200));
			}
		}
		return String.join("\n", zeilen);
	}

	/** Rollen als Erwähnung (pingt in unseren Antworten nicht), Nutzer mit Namen. */
	private static String namen(Iterable<Eintrag> eintraege, Guild guild, JDA jda, int max) {
		List<String> teile = new ArrayList<>();
		for (Eintrag e : eintraege) {
			teile.add(e.art() == Art.SPERRE_ROLLE || e.art() == Art.ERLAUBT_ROLLE ? "<@&" + e.zielId() + ">"
					: giveaway.anzeigename(guild, jda, e.zielId()));
		}
		return giveaway.aufzaehlen(teile, max);
	}
}
