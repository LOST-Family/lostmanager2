package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;

import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.Player.RoleType;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;

/** Rollen aus der Datenbank: User.getClanRoles/isAdmin, Player.getRoleDB & Co., Clan.getRoleID. */
class UserPlayerClanRollenTest extends RollenBasis {

	static final String U = "9100000000000000041";

	private long zeilen(String tabelle, String wo, Object... p) {
		Long n = DBUtil.getValueFromSQL("SELECT count(*) FROM " + tabelle + " WHERE " + wo, Long.class, p);
		return n == null ? -1 : n;
	}

	@Test
	void adminIstInJedemClanAdminUndWirdNichtAngelegt() {
		user(U, true);
		User u = new User(U);
		assertTrue(u.isAdmin());
		HashMap<String, RoleType> r = u.getClanRoles();
		assertEquals(RoleType.ADMIN, r.get(CLAN1));
		assertEquals(RoleType.ADMIN, r.get(CLAN2));
		assertTrue(u.isColeaderOrHigher());
		assertTrue(u.isColeaderOrHigherInClan(CLAN2));
	}

	@Test
	void unbekannterNutzerIstKeinAdminUndBekommtZeileOhneAdminRecht() {
		User u = new User(U);
		assertFalse(u.isAdmin());
		assertEquals(1, zeilen("users", "discord_id = ? AND is_admin = false", U), "isAdmin legt die Zeile an (bekanntes Verhalten)");
		assertFalse(new User(U).isAdmin(), "zweiter Aufruf bleibt Nicht-Admin");
		assertFalse(u.isColeaderOrHigher());
	}

	@Test
	void getClanRolesLegtZeileAnAuchWennNutzerNichtAufDemServerIstUndBleibtNichtAdmin() {
		// Bot.getJda().getGuildById(...).retrieveMemberById(...).submit().get() soll scheitern: Attrappe liefert null
		User u = new User(U);
		try {
			HashMap<String, RoleType> r = u.getClanRoles();
			assertEquals(RoleType.NOTINCLAN, r.get(CLAN1));
		} catch (NullPointerException e) {
			fail("Nutzer ohne Zeile und ohne Mitgliedschaft auf dem Server darf getClanRoles nicht werfen: " + e);
		}
	}

	@Test
	void hoechsteRolleUeberMehrereKontenImSelbenClanGewinnt() {
		user(U, false);
		spieler("#RTA", U, CLAN1, "member");
		spieler("#RTB", U, CLAN1, "coLeader");
		spieler("#RTC", U, CLAN2, "admin");
		HashMap<String, RoleType> r = new User(U).getClanRoles();
		assertEquals(RoleType.COLEADER, r.get(CLAN1));
		assertEquals(RoleType.ELDER, r.get(CLAN2));
		assertTrue(new User(U).isColeaderOrHigherInClan(CLAN1));
		assertFalse(new User(U).isColeaderOrHigherInClan(CLAN2), "Ältester ist keine Führung");
		assertTrue(new User(U).isColeaderOrHigher());
		assertEquals(2, new User(U).getAllLinkedAccounts().size() - 1);
	}

	@Test
	void versteckterVizeHatVizeRechteLeaderUndNurMitgliedWeniger() {
		user(U, false);
		spieler("#RTH", U, CLAN1, "hiddencoleader");
		assertEquals(RoleType.COLEADER, new User(U).getClanRoles().get(CLAN1));
		user("9100000000000000042", false);
		spieler("#RTL", "9100000000000000042", CLAN2, "leader");
		assertEquals(RoleType.LEADER, new User("9100000000000000042").getClanRoles().get(CLAN2));
		assertEquals(RoleType.NOTINCLAN, new User("9100000000000000042").getClanRoles().get(CLAN1));
		user("9100000000000000043", false);
		spieler("#RTMM", "9100000000000000043", CLAN1, "member");
		assertFalse(new User("9100000000000000043").isColeaderOrHigher());
	}

	@Test
	void refreshDataLaedtRollenNeu() {
		user(U, false);
		spieler("#RTA", U, CLAN1, "member");
		User u = new User(U);
		assertEquals(RoleType.MEMBER, u.getClanRoles().get(CLAN1));
		DBUtil.executeUpdate("UPDATE clan_members SET clan_role = 'leader' WHERE player_tag = '#RTA'");
		assertEquals(RoleType.MEMBER, u.getClanRoles().get(CLAN1), "zwischengespeichert");
		assertEquals(RoleType.LEADER, u.refreshData().getClanRoles().get(CLAN1));
	}

	@Test
	void sideclanIstKeinClanDerRechte() {
		user(U, true);
		DBUtil.executeUpdate("INSERT INTO sideclans (clan_tag, name, belongs_to, index) VALUES ('#RTSIDE', 'Neben', ?, 1)", CLAN1);
		assertNull(new User(U).getClanRoles().get("#RTSIDE"), "Nebenclans stehen nicht in clans: keine Rechte, Befehle weisen ab");
		assertFalse(new User(U).isColeaderOrHigherInClan("#RTSIDE"));
	}

	// ------------------------------------------------------------------ Player

	@Test
	void playerRollenAusDerDatenbank() {
		String[][] f = { { "leader", "LEADER" }, { "coLeader", "COLEADER" }, { "hiddencoleader", "COLEADER" },
				{ "admin", "ELDER" }, { "member", "MEMBER" } };
		int i = 0;
		for (String[] e : f) {
			spieler("#RTP" + i, "9100000000000000050", CLAN1, e[0]);
			assertEquals(RoleType.valueOf(e[1]), new Player("#RTP" + i).getRoleDB(), e[0]);
			assertEquals(e[0].equals("hiddencoleader"), new Player("#RTP" + i).isHiddenColeader());
			i++;
		}
	}

	@Test
	void playerOhneClanIstNotInClanUndOhneEintragNichtVerlinkt() {
		spieler("#RTX", U, null, null);
		Player p = new Player("#RTX");
		assertTrue(p.IsLinked());
		assertNull(p.getClanDB());
		assertEquals(RoleType.NOTINCLAN, p.getRoleDB());
		assertEquals(U, p.getUser().getUserID());
		assertFalse(new Player("#RTNIE").IsLinked());
		assertNull(new Player("#RTNIE").getUser());
		assertFalse(new Player("#RTNIE").isHiddenColeader());
	}

	@Test
	void playerMitLeererClanRolleWirftNicht() {
		spieler("#RTLEER", U, CLAN1, null);
		try {
			assertNull(new Player("#RTLEER").getRoleDB());
		} catch (NullPointerException e) {
			fail("clan_role ist in der Datenbank NULL-bar: getRoleDB darf nicht werfen (" + e + ")");
		}
	}

	@Test
	void elderOrHigherStringUndEnum() {
		assertTrue(Player.isElderOrHigherString("admin") && Player.isElderOrHigherString("coLeader")
				&& Player.isElderOrHigherString("leader"));
		assertFalse(Player.isElderOrHigherString("hiddencoleader"));
		assertFalse(Player.isElderOrHigherString("member") || Player.isElderOrHigherString(null));
		assertTrue(Player.isElderOrHigher(RoleType.ELDER) && Player.isElderOrHigher(RoleType.LEADER));
		assertFalse(Player.isElderOrHigher(RoleType.ADMIN), "Bot-Admin ist kein Clan-Ältester");
		assertFalse(Player.isElderOrHigher(RoleType.MEMBER) || Player.isElderOrHigher(null)
				|| Player.isElderOrHigher(RoleType.NOTINCLAN));
	}

	// -------------------------------------------------------------------- Clan

	@Test
	void clanRollenIdsUndExistenz() {
		Clan c = new Clan(CLAN1);
		assertTrue(c.ExistsDB());
		assertFalse(new Clan("#RTNIE").ExistsDB());
		assertEquals(ROLLE_MEMBER_1, c.getRoleID(Clan.Role.MEMBER));
		assertEquals(ROLLE_ELDER_1, c.getRoleID(Clan.Role.ELDER));
		assertEquals("9100000000000000104", c.getRoleID(Clan.Role.COLEADER));
		assertEquals("9100000000000000103", c.getRoleID(Clan.Role.LEADER));
		assertEquals(ROLLE_MEMBER_2, new Clan(CLAN2).getRoleID(Clan.Role.MEMBER), "Rollen gehören zum Clan");
		assertNull(new Clan("#RTNIE").getRoleID(Clan.Role.MEMBER));
	}

	@Test
	void clanSpielerlisteUndNameRueckfall() {
		spieler("#RTA", U, CLAN1, "member");
		spieler("#RTB", U, CLAN2, "member");
		Clan c = new Clan(CLAN1);
		assertEquals(1, c.getPlayersDB().size());
		assertEquals("#RTA", c.getPlayersDB().get(0).getTag());
		assertEquals("Testclan Eins", c.getNameDB());
		assertTrue(c.getInfoString().contains(CLAN1));
		DBUtil.executeUpdate("INSERT INTO sideclans (clan_tag, name, belongs_to, index) VALUES ('#RTSIDE', 'Nebenclan', ?, 1)", CLAN1);
		assertEquals("Nebenclan", new Clan("#RTSIDE").getDisplayName());
		assertTrue(new Clan("#RTSIDE").getInfoString().contains("Nebenclan"));
		assertNull(new Clan("#RTNIE").getDisplayName());
	}
}
