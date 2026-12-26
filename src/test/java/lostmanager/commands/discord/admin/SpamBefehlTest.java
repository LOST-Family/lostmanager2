package lostmanager.commands.discord.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import net.dv8tion.jda.api.utils.cache.SortedSnowflakeCacheView;

/**
 * /spam als ganzer Ablauf (11.12.2026, zweite Testrunde): Wegwerf-DB für das Admin-Recht,
 * Discord nur als Attrappe. Festgenagelt wird, wer abgelehnt wird, dass vor einer Ablehnung
 * weder Timeout noch Säuberung angestoßen werden und dass der Grund nie im Journal steht.
 */
class SpamBefehlTest extends RollenBasis {

	static final String ADMIN = "9100000000000000041";
	static final String KEIN_ADMIN = "9100000000000000042";
	static final String ZIEL = "9100000000000000043";
	static final String ZIEL_ADMIN = "9100000000000000044";
	static final String GEHEIMER_GRUND = "Geheimgrund-XYZ-nur-im-Audit-Log";

	Member self;
	PrintStream altOut, altErr;
	ByteArrayOutputStream journal;

	@SuppressWarnings("unchecked")
	@BeforeEach
	void aufbauSpam() {
		user(ADMIN, true);
		user(KEIN_ADMIN, false);
		user(ZIEL_ADMIN, true);
		self = mock(Member.class);
		when(self.hasPermission(Permission.MODERATE_MEMBERS)).thenReturn(true);
		when(self.canInteract(any(Member.class))).thenReturn(true);
		when(guild.getSelfMember()).thenReturn(self);
		when(guild.getChannels()).thenReturn(List.of());
		SortedSnowflakeCacheView<ThreadChannel> cache = mock(SortedSnowflakeCacheView.class);
		when(cache.iterator()).thenAnswer(i -> new ArrayList<ThreadChannel>().iterator());
		when(guild.getThreadChannelCache()).thenReturn(cache);
		altOut = System.out;
		altErr = System.err;
		journal = new ByteArrayOutputStream();
		PrintStream tee = new PrintStream(journal, true);
		System.setOut(tee);
		System.setErr(tee);
	}

	@AfterEach
	void journalZurueck() {
		if (altOut == null) {
			return; // Test übersprungen (keine Wegwerf-Datenbank): nichts umgebogen
		}
		System.setOut(altOut);
		System.setErr(altErr);
	}

	/** Discord-Mitglied mit Timeout-Attrappe (immer erfolgreich). */
	@SuppressWarnings("unchecked")
	Member ziel(String id, boolean bot) {
		Member m = mock(Member.class);
		User u = mock(User.class);
		when(u.getId()).thenReturn(id);
		when(u.getIdLong()).thenReturn(Long.parseLong(id));
		when(u.getName()).thenReturn("name" + id);
		when(u.isBot()).thenReturn(bot);
		when(m.getUser()).thenReturn(u);
		when(m.getId()).thenReturn(id);
		when(m.getIdLong()).thenReturn(Long.parseLong(id));
		when(m.getGuild()).thenReturn(guild);
		AuditableRestAction<Void> to = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		doAnswer(i -> {
			((java.util.function.Consumer<Void>) i.getArgument(0)).accept(null);
			return null;
		}).when(to).queue(any(), any());
		when(m.timeoutFor(any(Duration.class))).thenReturn(to);
		return m;
	}

	/** /spam von {@code von} gegen {@code zielMember} (bzw. nur den Nutzer, wenn kein Mitglied). */
	Lauf spam(String von, User zielUser, Member zielMember, String grund, boolean ausfuehrerStehtUeber) {
		Lauf l = befehl("spam", von);
		when(l.event.deferReply(true)).thenReturn(mock(ReplyCallbackAction.class));
		Member ausfuehrer = mock(Member.class);
		when(ausfuehrer.getIdLong()).thenReturn(Long.parseLong(von));
		when(ausfuehrer.getId()).thenReturn(von);
		User ausfuehrerUser = l.event.getUser();
		when(ausfuehrerUser.getName()).thenReturn("pixel");
		when(ausfuehrer.getUser()).thenReturn(ausfuehrerUser);
		when(ausfuehrer.canInteract(any(Member.class))).thenReturn(ausfuehrerStehtUeber);
		when(l.event.getMember()).thenReturn(ausfuehrer);
		OptionMapping nutzer = mock(OptionMapping.class);
		when(nutzer.getAsUser()).thenReturn(zielUser);
		when(nutzer.getAsMember()).thenReturn(zielMember);
		when(l.event.getOption("nutzer")).thenReturn(nutzer);
		if (grund != null) {
			OptionMapping g = mock(OptionMapping.class);
			when(g.getAsString()).thenReturn(grund);
			when(l.event.getOption("grund")).thenReturn(g);
		}
		new spam().onSlashCommandInteraction(l.event);
		return l;
	}

	void nichtsAusgeloest(Member m) {
		verify(m, never()).timeoutFor(any(Duration.class));
		verify(guild, never()).getChannels();
	}

	@Test
	void adminMarkiertMitgliedStummUndSaeubertGrundNurImAudit() throws Exception {
		Member m = ziel(ZIEL, false);
		String antwort = spam(ADMIN, m.getUser(), m, GEHEIMER_GRUND, true).antwort();
		assertTrue(antwort.contains("Timeout für 1 h gesetzt"), antwort);
		assertTrue(antwort.contains("0 Nachricht(en) der letzten 30 Minuten"), antwort);
		verify(m).timeoutFor(Duration.ofHours(1));
		AuditableRestAction<Void> to = m.timeoutFor(Duration.ofHours(1));
		verify(to).reason("Spam (/spam von pixel): " + GEHEIMER_GRUND);
		verify(guild).getChannels();
		String j = journal.toString();
		assertTrue(j.contains("Spam command triggered by " + ADMIN + " against name" + ZIEL + " (" + ZIEL + ")"), j);
		assertFalse(j.contains(GEHEIMER_GRUND), "Grund darf nie ins Journal: " + j);
	}

	@Test
	void nichtAdminWirdAbgelehntOhneDassEtwasPassiert() throws Exception {
		Member m = ziel(ZIEL, false);
		String antwort = spam(KEIN_ADMIN, m.getUser(), m, null, true).antwort();
		assertTrue(antwort.contains("Admin sein"), antwort);
		nichtsAusgeloest(m);
		// Ablehnung vor jeder Zielprüfung: keine Geisterzeile für das Ziel
		assertNull(DBUtil.getValueFromSQL("SELECT discord_id FROM users WHERE discord_id = ?", String.class, ZIEL));
	}

	@Test
	void unbekannterNutzerIstKeinAdmin() throws Exception {
		Member m = ziel(ZIEL, false);
		String antwort = spam("9100000000000000049", m.getUser(), m, null, true).antwort();
		assertTrue(antwort.contains("Admin sein"), antwort);
		nichtsAusgeloest(m);
	}

	@Test
	void dbAdminAlsZielWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL_ADMIN, false);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("Admins"));
		nichtsAusgeloest(m);
	}

	@Test
	void discordAdministratorAlsZielWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL, false);
		when(m.hasPermission(Permission.ADMINISTRATOR)).thenReturn(true);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("Admins"));
		nichtsAusgeloest(m);
	}

	@Test
	void eigentuemerAlsZielWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL, false);
		when(m.isOwner()).thenReturn(true);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("Admins"));
		nichtsAusgeloest(m);
	}

	@Test
	void sichSelbstWirdAbgelehnt() throws Exception {
		Member m = ziel(ADMIN, false);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("selbst"));
		nichtsAusgeloest(m);
	}

	@Test
	void botWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL, true);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("Bots"));
		nichtsAusgeloest(m);
	}

	@Test
	void nichtMitgliedWirdAbgelehntUndNichtsGeloescht() throws Exception {
		Member m = ziel(ZIEL, false);
		assertTrue(spam(ADMIN, m.getUser(), null, null, true).antwort().contains("nicht (mehr)"));
		nichtsAusgeloest(m);
	}

	@Test
	void gleichHoheRolleWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL, false);
		assertTrue(spam(ADMIN, m.getUser(), m, null, false).antwort().contains("Rolle"));
		nichtsAusgeloest(m);
	}

	@Test
	void zielUeberDemBotWirdAbgelehnt() throws Exception {
		Member m = ziel(ZIEL, false);
		when(self.canInteract(m)).thenReturn(false);
		assertTrue(spam(ADMIN, m.getUser(), m, null, true).antwort().contains("über dem Bot"));
		nichtsAusgeloest(m);
	}

	@Test
	void ohneModerierRechtDesBotsMeldetFehlschlagAberSaeubert() throws Exception {
		Member m = ziel(ZIEL, false);
		when(self.hasPermission(Permission.MODERATE_MEMBERS)).thenReturn(false);
		String antwort = spam(ADMIN, m.getUser(), m, null, true).antwort();
		assertTrue(antwort.contains("Timeout hat nicht geklappt"), antwort);
		verify(m, never()).timeoutFor(any(Duration.class));
		verify(guild).getChannels();
	}

	@Test
	void ausserhalbEinesServersWirdAbgelehnt() throws Exception {
		Lauf l = befehl("spam", ADMIN);
		when(l.event.deferReply(true)).thenReturn(mock(ReplyCallbackAction.class));
		when(l.event.getGuild()).thenReturn(null);
		new spam().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("nur auf einem Server"));
	}

	@Test
	void andereBefehleWerdenIgnoriert() {
		Lauf l = befehl("spamx", ADMIN);
		new spam().onSlashCommandInteraction(l.event);
		verify(l.event, never()).deferReply(true);
	}
}
