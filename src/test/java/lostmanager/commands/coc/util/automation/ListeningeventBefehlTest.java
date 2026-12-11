package lostmanager.commands.coc.util.automation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.testhilfe.RollenBasis;
import lostmanager.util.ListeningEventService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.unions.GuildChannelUnion;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.modals.Modal;
import net.dv8tion.jda.api.requests.restaction.interactions.ModalCallbackAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

/**
 * {@code /listeningevent}: Rechteprüfung und Eingabeprüfung beim Anlegen, Löschen und
 * Bearbeiten - nur die Wege, die nichts speichern (ein gespeichertes Event baut die
 * Scheduler neu auf, das gehört nicht in einen Test). Wegwerf-DB und Discord-Attrappe
 * aus {@link RollenBasis}.
 */
class ListeningeventBefehlTest extends RollenBasis {

	static final String MITGLIED = "9100000000000006001";
	static final String VIZE1 = "9100000000000006002";
	static final String VIZE2 = "9100000000000006003";
	static final String ADMIN = "9100000000000006004";
	static final String KANAL = "9100000000000006999";
	/** Gültiger Tag nach Spielregeln (RollenBasis-Clans wie #RTCLAN1 lässt ClanTag.parse nicht durch). */
	static final String EV_CLAN = "#2RQ8YLC0";
	/** Zweiter Event-Clan, in dem VIZE1 nichts zu sagen hat. */
	static final String EV_CLAN2 = "#2RQ8YLC2";
	/** Nebenclan von EV_CLAN: zuständig ist der Hauptclan. */
	static final String EV_NEBEN = "#2RQ8YLC8";

	/** Antworten eines Aufrufs: Embed-Beschreibungen oder "MODAL:<Titel>". */
	static final class Antwort {
		final List<String> texte = new CopyOnWriteArrayList<>();
		final CountDownLatch da = new CountDownLatch(1);
		volatile boolean ephemeral;

		String text() throws InterruptedException {
			assertTrue(da.await(6, TimeUnit.SECONDS), "keine Antwort");
			return texte.get(0);
		}
	}

	@BeforeEach
	void daten() {
		user(MITGLIED, false);
		user(VIZE1, false);
		user(VIZE2, false);
		user(ADMIN, true);
		eventClansWeg();
		lostmanager.dbutil.DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Eventclan Eins', 901)", EV_CLAN);
		lostmanager.dbutil.DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Eventclan Zwei', 902)", EV_CLAN2);
		lostmanager.dbutil.DBUtil.executeUpdate(
				"INSERT INTO sideclans (clan_tag, name, belongs_to, index) VALUES (?, 'Eventclan Neben', ?, 903)", EV_NEBEN,
				EV_CLAN);
		spieler("#RTLE0001", MITGLIED, CLAN1, "member");
		spieler("#RTLE0002", VIZE1, CLAN1, "coLeader");
		spieler("#RTLE0003", VIZE2, CLAN2, "leader");
		spieler("#RTLE0004", VIZE1, EV_CLAN, "coLeader");
	}

	@org.junit.jupiter.api.AfterEach
	void eventClansWeg() {
		for (String tag : new String[] { EV_CLAN, EV_CLAN2, EV_NEBEN }) {
			lostmanager.dbutil.DBUtil.executeUpdate("DELETE FROM listening_events WHERE clan_tag = ?", tag);
			lostmanager.dbutil.DBUtil.executeUpdate("DELETE FROM clan_members WHERE clan_tag = ?", tag);
			lostmanager.dbutil.DBUtil.executeUpdate("DELETE FROM sideclans WHERE clan_tag = ?", tag);
			lostmanager.dbutil.DBUtil.executeUpdate("DELETE FROM clans WHERE tag = ?", tag);
		}
	}

	/** Gespeichertes Event direkt in der Tabelle (ohne Service: der baut die Scheduler neu auf). */
	private static long eventIn(String clan) {
		return lostmanager.dbutil.DBUtil.getValueFromSQL(
				"INSERT INTO listening_events (clan_tag, listeningtype, listeningvalue, actiontype, channel_id, actionvalues) "
						+ "VALUES (?, 'cw', 3600000, 'infomessage', ?, '[]'::jsonb) RETURNING id",
				Long.class, clan, KANAL);
	}

	private static boolean gibtEs(long id) {
		return ListeningEventService.exists(id);
	}

	private static void merke(Antwort a, String text) {
		a.texte.add(text);
		a.da.countDown();
	}

	/** Slash-Ereignis {@code /listeningevent <sub>} mit Optionen (Name, Wert, ...). */
	private Antwort lauf(String sub, String userId, String... optionen) throws Exception {
		Antwort a = new Antwort();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
		when(ev.getName()).thenReturn("listeningevent");
		when(ev.getSubcommandName()).thenReturn(sub);
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			OptionMapping o = mock(OptionMapping.class);
			final String wert = optionen[i + 1];
			when(o.getAsString()).thenReturn(wert);
			when(o.getAsLong()).thenAnswer(x -> Long.parseLong(wert));
			GuildChannelUnion kanal = mock(GuildChannelUnion.class);
			when(kanal.getId()).thenReturn(wert);
			when(o.getAsChannel()).thenReturn(kanal);
			when(ev.getOption(optionen[i])).thenReturn(o);
		}
		when(ev.replyEmbeds(any(MessageEmbed.class), any(MessageEmbed[].class))).thenAnswer(i -> {
			String text = i.getArgument(0, MessageEmbed.class).getDescription();
			// erst bei queue() als Antwort zählen - dann ist setEphemeral schon gesetzt
			return mock(ReplyCallbackAction.class, inv -> {
				String n = inv.getMethod().getName();
				if (n.equals("setEphemeral")) {
					a.ephemeral = Boolean.TRUE.equals(inv.getArgument(0));
				}
				if (n.equals("queue") && inv.getArguments().length == 0) {
					merke(a, text);
					return null;
				}
				return org.mockito.Answers.RETURNS_SELF.answer(inv);
			});
		});
		when(ev.replyModal(any(Modal.class))).thenAnswer(i -> {
			merke(a, "MODAL:" + i.getArgument(0, Modal.class).getTitle());
			return mock(ModalCallbackAction.class);
		});
		when(ev.deferReply()).thenReturn(mock(ReplyCallbackAction.class));
		Lauf l = new Lauf();
		InteractionHook hook = hookFuer(l);
		when(ev.getHook()).thenReturn(hook);
		new listeningevent().onSlashCommandInteraction(ev);
		// Antworten über den Hook (nach deferReply) nachreichen
		new Thread(() -> {
			try {
				if (l.erste.await(6, TimeUnit.SECONDS)) {
					merke(a, l.antworten.get(l.antworten.size() - 1));
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}).start();
		return a;
	}

	private String add(String user, String clan, String typ, String dauer, String aktion, String... mehr)
			throws Exception {
		String[] o = new String[10 + mehr.length];
		String[] basis = { "clan", clan, "type", typ, "duration", dauer, "actiontype", aktion, "channel", KANAL };
		System.arraycopy(basis, 0, o, 0, 10);
		System.arraycopy(mehr, 0, o, 10, mehr.length);
		return lauf("add", user, o).text();
	}

	// ------------------------------------------------------------------ Rechte

	@Test
	void mitgliederDuerfenNicht() throws Exception {
		String antwort = add(MITGLIED, EV_CLAN, "cw", "1h", "infomessage");
		assertTrue(antwort.contains("mindestens Vize-Anführer"), antwort);
		assertTrue(lauf("remove", MITGLIED, "id", "1").text().contains("mindestens Vize-Anführer"));
		assertTrue(lauf("list", MITGLIED).text().contains("mindestens Vize-Anführer"));
	}

	@Test
	void anlegenNurAlsVizeDesEventClans() throws Exception {
		// Seit 11.12.2026 wie die Website (ManagementApiHandler.pruefeRecht): Vize des Clans,
		// dem das Event gehört. VIZE2 ist Anführer in CLAN2 - für EV_CLAN reicht das nicht mehr.
		Antwort a = lauf("add", VIZE2, "clan", EV_CLAN, "type", "cw", "duration", "abc", "actiontype",
				"infomessage", "channel", KANAL);
		String antwort = a.text();
		assertTrue(antwort.contains("Vize-Anführer von Eventclan Eins (" + EV_CLAN + ")"), antwort);
		assertTrue(a.ephemeral, "Absage nur für den Aufrufer");
		assertFalse(antwort.contains("<@"), "keine Pings");
		// VIZE1 ist Vize in EV_CLAN, aber nicht in EV_CLAN2
		assertTrue(add(VIZE1, EV_CLAN2, "cw", "1h", "infomessage").contains("Vize-Anführer von Eventclan Zwei"));
		// erlaubt: kommt an der Rechteprüfung vorbei bis zur Eingabeprüfung
		assertTrue(add(VIZE1, EV_CLAN, "cw", "abc", "infomessage").startsWith("Ungültiges Dauer-Format"));
		// Nebenclan: zuständig ist der Hauptclan
		assertTrue(add(VIZE1, EV_NEBEN, "cw", "abc", "infomessage").startsWith("Ungültiges Dauer-Format"));
		assertTrue(add(VIZE2, EV_NEBEN, "cw", "abc", "infomessage").contains("Vize-Anführer von Eventclan Neben"));
		// Admins wie bisher überall
		assertTrue(add(ADMIN, EV_CLAN2, "cw", "abc", "infomessage").startsWith("Ungültiges Dauer-Format"));
		assertTrue(add(ADMIN, EV_NEBEN, "cw", "abc", "infomessage").startsWith("Ungültiges Dauer-Format"));
	}

	@Test
	void loeschenNurAlsVizeDesEventClans() throws Exception {
		long fremd = eventIn(EV_CLAN2);
		long eigen = eventIn(EV_CLAN);
		Antwort a = lauf("remove", VIZE1, "id", String.valueOf(fremd));
		assertTrue(a.text().contains("Vize-Anführer von Eventclan Zwei"), a.texte.toString());
		assertTrue(a.ephemeral);
		assertTrue(gibtEs(fremd), "fremdes Event darf nicht gelöscht sein");
		assertTrue(lauf("remove", VIZE2, "id", String.valueOf(eigen)).text().contains("Vize-Anführer von Eventclan Eins"));
		assertTrue(gibtEs(eigen));
		// Der erlaubte Weg löscht wirklich (Service baut die Scheduler neu auf) - hier nur die Regel selbst:
		assertTrue(listeningevent.darfEventsVon(VIZE1, EV_CLAN));
		assertTrue(listeningevent.darfEventsVon(VIZE1, EV_NEBEN));
		assertFalse(listeningevent.darfEventsVon(VIZE1, EV_CLAN2));
		assertTrue(listeningevent.darfEventsVon(ADMIN, EV_CLAN2));
		assertFalse(listeningevent.darfEventsVon(MITGLIED, CLAN1));
		assertFalse(listeningevent.darfEventsVon(VIZE1, "#2RQ8YLCU"), "unbekannter Clan: nur Admins");
		assertTrue(listeningevent.darfEventsVon(ADMIN, "#2RQ8YLCU"));
	}

	@Test
	void bearbeitenNurAlsVizeDesEventClansAuchBeimClanwechsel() throws Exception {
		long fremd = eventIn(EV_CLAN2);
		long eigen = eventIn(EV_CLAN);
		// fremdes Event ändern
		Antwort a = lauf("edit", VIZE1, "id", String.valueOf(fremd), "channel", "9100000000000006998");
		assertTrue(a.text().contains("Vize-Anführer von Eventclan Zwei"), a.texte.toString());
		assertTrue(a.ephemeral);
		// eigenes Event in einen fremden Clan schieben
		a = lauf("edit", VIZE1, "id", String.valueOf(eigen), "clan", EV_CLAN2);
		assertTrue(a.text().contains("Vize-Anführer von Eventclan Zwei"), a.texte.toString());
		// fremdes Event zu sich holen
		a = lauf("edit", VIZE2, "id", String.valueOf(eigen), "clan", EV_CLAN2);
		assertTrue(a.text().contains("Vize-Anführer von Eventclan Eins"), a.texte.toString());
		assertEquals(EV_CLAN, new lostmanager.datawrapper.ListeningEvent(eigen).getClanTag(), "nichts geändert");
		// erlaubt: kommt an der Rechteprüfung vorbei (ohne Änderung meldet die Bearbeitung selbst etwas)
		String erlaubt = lauf("edit", VIZE1, "id", String.valueOf(eigen)).text();
		assertFalse(erlaubt.contains("Vize-Anführer"), erlaubt);
		String admin = lauf("edit", ADMIN, "id", String.valueOf(fremd)).text();
		assertFalse(admin.contains("Vize-Anführer"), admin);
	}

	// ------------------------------------------------------------------ Anlegen

	@Test
	void ungueltigerClanTag() throws Exception {
		String antwort = add(VIZE1, "LOST 4", "cw", "1h", "infomessage");
		assertTrue(antwort.contains("kein gültiger Clan-Tag"), antwort);
	}

	@Test
	void dauerFormate() throws Exception {
		assertTrue(add(VIZE1, EV_CLAN, "cw", "2w", "infomessage").contains("Unbekannte Einheit"));
		assertTrue(add(VIZE1, EV_CLAN, "cw", "xh", "infomessage").contains("Ungültige Zahl"));
		assertTrue(add(VIZE1, EV_CLAN, "cwlday", "start", "infomessage").contains("'start' kann nur bei Clan War"));
		// Negative Dauer kommt bis zum Service und wird dort abgewiesen
		assertTrue(add(VIZE1, EV_CLAN, "raid", "-2h", "infomessage").contains("nicht negativ"));
	}

	@Test
	void typUndAktionPassenZusammen() throws Exception {
		assertTrue(add(VIZE1, EV_CLAN, "raid", "1h", "cwdonator").contains("CW Donator kann nur"));
		assertTrue(add(VIZE1, EV_CLAN, "cwlday", "1h", "filler").contains("Filler kann nur bei Clan War"));
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "raidfails").contains("Raidfails kann nur bei Raid"));
		assertTrue(add(VIZE1, EV_CLAN, "raid", "1h", "raidfails").contains("Dauer 0"));
		assertTrue(add(VIZE1, EV_CLAN, "raid", "0", "starfails").contains("nur bei CW oder CWL-Day"));
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "cwcount").contains("nur bei Season Ende"));
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "teleport").contains("Ungültiger Aktionstyp"));
	}

	@Test
	void kickpunktArtenBrauchenEinenGrund() throws Exception {
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "kickpoint").contains("Kickpoint-Grund ist erforderlich"));
		assertTrue(add(VIZE1, EV_CLAN, "raid", "0", "raidfails_kickpoint").contains("Kickpoint-Grund ist erforderlich"));
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "starfails_kickpoint").contains("Kickpoint-Grund ist erforderlich"));
		assertTrue(add(VIZE1, EV_CLAN, "seasonend", "0", "cwcount_kickpoint").contains("Kickpoint-Grund ist erforderlich"));
	}

	@Test
	void erlaubteKombinationenOeffnenIhrFormular() throws Exception {
		assertEquals("MODAL:CW Donator Einstellungen", add(VIZE1, EV_CLAN, "cwlday", "1d", "cwdonator"),
				"cwdonator auch als CWL-Tag (07.12.2026)");
		assertTrue(add(VIZE1, EV_CLAN, "cw", "0", "starfails").startsWith("MODAL:"));
		assertTrue(add(VIZE1, EV_CLAN, "raid", "0", "raidfails").startsWith("MODAL:"));
		assertTrue(add(VIZE1, "#2rq8ylc0", "cw", "1h", "infomessage").startsWith("MODAL:"),
				"Tag in Kleinbuchstaben wird gelesen");
	}

	// ------------------------------------------------------------------ Löschen / Bearbeiten

	@Test
	void unbekannteIdLoeschenOderBearbeiten() throws Exception {
		assertTrue(lauf("remove", VIZE1, "id", "987654321").text().contains("existiert nicht"));
		assertTrue(lauf("edit", VIZE1, "id", "987654321").text().contains("existiert nicht"));
	}

	// ------------------------------------------------------------------ Dauer

	@Test
	void dauerUeberlaufWirdAbgewiesen() {
		// 10^12 Tage passen nicht in einen long (ms) – vorher still übergelaufen.
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> ListeningEventService.parseDuration("1000000000000d"));
		assertTrue(e.getMessage().contains("zu groß"), e.getMessage());
		assertEquals(106_751_991L * 86_400_000L, ListeningEventService.parseDuration("106751991d"));
	}
}
