package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.Mockito;

import lostmanager.Bot;
import lostmanager.commands.coc.f2pcwl.F2PCwlCommand;
import lostmanager.commands.roster.RosterCommand;
import lostmanager.datawrapper.Giveaway;
import lostmanager.datawrapper.Roster;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

/**
 * Rechte der übrigen Verwaltungsbefehle: /f2pcwl, /roster, /giveaway und die
 * Ping-Knöpfe von /checkreacts und /checkpoll. Festgenagelt wird die erkennbare
 * Politik (wer darf was) und dass vor der Ablehnung nichts geschrieben, gepostet
 * oder aufgeschoben (deferReply) wird. Wegwerf-Datenbank, Discord als Attrappen.
 */
class VerwaltungsRechteTest extends RollenBasis {

	static final String VIZE = "9100000000000007001";
	static final String ELDER = "9100000000000007002";
	static final String MITGLIED = "9100000000000007003";
	static final String ADMIN = "9100000000000007004";
	static final String FREMD = "9100000000000007005"; // nicht verknüpft
	static final String VERSTECKT = "9100000000000007006"; // versteckter Vize

	@BeforeEach
	void rechteAufbau() {
		user(VIZE, false);
		user(ELDER, false);
		user(MITGLIED, false);
		user(ADMIN, true);
		user(VERSTECKT, false);
		spieler("#RTRV", VIZE, CLAN2, "coLeader");
		spieler("#RTRE", ELDER, CLAN1, "admin");
		spieler("#RTRM", MITGLIED, CLAN1, "member");
		spieler("#RTRH", VERSTECKT, CLAN1, "hiddencoleader");
		aufraeumenEigene();
	}

	@AfterEach
	void rechteAbbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			aufraeumenEigene();
		}
	}

	private void aufraeumenEigene() {
		DBUtil.executeUpdate("DELETE FROM roster_clans WHERE roster_name LIKE 'RT-%'");
		DBUtil.executeUpdate("DELETE FROM rosters WHERE name LIKE 'RT-%'");
		DBUtil.executeUpdate("DELETE FROM giveaway_entries WHERE giveaway_id IN (SELECT id FROM giveaways WHERE prize LIKE 'RT-%')");
		DBUtil.executeUpdate("DELETE FROM giveaways WHERE prize LIKE 'RT-%'");
	}

	/** Direkte Antworten (event.reply) samt ephemeral-Merker. */
	static class Direkt {
		final List<String> texte = new CopyOnWriteArrayList<>();
		final List<Boolean> ephemeral = new CopyOnWriteArrayList<>();
	}

	private Direkt direkt(Lauf lauf) {
		Direkt d = new Direkt();
		when(lauf.event.reply(anyString())).thenAnswer(i -> {
			d.texte.add(i.getArgument(0));
			d.ephemeral.add(false);
			ReplyCallbackAction a = mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
			Mockito.doAnswer(x -> {
				d.ephemeral.set(d.ephemeral.size() - 1, x.getArgument(0));
				return a;
			}).when(a).setEphemeral(Mockito.anyBoolean());
			return a;
		});
		when(lauf.event.replyEmbeds(any(net.dv8tion.jda.api.entities.MessageEmbed.class),
				any(net.dv8tion.jda.api.entities.MessageEmbed[].class))).thenAnswer(i -> {
					d.texte.add("[embed] " + i.getArgument(0, net.dv8tion.jda.api.entities.MessageEmbed.class).getTitle());
					d.ephemeral.add(false);
					return mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
				});
		return d;
	}

	private Lauf slash(String befehl, String sub, String userId, String... optionen) {
		Lauf lauf = befehl(befehl, userId, optionen);
		when(lauf.event.getSubcommandName()).thenReturn(sub);
		when(lauf.event.getJDA()).thenReturn(Bot.getJda());
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			if (optionen[i + 1].matches("\\d{1,18}")) {
				net.dv8tion.jda.api.interactions.commands.OptionMapping o = lauf.event.getOption(optionen[i]);
				long wert = Long.parseLong(optionen[i + 1]);
				when(o.getAsLong()).thenReturn(wert);
			}
		}
		return lauf;
	}

	// ------------------------------------------------------------------
	// /f2pcwl – jeder Unterbefehl nur für Vize/Anführer/Admins
	// ------------------------------------------------------------------

	static final List<String> F2P_UNTERBEFEHLE = List.of("config", "show", "tag", "wechselstatus", "vorschlag",
			"aufstellung", "verschiebe", "uebernehmen", "auswertung", "bonus", "ankuendigen", "start", "trockenlauf");

	@Test
	void f2pcwlLehntMitgliedUndAeltestenAbOhneAufzuschieben() {
		for (String wer : List.of(MITGLIED, ELDER, FREMD)) {
			for (String sub : F2P_UNTERBEFEHLE) {
				Lauf lauf = slash("f2pcwl", sub, wer);
				Direkt d = direkt(lauf);
				new F2PCwlCommand().onSlashCommandInteraction(lauf.event);
				assertEquals(List.of("Dafür musst du Vize-Anführer sein!"), d.texte, wer + " " + sub);
				assertEquals(List.of(true), d.ephemeral, "Ablehnung nur für den Aufrufer sichtbar");
				verify(lauf.event, never()).deferReply();
				verify(lauf.event, never()).getHook();
			}
		}
	}

	@Test
	void f2pcwlLaesstVizeAuchAusAnderemClanAdminUndVerstecktenViceZu() throws Exception {
		// Politik: „Vize irgendwo“ reicht (isColeaderOrHigher), nicht nur in den F2P-Clans.
		for (String wer : List.of(VIZE, ADMIN, VERSTECKT)) {
			Lauf lauf = slash("f2pcwl", "gibtsnicht", wer);
			Direkt d = direkt(lauf);
			new F2PCwlCommand().onSlashCommandInteraction(lauf.event);
			assertEquals("Unbekannter Subcommand.", lauf.antwort(), wer);
			assertTrue(d.texte.isEmpty(), wer + ": " + d.texte);
			verify(lauf.event).deferReply();
		}
	}

	// ------------------------------------------------------------------
	// /roster – nur „post“ für alle
	// ------------------------------------------------------------------

	@Test
	void rosterNurPostFuerAlle() {
		Roster.createRoster("RT-Rechte", CLAN1, 10, Timestamp.from(Instant.now().plusSeconds(86400)), false);
		Roster.addClan("RT-Rechte", CLAN1);
		for (String sub : List.of("create", "clone", "delete", "modify", "close", "ping", "force_signup",
				"force_signoff", "clan_add", "clan_remove")) {
			Lauf lauf = slash("roster", sub, MITGLIED, "name", "RT-Rechte", "new_name", "RT-Klon", "clan", CLAN2,
					"min_town_hall", "1");
			Direkt d = direkt(lauf);
			new RosterCommand().onSlashCommandInteraction(lauf.event);
			assertEquals(List.of("Dafür musst du Vize-Anführer sein!"), d.texte, sub);
			assertEquals(List.of(true), d.ephemeral, sub);
		}
		Roster r = Roster.getRoster("RT-Rechte");
		assertNotNull(r, "Mitglied darf nicht löschen");
		assertFalse(r.isClosed(), "Mitglied darf nicht schließen");
		assertEquals(10, r.getMinTh(), "Mitglied darf nicht ändern");
		assertEquals(List.of(CLAN1), Roster.getClans("RT-Rechte"), "Mitglied darf keine Clans ändern");
		assertNull(Roster.getRoster("RT-Klon"));

		// post darf jeder (öffentliche Anmeldeliste).
		Lauf post = slash("roster", "post", MITGLIED, "name", "RT-Fehlt");
		Direkt d = direkt(post);
		new RosterCommand().onSlashCommandInteraction(post.event);
		assertEquals(List.of("Dieser Roster existiert nicht."), d.texte);
	}

	@Test
	void rosterVizeDarfVerwalten() {
		Roster.createRoster("RT-Rechte", CLAN1, 10, Timestamp.from(Instant.now().plusSeconds(86400)), false);
		Lauf lauf = slash("roster", "close", VIZE, "name", "RT-Rechte");
		Direkt d = direkt(lauf);
		new RosterCommand().onSlashCommandInteraction(lauf.event);
		assertTrue(d.texte.get(0).contains("wurde geschlossen"), d.texte.toString());
		assertTrue(Roster.getRoster("RT-Rechte").isClosed());
	}

	// ------------------------------------------------------------------
	// /giveaway
	// ------------------------------------------------------------------

	private Member discordMitglied(String userId, String... rollenIds) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(userId);
		List<Role> liste = new ArrayList<>();
		for (String id : rollenIds) {
			Role r = mock(Role.class);
			when(r.getId()).thenReturn(id);
			liste.add(r);
		}
		when(m.getRoles()).thenReturn(liste);
		return m;
	}

	private void alsMitglied(net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent ev, String userId,
			String... rollenIds) {
		Member m = discordMitglied(userId, rollenIds);
		when(ev.getMember()).thenReturn(m);
	}

	static String giveawayRolle() {
		String env = System.getenv("GIVEAWAY_ROLE_ID");
		return env != null && !env.isEmpty() ? env : "1489926297000870009";
	}

	private Giveaway giveawayVon(String host) {
		return Giveaway.create("RT-Preis", 1, host, "9100000000000009999", Timestamp.from(Instant.now().plusSeconds(3600)));
	}

	@Test
	void giveawayOhneRolleNurTeilnehmenUndAnsehen() {
		Giveaway g = giveawayVon(ADMIN);
		assertNotNull(g, "giveaways-Tabelle fehlt in der Wegwerf-DB");
		String id = String.valueOf(g.getId());
		Long vorher = DBUtil.getValueFromSQL("SELECT count(*) FROM giveaways", Long.class);
		for (String[] fall : new String[][] { { "create", "duration", "1h", "winners", "1", "prize", "RT-Neu" },
				{ "end", "giveaway_id", id }, { "reroll", "giveaway_id", id },
				{ "addparticipant", "giveaway_id", id, "who", MITGLIED },
				{ "removeparticipant", "giveaway_id", id, "who", MITGLIED },
				{ "setwinners", "giveaway_id", id, "winners", "5" },
				{ "setduration", "giveaway_id", id, "duration", "5h" } }) {
			String[] opt = java.util.Arrays.copyOfRange(fall, 1, fall.length);
			Lauf lauf = slash("giveaway", fall[0], MITGLIED, opt);
			alsMitglied(lauf.event, MITGLIED);
			Direkt d = direkt(lauf);
			new giveaway().onSlashCommandInteraction(lauf.event);
			assertEquals(1, d.texte.size(), fall[0] + ": " + d.texte);
			assertTrue(d.texte.get(0).startsWith("❌ Keine Berechtigung"), fall[0] + ": " + d.texte);
			assertEquals(List.of(true), d.ephemeral, fall[0]);
		}
		assertEquals(vorher, DBUtil.getValueFromSQL("SELECT count(*) FROM giveaways", Long.class), "nichts angelegt");
		Giveaway nachher = Giveaway.getById(g.getId());
		assertFalse(nachher.isEnded(), "nicht beendet");
		assertEquals(1, nachher.getWinnerCount(), "Gewinnerzahl unverändert");
		assertEquals(0, nachher.getEntryCount(), "niemand eingetragen");
	}

	@Test
	void giveawayHostDarfGewinnerzahlAendernAberNichtBeenden() {
		Giveaway g = giveawayVon(MITGLIED);
		String id = String.valueOf(g.getId());
		Lauf lauf = slash("giveaway", "setwinners", MITGLIED, "giveaway_id", id, "winners", "3");
		alsMitglied(lauf.event, MITGLIED);
		Direkt d = direkt(lauf);
		new giveaway().onSlashCommandInteraction(lauf.event);
		assertTrue(d.texte.get(0).startsWith("✅ Gewinneranzahl von **1** auf **3**"), d.texte.toString());
		assertEquals(3, Giveaway.getById(g.getId()).getWinnerCount());

		Lauf ende = slash("giveaway", "end", MITGLIED, "giveaway_id", id);
		alsMitglied(ende.event, MITGLIED);
		Direkt e = direkt(ende);
		new giveaway().onSlashCommandInteraction(ende.event);
		assertTrue(e.texte.get(0).startsWith("❌ Keine Berechtigung"), e.texte.toString());
	}

	@Test
	void giveawayHostDarfEndeAendernOhneDassDerAlteTimerAuslost() {
		Giveaway g = giveawayVon(MITGLIED); // Ende in 1 h
		String id = String.valueOf(g.getId());
		long alt = g.getEndTime().getTime();

		Lauf lauf = slash("giveaway", "setduration", MITGLIED, "giveaway_id", id, "duration", "5h");
		alsMitglied(lauf.event, MITGLIED);
		Direkt d = direkt(lauf);
		new giveaway().onSlashCommandInteraction(lauf.event);
		assertTrue(d.texte.get(0).startsWith("✅ Ende von"), d.texte.toString());
		long neu = Giveaway.getById(g.getId()).getEndTime().getTime();
		assertTrue(neu > alt + 3 * 3_600_000L, "Endzeit in der DB verlaengert");
		assertFalse(giveaway.endzeitErreicht(g.getId()), "alter Timer (1 h) darf nicht auslosen");

		// Verkuerzen auf jetzt+1m und ungueltige Eingabe
		Lauf kurz = slash("giveaway", "setduration", MITGLIED, "giveaway_id", id, "duration", "1m");
		alsMitglied(kurz.event, MITGLIED);
		direkt(kurz);
		new giveaway().onSlashCommandInteraction(kurz.event);
		assertTrue(Giveaway.getById(g.getId()).getEndTime().getTime() < neu);

		Lauf kaputt = slash("giveaway", "setduration", MITGLIED, "giveaway_id", id, "duration", "morgen");
		alsMitglied(kaputt.event, MITGLIED);
		Direkt k = direkt(kaputt);
		new giveaway().onSlashCommandInteraction(kaputt.event);
		assertTrue(k.texte.get(0).startsWith("❌ Ungültiges Zeitformat"), k.texte.toString());

		// Beendet: Endzeit bleibt gesperrt
		assertTrue(Giveaway.getById(g.getId()).claimEnding());
		Lauf beendet = slash("giveaway", "setduration", MITGLIED, "giveaway_id", id, "duration", "2h");
		alsMitglied(beendet.event, MITGLIED);
		Direkt b = direkt(beendet);
		new giveaway().onSlashCommandInteraction(beendet.event);
		assertTrue(b.texte.get(0).startsWith("❌ Dieses Giveaway ist bereits beendet"), b.texte.toString());
	}

	@Test
	void giveawayRolleOderAdminDarf() {
		Giveaway g = giveawayVon(ADMIN);
		String id = String.valueOf(g.getId());
		Lauf mitRolle = slash("giveaway", "addparticipant", MITGLIED, "giveaway_id", id);
		alsMitglied(mitRolle.event, MITGLIED, giveawayRolle());
		net.dv8tion.jda.api.interactions.commands.OptionMapping who = mock(
				net.dv8tion.jda.api.interactions.commands.OptionMapping.class);
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(ELDER);
		when(u.getName()).thenReturn("Elder");
		when(who.getAsUser()).thenReturn(u);
		when(mitRolle.event.getOption("who")).thenReturn(who);
		Direkt d = direkt(mitRolle);
		new giveaway().onSlashCommandInteraction(mitRolle.event);
		assertTrue(d.texte.get(0).startsWith("✅ Teilnehmer"), d.texte.toString());
		assertEquals(1, Giveaway.getById(g.getId()).getEntryCount());

		Lauf admin = slash("giveaway", "end", ADMIN, "giveaway_id", id);
		alsMitglied(admin.event, ADMIN);
		Direkt a = direkt(admin);
		new giveaway().onSlashCommandInteraction(admin.event);
		assertEquals("Möchtest du die Gewinner jetzt auslosen?", a.texte.get(0));
		assertEquals(List.of(true), a.ephemeral);
	}

	@Test
	void giveawayAuslosenKnopfPrueftRechteVorDemAufschieben() {
		Giveaway g = giveawayVon(ADMIN);
		GiveawayEntryHilfe.eintragen(g.getId(), MITGLIED);
		for (String knopf : List.of("giveaway_endroll_", "giveaway_endclose_")) {
			Lauf lauf = knopf(knopf + g.getId(), MITGLIED);
			ButtonInteractionEvent ev = lauf.knopfEvent;
			alsMitglied(ev, MITGLIED);
			List<String> antworten = new ArrayList<>();
			when(ev.reply(anyString())).thenAnswer(i -> {
				antworten.add(i.getArgument(0));
				return mock(ReplyCallbackAction.class, Answers.RETURNS_SELF);
			});
			new giveaway().onButtonInteraction(ev);
			assertEquals(List.of("❌ Keine Berechtigung!"), antworten, knopf);
			verify(ev, never()).deferEdit();
		}
		Giveaway nachher = Giveaway.getById(g.getId());
		assertFalse(nachher.isEnded(), "ein Teilnehmer darf das Giveaway weder auslosen noch schließen");
		assertNull(nachher.getWinners());
	}

	/** GiveawayEntry über SQL, damit der Test nicht an der Signatur hängt. */
	static class GiveawayEntryHilfe {
		static void eintragen(long id, String discordId) {
			lostmanager.datawrapper.GiveawayEntry.addEntry(id, discordId);
		}
	}

	// ------------------------------------------------------------------
	// /checkreacts, /checkpoll: Ping-Knopf nur für Vize/Anführer/Admins
	// ------------------------------------------------------------------

	static String kodiert(long... ids) {
		ByteBuffer b = ByteBuffer.allocate(8 * ids.length);
		for (long id : ids) {
			b.putLong(id);
		}
		return Base64.getUrlEncoder().encodeToString(b.array());
	}

	/** Drückt den Ping-Knopf; Rückgabe: was in den Kanal gesendet wurde. */
	private List<String> pingKnopf(net.dv8tion.jda.api.hooks.ListenerAdapter befehl, String knopfId, String userId)
			throws InterruptedException {
		Lauf lauf = knopf(knopfId, userId);
		ButtonInteractionEvent ev = lauf.knopfEvent;
		Message nachricht = ev.getMessage();
		when(nachricht.getContentRaw()).thenReturn(kodiert(9100000000000008001L, 9100000000000008002L));
		List<String> gesendet = new CopyOnWriteArrayList<>();
		MessageChannelUnion kanal = mock(MessageChannelUnion.class);
		when(kanal.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			gesendet.add(i.getArgument(0).toString());
			return mock(MessageCreateAction.class, Answers.RETURNS_SELF);
		});
		ButtonInteraction interaktion = mock(ButtonInteraction.class);
		when(interaktion.getMessageChannel()).thenReturn(kanal);
		when(ev.getInteraction()).thenReturn(interaktion);
		befehl.onButtonInteraction(ev);
		verify(ev).deferEdit();
		Thread.sleep(400); // Pings laufen in einem eigenen Thread
		return gesendet;
	}

	@Test
	void pingKnoepfeNurFuerVizeAnfuehrerAdmin() throws Exception {
		for (var befehl : List.<net.dv8tion.jda.api.hooks.ListenerAdapter>of(new checkreacts(), new checkpoll())) {
			String knopf = befehl instanceof checkreacts ? "crping" : "cpping";
			for (String wer : List.of(MITGLIED, ELDER, FREMD)) {
				assertEquals(List.of(), pingKnopf(befehl, knopf, wer), knopf + " " + wer + " darf nicht pingen");
			}
			for (String wer : List.of(VIZE, ADMIN, VERSTECKT)) {
				List<String> gesendet = pingKnopf(befehl, knopf, wer);
				assertEquals(1, gesendet.size(), knopf + " " + wer);
				assertTrue(gesendet.get(0).contains("<@9100000000000008001>")
						&& gesendet.get(0).contains("<@9100000000000008002>"), gesendet.toString());
			}
		}
	}
}
