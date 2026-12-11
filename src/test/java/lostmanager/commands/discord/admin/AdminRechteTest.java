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
		rolleOption(l, "role", rollen.get(ROLLE_MEMBER_1));
		new reactionsrole().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Ungültiger Message-Link"));
		assertTrue(rollenAenderungen.isEmpty());
	}

	@Test
	void reactionsrolePflichtparameter() throws Exception {
		Lauf l = befehl("reactionsrole", ADMIN, "emoji", "✅");
		new reactionsrole().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("pflicht"));
	}
}
