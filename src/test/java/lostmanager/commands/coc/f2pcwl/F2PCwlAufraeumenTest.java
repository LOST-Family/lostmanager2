package lostmanager.commands.coc.f2pcwl;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.F2PCwlRoster;
import lostmanager.datawrapper.F2PCwlTeam;

/**
 * /f2pcwl uebernehmen räumt Teamrollen bei Nicht-Angemeldeten auf, /f2pcwl ankuendigen
 * überspringt leere Teams (F2P-Vize 30.12.2026).
 */
class F2PCwlAufraeumenTest {

	private static Map<String, Set<Integer>> inhaber(Object... paare) {
		Map<String, Set<Integer>> m = new LinkedHashMap<>();
		for (int i = 0; i < paare.length; i += 2) {
			m.put((String) paare[i], (Set<Integer>) paare[i + 1]);
		}
		return m;
	}

	@Test
	void nurNichtAngemeldeteVerlierenIhreRolle() {
		var plan = F2PCwlCommand.planeAufraeumen(inhaber("a", Set.of(1), "b", Set.of(2, 3), "c", Set.of(4)),
				new F2PCwlCommand.Behalten(Set.of("a", "c"), 60), false);
		assertTrue(plan.entfernen());
		assertEquals(Map.of("b", Set.of(2, 3)), plan.betroffen());
		assertNull(plan.grund());
	}

	@Test
	void zweitaccountOderGastImBehaltenSchuetzt() {
		// behalten() bildet die Menge aus Anmeldungen, Zweitaccounts (players.discord_id) und
		// der Aufstellung samt Gästen - wer drinsteht, bleibt.
		var plan = F2PCwlCommand.planeAufraeumen(inhaber("zweit", Set.of(1), "gast", Set.of(5)),
				new F2PCwlCommand.Behalten(Set.of("zweit", "gast"), 10), false);
		assertTrue(plan.betroffen().isEmpty());
		assertFalse(plan.entfernen());
	}

	@Test
	void leererRosterFasstNichtsAn() {
		var plan = F2PCwlCommand.planeAufraeumen(inhaber("a", Set.of(1)),
				new F2PCwlCommand.Behalten(Set.of(), 0), false);
		assertFalse(plan.entfernen());
		assertTrue(plan.betroffen().isEmpty());
		assertNotNull(plan.grund());
	}

	@Test
	void unlesbarerRosterFasstNichtsAn() {
		var plan = F2PCwlCommand.planeAufraeumen(inhaber("a", Set.of(1)),
				new F2PCwlCommand.Behalten(null, 0), false);
		assertFalse(plan.entfernen());
		assertTrue(plan.betroffen().isEmpty());
		plan = F2PCwlCommand.planeAufraeumen(inhaber("a", Set.of(1)), null, false);
		assertFalse(plan.entfernen());
	}

	@Test
	void trockenlaufListetNurAuf() {
		var plan = F2PCwlCommand.planeAufraeumen(inhaber("a", Set.of(1)),
				new F2PCwlCommand.Behalten(Set.of("x"), 5), true);
		assertFalse(plan.entfernen());
		assertEquals(Set.of("a"), plan.betroffen().keySet());
	}

	@Test
	void mehrAlsFuenfzehnNurAuflisten() {
		Map<String, Set<Integer>> m = new LinkedHashMap<>();
		for (int i = 0; i < 16; i++) {
			m.put("u" + i, Set.of(1));
		}
		var plan = F2PCwlCommand.planeAufraeumen(m, new F2PCwlCommand.Behalten(Set.of("x"), 5), false);
		assertFalse(plan.entfernen());
		assertEquals(16, plan.betroffen().size());
		m.remove("u0");
		assertTrue(F2PCwlCommand.planeAufraeumen(m, new F2PCwlCommand.Behalten(Set.of("x"), 5), false).entfernen());
	}

	private static F2PCwlTeam team(int n) {
		return new F2PCwlTeam(n, "#TAG", "1", null, "2", null, null, 15, 8, 0, 50, null);
	}

	private static F2PCwlRoster eintrag(int team) {
		return new F2PCwlRoster("2027-01", "#P" + team, team, F2PCwlRoster.ORIGIN_ANMELDUNG, null, null, "x");
	}

	@Test
	void ankuendigenUeberspringtLeereTeams() {
		var teams = List.of(team(1), team(2), team(3));
		assertEquals(Set.of(2, 3), F2PCwlCommand.leereTeams(teams, List.of(eintrag(1))));
		assertEquals(Set.of(1, 2, 3), F2PCwlCommand.leereTeams(teams, List.of()));
	}

	@Test
	void ankuendigenBeiUnlesbaremKaderWieBisher() {
		assertTrue(F2PCwlCommand.leereTeams(List.of(team(1), team(2)), null).isEmpty());
	}
}
