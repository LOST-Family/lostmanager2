package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import lostmanager.Bot;
import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.BeitrittVerknuepft.Ergebnis;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;

/**
 * Beitritt auf LOST Family: schon verknüpfte Personen bekommen Verified und Spitznamen wie
 * nach /verify – sonst passiert nichts, und nie eine andere Rolle.
 */
class BeitrittVerknuepftTest {

	static final String GUILD = "9800000000000000001";
	static final String FREMD = "9800000000000000002";
	static final String VERIFIED = "9800000000000000100";
	static final String ANDERE_ROLLE = "9800000000000000101";
	static final String NUTZER = "980000000000000011";

	final List<String> aenderungen = new CopyOnWriteArrayList<>();
	Guild guild;
	Role verified;
	String guildIdVorher, rolleVorher;

	@BeforeEach
	void aufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		weg();
		guildIdVorher = Bot.guild_id;
		rolleVorher = Bot.verified_roleid;
		Bot.guild_id = GUILD;
		Bot.verified_roleid = VERIFIED;
		guild = gilde(GUILD);
	}

	@AfterEach
	void abbau() {
		Bot.guild_id = guildIdVorher;
		Bot.verified_roleid = rolleVorher;
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			weg();
		}
	}

	@AfterAll
	static void trennen() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	static void weg() {
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#9BBB%'");
	}

	@SuppressWarnings("unchecked")
	Guild gilde(String id) {
		Guild g = mock(Guild.class);
		when(g.getId()).thenReturn(id);
		verified = mock(Role.class);
		when(verified.getId()).thenReturn(VERIFIED);
		when(g.getRoleById(anyString())).thenAnswer(i -> VERIFIED.equals(i.getArgument(0)) ? verified : null);
		when(g.addRoleToMember(any(Member.class), any(Role.class))).thenAnswer(i -> {
			Member m = i.getArgument(0);
			Role r = i.getArgument(1);
			AuditableRestAction<Void> a = mock(AuditableRestAction.class);
			Mockito.doAnswer(x -> {
				aenderungen.add("+ " + m.getId() + " " + r.getId());
				return null;
			}).when(a).queue(any(), any());
			return a;
		});
		return g;
	}

	@SuppressWarnings("unchecked")
	Member mitglied(boolean bot, Role... rollen) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(NUTZER);
		User u = mock(User.class);
		when(u.isBot()).thenReturn(bot);
		when(m.getUser()).thenReturn(u);
		when(m.getRoles()).thenReturn(new ArrayList<>(List.of(rollen)));
		when(m.modifyNickname(anyString())).thenAnswer(i -> {
			AuditableRestAction<Void> a = mock(AuditableRestAction.class);
			Mockito.doAnswer(x -> {
				aenderungen.add("nick " + i.getArgument(0));
				return null;
			}).when(a).queue(any(), any());
			return a;
		});
		return m;
	}

	void spieler(String tag, String name, int rathaus) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, ?, ?)", tag, NUTZER,
				name, rathaus);
	}

	@Test
	void verknuepftBekommtVerifiedUndSpitzname() {
		spieler("#9BBB2", "Bewerber", 15);
		assertEquals(Ergebnis.VERIFIZIERT, BeitrittVerknuepft.bearbeiten(guild, mitglied(false)));
		assertEquals(List.of("+ " + NUTZER + " " + VERIFIED, "nick Bewerber"), aenderungen);
	}

	@Test
	void mehrereAccountsHauptaccountNachRathaus() {
		spieler("#9BBB2", "Zweitacc", 11);
		spieler("#9BBB8", "Hauptacc", 17);
		assertEquals(Ergebnis.VERIFIZIERT, BeitrittVerknuepft.bearbeiten(guild, mitglied(false)));
		assertTrue(aenderungen.contains("nick Hauptacc"), aenderungen.toString());
		assertEquals(2, aenderungen.size(), "nur Verified + Spitzname: " + aenderungen);
	}

	@Test
	void nichtVerknuepftNichts() {
		Member m = mitglied(false);
		assertEquals(Ergebnis.NICHT_VERKNUEPFT, BeitrittVerknuepft.bearbeiten(guild, m));
		assertTrue(aenderungen.isEmpty());
		verify(m, never()).modifyNickname(anyString());
	}

	@Test
	void andererServerNichts() {
		spieler("#9BBB2", "Bewerber", 15);
		Guild fremd = gilde(FREMD);
		assertEquals(Ergebnis.ANDERER_SERVER, BeitrittVerknuepft.bearbeiten(fremd, mitglied(false)));
		assertTrue(aenderungen.isEmpty());
	}

	@Test
	void schonVerifiziertNichts() {
		spieler("#9BBB2", "Bewerber", 15);
		Member m = mitglied(false, verified);
		assertEquals(Ergebnis.SCHON_VERIFIZIERT, BeitrittVerknuepft.bearbeiten(guild, m));
		assertTrue(aenderungen.isEmpty());
		verify(m, never()).modifyNickname(anyString());
	}

	@Test
	void botsUndFehlendeRolleNichts() {
		spieler("#9BBB2", "Bewerber", 15);
		assertEquals(Ergebnis.BOT, BeitrittVerknuepft.bearbeiten(guild, mitglied(true)));
		Bot.verified_roleid = null;
		assertEquals(Ergebnis.KEINE_ROLLE_KONFIGURIERT, BeitrittVerknuepft.bearbeiten(guild, mitglied(false)));
		assertTrue(aenderungen.isEmpty());
	}

	@Test
	void vergibtNieEineAndereRolle() {
		spieler("#9BBB2", "Bewerber", 15);
		Role andere = mock(Role.class);
		when(andere.getId()).thenReturn(ANDERE_ROLLE);
		BeitrittVerknuepft.bearbeiten(guild, mitglied(false, andere));
		verify(guild, never()).removeRoleFromMember(any(Member.class), any(Role.class));
		for (String a : aenderungen) {
			assertTrue(a.startsWith("nick ") || a.equals("+ " + NUTZER + " " + VERIFIED), a);
		}
	}
}
