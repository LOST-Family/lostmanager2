package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.utils.concurrent.Task;

/** /role-users und /teamcheck: Rechte, Verteilung, lange Listen. */
class RoleusersTeamcheckTest extends RollenBasis {

	static final String VIZE = "9100000000000000011";
	static final String ZIEL = "9100000000000000021";

	Role rolle(String id, String name) {
		Role r = rollen.get(id);
		when(r.getName()).thenReturn(name);
		return r;
	}

	Member person(String id, String name, Role... rs) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(id);
		when(m.getEffectiveName()).thenReturn(name);
		when(m.getAsMention()).thenReturn("<@" + id + ">");
		when(m.getRoles()).thenReturn(new ArrayList<>(List.of(rs)));
		return m;
	}

	@SuppressWarnings("unchecked")
	void mitgliederLaden(List<Member> liste, boolean fehler) {
		Task<List<Member>> task = mock(Task.class);
		when(task.onSuccess(any(Consumer.class))).thenAnswer(i -> {
			if (!fehler) {
				i.getArgument(0, Consumer.class).accept(liste);
			}
			return task;
		});
		when(task.onError(any(Consumer.class))).thenAnswer(i -> {
			if (fehler) {
				i.getArgument(0, Consumer.class).accept(new RuntimeException("Discord weg"));
			}
			return task;
		});
		when(guild.loadMembers()).thenReturn(task);
	}

	void vize() {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		user(ZIEL, false);
		spieler("#RTM1", ZIEL, CLAN1, "member");
	}

	// ------------------------------------------------------------- role-users

	@Test
	void roleUsersVerlangtVizeUndListetSortiert() throws Exception {
		vize();
		Role r = rolle(ROLLE_MEMBER_1, "Mitglied");
		List<Member> zwei = List.of(person("9100000000000000031", "Zora", r), person("9100000000000000032", "anna", r));
		when(guild.getMembersWithRoles(r)).thenReturn(zwei);
		Lauf nein = befehl("role-users", ZIEL);
		rolleOption(nein, "role", r);
		new roleusers().onSlashCommandInteraction(nein.event);
		assertTrue(nein.antwort().contains("mindestens Vize-Anführer"));

		Lauf l = befehl("role-users", VIZE);
		rolleOption(l, "role", r);
		new roleusers().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.indexOf("9100000000000000032") < a.indexOf("9100000000000000031"), "anna vor Zora: " + a);
	}

	@Test
	void roleUsersLeereRolleUndSehrLangeListeWirdAufgeteilt() throws Exception {
		vize();
		Role r = rolle(ROLLE_MEMBER_1, "Mitglied");
		when(guild.getMembersWithRoles(r)).thenReturn(List.of());
		Lauf leer = befehl("role-users", VIZE);
		rolleOption(leer, "role", r);
		new roleusers().onSlashCommandInteraction(leer.event);
		assertTrue(leer.antwort().contains("Niemand"));

		List<Member> viele = new ArrayList<>();
		for (int i = 0; i < 700; i++) {
			viele.add(person(String.valueOf(9100000000000010000L + i), "Nutzer" + i, r));
		}
		when(guild.getMembersWithRoles(r)).thenReturn(viele);
		Lauf l = befehl("role-users", VIZE);
		rolleOption(l, "role", r);
		new roleusers().onSlashCommandInteraction(l.event);
		l.antwort();
		// Folge-Embeds kommen asynchron: mit Frist warten statt fest schlafen (unter Last sonst wackelig).
		for (int i = 0; i < 100 && l.antworten.size() < 4; i++) {
			Thread.sleep(100);
		}
		assertTrue(l.antworten.size() >= 4, "auf mehrere Embeds verteilt: " + l.antworten.size());
		for (String teil : l.antworten) {
			assertTrue(teil.length() <= 4096);
		}
	}

	// --------------------------------------------------------------- teamcheck

	private Lauf teamcheck(String wer, Role mitglied, Role... teams) {
		Lauf l = befehl("teamcheck", wer);
		rolleOption(l, "memberrole", mitglied);
		for (int i = 0; i < teams.length; i++) {
			rolleOption(l, "team_role_" + (i + 1), teams[i]);
		}
		return l;
	}

	@Test
	void teamcheckVerteilungOhneTeamUndMehrereTeams() throws Exception {
		vize();
		Role mit = rolle(ROLLE_MEMBER_1, "Mitglied");
		Role t1 = rolle(ROLLE_ELDER_1, "Team A");
		Role t2 = rolle(ROLLE_MEMBER_2, "Team B");
		List<Member> alle = List.of(person("9100000000000000031", "a", mit, t1), person("9100000000000000032", "b", mit),
				person("9100000000000000033", "c", mit, t1, t2), person("9100000000000000034", "d", t1));
		mitgliederLaden(alle, false);
		Lauf l = teamcheck(VIZE, mit, t1, t2);
		new teamcheck().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.contains("Gesamtzahl der Mitglieder:** 3"), a);
		assertTrue(a.contains("Team A:** 2") && a.contains("Team B:** 1"), "d ist kein Mitglied: " + a);
		assertTrue(a.contains("Mitglieder ohne Team:** 1\n<@9100000000000000032>"), a);
		assertTrue(a.contains("in mehreren Teams:** 1") && a.contains("(in Team A, Team B)"), a);
		assertFalse(a.contains("9100000000000000034"));
	}

	@Test
	void teamcheckNurFuerVizeUndOhneTeamrolleErforderlich() throws Exception {
		vize();
		Role mit = rolle(ROLLE_MEMBER_1, "Mitglied");
		Lauf nein = teamcheck(ZIEL, mit, rolle(ROLLE_ELDER_1, "T"));
		new teamcheck().onSlashCommandInteraction(nein.event);
		assertTrue(nein.antwort().contains("mindestens Vize-Anführer"));
		Lauf fehlt = befehl("teamcheck", VIZE);
		rolleOption(fehlt, "memberrole", mit);
		new teamcheck().onSlashCommandInteraction(fehlt.event);
		assertTrue(fehlt.antwort().contains("erforderlich"));
	}

	@Test
	void teamcheckLangeListeWirdGekuerztUndLadefehlerBeantwortet() throws Exception {
		vize();
		Role mit = rolle(ROLLE_MEMBER_1, "Mitglied");
		Role t1 = rolle(ROLLE_ELDER_1, "Team A");
		List<Member> viele = new ArrayList<>();
		for (int i = 0; i < 700; i++) {
			viele.add(person(String.valueOf(9100000000000010000L + i), "n" + i, mit));
		}
		mitgliederLaden(viele, false);
		Lauf l = teamcheck(VIZE, mit, t1);
		new teamcheck().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.length() <= 4096 && a.contains("gekürzt"), "Länge " + a.length());

		mitgliederLaden(List.of(), true);
		Lauf f = teamcheck(VIZE, mit, t1);
		new teamcheck().onSlashCommandInteraction(f.event);
		assertTrue(f.antwort().contains("nicht geladen werden"));
	}

	@Test
	void teamcheckKuerzenSchneidetAnGrenzen() {
		assertEquals("kurz", teamcheck.kuerzen("kurz", 100));
		String lang = "<@1>, ".repeat(2000);
		String k = teamcheck.kuerzen(lang, 3800);
		assertTrue(k.length() <= 3800 && k.contains("gekürzt"));
	}
}
