package lostmanager.commands.discord.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.requests.RestAction;
import net.dv8tion.jda.api.requests.restaction.pagination.MessagePaginationAction;

/**
 * Rechte von /deletemessages, /restart und /reactionsrole (11.12.2026, zweite Testrunde):
 * nur Admins laut Datenbank; wer abgelehnt wird, darf vorher nichts ausgelöst haben
 * (kein Lesen/Löschen im Kanal, kein Neustart, keine Rolle).
 */
class AdminRechteTest extends RollenBasis {

	static final String ADMIN = "9100000000000000071";
	static final String VIZE = "9100000000000000072";

	@BeforeEach
	void aufbauAdmin() {
		user(ADMIN, true);
		user(VIZE, false);
		spieler("#RTAVIZE", VIZE, CLAN1, "coLeader");
	}

	static String warte(Lauf l) throws InterruptedException {
		for (int i = 0; i < 120 && l.antworten.isEmpty(); i++)
			Thread.sleep(50);
		assertFalse(l.antworten.isEmpty(), "Der Befehl hat nie geantwortet");
		return l.antworten.get(l.antworten.size() - 1);
	}

	/** Eigener Kanal ohne Attrappen-Automatik: jede Berührung ist sichtbar. */
	MessageChannelUnion kanal(Lauf l) {
		MessageChannelUnion k = mock(MessageChannelUnion.class);
		when(l.event.getChannel()).thenReturn(k);
		return k;
	}

	static Message nachricht(String id) {
		Message m = mock(Message.class);
		when(m.getId()).thenReturn(id);
		when(m.getTimeCreated()).thenReturn(OffsetDateTime.now().minusMinutes(5));
		return m;
	}

	// ------------------------------------------------------- /deletemessages

	@Test
	void deletemessagesVizeWirdAbgelehntOhneKanalZuBeruehren() throws Exception {
		Lauf l = befehl("deletemessages", VIZE, "amount", "50");
		MessageChannelUnion k = kanal(l);
		new deletemessages().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Admin sein"));
		Thread.sleep(200);
		verifyNoInteractions(k);
	}

	@Test
	void deletemessagesUnbekannterNutzerWirdAbgelehnt() throws Exception {
		Lauf l = befehl("deletemessages", "9100000000000000079", "amount", "5");
		MessageChannelUnion k = kanal(l);
		new deletemessages().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Admin sein"));
		verifyNoInteractions(k);
	}

	@Test
	void deletemessagesBrauchtGenauEinenParameter() throws Exception {
		Lauf beide = befehl("deletemessages", ADMIN, "amount", "5", "messageid", "123456789012345678");
		MessageChannelUnion k = kanal(beide);
		new deletemessages().onSlashCommandInteraction(beide.event);
		assertTrue(warte(beide).contains("genau einen Parameter"));
		Lauf keiner = befehl("deletemessages", ADMIN);
		kanal(keiner);
		new deletemessages().onSlashCommandInteraction(keiner.event);
		assertTrue(warte(keiner).contains("genau einen Parameter"));
		verify(k, never()).getIterableHistory();
	}

	@Test
	void deletemessagesNullWirdAbgelehnt() throws Exception {
		Lauf l = befehl("deletemessages", ADMIN, "amount", "0");
		MessageChannelUnion k = kanal(l);
		new deletemessages().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("mindestens 1"));
		verify(k, never()).getIterableHistory();
	}

	@Test
	void deletemessagesUngueltigeIdWirdAbgelehnt() throws Exception {
		Lauf l = befehl("deletemessages", ADMIN, "messageid", "keine-id");
		MessageChannelUnion k = kanal(l);
		new deletemessages().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Ungültige Message-ID"));
		verify(k, never()).retrieveMessageById(any(String.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	void deletemessagesAdminLoeschtGenauAmountOhneDieEigeneAntwort() throws Exception {
		Lauf l = befehl("deletemessages", ADMIN, "amount", "2");
		MessageChannelUnion k = kanal(l);
		Message antwort = nachricht("900");
		Message a = nachricht("899"), b = nachricht("898"), c = nachricht("897");
		RestAction<Message> original = mock(RestAction.class);
		when(original.complete()).thenReturn(antwort);
		when(l.event.getHook().retrieveOriginal()).thenReturn(original);
		MessagePaginationAction verlauf = mock(MessagePaginationAction.class);
		when(verlauf.takeAsync(anyInt())).thenReturn(CompletableFuture.completedFuture(List.of(antwort, a, b, c)));
		when(k.getIterableHistory()).thenReturn(verlauf);
		when(k.purgeMessages(anyList())).thenReturn(List.of());
		new deletemessages().onSlashCommandInteraction(l.event);
		for (int i = 0; i < 80 && l.antworten.isEmpty(); i++)
			Thread.sleep(50);
		assertTrue(warte(l).contains("2 Nachrichten wurden gelöscht"), l.antworten.toString());
		verify(verlauf).takeAsync(3);
		verify(k).purgeMessages(List.of(a, b));
	}

	// -------------------------------------------------------------- /restart

	@Test
	void restartVizeWirdAbgelehnt() throws Exception {
		Lauf l = befehl("restart", VIZE);
		new restart().onSlashCommandInteraction(l.event);
		// käme die Prüfung nicht, endete hier die Test-JVM (System.exit)
		assertTrue(warte(l).contains("Admin sein"));
	}

	// --------------------------------------------------------- /reactionsrole

	@Test
	void reactionsroleVizeWirdAbgelehntOhneRollenvergabe() throws Exception {
		Lauf l = befehl("reactionsrole", VIZE, "messagelink",
				"https://discord.com/channels/1/123456789012345678/123456789012345679", "emoji", "✅");
		Role r = rollen.get(ROLLE_MEMBER_1);
		rolleOption(l, "role", r);
		new reactionsrole().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Admin sein"));
		Thread.sleep(200);
		assertTrue(rollenAenderungen.isEmpty());
		verify(r, never()).getGuild();
	}

	@Test
	void reactionsroleAdminMitKaputtemLinkAntwortet() throws Exception {
		Lauf l = befehl("reactionsrole", ADMIN, "messagelink", "123456789012345679", "emoji", "✅");
		Role r = rollen.get(ROLLE_MEMBER_1);
		rolleOption(l, "role", r);
		darfVergeben(l, ADMIN, true, r);
		new reactionsrole().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Ungültiger Message-Link"));
		assertTrue(l.aufgeschoben, "Rechte passen: weiter bis zur Link-Prüfung");
		assertTrue(rollenAenderungen.isEmpty());
	}

	// ------------------------------- /reactionsrole: nur Rollen, die man selbst vergeben dürfte (11.12.2026)

	/**
	 * Discord-Mitglied für den Aufrufer: „Rollen verwalten“ ja/nein, die übergebenen Rollen
	 * liegen unter seiner höchsten. Der Bot selbst kann alle Testrollen vergeben.
	 */
	net.dv8tion.jda.api.entities.Member darfVergeben(Lauf l, String userId, boolean rollenVerwalten,
			Role... unterMir) {
		net.dv8tion.jda.api.entities.Member m = mitglied(userId);
		when(m.getGuild()).thenReturn(guild);
		when(m.hasPermission(net.dv8tion.jda.api.Permission.MANAGE_ROLES)).thenReturn(rollenVerwalten);
		for (Role r : unterMir) {
			when(m.canInteract(r)).thenReturn(true);
		}
		when(l.event.getMember()).thenReturn(m);
		net.dv8tion.jda.api.entities.Member bot = mock(net.dv8tion.jda.api.entities.Member.class);
		when(bot.canInteract(any(Role.class))).thenReturn(true);
		when(guild.getSelfMember()).thenReturn(bot);
		return m;
	}

	Lauf reactionsrole(String userId, Role r) {
		Lauf l = befehl("reactionsrole", userId, "messagelink",
				"https://discord.com/channels/1/123456789012345678/123456789012345679", "emoji", "✅");
		rolleOption(l, "role", r);
		return l;
	}

	/** Abgewiesen: ephemeral, vor dem deferReply, keine Rolle, keine Nachricht gelesen. */
	void abgewiesen(Lauf l, String erwartet) throws Exception {
		new reactionsrole().onSlashCommandInteraction(l.event);
		String antwort = warte(l);
		assertTrue(antwort.contains(erwartet), antwort);
		assertTrue(l.ephemeral, "Absage nur für den Aufrufer");
		assertFalse(l.aufgeschoben);
		assertFalse(antwort.contains("<@") && !antwort.contains("<@&"), "keine Nutzer-Pings");
		Thread.sleep(150);
		assertTrue(rollenAenderungen.isEmpty());
	}

	@Test
	void reactionsroleOhneRechtRollenVerwalten() throws Exception {
		Lauf l = reactionsrole(ADMIN, rollen.get(ROLLE_MEMBER_1));
		darfVergeben(l, ADMIN, false, rollen.get(ROLLE_MEMBER_1));
		abgewiesen(l, "Rollen verwalten");
	}

	@Test
	void reactionsroleRolleUeberDerEigenenHoechsten() throws Exception {
		Role hoch = rollen.get(ROLLE_ELDER_1);
		Lauf l = reactionsrole(ADMIN, hoch);
		darfVergeben(l, ADMIN, true, rollen.get(ROLLE_MEMBER_1)); // nur die niedrigere
		abgewiesen(l, "liegt nicht unter deiner höchsten Rolle");
		assertTrue(l.antworten.get(0).contains("<@&" + ROLLE_ELDER_1 + ">"), "Rolle genannt");
	}

	@Test
	void reactionsroleEveryoneUndVerwalteteRollen() throws Exception {
		Role jeder = rollen.get(ROLLE_MEMBER_1);
		when(jeder.isPublicRole()).thenReturn(true);
		Lauf l = reactionsrole(ADMIN, jeder);
		darfVergeben(l, ADMIN, true, jeder);
		abgewiesen(l, "kann niemand von Hand vergeben");

		Role integration = rollen.get(ROLLE_MEMBER_2);
		when(integration.isManaged()).thenReturn(true);
		l = reactionsrole(ADMIN, integration);
		darfVergeben(l, ADMIN, true, integration);
		abgewiesen(l, "kann niemand von Hand vergeben");
	}

	@Test
	void reactionsroleBotKannDieRolleNichtVergeben() throws Exception {
		Role r = rollen.get(ROLLE_MEMBER_1);
		Lauf l = reactionsrole(ADMIN, r);
		darfVergeben(l, ADMIN, true, r);
		net.dv8tion.jda.api.entities.Member bot = mock(net.dv8tion.jda.api.entities.Member.class);
		when(guild.getSelfMember()).thenReturn(bot); // canInteract = false
		abgewiesen(l, "Der Bot kann die Rolle");
	}

	@Test
	void reactionsroleOhneServerMitglied() throws Exception {
		Lauf l = reactionsrole(ADMIN, rollen.get(ROLLE_MEMBER_1)); // getMember() == null (z. B. DM)
		abgewiesen(l, "nur auf dem Server");
	}

	@Test
	void reactionsroleDiscordRechtOhneBotAdminReichtNicht() throws Exception {
		// Wer in Discord Rollen verwalten darf, aber im Bot kein Admin ist, bleibt draußen (wie bisher).
		Role r = rollen.get(ROLLE_MEMBER_1);
		Lauf l = reactionsrole(VIZE, r);
		darfVergeben(l, VIZE, true, r);
		abgewiesen(l, "Admin sein");
	}

	@Test
	void reactionsroleErlaubteRolleVergibt() throws Exception {
		Role r = rollen.get(ROLLE_MEMBER_1);
		Lauf l = reactionsrole(ADMIN, r);
		darfVergeben(l, ADMIN, true, r);
		// Nachricht mit einer ✅-Reaktion von einem Nutzer, der die Rolle noch nicht hat
		net.dv8tion.jda.api.entities.channel.concrete.TextChannel tk = mock(
				net.dv8tion.jda.api.entities.channel.concrete.TextChannel.class,
				withSettings().extraInterfaces(MessageChannelUnion.class));
		when(lostmanager.Bot.getJda().getTextChannelById("123456789012345678")).thenReturn(tk);
		Message nachricht = mock(Message.class);
		net.dv8tion.jda.api.entities.MessageReaction reaktion = mock(net.dv8tion.jda.api.entities.MessageReaction.class);
		when(reaktion.getEmoji()).thenReturn(net.dv8tion.jda.api.entities.emoji.Emoji.fromFormatted("✅"));
		net.dv8tion.jda.api.entities.User nutzer = mock(net.dv8tion.jda.api.entities.User.class);
		when(nutzer.getId()).thenReturn("9100000000000000077");
		net.dv8tion.jda.api.requests.restaction.pagination.ReactionPaginationAction seiten = mock(
				net.dv8tion.jda.api.requests.restaction.pagination.ReactionPaginationAction.class);
		when(seiten.takeAsync(anyInt())).thenReturn(CompletableFuture.completedFuture(List.of(nutzer)));
		when(reaktion.retrieveUsers()).thenReturn(seiten);
		when(nachricht.getReactions()).thenReturn(List.of(reaktion));
		@SuppressWarnings("unchecked")
		RestAction<Message> holen = mock(RestAction.class);
		doAnswer(i -> {
			java.util.function.Consumer<Message> ok = i.getArgument(0);
			ok.accept(nachricht);
			return null;
		}).when(holen).queue(any(), any());
		when(((MessageChannelUnion) tk).retrieveMessageById("123456789012345679")).thenReturn(holen);
		net.dv8tion.jda.api.entities.Member empfaenger = mitglied("9100000000000000077");
		when(empfaenger.getAsMention()).thenReturn("<@9100000000000000077>");
		@SuppressWarnings("unchecked")
		net.dv8tion.jda.api.requests.restaction.CacheRestAction<net.dv8tion.jda.api.entities.Member> mHolen = mock(
				net.dv8tion.jda.api.requests.restaction.CacheRestAction.class);
		doAnswer(i -> {
			java.util.function.Consumer<net.dv8tion.jda.api.entities.Member> ok = i.getArgument(0);
			ok.accept(empfaenger);
			return null;
		}).when(mHolen).queue(any(), any());
		when(guild.retrieveMember(nutzer)).thenReturn(mHolen);
		when(r.getGuild()).thenReturn(guild);
		// queue(ok, fehler) statt queue(): Vergabe hier selbst aufschreiben
		@SuppressWarnings("unchecked")
		net.dv8tion.jda.api.requests.restaction.AuditableRestAction<Void> vergeben = mock(
				net.dv8tion.jda.api.requests.restaction.AuditableRestAction.class);
		doAnswer(i -> {
			rollenAenderungen.add("+ " + empfaenger.getId() + " " + r.getId());
			java.util.function.Consumer<Void> ok = i.getArgument(0);
			ok.accept(null);
			return null;
		}).when(vergeben).queue(any(), any());
		when(guild.addRoleToMember(empfaenger, r)).thenReturn(vergeben);

		new reactionsrole().onSlashCommandInteraction(l.event);
		for (int i = 0; i < 100 && rollenAenderungen.isEmpty(); i++) {
			Thread.sleep(50);
		}
		assertFalse(l.ephemeral);
		assertTrue(l.aufgeschoben);
		assertEquals(List.of("+ 9100000000000000077 " + ROLLE_MEMBER_1), rollenAenderungen);
		Thread.sleep(100);
		assertTrue(warte(l).contains("Rolle vergeben an (1)"), l.antworten.toString());
	}

	@Test
	void reactionsrolePflichtparameter() throws Exception {
		Lauf l = befehl("reactionsrole", ADMIN, "emoji", "✅");
		new reactionsrole().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("pflicht"));
	}
}
