package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;

/** /checkroles und /listmembers: Antwort kommt immer, auch bei kaputter Rollen-ID und langen Listen. */
class CheckrolesListmembersTest extends RollenBasis {

	static final String VIZE = "9100000000000000011";

	void vize() {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
	}

	@Test
	void checkrolesNenntFehlendeRollenUndNichtAufDemServer() throws Exception {
		vize();
		mitglied(VIZE, "9100000000000000104");
		spieler("#RTM1", "9100000000000000021", CLAN1, "member");
		user("9100000000000000021", false);
		mitglied("9100000000000000021"); // hat keine Rolle
		spieler("#RTM2", "9100000000000000022", CLAN1, "admin");
		user("9100000000000000022", false); // nicht auf dem Server
		spieler("#RTM3", "9100000000000000023", CLAN1, "member");
		user("9100000000000000023", false);
		mitglied("9100000000000000023", ROLLE_MEMBER_1);
		spieler("#RTH", "9100000000000000024", CLAN1, "hiddencoleader");
		user("9100000000000000024", false);
		Lauf l = befehl("checkroles", VIZE, "clan", CLAN1);
		new checkroles().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.contains("#RTM1") && a.contains("fehlt: <@&" + ROLLE_MEMBER_1 + ">"), a);
		assertTrue(a.contains("#RTM2") && a.contains("nicht auf dem Server"), a);
		assertFalse(a.contains("#RTM3"), "hat die Rolle");
		assertFalse(a.contains("#RTH"), "versteckter Vize zählt nicht");
		assertEquals(List_leer(), rollenAenderungen, "checkroles liest nur");
	}

	private static java.util.List<String> List_leer() {
		return java.util.List.of();
	}

	@Test
	void checkrolesVerlangtVizeUndUnverlinktZaehlt() throws Exception {
		vize();
		user("9100000000000000021", false);
		spieler("#RTM1", "9100000000000000021", CLAN1, "member");
		Lauf nein = befehl("checkroles", "9100000000000000021", "clan", CLAN1);
		new checkroles().onSlashCommandInteraction(nein.event);
		assertTrue(nein.antwort().contains("mindestens Vize-Anführer"));
	}

	@Test
	void checkrolesMitKaputterRollenIdAntwortetTrotzdem() throws Exception {
		vize();
		DBUtil.executeUpdate("UPDATE guilds SET member_role_id = 'keine-id' WHERE clan_tag = ?", CLAN1);
		spieler("#RTM1", "9100000000000000021", CLAN1, "member");
		user("9100000000000000021", false);
		mitglied("9100000000000000021");
		Lauf l = befehl("checkroles", VIZE, "clan", CLAN1);
		new checkroles().onSlashCommandInteraction(l.event);
		assertNotNull(l.antwort());
	}

	@Test
	void checkrolesMitVollemClanBleibtUnterDerEmbedGrenze() throws Exception {
		vize();
		for (int i = 0; i < 50; i++) {
			String id = String.valueOf(9100000000000001000L + i);
			user(id, false);
			spieler(String.format("#RTP%02d", i), id, CLAN1, "member");
		}
		Lauf l = befehl("checkroles", VIZE, "clan", CLAN1);
		new checkroles().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.length() <= 4096, "Embed-Beschreibung " + a.length());
		assertTrue(a.contains("weitere"), "gekürzt statt abgebrochen");
	}

	@Test
	void listmembersSortiertNachRangUndZaehltVersteckteNicht() throws Exception {
		spieler("#RTL", "9100000000000000021", CLAN1, "leader");
		spieler("#RTV", "9100000000000000022", CLAN1, "coLeader");
		spieler("#RTH", "9100000000000000023", CLAN1, "hiddencoleader");
		spieler("#RTE", "9100000000000000024", CLAN1, "admin");
		spieler("#RTM", "9100000000000000025", CLAN1, "member");
		Lauf l = befehl("listmembers", "9100000000000000099", "clan", CLAN1);
		new listmembers().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.contains("Insgesamte Mitglieder des Clans: 4"), a);
		assertTrue(a.contains("#RTH") && a.contains("(versteckt)"), a);
		assertTrue(a.indexOf("#RTL") < a.indexOf("#RTV") && a.indexOf("#RTV") < a.indexOf("#RTE")
				&& a.indexOf("#RTE") < a.indexOf("#RTM"), a);
	}

	@Test
	void listmembersLeererOderUnbekannterClanAntwortet() throws Exception {
		Lauf l = befehl("listmembers", "9100000000000000099", "clan", CLAN2);
		new listmembers().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Insgesamte Mitglieder des Clans: 0"));
		Lauf k = befehl("listmembers", "9100000000000000099", "clan", "#RTNEIN");
		new listmembers().onSlashCommandInteraction(k.event);
		assertNotNull(k.antwort());
	}

	@Test
	void listmembersMitVollemClanBleibtUnterDerGrenze() throws Exception {
		for (int i = 0; i < 50; i++) {
			spieler(String.format("#RTP%02d", i), String.valueOf(9100000000000001000L + i), CLAN1, "member");
		}
		Lauf l = befehl("listmembers", "9100000000000000099", "clan", CLAN1);
		new listmembers().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().length() <= 4096);
	}
}
