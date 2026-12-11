package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.nio.ByteBuffer;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.Bot;
import lostmanager.testhilfe.RollenBasis;
import lostmanager.util.DiscordRechte;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.ThreadMember;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.unions.IThreadContainerUnion;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

/**
 * {@code /checkreacts} und {@code /checkpoll} (seit 11.12.2026): nur Vize und höher, und
 * nur Nachrichten aus Kanälen, die der Aufrufer selbst lesen kann - der Bot liest mit
 * Administratorrechten überall. Gilt auch für die Aktualisieren-Knöpfe. Abgewiesen wird
 * ephemeral, vor dem deferReply und ohne die Nachricht anzufassen.
 */
class CheckRechteTest extends RollenBasis {

	static final String VIZE = "9100000000000009101";
	static final String MITGLIED = "9100000000000009102";
	static final String ADMIN = "9100000000000009103";
	static final String OFFEN = "123456789012345601";
	static final String GESPERRT = "123456789012345602";
	static final String FREMDSERVER = "123456789012345603";
	static final String NACHRICHT = "123456789012345699";

	MessageChannelUnion offen, gesperrt, fremd;

	@BeforeEach
	void aufbau() {
		user(VIZE, false);
		user(MITGLIED, false);
		user(ADMIN, true);
		spieler("#RTCR0001", VIZE, CLAN1, "coLeader");
		spieler("#RTCR0002", MITGLIED, CLAN1, "member");
		offen = kanal(OFFEN, guild);
		gesperrt = kanal(GESPERRT, guild);
		Guild andere = mock(Guild.class);
		when(andere.getId()).thenReturn("9100000000000000002");
		fremd = kanal(FREMDSERVER, andere);
	}

	/** Textkanal, den MessageUtil.getChannelById findet; jede Berührung bleibt sichtbar. */
	MessageChannelUnion kanal(String id, Guild g) {
		TextChannel k = mock(TextChannel.class,
				withSettings().extraInterfaces(MessageChannelUnion.class).defaultAnswer(Answers.RETURNS_MOCKS));
		when(k.getId()).thenReturn(id);
		when(k.getGuild()).thenReturn(g);
		when(Bot.getJda().getTextChannelById(id)).thenReturn(k);
		return (MessageChannelUnion) k;
	}

	/** Discord-Mitglied, das genau den Kanal OFFEN lesen kann. */
	Member member(String id) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(id);
		when(m.getGuild()).thenReturn(guild);
		when(m.hasPermission((TextChannel) offen, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY))
				.thenReturn(true);
		when(m.hasPermission((TextChannel) fremd, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY))
				.thenReturn(true);
		return m;
	}

	Lauf rufe(ListenerAdapter befehl, String name, String userId, String kanalId) throws Exception {
		Lauf l = befehl(name, userId, "message_link",
				"https://discord.com/channels/" + GUILD + "/" + kanalId + "/" + NACHRICHT, "emoji", "✅");
		rolleOption(l, "role", rollen.get(ROLLE_MEMBER_1));
		Member m = member(userId);
		when(l.event.getMember()).thenReturn(m);
		befehl.onSlashCommandInteraction(l.event);
		return l;
	}

	static String knopfId(String praefix, String kanalId) {
		ByteBuffer b = ByteBuffer.allocate(praefix.equals("cr_") ? 26 : 24);
		b.putLong(Long.parseLong(ROLLE_MEMBER_1));
		b.putLong(Long.parseLong(kanalId));
		b.putLong(Long.parseLong(NACHRICHT));
		// checkreacts: zwei leere Emoji-Einträge (je ein Null-Byte)
		return praefix + Base64.getUrlEncoder().withoutPadding().encodeToString(b.array());
	}

	// ------------------------------------------------------------------ Befehl

	@Test
	void mitgliederWerdenEphemeralAbgewiesen() throws Exception {
		for (var b : new ListenerAdapter[] { new checkreacts(), new checkpoll() }) {
			String name = b instanceof checkreacts ? "checkreacts" : "checkpoll";
			Lauf l = rufe(b, name, MITGLIED, OFFEN);
			assertTrue(l.antwort().contains("mindestens Vize-Anführer"), name + ": " + l.antworten);
			assertTrue(l.ephemeral, name);
			assertFalse(l.aufgeschoben, name + ": vor dem deferReply abweisen");
			verify(offen, never()).retrieveMessageById(anyString());
		}
	}

	@Test
	void vizeOhneSichtAufDenKanalWirdAbgewiesen() throws Exception {
		for (var b : new ListenerAdapter[] { new checkreacts(), new checkpoll() }) {
			String name = b instanceof checkreacts ? "checkreacts" : "checkpoll";
			Lauf l = rufe(b, name, VIZE, GESPERRT);
			assertEquals("Du kannst den Kanal dieser Nachricht nicht sehen.", l.antwort(), name);
			assertTrue(l.ephemeral);
			assertFalse(l.aufgeschoben);
			verify(gesperrt, never()).retrieveMessageById(anyString());
			// Auch ein Admin sieht nur, was er in Discord lesen kann
			l = rufe(b, name, ADMIN, GESPERRT);
			assertEquals("Du kannst den Kanal dieser Nachricht nicht sehen.", l.antwort(), name);
		}
	}

	@Test
	void kanalAufEinemAnderenServerWirdAbgewiesen() throws Exception {
		Lauf l = rufe(new checkreacts(), "checkreacts", VIZE, FREMDSERVER);
		assertEquals("Du kannst den Kanal dieser Nachricht nicht sehen.", l.antwort());
		verify(fremd, never()).retrieveMessageById(anyString());
	}

	@Test
	void vizeUndAdminMitSichtKommenDurch() throws Exception {
		for (var b : new ListenerAdapter[] { new checkreacts(), new checkpoll() }) {
			String name = b instanceof checkreacts ? "checkreacts" : "checkpoll";
			for (String wer : new String[] { VIZE, ADMIN }) {
				Lauf l = rufe(b, name, wer, OFFEN);
				assertTrue(l.aufgeschoben, name + " " + wer);
				assertFalse(l.ephemeral);
			}
		}
		Thread.sleep(300);
		verify(offen, org.mockito.Mockito.atLeast(4)).retrieveMessageById(NACHRICHT);
	}

	// ------------------------------------------------------------------ Aktualisieren-Knopf

	@Test
	void aktualisierenNurFuerVizeMitSicht() throws Exception {
		for (var b : new ListenerAdapter[] { new checkreacts(), new checkpoll() }) {
			String p = b instanceof checkreacts ? "cr_" : "cp_";
			Lauf l = knopf(knopfId(p, OFFEN), MITGLIED);
			Member mMITGLIED = member(MITGLIED);
			when(l.knopfEvent.getMember()).thenReturn(mMITGLIED);
			b.onButtonInteraction(l.knopfEvent);
			assertTrue(l.antwort().contains("mindestens Vize-Anführer"), p);
			assertTrue(l.ephemeral);
			assertFalse(l.aufgeschoben, p + ": Ergebnis-Nachricht bleibt unangetastet");

			l = knopf(knopfId(p, GESPERRT), VIZE);
			Member mVIZE = member(VIZE);
			when(l.knopfEvent.getMember()).thenReturn(mVIZE);
			b.onButtonInteraction(l.knopfEvent);
			assertEquals("Du kannst den Kanal dieser Nachricht nicht sehen.", l.antwort(), p);
			assertFalse(l.aufgeschoben);

			l = knopf(knopfId(p, OFFEN), VIZE);
			Member mVIZE2 = member(VIZE);
			when(l.knopfEvent.getMember()).thenReturn(mVIZE2);
			when(l.knopfEvent.getInteraction()).thenReturn(l.knopfEvent);
			b.onButtonInteraction(l.knopfEvent);
			assertTrue(l.aufgeschoben, p + ": Vize mit Sicht aktualisiert");
		}
	}

	// ------------------------------------------------------------------ Regel selbst

	@Test
	void privateThreadsNurFuerMitgliederOderThreadVerwalter() {
		IThreadContainerUnion eltern = mock(IThreadContainerUnion.class);
		ThreadChannel t = mock(ThreadChannel.class);
		when(t.getGuild()).thenReturn(guild);
		when(t.isPublic()).thenReturn(false);
		when(t.getParentChannel()).thenReturn(eltern);
		Member m = member(VIZE);
		when(m.hasPermission(t, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)).thenReturn(true);
		assertFalse(DiscordRechte.siehtKanal(m, t), "privater Thread ohne Mitgliedschaft");
		when(t.getThreadMemberById(VIZE)).thenReturn(mock(ThreadMember.class));
		assertTrue(DiscordRechte.siehtKanal(m, t), "Mitglied des Threads");

		Member verwalter = member(ADMIN);
		when(verwalter.hasPermission(t, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)).thenReturn(true);
		assertFalse(DiscordRechte.siehtKanal(verwalter, t));
		when(verwalter.hasPermission(eltern, Permission.MANAGE_THREADS)).thenReturn(true);
		assertTrue(DiscordRechte.siehtKanal(verwalter, t), "Threads verwalten am Elternkanal");

		when(t.isPublic()).thenReturn(true);
		assertFalse(DiscordRechte.siehtKanal(member(MITGLIED), t), "öffentlich, aber ohne Kanalrecht");
		assertFalse(DiscordRechte.siehtKanal(null, t));
		assertFalse(DiscordRechte.siehtKanal(m, null));
	}

	@Test
	void unbekannterKanalWirdNichtVorabAbgewiesen() {
		// Den meldet der Befehl selbst („Channel … nicht gefunden“) - die Vorabprüfung verrät nichts.
		assertNull(DiscordRechte.nachrichtVerweigert(member(VIZE), "123456789012345600"));
		assertNull(DiscordRechte.nachrichtVerweigert(member(VIZE), "kaputt"));
		assertNull(DiscordRechte.nachrichtVerweigert(member(VIZE), null));
		assertNull(checkreacts.kanalAusLink("123"));
		assertEquals(OFFEN, checkpoll.kanalAusLink("https://discord.com/channels/1/" + OFFEN + "/2"));
	}
}
