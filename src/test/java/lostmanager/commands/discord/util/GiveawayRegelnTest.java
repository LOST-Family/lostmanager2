package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.Bot;
import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.datawrapper.Giveaway;
import lostmanager.datawrapper.GiveawayEntry;
import lostmanager.datawrapper.GiveawayRegel;
import lostmanager.datawrapper.GiveawayRegel.Art;
import lostmanager.datawrapper.GiveawayRegel.Regeln;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Mentions;
import net.dv8tion.jda.api.entities.Message.MentionType;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.interactions.AutoCompleteQuery;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.interactions.components.selections.EntitySelectMenu;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.RestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import net.dv8tion.jda.api.requests.restaction.interactions.AutoCompleteCallbackAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

/**
 * Teilnahmeregeln gegen die Wegwerf-Datenbank (LEGEND_TEST_DB_URL, muss „legendtest“ heißen –
 * nie die echte) mit JDA-Attrappen: nie ein echter Server, nie echtes Discord.
 */
class GiveawayRegelnTest {

	static final String KANAL = "9200000000000000777";
	static final String GUILD_ID = "9200000000000000001";
	static final String HOST = "9200000000000000010";
	static final String A = "9200000000000000011";
	static final String B = "9200000000000000012";
	static final String C = "9200000000000000013";
	static final String WEG = "9200000000000000014"; // hat den Server verlassen
	static final String KAPUTT = "9200000000000000015"; // Discord liefert Fehler
	static final String FREMD = "9200000000000000016"; // weder Host noch Admin
	static final String ADMIN = "9200000000000000017";
	static final String R_VIP = "9200000000000000901";
	static final String R_BANN = "9200000000000000902";

	Guild guild;
	JDA jda;
	final Map<String, Member> mitglieder = new HashMap<>();
	final Map<String, Role> rollen = new HashMap<>();
	/** Was der Bot öffentlich in den Kanal schrieb (Text, erlaubte Pings). */
	final List<String> kanal = new CopyOnWriteArrayList<>();
	final List<Collection<?>> kanalPings = new CopyOnWriteArrayList<>();
	final List<String[]> kanalNurNutzer = new CopyOnWriteArrayList<>();

	@BeforeEach
	void aufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		GiveawayRegel.sicherstellen();
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO users (discord_id, is_admin) VALUES (?, true) ON CONFLICT (discord_id) DO UPDATE SET is_admin = true", ADMIN);
		GiveawayTeilnahme.abfrageSekunden = 2;
		giveaway.ziehungPauseMs = 0;
		giveaway.langsam = Runnable::run; // sonst im Bot.schedulertasks-Thread – Antworten kämen nach dem assert

		for (String r : new String[] { R_VIP, R_BANN, GUILD_ID }) {
			Role role = mock(Role.class);
			when(role.getId()).thenReturn(r);
			when(role.getName()).thenReturn("Rolle-" + r.substring(r.length() - 3));
			when(role.isPublicRole()).thenReturn(r.equals(GUILD_ID));
			rollen.put(r, role);
		}
		guild = mock(Guild.class);
		when(guild.getId()).thenReturn(GUILD_ID);
		for (Role r : rollen.values()) {
			when(r.getGuild()).thenReturn(guild);
		}
		when(guild.getMemberById(anyString())).thenAnswer(i -> mitglieder.get(i.getArgument(0, String.class)));
		when(guild.getRoleById(anyString())).thenAnswer(i -> rollen.get(i.getArgument(0, String.class)));
		when(guild.retrieveMemberById(anyString())).thenAnswer(i -> {
			String id = i.getArgument(0, String.class);
			@SuppressWarnings("unchecked")
			CacheRestAction<Member> a = mock(CacheRestAction.class);
			if (KAPUTT.equals(id)) {
				ErrorResponseException e = mock(ErrorResponseException.class);
				when(e.getErrorResponse()).thenReturn(ErrorResponse.SERVER_ERROR);
				when(a.submit()).thenReturn(CompletableFuture.failedFuture(e));
			} else if (mitglieder.containsKey(id)) {
				when(a.submit()).thenReturn(CompletableFuture.completedFuture(mitglieder.get(id)));
			} else {
				ErrorResponseException e = mock(ErrorResponseException.class);
				when(e.getErrorResponse()).thenReturn(ErrorResponse.UNKNOWN_MEMBER);
				when(a.submit()).thenReturn(CompletableFuture.failedFuture(e));
			}
			return a;
		});
		GuildChannel gc = mock(GuildChannel.class);
		when(gc.getGuild()).thenReturn(guild);
		MessageChannel mc = mock(MessageChannel.class);
		when(mc.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			String text = i.getArgument(0, CharSequence.class).toString();
			return mock(MessageCreateAction.class, inv -> {
				String n = inv.getMethod().getName();
				if (n.equals("setAllowedMentions")) {
					kanalPings.add(inv.getArgument(0));
				}
				if (n.equals("mentionUsers")) {
					Object[] args = inv.getArguments();
					kanalNurNutzer.add(args.length == 1 && args[0] instanceof String[] arr ? arr
							: java.util.Arrays.stream(args).map(String::valueOf).toArray(String[]::new));
				}
				if (n.equals("queue")) {
					kanal.add(text);
					return null;
				}
				return Answers.RETURNS_SELF.answer(inv);
			});
		});
		// Die Giveaway-Nachricht selbst wird nicht bearbeitet (kein echter Kanal) – queue tut nichts.
		@SuppressWarnings("unchecked")
		RestAction<net.dv8tion.jda.api.entities.Message> holen = mock(RestAction.class);
		when(mc.retrieveMessageById(anyString())).thenReturn(holen);
		jda = mock(JDA.class);
		when(jda.getGuildChannelById(KANAL)).thenReturn(gc);
		when(jda.getChannelById(eq(MessageChannel.class), eq(KANAL))).thenReturn(mc);
		when(jda.getGuildById(any(String.class))).thenReturn(guild);
		Bot.setJda(jda);

		mitglied(HOST);
		mitglied(A, R_VIP);
		mitglied(B);
		mitglied(C, R_VIP, R_BANN);
		mitglied(FREMD);
		mitglied(ADMIN);
	}

	@AfterEach
	void abbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			aufraeumen();
		}
		GiveawayTeilnahme.abfrageSekunden = 10;
		giveaway.ziehungPauseMs = 3000;
		giveaway.langsam = r -> Bot.schedulertasks.execute(r);
	}

	@AfterAll
	static void verbindungSchliessen() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM giveaways WHERE channel_id = ?", KANAL); // Einträge/Regeln per CASCADE
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id LIKE '92000000000000000%'");
	}

	Member mitglied(String id, String... rollenIds) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(id);
		when(m.getEffectiveName()).thenReturn("Name" + id.substring(id.length() - 2));
		List<Role> l = new ArrayList<>();
		for (String r : rollenIds) {
			l.add(rollen.get(r));
		}
		when(m.getRoles()).thenReturn(l);
		mitglieder.put(id, m);
		return m;
	}

	Giveaway neu(int gewinner) {
		Giveaway g = Giveaway.create("Testpreis", gewinner, HOST, KANAL, Timestamp.from(Instant.now().plusSeconds(3600)));
		assertNotNull(g);
		return g;
	}

	void eintragen(Giveaway g, String... ids) {
		for (String id : ids) {
			assertTrue(GiveawayEntry.addEntry(g.getId(), id));
		}
	}

	// ------------------------------------------------------------- Ereignis-Attrappen

	/** Eingefangene Antwort eines Befehls/Knopfs. */
	static class Antwort {
		volatile String text;
		volatile Boolean ephemeral;
		volatile boolean aufgeschoben;
		volatile Boolean aufgeschobenEphemeral;
		volatile Collection<?> pings;
		final List<String> alle = new CopyOnWriteArrayList<>();
		/** Menü/Knöpfe der letzten Antwort (leer = entfernt). */
		volatile List<ActionRow> zeilen = List.of();

		Button knopf(String vorsatz) {
			return zeilen.stream().flatMap(z -> z.getButtons().stream()).filter(b -> b.getId().startsWith(vorsatz))
					.findFirst().orElseThrow(() -> new AssertionError("kein Knopf " + vorsatz + ": " + text));
		}

		String menueId() {
			return ((EntitySelectMenu) zeilen.get(0).getComponents().get(0)).getId();
		}
	}

	/** Hook, dessen editOriginal in {@code a} landet. */
	InteractionHook hook(Antwort a) {
		InteractionHook hook = mock(InteractionHook.class);
		when(hook.editOriginal(anyString())).thenAnswer(i -> {
			String text = i.getArgument(0);
			assertTrue(text.length() <= 2000, "Discord: höchstens 2000 Zeichen, sind " + text.length());
			List<ActionRow> zeilen = new ArrayList<>();
			@SuppressWarnings("unchecked")
			WebhookMessageEditAction<net.dv8tion.jda.api.entities.Message> edit = mock(WebhookMessageEditAction.class,
					inv -> {
						String n = inv.getMethod().getName();
						if (n.equals("setAllowedMentions")) a.pings = inv.getArgument(0);
						if (n.equals("setComponents")) {
							for (Object o : inv.getArguments()) {
								if (o instanceof ActionRow z) zeilen.add(z);
							}
						}
						if (n.equals("queue")) {
							a.zeilen = zeilen;
							a.text = text;
							a.alle.add(text);
							return null;
						}
						return Answers.RETURNS_SELF.answer(inv);
					});
			return edit;
		});
		return hook;
	}

	/** Klick auf einen Knopf der Vorschau (oder eine beliebige customId). */
	Antwort klick(String customId, String userId) {
		Antwort a = new Antwort();
		ButtonInteractionEvent ev = mock(ButtonInteractionEvent.class);
		when(ev.getComponentId()).thenReturn(customId);
		User u = mock(User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(userId));
		when(ev.getJDA()).thenReturn(jda);
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		when(ev.deferEdit()).thenAnswer(i -> {
			a.aufgeschoben = true;
			return mock(net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction.class);
		});
		InteractionHook hook = hook(a);
		when(ev.getHook()).thenReturn(hook);
		new giveaway().onButtonInteraction(ev);
		return a;
	}

	Antwort ja(Antwort vorschau, String userId) {
		return klick(vorschau.knopf(GiveawayAuswahl.JA).getId(), userId);
	}

	/** Auswahl im Menü abschicken. */
	Antwort waehle(String customId, String userId, List<String> rollenIds, List<String> nutzerIds) {
		Antwort a = new Antwort();
		EntitySelectInteractionEvent ev = mock(EntitySelectInteractionEvent.class);
		when(ev.getComponentId()).thenReturn(customId);
		User u = mock(User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(userId));
		when(ev.getJDA()).thenReturn(jda);
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		when(ev.deferEdit()).thenReturn(mock(net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction.class));
		List<User> nutzer = new ArrayList<>();
		for (String id : nutzerIds) {
			User n = mock(User.class);
			when(n.getId()).thenReturn(id);
			nutzer.add(n);
		}
		List<Role> gewaehlt = rollenIds.stream().map(rollen::get).toList();
		Mentions m = mock(Mentions.class);
		when(m.getRoles()).thenReturn(gewaehlt);
		when(m.getUsers()).thenReturn(nutzer);
		when(ev.getMentions()).thenReturn(m);
		InteractionHook hook = hook(a);
		when(ev.getHook()).thenReturn(hook);
		new giveaway().onEntitySelectInteraction(ev);
		return a;
	}

	ReplyCallbackAction antwortAktion(Antwort a, String text) {
		return mock(ReplyCallbackAction.class, inv -> {
			String n = inv.getMethod().getName();
			if (n.equals("setEphemeral")) a.ephemeral = inv.getArgument(0);
			if (n.equals("setAllowedMentions")) a.pings = inv.getArgument(0);
			if (n.equals("queue")) {
				a.text = text;
				a.alle.add(text);
				return null;
			}
			return Answers.RETURNS_SELF.answer(inv);
		});
	}

	OptionMapping option(Object wert) {
		OptionMapping o = mock(OptionMapping.class);
		if (wert instanceof Long l) {
			when(o.getAsLong()).thenReturn(l);
			when(o.getAsString()).thenReturn(String.valueOf(l));
		} else if (wert instanceof String s) {
			when(o.getAsString()).thenReturn(s);
		} else if (wert instanceof Role r) {
			when(o.getAsRole()).thenReturn(r);
		} else if (wert instanceof Integer i) {
			when(o.getAsInt()).thenReturn(i);
			when(o.getAsString()).thenReturn(String.valueOf(i));
		}
		return o;
	}

	void setze(SlashCommandInteractionEvent ev, String name, Object wert) {
		OptionMapping o = option(wert);
		when(ev.getOption(name)).thenReturn(o);
	}

	void setze(CommandAutoCompleteInteractionEvent ev, String name, Object wert) {
		OptionMapping o = option(wert);
		when(ev.getOption(name)).thenReturn(o);
	}

	OptionMapping nutzerOption(String id) {
		OptionMapping o = mock(OptionMapping.class);
		User u = mock(User.class);
		when(u.getId()).thenReturn(id);
		when(u.getName()).thenReturn("user" + id.substring(id.length() - 2));
		when(o.getAsUser()).thenReturn(u);
		when(o.getAsMember()).thenReturn(mitglieder.get(id));
		when(o.getAsString()).thenReturn(id);
		return o;
	}

	/** Slash-Befehl /giveaway sub; optionen: Name, Wert (Long/String/Role/Integer/OptionMapping). */
	Antwort befehl(String sub, String userId, Object... optionen) {
		Antwort a = new Antwort();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
		when(ev.getName()).thenReturn("giveaway");
		when(ev.getSubcommandName()).thenReturn(sub);
		User u = mock(User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(userId));
		when(ev.getGuild()).thenReturn(guild);
		when(ev.getJDA()).thenReturn(jda);
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			Object w = optionen[i + 1];
			OptionMapping om = w instanceof OptionMapping fertig ? fertig : option(w); // vor when(): kein verschachteltes Stubben
			when(ev.getOption((String) optionen[i])).thenReturn(om);
		}
		when(ev.deferReply(anyBoolean())).thenAnswer(i -> {
			a.aufgeschoben = true;
			a.aufgeschobenEphemeral = i.getArgument(0);
			return mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
		});
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		InteractionHook hook = hook(a);
		when(ev.getHook()).thenReturn(hook);
		new giveaway().onSlashCommandInteraction(ev);
		return a;
	}

	Antwort knopf(Giveaway g, String userId) {
		Antwort a = new Antwort();
		ButtonInteractionEvent ev = mock(ButtonInteractionEvent.class);
		when(ev.getComponentId()).thenReturn("giveaway_join_" + g.getId());
		User u = mock(User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(userId));
		when(ev.getGuild()).thenReturn(guild);
		when(ev.getJDA()).thenReturn(jda);
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		new giveaway().onButtonInteraction(ev);
		return a;
	}

	List<String> teilnehmer(Giveaway g) {
		return GiveawayEntry.getEntries(g.getId());
	}

	// ------------------------------------------------------------------ Schema

	@Test
	void migrationLaeuftMehrfachUndAufBestehenderDb() {
		for (int i = 0; i < 2; i++) {
			for (String m : GiveawayRegel.MIGRATIONEN) {
				assertNotNull(DBUtil.executeUpdate(m), "Migration muss wiederholbar sein: " + m);
			}
		}
		Giveaway g = neu(1);
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
	}

	/** Fehlt die Tabelle (Anlegen beim Start gescheitert), laufen Giveaways wie vorher; Speichern meldet Fehler. */
	@Test
	void fehlendeTabelleHeisstKeineRegeln() {
		Giveaway g = neu(1);
		eintragen(g, A);
		DBUtil.executeUpdate("ALTER TABLE giveaway_regeln RENAME TO giveaway_regeln_testweg");
		try {
			assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
			assertEquals(-1, GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST));
			assertTrue(knopf(g, B).text.startsWith("Du nimmst nun"), "Beitreten geht weiter");
			giveaway.rollAndEndGiveaway(g.getId(), jda);
			assertNotNull(Giveaway.getById(g.getId()).getWinners(), "Ziehung geht weiter");
		} finally {
			DBUtil.executeUpdate("ALTER TABLE giveaway_regeln_testweg RENAME TO giveaway_regeln");
		}
	}

	@Test
	void regelnSpeichernLadenEntfernen() {
		Giveaway g = neu(1);
		assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, A, HOST));
		assertEquals(0, GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, A, HOST), "doppelt = schon da");
		assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST));
		assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST));
		assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_BANN, HOST));
		Regeln r = GiveawayRegel.laden(g.getId());
		assertEquals(Set.of(A), r.gesperrteNutzer());
		assertEquals(Set.of(R_BANN), r.gesperrteRollen());
		assertEquals(Set.of(R_VIP, R_BANN), r.erlaubteRollen());
		assertEquals(1, GiveawayRegel.entfernen(g.getId(), Art.SPERRE_NUTZER, A));
		assertEquals(0, GiveawayRegel.entfernen(g.getId(), Art.SPERRE_NUTZER, A));
		assertEquals(2, GiveawayRegel.erlaubtListeEntfernen(g.getId()));
		assertEquals(Set.of(R_BANN), GiveawayRegel.laden(g.getId()).gesperrteRollen(), "andere Art bleibt");
		// Löschen des Giveaways nimmt die Regeln mit (ON DELETE CASCADE)
		DBUtil.executeUpdate("DELETE FROM giveaways WHERE id = ?", g.getId());
		Long rest = DBUtil.getValueFromSQL("SELECT COUNT(*) FROM giveaway_regeln WHERE giveaway_id = ?", Long.class, g.getId());
		assertEquals(0L, rest);
	}

	// ---------------------------------------------------------------- Ziehung

	@Test
	void altesGiveawayOhneRegelnZiehtWieBisherOhneAbfrage() {
		Giveaway g = neu(3);
		eintragen(g, A, B, WEG); // WEG ist nicht mehr auf dem Server – wie bisher trotzdem im Topf
		long vorher = GiveawayTeilnahme.NACHGESCHLAGEN.get();
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		Giveaway danach = Giveaway.getById(g.getId());
		assertTrue(danach.isEnded());
		assertEquals(Set.of(A, B, WEG), Set.of(danach.getWinners().split(",")));
		assertEquals(vorher, GiveawayTeilnahme.NACHGESCHLAGEN.get(), "ohne Regeln keine einzige Rollen-Abfrage");
		assertEquals(1, kanal.size(), "genau eine Glückwunsch-Nachricht");
		assertArrayEquals(danach.getWinners().split(",").length == 3 ? kanalNurNutzer.get(0) : null, kanalNurNutzer.get(0));
		assertEquals(Set.of(A, B, WEG), Set.of(kanalNurNutzer.get(0)), "gepingt werden genau die Gewinner");
		assertTrue(kanalPings.get(0).isEmpty(), "sonst nichts (keine Rolle aus dem Preis)");
	}

	@Test
	void ziehungNurUnterBerechtigten() {
		Giveaway g = neu(5);
		eintragen(g, A, B, C, WEG);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST);
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		// A: VIP; B: keine Rolle; C: VIP aber auch gesperrt (Sperre schlägt Erlaubnis); WEG: nicht auf dem Server
		assertEquals(A, Giveaway.getById(g.getId()).getWinners());
	}

	@Test
	void leereRestmengeSchliesstOhneGewinner() {
		Giveaway g = neu(2);
		eintragen(g, B, WEG);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		Giveaway d = Giveaway.getById(g.getId());
		assertTrue(d.isEnded());
		assertNull(d.getWinners());
		assertTrue(kanal.isEmpty(), "kein Glückwunsch, kein Ping");
	}

	@Test
	void rollenNichtLadbarZiehtNichtUndSagtWarum() {
		Giveaway g = neu(1);
		eintragen(g, A, KAPUTT);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		Giveaway d = Giveaway.getById(g.getId());
		assertTrue(d.isEnded(), "beendet, damit der Timer nicht wieder zuschlägt");
		assertNull(d.getWinners(), "nicht still unter den Geprüften gezogen");
		assertEquals(1, kanal.size());
		assertTrue(kanal.get(0).contains("nicht ausgelost") && kanal.get(0).contains("/giveaway reroll"), kanal.get(0));
		assertTrue(kanalPings.get(0).isEmpty(), "Hinweis ohne Pings");
		assertFalse(kanal.get(0).contains(KAPUTT), "nennt niemanden");
	}

	@Test
	void serverNichtErreichbarZiehtNicht() {
		Giveaway g = neu(1);
		eintragen(g, A);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST);
		when(jda.getGuildChannelById(KANAL)).thenReturn(null);
		when(jda.getGuildById(any(String.class))).thenReturn(null);
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		assertNull(Giveaway.getById(g.getId()).getWinners());
		assertTrue(kanal.get(0).contains("nicht erreichbar"), kanal.get(0));
	}

	@Test
	void nurNutzerSperreZiehtAuchAusgetretene() {
		Giveaway g = neu(5);
		eintragen(g, A, WEG, B);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		long vorher = GiveawayTeilnahme.NACHGESCHLAGEN.get();
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		assertEquals(Set.of(A, WEG), Set.of(Giveaway.getById(g.getId()).getWinners().split(",")));
		assertEquals(vorher, GiveawayTeilnahme.NACHGESCHLAGEN.get());
	}

	@Test
	void rerollPrueftEbenfalls() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		g.end(A);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		Antwort a = befehl("reroll", ADMIN, "giveaway_id", g.getId(), "who", A);
		assertTrue(a.aufgeschoben && Boolean.TRUE.equals(a.aufgeschobenEphemeral));
		assertTrue(a.text.contains("keine weiteren teilnahmeberechtigten"), a.text);
		assertEquals(A, Giveaway.getById(g.getId()).getWinners(), "B ist gesperrt und rückt nicht nach");

		Antwort voll = befehl("reroll", ADMIN, "giveaway_id", g.getId());
		assertTrue(voll.text.startsWith("✅"), voll.text);
		assertTrue(voll.text.contains("1 Teilnehmer erfüllt"), voll.text);
		assertEquals(A, Giveaway.getById(g.getId()).getWinners());
		assertTrue(voll.pings != null && voll.pings.isEmpty());
	}

	@Test
	void rerollAlleGesperrtAendertNichts() {
		Giveaway g = neu(1);
		eintragen(g, A);
		g.end(A);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, A, HOST);
		Antwort a = befehl("reroll", ADMIN, "giveaway_id", g.getId());
		assertTrue(a.text.startsWith("❌ Keiner der 1 Teilnehmer"), a.text);
		assertEquals(A, Giveaway.getById(g.getId()).getWinners(), "bleibt, wie es war");
	}

	@Test
	void rerollRollenNichtLadbar() {
		Giveaway g = neu(1);
		eintragen(g, KAPUTT, A);
		g.end(A);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		Antwort a = befehl("reroll", ADMIN, "giveaway_id", g.getId());
		assertTrue(a.text.startsWith("❌ Nicht neu ausgelost"), a.text);
		assertEquals(A, Giveaway.getById(g.getId()).getWinners());
	}

	/** Knopf „Jetzt auslosen“ (nach /giveaway end): sagt, was wirklich passiert ist. */
	String auslosenKnopf(Giveaway g, String userId) {
		ButtonInteractionEvent ev = mock(ButtonInteractionEvent.class);
		when(ev.getComponentId()).thenReturn("giveaway_endroll_" + g.getId());
		User u = mock(User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(userId));
		when(ev.getJDA()).thenReturn(jda);
		when(ev.deferEdit()).thenReturn(mock(net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction.class));
		String[] text = new String[1];
		InteractionHook hook = mock(InteractionHook.class);
		when(hook.editOriginal(anyString())).thenAnswer(i -> {
			text[0] = i.getArgument(0);
			return mock(WebhookMessageEditAction.class, Answers.RETURNS_SELF);
		});
		when(ev.getHook()).thenReturn(hook);
		new giveaway().onButtonInteraction(ev);
		return text[0];
	}

	@Test
	void auslosenKnopfMeldetNichtAusgelost() {
		Giveaway g = neu(1);
		eintragen(g, A, KAPUTT);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		String t = auslosenKnopf(g, ADMIN);
		assertTrue(t.startsWith("⚠️ Beendet, aber NICHT ausgelost"), t);
		assertTrue(t.contains("Admins/Giveaway-Rolle"), t);

		Giveaway leer = neu(1);
		eintragen(leer, B);
		GiveawayRegel.hinzufuegen(leer.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		assertTrue(auslosenKnopf(leer, ADMIN).contains("keiner der 1 Teilnehmer"));

		Giveaway gut = neu(1);
		eintragen(gut, A, B);
		GiveawayRegel.hinzufuegen(gut.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		String ok = auslosenKnopf(gut, ADMIN);
		assertTrue(ok.startsWith("✅ Giveaway wurde ausgelost") && ok.contains("1 Teilnehmer erfüllten"), ok);
		assertTrue(auslosenKnopf(gut, ADMIN).contains("schon beendet"), "zweiter Klick");
	}

	/** Der echte Startpfad (Connection.addMissingColumns) legt die Tabelle an und verträgt Wiederholung. */
	@Test
	void startpfadLegtTabelleAn() throws Exception {
		var m = lostmanager.dbutil.Connection.class.getDeclaredMethod("addMissingColumns");
		m.setAccessible(true);
		m.invoke(null);
		m.invoke(null);
		String t = DBUtil.getValueFromSQL("SELECT to_regclass('giveaway_regeln')::text", String.class);
		assertEquals("giveaway_regeln", t);
	}

	// ------------------------------------------------------------ Beitreten

	@Test
	void knopfOhneRegelnWieBisher() {
		Giveaway g = neu(1);
		Antwort a = knopf(g, B);
		assertTrue(a.text.startsWith("Du nimmst nun"), a.text);
		assertEquals(List.of(B), teilnehmer(g));
		assertEquals("Du nimmst bereits an diesem Giveaway teil!", knopf(g, B).text);
	}

	@Test
	void knopfGesperrtNurFuerIhnSichtbar() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		Antwort a = knopf(g, B);
		assertEquals("❌ Du bist von diesem Giveaway ausgeschlossen.", a.text);
		assertEquals(Boolean.TRUE, a.ephemeral);
		assertTrue(a.pings.isEmpty());
		assertTrue(teilnehmer(g).isEmpty());
		assertTrue(kanal.isEmpty(), "nichts Öffentliches");
	}

	@Test
	void knopfErlaubtListeNenntRolleOhnePing() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		Antwort b = knopf(g, B);
		assertTrue(b.text.contains("<@&" + R_VIP + ">"), b.text);
		assertTrue(b.pings.isEmpty());
		assertEquals(Boolean.TRUE, b.ephemeral);
		assertTrue(knopf(g, A).text.startsWith("Du nimmst nun"));
		Antwort c = knopf(g, C);
		assertTrue(c.text.startsWith("Du nimmst nun"), "C hat VIP (und R_BANN, aber hier ohne Sperre) – darf: " + c.text);
	}

	@Test
	void knopfOhneMitgliedsdatenIstUnbekannt() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		mitglieder.remove(A); // event.getMember() == null (etwa im DM)
		Antwort a = knopf(g, A);
		assertTrue(a.text.startsWith("⚠️"), a.text);
		assertTrue(teilnehmer(g).isEmpty());
	}

	/** Rennen: Während des Beitritts sperrt der Host ihn (Regel geschrieben, Aufräumen sah den Eintrag nicht). */
	@Test
	void rennenBeimBeitretenWirdNachgeprueft() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		boolean[] einmal = { false };
		giveaway.Beitritt b = giveaway.beitreten(g.getId(), A, id -> {
			if (!einmal[0]) {
				einmal[0] = true;
				// genau zwischen Prüfung und Eintrag: block aus einem anderen Thread
				GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, A, HOST);
			}
			return GiveawayTeilnahme.Rollenstand.mitglied(Set.of(R_VIP));
		});
		assertEquals(giveaway.Stand.ABGELEHNT, b.stand());
		assertEquals(GiveawayTeilnahme.Ergebnis.GESPERRT, b.ergebnis());
		assertTrue(teilnehmer(g).isEmpty(), "wieder ausgetragen");
	}

	@Test
	void addparticipantPrueftUndSagtDemHostWarum() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, C, HOST);
		Antwort gesperrt = befehl("addparticipant", ADMIN, "giveaway_id", g.getId(), "who", nutzerOption(C));
		assertTrue(gesperrt.text.contains("gesperrt") && gesperrt.text.contains("/giveaway unblock"), gesperrt.text);
		Antwort ohneRolle = befehl("addparticipant", ADMIN, "giveaway_id", g.getId(), "who", nutzerOption(B));
		assertTrue(ohneRolle.text.contains("keine der erlaubten Rollen"), ohneRolle.text);
		Antwort weg = befehl("addparticipant", ADMIN, "giveaway_id", g.getId(), "who", nutzerOption(WEG));
		assertTrue(weg.text.contains("nicht auf dem Server"), weg.text);
		Antwort ok = befehl("addparticipant", ADMIN, "giveaway_id", g.getId(), "who", nutzerOption(A));
		assertTrue(ok.text.startsWith("✅"), ok.text);
		assertEquals(List.of(A), teilnehmer(g));
		for (Antwort a : List.of(gesperrt, ohneRolle, weg, ok)) {
			assertEquals(Boolean.TRUE, a.ephemeral);
			assertTrue(a.pings.isEmpty());
		}
	}

	// --------------------------------------------------------- block / restrict

	@Test
	void blockEntferntAuchVonHandHinzugefuegteUndListetSie() {
		Giveaway g = neu(1);
		eintragen(g, A, B, C);
		Antwort a = befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(B), "rolle", rollen.get(R_BANN));
		assertTrue(a.aufgeschoben && a.aufgeschobenEphemeral, "erst deferReply(true)");
		assertTrue(a.text.contains("Das entfernt 2 von 3 Teilnehmern") && a.text.contains("Name12") && a.text.contains("Name13"), a.text);
		assertTrue(a.pings.isEmpty());
		assertEquals(3, teilnehmer(g).size(), "vor der Bestätigung passiert nichts");
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
		a = ja(a, HOST);
		assertTrue(a.pings.isEmpty());
		assertTrue(a.text.contains("Aus der Teilnahme entfernt (2)"), a.text);
		assertTrue(a.text.contains("Name12") && a.text.contains("Name13"), a.text);
		assertFalse(a.text.contains("<@" + B + ">"), "Namen, keine Erwähnungen");
		assertEquals(List.of(A), teilnehmer(g));
		assertTrue(kanal.isEmpty(), "Sperren nie öffentlich");
		Antwort nochmal = befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(B));
		assertTrue(nochmal.text.contains("Schon gesperrt: Name12") && nochmal.text.contains("Kein bisheriger Teilnehmer"), nochmal.text);
	}

	@Test
	void blockOhneZielEveryoneUndRechte() {
		Giveaway g = neu(1);
		assertTrue(befehl("block", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(GUILD_ID)).text.contains("@everyone"));
		Antwort fremd = befehl("block", FREMD, "giveaway_id", g.getId(), "nutzer", nutzerOption(B));
		assertTrue(fremd.text.contains("Keine Berechtigung"), fremd.text);
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
		assertTrue(befehl("block", ADMIN, "giveaway_id", g.getId(), "nutzer", nutzerOption(B)).text.startsWith("✅"), "Admin darf");
		assertTrue(befehl("block", HOST, "giveaway_id", 999999999L, "nutzer", nutzerOption(B)).text.contains("nicht gefunden"));
		g.end(null);
		assertTrue(befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(A)).text.contains("bereits beendet"));
	}

	@Test
	void unblockPerVorschlagUndId() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST);
		Antwort a = befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "nutzer:" + B);
		assertTrue(a.text.startsWith("✅ Sperre aufgehoben"), a.text);
		Antwort r = befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", R_BANN);
		assertTrue(r.text.startsWith("✅") && r.text.contains("<@&" + R_BANN + ">"), r.text);
		assertTrue(r.pings.isEmpty());
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
		assertTrue(befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "nutzer:" + B).text.contains("keine Sperre"));
		assertTrue(befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "Keksi").text.contains("Vorschlagsliste"));
		assertTrue(befehl("unblock", FREMD, "giveaway_id", g.getId(), "eintrag", "nutzer:" + B).text.contains("Keine Berechtigung"));
		assertTrue(befehl("restrict", FREMD, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP)).text.contains("Keine Berechtigung"));
		assertTrue(befehl("unrestrict", FREMD, "giveaway_id", g.getId()).text.contains("Keine Berechtigung"));
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()), "Fremde ändern nichts");
	}

	@Test
	void restrictEntferntUnpassendeUndUnrestrictHebtAuf() {
		Giveaway g = neu(1);
		eintragen(g, A, B, WEG, KAPUTT);
		Antwort v = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(v.text.contains("Das entfernt 2 von 4 Teilnehmern"), "B ohne Rolle, WEG nicht mehr da: " + v.text);
		assertTrue(v.text.contains("1 Teilnehmer ließ sich nicht sicher prüfen"), v.text);
		Antwort a = ja(v, HOST);
		assertTrue(a.text.startsWith("✅ Teilnahme ab jetzt nur für: <@&" + R_VIP + ">"), a.text);
		assertTrue(a.text.contains("entfernt (2)"), a.text);
		assertEquals(Set.of(A, KAPUTT), Set.copyOf(teilnehmer(g)), "Ungeprüfte bleiben, die Ziehung prüft erneut");
		assertTrue(a.pings.isEmpty());
		assertTrue(a.zeilen.isEmpty(), "Knöpfe weg");

		assertTrue(befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP)).text.contains("Schon auf der Erlaubt-Liste"));
		Antwort zweite = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_BANN));
		assertTrue(zweite.text.startsWith("✅ Zur Erlaubt-Liste hinzugefügt: <@&" + R_BANN + ">") && zweite.text.contains("Teilnehmen dürfen jetzt"), zweite.text);

		Antwort eine = befehl("unrestrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_BANN));
		assertTrue(eine.text.contains("Weiter erlaubt") && eine.text.contains("2 Entfernte dürfen"), eine.text);
		Antwort alle = befehl("unrestrict", HOST, "giveaway_id", g.getId());
		assertTrue(alle.text.startsWith("✅ Beschränkung aufgehoben") && alle.text.contains("Wieder dabei (2)"), alle.text);
		assertEquals(Set.of(A, B, WEG, KAPUTT), Set.copyOf(teilnehmer(g)));
		assertTrue(befehl("unrestrict", HOST, "giveaway_id", g.getId()).text.contains("keine Beschränkung"));
		assertTrue(befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(GUILD_ID)).text.contains("@everyone"));
	}

	@Test
	void restrictWarntBeiGesperrterRolle() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_VIP, HOST);
		Antwort a = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(a.text.contains("die Sperre geht vor"), a.text);
	}

	@Test
	void createMitRolle() {
		Antwort a = new Antwort();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
		when(ev.getName()).thenReturn("giveaway");
		when(ev.getSubcommandName()).thenReturn("create");
		User u = mock(User.class);
		when(u.getId()).thenReturn(ADMIN);
		when(ev.getUser()).thenReturn(u);
		when(ev.getMember()).thenReturn(mitglieder.get(ADMIN));
		when(ev.getGuild()).thenReturn(guild);
		when(ev.getJDA()).thenReturn(jda);
		OptionMapping d = option("1h");
		when(ev.getOption("duration")).thenReturn(d);
		OptionMapping w = mock(OptionMapping.class);
		when(w.getAsInt()).thenReturn(1);
		when(ev.getOption("winners")).thenReturn(w);
		setze(ev, "prize", "Rollenpreis");
		setze(ev, "rolle", rollen.get(R_VIP));
		net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion ch = mock(
				net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion.class);
		when(ch.getId()).thenReturn(KANAL);
		when(ev.getChannel()).thenReturn(ch);
		List<net.dv8tion.jda.api.entities.MessageEmbed> embeds = new ArrayList<>();
		when(ev.replyEmbeds(any(net.dv8tion.jda.api.entities.MessageEmbed.class), any(net.dv8tion.jda.api.entities.MessageEmbed[].class)))
				.thenAnswer(i -> {
					embeds.add(i.getArgument(0));
					return mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
				});
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		new giveaway().onSlashCommandInteraction(ev);
		assertNull(a.text, "kein Fehler: " + a.text);
		assertEquals(1, embeds.size());
		var feld = embeds.get(0).getFields().stream().filter(f -> "Teilnahme nur für".equals(f.getName())).findFirst();
		assertTrue(feld.isPresent(), "Zeile „Teilnahme nur für“ im Embed");
		assertEquals("<@&" + R_VIP + ">", feld.get().getValue());
		Long id = DBUtil.getValueFromSQL("SELECT id FROM giveaways WHERE channel_id = ? AND prize = 'Rollenpreis'", Long.class, KANAL);
		assertEquals(Set.of(R_VIP), GiveawayRegel.laden(id).erlaubteRollen());
		// Sperren stehen nie im Embed
		GiveawayRegel.hinzufuegen(id, Art.SPERRE_NUTZER, B, ADMIN);
		var eb = giveaway.buildGiveawayEmbed(Giveaway.getById(id), 0, false, null, null).build();
		assertFalse(eb.getFields().stream().anyMatch(f -> f.getValue() != null && f.getValue().contains(B)));
	}

	@Test
	void createMitEveryoneAbgelehnt() {
		Antwort a = new Antwort();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
		when(ev.getName()).thenReturn("giveaway");
		when(ev.getSubcommandName()).thenReturn("create");
		User u = mock(User.class);
		when(u.getId()).thenReturn(ADMIN);
		when(ev.getUser()).thenReturn(u);
		when(ev.getGuild()).thenReturn(guild);
		setze(ev, "duration", "1h");
		OptionMapping w = mock(OptionMapping.class);
		when(w.getAsInt()).thenReturn(1);
		when(ev.getOption("winners")).thenReturn(w);
		setze(ev, "prize", "X");
		setze(ev, "rolle", rollen.get(GUILD_ID));
		when(ev.reply(anyString())).thenAnswer(i -> antwortAktion(a, i.getArgument(0)));
		new giveaway().onSlashCommandInteraction(ev);
		assertTrue(a.text.contains("@everyone"), a.text);
		Long n = DBUtil.getValueFromSQL("SELECT COUNT(*) FROM giveaways WHERE channel_id = ?", Long.class, KANAL);
		assertEquals(0L, n, "nicht angelegt");
	}

	// ------------------------------------------- Auswahlmenü, Vorschau, Zurückholen

	Timestamp beitrittszeit(Giveaway g, String id) {
		return DBUtil.getValueFromSQL("SELECT entered_at FROM giveaway_entries WHERE giveaway_id = ? AND discord_id = ?",
				Timestamp.class, g.getId(), id);
	}

	/** Der Fall vom 31.12.: mehrere Rollen und Nutzer in einem Zug, erst danach wird aufgeräumt. */
	@Test
	void menueSetztAllesInEinemZug() {
		Giveaway g = neu(1);
		eintragen(g, A, B, C, WEG);
		Antwort m = befehl("restrict", HOST, "giveaway_id", g.getId());
		assertTrue(m.aufgeschobenEphemeral);
		assertTrue(m.text.contains("Wer darf bei"), m.text);
		assertEquals("giveaway_regelwahl_restrict_" + g.getId() + "_" + HOST, m.menueId());
		Antwort v = waehle(m.menueId(), HOST, List.of(R_VIP, R_BANN), List.of(B));
		assertTrue(v.text.contains("Das entfernt 1 von 4 Teilnehmern:** " + WEG), v.text);
		assertEquals(4, teilnehmer(g).size());
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()), "noch nichts gespeichert");
		Antwort ok = ja(v, HOST);
		assertTrue(ok.text.contains("Aus der Teilnahme entfernt (1)"), ok.text);
		Regeln r = GiveawayRegel.laden(g.getId());
		assertEquals(Set.of(R_VIP, R_BANN), r.erlaubteRollen());
		assertEquals(Set.of(B), r.erlaubteNutzer());
		assertEquals(Set.of(A, B, C), Set.copyOf(teilnehmer(g)));
		var eb = giveaway.buildGiveawayEmbed(g, 0, false, null, null).build();
		assertTrue(eb.getFields().stream().anyMatch(f -> "Teilnahme nur für".equals(f.getName()) && f.getValue().contains("<@" + B + ">")));
		assertTrue(kanal.isEmpty());
	}

	@Test
	void menueOhneBetroffeneSetztSofort() {
		Giveaway g = neu(1);
		eintragen(g, A);
		Antwort m = befehl("block", HOST, "giveaway_id", g.getId());
		assertTrue(m.menueId().startsWith("giveaway_regelwahl_block_"));
		Antwort a = waehle(m.menueId(), HOST, List.of(R_BANN), List.of(B, FREMD));
		assertTrue(a.text.startsWith("✅ Gesperrt: ") && a.zeilen.isEmpty(), a.text);
		assertEquals(Set.of(B, FREMD), GiveawayRegel.laden(g.getId()).gesperrteNutzer());
		assertEquals(Set.of(R_BANN), GiveawayRegel.laden(g.getId()).gesperrteRollen());
	}

	@Test
	void menueEveryoneSpeichertNichtsUndBleibtStehen() {
		Giveaway g = neu(1);
		String id = "giveaway_regelwahl_restrict_" + g.getId() + "_" + HOST;
		Antwort a = waehle(id, HOST, List.of(R_VIP, GUILD_ID), List.of(A));
		assertTrue(a.text.contains("@everyone") && a.text.contains("nichts gespeichert"), a.text);
		assertEquals(id, a.menueId());
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()), "auch die gültigen nicht");
	}

	@Test
	void jederKlickPrueftAufruferRechteUndEnde() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		String menue = "giveaway_regelwahl_restrict_" + g.getId() + "_";
		assertTrue(waehle(menue + HOST, FREMD, List.of(R_VIP), List.of()).text.contains("wer den Befehl aufgerufen"));
		assertTrue(waehle(menue + FREMD, FREMD, List.of(R_VIP), List.of()).text.contains("Keine Berechtigung"), "gebaute customId");
		assertTrue(waehle("giveaway_regelwahl_restrict_x_1", HOST, List.of(R_VIP), List.of()).text.contains("Ungültig"));

		// Admin öffnet die Vorschau, verliert dann das Recht
		Antwort v = befehl("restrict", ADMIN, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(ja(v, HOST).text.contains("wer den Befehl aufgerufen"), "auch der Host nicht");
		DBUtil.executeUpdate("UPDATE users SET is_admin = false WHERE discord_id = ?", ADMIN);
		assertTrue(ja(v, ADMIN).text.contains("Keine Berechtigung"));
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));

		// Giveaway endet zwischen Vorschau und Klick
		Antwort v2 = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		g.end(B);
		assertTrue(ja(v2, HOST).text.contains("bereits beendet"));
		assertTrue(waehle(menue + HOST, HOST, List.of(R_VIP), List.of()).text.contains("bereits beendet"));
		assertEquals(Set.of(A, B), Set.copyOf(teilnehmer(g)));
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
		// auch direkt in der Datenbank: nichts mehr nach dem Ende
		assertTrue(GiveawayRegel.hinzufuegenAlle(g.getId(), List.of(new GiveawayRegel.Eintrag(Art.ERLAUBT_ROLLE, R_VIP)), HOST).isEmpty());
		assertTrue(GiveawayEntry.entfernenUndMerken(g.getId(), List.of(B)).isEmpty());
	}

	@Test
	void abbrechenDoppelklickUndAblauf() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		Antwort v = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(klick(v.knopf(GiveawayAuswahl.NEIN).getId(), HOST).text.startsWith("Abgebrochen"));
		assertNull(ja(v, HOST).text, "nach dem Abbrechen tut Ja nichts mehr");
		assertEquals(Set.of(A, B), Set.copyOf(teilnehmer(g)));
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));

		Antwort v2 = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(ja(v2, HOST).text.startsWith("✅"));
		befehl("unrestrict", HOST, "giveaway_id", g.getId());
		Antwort doppelt = ja(v2, HOST);
		assertTrue(doppelt.aufgeschoben && doppelt.alle.isEmpty(), "bestätigt, aber ohne Wirkung und ohne die Antwort zu überschreiben");
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));

		GiveawayAuswahl.gueltigMs = -1;
		try {
			Antwort v3 = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
			assertTrue(ja(v3, HOST).text.contains("abgelaufen"));
		} finally {
			GiveawayAuswahl.gueltigMs = 15 * 60 * 1000L;
		}
		assertTrue(klick(GiveawayAuswahl.JA + "gibtsnicht", HOST).text.contains("abgelaufen"), "z. B. nach einem Neustart");
		assertEquals(Set.of(A, B), Set.copyOf(teilnehmer(g)));
	}

	@Test
	void gleichzeitigerDoppelklickWirktEinmal() throws Exception {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		Antwort v = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		List<Antwort> antworten = new CopyOnWriteArrayList<>();
		List<Thread> t = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			t.add(new Thread(() -> antworten.add(ja(v, HOST))));
		}
		t.forEach(Thread::start);
		for (Thread x : t) x.join(20_000);
		assertEquals(4, antworten.size());
		assertEquals(1, antworten.stream().filter(a -> a.text != null).count(), "genau eine Antwort");
		assertEquals(List.of(A), teilnehmer(g));
	}

	/** Zwischen Vorschau und Ja ändert jemand die Regeln so, dass es mehr träfe: noch einmal fragen. */
	@Test
	void geaenderteRegelnFragenErneut() {
		Giveaway g = neu(1);
		eintragen(g, A, B, C);
		Antwort v = befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(B));
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, C, ADMIN); // noch nicht aufgeräumt
		Antwort v2 = ja(v, HOST);
		assertTrue(v2.text.contains("inzwischen") && v2.text.contains("Das entfernt 2 von 3"), v2.text);
		assertEquals(3, teilnehmer(g).size());
		assertTrue(ja(v2, HOST).text.contains("entfernt (2)"));
		assertEquals(List.of(A), teilnehmer(g));
	}

	/** Wer nach der Vorschau die Rolle verliert, fliegt nicht ungefragt; wer neu dazukam, schon. */
	@Test
	void nurGezeigteUndNeueWerdenEntfernt() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		Antwort v = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		mitglied(A); // Rolle weg
		eintragen(g, FREMD); // tritt nach der Vorschau bei
		Antwort a = ja(v, HOST);
		assertTrue(a.text.contains("entfernt (2)") && a.text.contains("1 Teilnehmer ließ"), a.text);
		assertEquals(List.of(A), teilnehmer(g));
	}

	@Test
	void entfernteKommenMitAlterBeitrittszeitZurueck() {
		Giveaway g = neu(1);
		eintragen(g, A, B, C);
		DBUtil.executeUpdate("UPDATE giveaway_entries SET entered_at = '2026-12-24 18:00+01' WHERE giveaway_id = ? AND discord_id = ?", g.getId(), B);
		Timestamp alt = beitrittszeit(g, B);
		ja(befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(B), "rolle", rollen.get(R_BANN)), HOST);
		assertEquals(List.of(A), teilnehmer(g));
		assertEquals(Set.of(B, C), Set.copyOf(GiveawayEntry.entfernte(g.getId())));

		Antwort u = befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "nutzer:" + B);
		assertTrue(u.text.contains("Wieder dabei (1): Name12") && u.text.contains("1 Entfernter darf"), u.text);
		assertTrue(u.pings.isEmpty());
		assertEquals(alt, beitrittszeit(g, B));
		assertEquals(List.of(C), GiveawayEntry.entfernte(g.getId()), "C hat noch die gesperrte Rolle");
		assertTrue(befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "rolle:" + R_BANN).text.contains("Wieder dabei (1)"));
		assertEquals(Set.of(A, B, C), Set.copyOf(teilnehmer(g)));
	}

	/** Weitere Erlaubnis holt zurück – der Weg aus dem Vorfall heraus. */
	@Test
	void weitereErlaubnisHoltZurueck() {
		Giveaway g = neu(1);
		mitglied(B, R_BANN);
		eintragen(g, A, B, FREMD);
		ja(befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP)), HOST);
		assertEquals(List.of(A), teilnehmer(g));
		Antwort a = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_BANN));
		assertTrue(a.text.contains("Wieder dabei (1): Name12"), a.text);
		Antwort n = befehl("restrict", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(FREMD));
		assertTrue(n.text.contains("Wieder dabei (1): Name16"), n.text);
		assertEquals(Set.of(A, B, FREMD), Set.copyOf(teilnehmer(g)));
		// einzelnen Nutzer wieder streichen: kein Rauswurf, aber Hinweis
		Antwort weg = befehl("unrestrict", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(FREMD));
		assertTrue(weg.text.contains("1 Teilnehmer erfüllt die Regeln damit nicht mehr"), weg.text);
		assertEquals(3, teilnehmer(g).size());
		assertTrue(befehl("unrestrict", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(FREMD)).text.contains("steht nicht auf"));
	}

	@Test
	void vonHandEntfernteKommenNichtZurueck() {
		Giveaway g = neu(1);
		eintragen(g, A, B, FREMD);
		// B: erst Regel, dann selbst wieder dabei (Merker noch da), dann von Hand entfernt
		ja(befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP)), HOST);
		eintragen(g, B);
		assertTrue(befehl("removeparticipant", ADMIN, "giveaway_id", g.getId(), "who", B).text.startsWith("✅"));
		// FREMD: durch die Regel draußen, dann ausdrücklich entfernt
		assertTrue(befehl("removeparticipant", ADMIN, "giveaway_id", g.getId(), "who", FREMD).text.contains("nicht mehr automatisch"));
		assertTrue(befehl("removeparticipant", ADMIN, "giveaway_id", g.getId(), "who", FREMD).text.contains("nimmt nicht teil"));
		befehl("unrestrict", HOST, "giveaway_id", g.getId());
		assertEquals(List.of(A), teilnehmer(g));
	}

	@Test
	void entfernterOhneLadbareRollenBleibtGemerkt() {
		Giveaway g = neu(1);
		eintragen(g, KAPUTT);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST);
		ja(befehl("block", HOST, "giveaway_id", g.getId(), "nutzer", nutzerOption(KAPUTT)), HOST);
		Antwort a = befehl("unblock", HOST, "giveaway_id", g.getId(), "eintrag", "nutzer:" + KAPUTT);
		assertTrue(a.text.contains("1 Entfernter ließ sich gerade nicht prüfen"), a.text);
		assertEquals(List.of(KAPUTT), GiveawayEntry.entfernte(g.getId()));
	}

	/** Löschen und Merken gehören zusammen: scheitert das Merken, bleibt der Teilnehmer. */
	@Test
	void ohneMerkenKeinEntfernen() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		DBUtil.executeUpdate("ALTER TABLE giveaway_entfernt RENAME TO giveaway_entfernt_testweg");
		try {
			Antwort a = ja(befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP)), HOST);
			assertTrue(a.text.contains("ließen sich gerade nicht austragen"), a.text);
			assertEquals(Set.of(A, B), Set.copyOf(teilnehmer(g)));
		} finally {
			DBUtil.executeUpdate("ALTER TABLE giveaway_entfernt_testweg RENAME TO giveaway_entfernt");
		}
	}

	/** Teilnehmer nicht lesbar darf nie „betrifft niemanden“ heißen. */
	@Test
	void teilnehmerNichtLesbarSpeichertNichts() {
		Giveaway g = neu(1);
		eintragen(g, A, B);
		DBUtil.executeUpdate("ALTER TABLE giveaway_entries RENAME TO giveaway_entries_testweg");
		try {
			Antwort a = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
			assertTrue(a.text.contains("Nichts geändert"), a.text);
		} finally {
			DBUtil.executeUpdate("ALTER TABLE giveaway_entries_testweg RENAME TO giveaway_entries");
		}
		assertEquals(Regeln.KEINE, GiveawayRegel.laden(g.getId()));
	}

	/** Größenordnung des Vorfalls: 166 von 186, Antwort passt in eine Nachricht. */
	@Test
	void vorschauBeiVielenTeilnehmern() {
		Giveaway g = neu(1);
		for (int i = 100; i < 286; i++) {
			String id = "9200000000000001" + i;
			Member m = mitglied(id, i < 120 ? new String[] { R_VIP } : new String[0]);
			when(m.getEffectiveName()).thenReturn("Ein_ziemlich_langer_Name_" + i);
			eintragen(g, id);
		}
		Antwort v = befehl("restrict", HOST, "giveaway_id", g.getId(), "rolle", rollen.get(R_VIP));
		assertTrue(v.text.contains("Das entfernt 166 von 186 Teilnehmern") && v.text.contains("weitere"), v.text);
		assertTrue(v.text.contains("Noch ist nichts gespeichert"), "nicht abgeschnitten");
		Antwort a = ja(v, HOST);
		assertTrue(a.text.contains("entfernt (166)"), a.text);
		assertEquals(20, teilnehmer(g).size());
		assertTrue(befehl("unrestrict", HOST, "giveaway_id", g.getId()).text.contains("Wieder dabei (166)"));
		assertEquals(186, teilnehmer(g).size());
	}

	@Test
	void knopfBeiNurErlaubtenNutzern() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_NUTZER, A, HOST);
		assertTrue(knopf(g, B).text.contains("nur ausgewählte Nutzer"));
		assertTrue(knopf(g, A).text.startsWith("Du nimmst nun"));
		assertTrue(giveaway.regelUebersicht(GiveawayRegel.laden(g.getId()), guild, jda).contains("Nur für diese Nutzer: Name11"));
	}

	/** Bestehende Tabelle mit altem CHECK (Stand Produktiv am 31.12.2026), auch mit anderem Constraint-Namen. */
	@Test
	void migrationErweitertAltenCheck() throws Exception {
		String oid = "SELECT oid::bigint FROM pg_constraint WHERE conrelid = 'giveaway_regeln'::regclass AND contype = 'c'";
		var start = lostmanager.dbutil.Connection.class.getDeclaredMethod("addMissingColumns");
		start.setAccessible(true);
		for (String name : new String[] { "giveaway_regeln_art_check", "ganz_anders" }) {
			Giveaway g = neu(1);
			DBUtil.executeUpdate("DROP TABLE giveaway_regeln");
			DBUtil.executeUpdate("CREATE TABLE giveaway_regeln (giveaway_id BIGINT NOT NULL REFERENCES giveaways(id) ON DELETE CASCADE, "
					+ "art TEXT NOT NULL CONSTRAINT " + name + " CHECK (art IN ('sperre_nutzer', 'sperre_rolle', 'erlaubt_rolle')), "
					+ "ziel_id VARCHAR(20) NOT NULL, angelegt_von VARCHAR(20), "
					+ "angelegt_am TIMESTAMPTZ NOT NULL DEFAULT now(), PRIMARY KEY (giveaway_id, art, ziel_id))");
			assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_ROLLE, R_VIP, HOST));
			assertEquals(-1, GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_NUTZER, A, HOST), "alter CHECK lehnt ab");
			start.invoke(null);
			assertEquals(1, GiveawayRegel.hinzufuegen(g.getId(), Art.ERLAUBT_NUTZER, A, HOST));
			assertEquals(Set.of(R_VIP), GiveawayRegel.laden(g.getId()).erlaubteRollen(), "alte Regel bleibt");
			assertNull(DBUtil.executeUpdate("INSERT INTO giveaway_regeln (giveaway_id, art, ziel_id) VALUES (?, 'quatsch', '1')", g.getId()));
			Long vorher = DBUtil.getValueFromSQL(oid, Long.class);
			assertNotNull(vorher);
			start.invoke(null);
			assertEquals(vorher, DBUtil.getValueFromSQL(oid, Long.class), "zweiter Start fasst den CHECK nicht an");
		}
	}

	// --------------------------------------------------------------- setprize

	@Test
	void setprize() {
		Giveaway g = neu(1);
		Antwort fremd = befehl("setprize", FREMD, "giveaway_id", g.getId(), "prize", "Neu");
		assertTrue(fremd.text.contains("Keine Berechtigung"));
		assertTrue(befehl("setprize", HOST, "giveaway_id", g.getId(), "prize", "   ").text.contains("nicht leer"));
		assertTrue(befehl("setprize", HOST, "giveaway_id", g.getId(), "prize", "x".repeat(201)).text.contains("200"));
		assertTrue(befehl("setprize", HOST, "giveaway_id", g.getId(), "prize", " Testpreis ").text.contains("bereits"));
		Antwort ok = befehl("setprize", HOST, "giveaway_id", g.getId(), "prize", "@everyone 1000 Gems");
		assertTrue(ok.text.startsWith("✅ Preis geändert"), ok.text);
		assertTrue(ok.pings.isEmpty());
		assertEquals(Boolean.TRUE, ok.ephemeral);
		assertEquals("@everyone 1000 Gems", Giveaway.getById(g.getId()).getPrize());
		assertTrue(befehl("setprize", ADMIN, "giveaway_id", g.getId(), "prize", "Admin-Preis").text.startsWith("✅"));
		assertTrue(befehl("setprize", HOST, "giveaway_id", 999999999L, "prize", "A").text.contains("nicht gefunden"));
		g.end(null);
		assertTrue(befehl("setprize", HOST, "giveaway_id", g.getId(), "prize", "Zu spät").text.contains("beendet"));
		assertFalse(Giveaway.getById(g.getId()).setPrize("auch nicht direkt"), "UPDATE nur bei laufenden");
		assertEquals("Admin-Preis", Giveaway.getById(g.getId()).getPrize());
	}

	// ------------------------------------------------------------ Teilnehmerliste / Autocomplete

	@Test
	void teilnehmerlisteZeigtRegelnNurVerwaltern() {
		Giveaway g = neu(1);
		eintragen(g, A);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		for (String wer : new String[] { HOST, FREMD }) {
			SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
			when(ev.getName()).thenReturn("giveaway");
			when(ev.getSubcommandName()).thenReturn("participants");
			User u = mock(User.class);
			when(u.getId()).thenReturn(wer);
			when(ev.getUser()).thenReturn(u);
			when(ev.getMember()).thenReturn(mitglieder.get(wer));
			when(ev.getJDA()).thenReturn(jda);
			setze(ev, "giveaway_id", g.getId());
			List<net.dv8tion.jda.api.entities.MessageEmbed> embeds = new ArrayList<>();
			when(ev.replyEmbeds(any(net.dv8tion.jda.api.entities.MessageEmbed.class), any(net.dv8tion.jda.api.entities.MessageEmbed[].class)))
					.thenAnswer(i -> {
						embeds.add(i.getArgument(0));
						return mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
					});
			new giveaway().onSlashCommandInteraction(ev);
			String beschreibung = String.valueOf(embeds.get(0).getDescription());
			if (wer.equals(HOST)) {
				assertTrue(beschreibung.contains("Gesperrte Nutzer: Name12"), beschreibung);
			} else {
				assertFalse(beschreibung.contains("Gesperrt"), "Fremde sehen keine Sperren: " + beschreibung);
			}
		}
	}

	@Test
	void autocompleteUnblockNurFuerVerwalter() {
		Giveaway g = neu(1);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_NUTZER, B, HOST);
		GiveawayRegel.hinzufuegen(g.getId(), Art.SPERRE_ROLLE, R_BANN, HOST);
		for (String wer : new String[] { HOST, FREMD }) {
			CommandAutoCompleteInteractionEvent ev = mock(CommandAutoCompleteInteractionEvent.class);
			when(ev.getName()).thenReturn("giveaway");
			when(ev.getSubcommandName()).thenReturn("unblock");
			User u = mock(User.class);
			when(u.getId()).thenReturn(wer);
			when(ev.getUser()).thenReturn(u);
			when(ev.getMember()).thenReturn(mitglieder.get(wer));
			when(ev.getJDA()).thenReturn(jda);
			setze(ev, "giveaway_id", g.getId());
			AutoCompleteQuery q = mock(AutoCompleteQuery.class);
			when(q.getValue()).thenReturn("");
			when(ev.getFocusedOption()).thenReturn(q);
			List<Command.Choice> gesehen = new ArrayList<>();
			when(ev.replyChoices(any(Collection.class))).thenAnswer(i -> {
				gesehen.addAll(i.getArgument(0));
				return mock(AutoCompleteCallbackAction.class);
			});
			new giveaway().onCommandAutoCompleteInteraction(ev);
			if (wer.equals(HOST)) {
				assertEquals(List.of("nutzer:" + B, "rolle:" + R_BANN), gesehen.stream().map(Command.Choice::getAsString).toList());
				assertEquals("Nutzer: Name12", gesehen.get(0).getName());
			} else {
				assertTrue(gesehen.isEmpty(), "Sperren nie für Fremde");
			}
		}
	}

	@Test
	void pingWinnersErlaubtNurDieGewinner() {
		Giveaway g = neu(1);
		g.setPrize("<@&" + R_VIP + "> Nitro");
		eintragen(g, A);
		giveaway.rollAndEndGiveaway(g.getId(), jda);
		assertEquals(1, kanal.size());
		assertTrue(kanalPings.get(0).isEmpty(), "keine Rollen-/Nutzer-Pings aus dem Preistext");
		assertArrayEquals(new String[] { A }, kanalNurNutzer.get(0));
		assertFalse(kanalPings.get(0).contains(MentionType.ROLE));
	}
}
