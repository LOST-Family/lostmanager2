package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.GiveawayRegel.Regeln;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;

/** Befehlsdefinition und reine Hilfen von /giveaway (setprize, block, unblock, restrict, unrestrict). */
class GiveawayBefehlTest {

	@Test
	void hoechstens25UnterbefehleUndDiscordGrenzen() {
		SlashCommandData b = giveaway.befehl();
		List<SubcommandData> subs = b.getSubcommands();
		assertTrue(subs.size() <= 25, "Discord erlaubt höchstens 25 Unterbefehle, sind " + subs.size());
		Set<String> namen = new HashSet<>();
		for (SubcommandData s : subs) {
			assertTrue(namen.add(s.getName()), "doppelt: " + s.getName());
			assertTrue(s.getName().matches("[a-z_]{1,32}"), s.getName());
			assertTrue(s.getDescription().length() <= 100, s.getName() + ": Beschreibung zu lang");
			assertTrue(s.getOptions().size() <= 25);
			boolean optionalGesehen = false;
			for (OptionData o : s.getOptions()) {
				assertTrue(o.getName().matches("[a-z_]{1,32}"), o.getName());
				assertTrue(o.getDescription().length() <= 100, s.getName() + "/" + o.getName() + ": Beschreibung zu lang");
				if (!o.isRequired()) {
					optionalGesehen = true;
				} else {
					assertFalse(optionalGesehen, s.getName() + ": Pflichtoption nach optionaler (Discord lehnt ab)");
				}
			}
		}
		assertTrue(namen.containsAll(Set.of("create", "end", "setwinners", "setduration", "participants", "list", "reroll",
				"addparticipant", "removeparticipant", "setprize", "block", "unblock", "restrict", "unrestrict")));
	}

	@Test
	void neueOptionenWieBeschrieben() {
		SlashCommandData b = giveaway.befehl();
		assertOption(b, "create", "rolle", OptionType.ROLE, false);
		assertOption(b, "setprize", "prize", OptionType.STRING, true);
		assertEquals(200, finde(b, "setprize", "prize").getMaxLength());
		assertOption(b, "block", "nutzer", OptionType.USER, false);
		assertOption(b, "block", "rolle", OptionType.ROLE, false);
		assertOption(b, "unblock", "eintrag", OptionType.STRING, true);
		assertTrue(finde(b, "unblock", "eintrag").isAutoComplete());
		assertOption(b, "restrict", "rolle", OptionType.ROLE, false);
		assertOption(b, "restrict", "nutzer", OptionType.USER, false);
		assertOption(b, "unrestrict", "nutzer", OptionType.USER, false);
		assertOption(b, "unrestrict", "rolle", OptionType.ROLE, false);
	}

	static OptionData finde(SlashCommandData b, String sub, String opt) {
		return b.getSubcommands().stream().filter(s -> s.getName().equals(sub)).findFirst().orElseThrow().getOptions()
				.stream().filter(o -> o.getName().equals(opt)).findFirst().orElseThrow(() -> new AssertionError(sub + "/" + opt));
	}

	static void assertOption(SlashCommandData b, String sub, String opt, OptionType typ, boolean pflicht) {
		OptionData o = finde(b, sub, opt);
		assertEquals(typ, o.getType(), sub + "/" + opt);
		assertEquals(pflicht, o.isRequired(), sub + "/" + opt);
	}

	/** Jeder registrierte Unterbefehl hat einen Zweig im Verteiler (sonst „Unbekannter Subcommand“). */
	@Test
	void jederUnterbefehlHatEinenZweig() throws Exception {
		String quelle = Files.readString(Path.of("src/main/java/lostmanager/commands/discord/util/giveaway.java"));
		for (SubcommandData s : giveaway.befehl().getSubcommands()) {
			assertTrue(quelle.contains("case \"" + s.getName() + "\" ->"), "kein Zweig für " + s.getName());
		}
	}

	/** Bot.java registriert genau diese Definition (keine zweite, abweichende Kopie). */
	@Test
	void botRegistriertDieDefinition() throws Exception {
		String bot = Files.readString(Path.of("src/main/java/lostmanager/Bot.java"));
		assertTrue(bot.contains("lostmanager.commands.discord.util.giveaway.befehl()"));
		assertFalse(bot.contains("Commands.slash(\"giveaway\""));
	}

	/**
	 * Die EINE Prüfstelle: alle vier Wege (Knopf, addparticipant, Ziehung, Reroll) laufen über
	 * beitreten()/berechtigteFuerZiehung(), und die über GiveawayTeilnahme.pruefe.
	 */
	@Test
	void eineEinzigePruefstelle() throws Exception {
		String q = Files.readString(Path.of("src/main/java/lostmanager/commands/discord/util/giveaway.java"));
		assertEquals(2, zaehle(q, "beitreten(giveawayId, discordId,"), "Knopf + addparticipant");
		assertEquals(2, zaehle(q, "berechtigteFuerZiehung(giveaway, entries,"), "Ziehung + Reroll");
		// außerhalb der Prüfstelle wird nirgends selbst eingetragen
		assertEquals(1, zaehle(q, "GiveawayEntry.addEntry("), "nur in beitreten()");
		// ausgewertet wird nur über GiveawayTeilnahme: beitreten (vor/nach dem Eintrag), Ziehung (Nachladen)
		assertEquals(3, zaehle(q, "GiveawayTeilnahme.pruefe("));
		assertEquals(1, zaehle(q, "GiveawayTeilnahme.pruefeAlle("), "Ziehung");
		String a = Files.readString(Path.of("src/main/java/lostmanager/commands/discord/util/GiveawayAuswahl.java"));
		assertEquals(1, zaehle(a, "GiveawayTeilnahme.pruefeAlle("), "Vorschau, Aufräumen, Zurückholen: alle über pruefen()");
		assertEquals(0, zaehle(a, "GiveawayTeilnahme.pruefe("));
		for (String quelle : List.of(q, a)) {
			assertFalse(quelle.contains("erlaubteRollen().contains(") || quelle.contains("erlaubteNutzer().contains("),
					"Erlaubnis wird nur in GiveawayTeilnahme ausgewertet");
		}
	}

	@Test
	void menueHaeltDiscordGrenzen() {
		for (GiveawayAuswahl.Modus m : GiveawayAuswahl.Modus.values()) {
			var menue = (net.dv8tion.jda.api.interactions.components.selections.EntitySelectMenu) GiveawayAuswahl
					.menue(Long.MAX_VALUE, m, "99999999999999999999").getComponents().get(0);
			assertTrue(menue.getId().length() <= 100, menue.getId());
			assertEquals(1, menue.getMinValues());
			assertEquals(25, menue.getMaxValues());
			assertEquals(2, menue.getEntityTypes().size(), "Rollen und Nutzer in einem Menü");
		}
		assertTrue((GiveawayAuswahl.NEIN + java.util.UUID.randomUUID()).length() <= 100);
	}

	@Test
	void embedFeldBleibtUnter1024() {
		Set<String> ids = new java.util.LinkedHashSet<>();
		for (int i = 0; i < 100; i++) {
			ids.add(String.valueOf(9200000000000200000L + i));
		}
		String s = giveaway.erlaubteErwaehnungen(new Regeln(Set.of(), Set.of(), ids, ids), 1000);
		assertTrue(s.length() <= 1024 && s.endsWith("weitere"), s.length() + "");
		assertEquals("<@&1>, <@2>", giveaway.erlaubteErwaehnungen(new Regeln(Set.of("8"), Set.of("9"), Set.of("1"), Set.of("2")), 1000));
	}

	static int zaehle(String s, String teil) {
		int n = 0;
		for (int i = s.indexOf(teil); i >= 0; i = s.indexOf(teil, i + 1)) {
			n++;
		}
		return n;
	}

	@Test
	void keinePings() {
		assertTrue(giveaway.KEINE_PINGS.isEmpty());
	}

	@Test
	void eintragLesen() {
		assertArrayEquals(new String[] { "nutzer", "920000000000000001" }, giveaway.eintragLesen("nutzer:920000000000000001"));
		assertArrayEquals(new String[] { "rolle", "920000000000000001" }, giveaway.eintragLesen("rolle:920000000000000001"));
		assertArrayEquals(new String[] { "rolle", "920000000000000001" }, giveaway.eintragLesen(" <@&920000000000000001> "));
		assertArrayEquals(new String[] { "nutzer", "920000000000000001" }, giveaway.eintragLesen("<@!920000000000000001>"));
		assertArrayEquals(new String[] { "nutzer", "920000000000000001" }, giveaway.eintragLesen("<@920000000000000001>"));
		assertArrayEquals(new String[] { "beides", "920000000000000001" }, giveaway.eintragLesen("920000000000000001"));
		assertNull(giveaway.eintragLesen("Keksi"));
		assertNull(giveaway.eintragLesen("nutzer:abc"));
		assertNull(giveaway.eintragLesen("rolle:1; DROP TABLE giveaways"));
		assertNull(giveaway.eintragLesen(""));
		assertNull(giveaway.eintragLesen(null));
	}

	@Test
	void everyoneUndFremderServerAbgelehnt() {
		Guild g = mock(Guild.class);
		when(g.getId()).thenReturn("1");
		Guild fremd = mock(Guild.class);
		when(fremd.getId()).thenReturn("2");
		Role everyone = mock(Role.class);
		when(everyone.isPublicRole()).thenReturn(true);
		when(everyone.getGuild()).thenReturn(g);
		assertNotNull(giveaway.rollenProblem(everyone, g, true));
		assertNotNull(giveaway.rollenProblem(everyone, g, false));
		Role normal = mock(Role.class);
		when(normal.getGuild()).thenReturn(g);
		assertNull(giveaway.rollenProblem(normal, g, true));
		assertNull(giveaway.rollenProblem(normal, null, false), "Server unbekannt: nicht blockieren");
		Role anders = mock(Role.class);
		when(anders.getGuild()).thenReturn(fremd);
		assertTrue(giveaway.rollenProblem(anders, g, false).contains("anderen Server"));
	}

	@Test
	void namenslisteKuerztOhneErwaehnungen() {
		List<String> ids = new java.util.ArrayList<>();
		for (int i = 0; i < 500; i++) {
			ids.add(String.valueOf(9200000000000100000L + i));
		}
		String s = giveaway.namensliste(ids, null, null, 1200);
		assertTrue(s.length() < 1300, "Länge " + s.length());
		assertTrue(s.contains("weitere"));
		assertFalse(s.contains("<@"));
	}

	@Test
	void anzeigenameEntschaerftMarkdown() {
		Guild g = mock(Guild.class);
		net.dv8tion.jda.api.entities.Member m = mock(net.dv8tion.jda.api.entities.Member.class);
		when(m.getEffectiveName()).thenReturn("**fett**_x_");
		when(g.getMemberById("5")).thenReturn(m);
		String n = giveaway.anzeigename(g, null, "5");
		assertFalse(n.contains("**f"), n);
		assertEquals("6", giveaway.anzeigename(g, null, "6"), "unbekannt: ID");
	}

	@Test
	void rollenErwaehnungenKuerzen() {
		Set<String> ids = new java.util.LinkedHashSet<>();
		for (int i = 0; i < 100; i++) {
			ids.add(String.valueOf(9200000000000200000L + i));
		}
		String s = giveaway.rollenErwaehnungen(ids, 1000);
		assertTrue(s.length() <= 1024, "Embed-Feld höchstens 1024: " + s.length());
		assertTrue(s.endsWith("weitere"));
		assertEquals("<@&1>, <@&2>", giveaway.rollenErwaehnungen(List.of("1", "2"), 1000));
	}

	@Test
	void sperrVorschlaegeHoechstens25UndKurz() {
		Set<String> nutzer = new java.util.LinkedHashSet<>();
		for (int i = 0; i < 40; i++) {
			nutzer.add(String.valueOf(9200000000000300000L + i));
		}
		Regeln r = new Regeln(nutzer, Set.of("9200000000000400000"), Set.of(), Set.of());
		List<Command.Choice> c = giveaway.sperrVorschlaege(r, "", null, null);
		assertEquals(25, c.size());
		for (Command.Choice ch : c) {
			assertTrue(ch.getName().length() <= 100);
			assertTrue(ch.getAsString().startsWith("nutzer:"));
		}
		List<Command.Choice> rolle = giveaway.sperrVorschlaege(r, "rolle", null, null);
		assertEquals(1, rolle.size());
		assertEquals("rolle:9200000000000400000", rolle.get(0).getAsString());
		assertEquals(1, giveaway.sperrVorschlaege(r, "9200000000000300007", null, null).size());
	}

	@Test
	void kuerzenZerbrichtKeineErwaehnung() {
		String s = "Text " + "<@&9200000000000000901>, ".repeat(100);
		String k = giveaway.kuerzen(s, 2000);
		assertTrue(k.length() <= 2000);
		String ohneEnde = k.substring(0, k.length() - 1);
		assertTrue(ohneEnde.endsWith(",") || ohneEnde.endsWith(">"), "endet an einer Grenze: …" + ohneEnde.substring(ohneEnde.length() - 30));
	}

	@Test
	void kuerzen() {
		assertEquals("abc", giveaway.kuerzen("abc", 100));
		String lang = "x".repeat(150);
		assertEquals(100, giveaway.kuerzen(lang, 100).length());
	}
}
