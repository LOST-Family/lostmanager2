package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.testhilfe.RollenBasis;

/**
 * /addmember, /removemember, /editmember, /transfermember gegen die Wegwerf-Datenbank mit
 * Discord-Attrappen: welche Clan-Rolle in der Datenbank landet und welche Discord-Rolle
 * wem gegeben oder genommen würde.
 */
class MitgliederRollenTest extends RollenBasis {

	static final String VIZE = "9100000000000000011";
	static final String ANFUEHRER = "9100000000000000012";
	static final String ADMIN = "9100000000000000013";
	static final String ZIEL = "9100000000000000021";
	static final String ANDERER = "9100000000000000022";

	@BeforeEach
	void befehlende() {
		user(VIZE, false);
		user(ANFUEHRER, false);
		user(ADMIN, true);
		user(ZIEL, false);
		user(ANDERER, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTLEAD", ANFUEHRER, CLAN1, "leader");
	}

	// ------------------------------------------------------------ removemember

	@Test
	void vizeEntferntMitgliedUndNimmtMemberRolleUndGibtExMember() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTM1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertNull(clanVon("#RTM1"));
		assertEquals(List.of("- " + ZIEL + " " + ROLLE_MEMBER_1, "+ " + ZIEL + " " + ROLLE_EXMEMBER),
				rollenAenderungen);
	}

	@Test
	void entfernterAeltesterVerliertAuchElderRolle() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTE1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertTrue(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_ELDER_1));
		assertTrue(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_MEMBER_1));
		assertTrue(rollenAenderungen.contains("+ " + ZIEL + " " + ROLLE_EXMEMBER));
	}

	@Test
	void zweitesKontoImSelbenClanBehaeltRollenUndBekommtKeinExMember() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		spieler("#RTE2", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTM1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertNull(clanVon("#RTM1"));
		assertEquals(List.of(), rollenAenderungen, "der Nutzer sitzt mit einem Konto noch im Clan");
	}

	@Test
	void zweitesKontoAlsAeltesterBehaeltElderRolleAberNichtMehr() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		spieler("#RTE2", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTE1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void verstecktesZweitkontoZaehltNichtAlsAeltester() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		spieler("#RTH2", ZIEL, CLAN1, "hiddencoleader");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTE1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertTrue(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_ELDER_1));
		assertFalse(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_MEMBER_1), "Member-Rolle bleibt wegen des Zweitkontos");
	}

	@Test
	void nutzerNichtAufDemServerAendertKeineRolleUndAntwortet() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		Lauf l = befehl("removemember", VIZE, "player", "#RTM1");
		new removemember().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertNull(clanVon("#RTM1"));
		assertEquals(List.of(), rollenAenderungen);
		assertTrue(a.contains("existiert nicht auf dem Server"), a);
	}

	@Test
	void clanOhneRollenEintragAntwortetTrotzdem() throws Exception {
		lostmanager.dbutil.DBUtil.executeUpdate("UPDATE guilds SET member_role_id = NULL, elder_role_id = 'keine-id' WHERE clan_tag = ?", CLAN1);
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTE1");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertNull(clanVon("#RTE1"));
	}

	@Test
	void vizeDarKeinenAnfuehrerEntfernen() throws Exception {
		spieler("#RTL2", ZIEL, CLAN1, "leader");
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("removemember", VIZE, "player", "#RTL2");
		new removemember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Admin sein"));
		assertEquals(CLAN1, clanVon("#RTL2"));
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void vizeDarfKeinenVizeEntfernenAberDerAnfuehrerSchon() throws Exception {
		spieler("#RTV2", ZIEL, CLAN1, "coLeader");
		spieler("#RTH2", ANDERER, CLAN1, "hiddencoleader");
		Lauf l = befehl("removemember", VIZE, "player", "#RTV2");
		new removemember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Admin oder Anführer"));
		assertEquals(CLAN1, clanVon("#RTV2"));
		Lauf h = befehl("removemember", VIZE, "player", "#RTH2");
		new removemember().onSlashCommandInteraction(h.event);
		h.antwort();
		assertEquals(CLAN1, clanVon("#RTH2"), "auch ein versteckter Vize ist ein Vize");

		Lauf a = befehl("removemember", ANFUEHRER, "player", "#RTV2");
		new removemember().onSlashCommandInteraction(a.event);
		a.antwort();
		assertNull(clanVon("#RTV2"));
	}

	@Test
	void anfuehrerKontoEinesAdminsBleibtVorVizeGeschuetzt() throws Exception {
		// CR 6c16c67: dort prüfte die Schutzregel die Admin-Sonderrolle statt der gespeicherten Rolle.
		spieler("#RTADL", ADMIN, CLAN1, "leader");
		Lauf l = befehl("removemember", VIZE, "player", "#RTADL");
		new removemember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(CLAN1, clanVon("#RTADL"));
		assertEquals("leader", rolleVon("#RTADL"));
	}

	@Test
	void ohneRangImClanGeschiehtNichts() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		spieler("#RTX", ANDERER, CLAN1, "admin");
		Lauf l = befehl("removemember", ANDERER, "player", "#RTM1");
		new removemember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("mindestens Vize-Anführer"));
		assertEquals(CLAN1, clanVon("#RTM1"));
		// Vize eines ANDEREN Clans
		spieler("#RTV9", "9100000000000000031", CLAN2, "coLeader");
		user("9100000000000000031", false);
		Lauf k = befehl("removemember", "9100000000000000031", "player", "#RTM1");
		new removemember().onSlashCommandInteraction(k.event);
		k.antwort();
		assertEquals(CLAN1, clanVon("#RTM1"), "Vize von Clan 2 darf Clan 1 nicht anfassen");
	}

	@Test
	void nichtVerlinkterOderClanloserSpielerWirdAbgewiesen() throws Exception {
		Lauf l = befehl("removemember", VIZE, "player", "#RTNIEMAND");
		new removemember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("nicht verlinkt"));
		spieler("#RTOHNE", ZIEL, null, null);
		Lauf k = befehl("removemember", VIZE, "player", "#RTOHNE");
		new removemember().onSlashCommandInteraction(k.event);
		assertTrue(k.antwort().contains("in keinem Clan"));
	}

	@Test
	void fehlenderParameterWirdBeantwortet() throws Exception {
		Lauf l = befehl("removemember", VIZE);
		new removemember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("erforderlich"));
	}

	@Test
	void fremderBefehlNameWirdIgnoriert() throws Exception {
		Lauf l = befehl("etwasanderes", VIZE, "player", "#RTM1");
		new removemember().onSlashCommandInteraction(l.event);
		kurzWarten();
		assertEquals(0, l.antworten.size());
	}

	// --------------------------------------------------------------- addmember

	@Test
	void vizeFuegtMitgliedHinzuMitMemberRolle() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		mitglied(ZIEL);
		Lauf l = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "member");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(CLAN1, clanVon("#RTN1"));
		assertEquals("member", rolleVon("#RTN1"));
		assertEquals(List.of("+ " + ZIEL + " " + ROLLE_MEMBER_1), rollenAenderungen);
	}

	@Test
	void aeltesterBekommtMemberUndElderRolle() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		mitglied(ZIEL);
		Lauf l = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "admin");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("admin", rolleVon("#RTN1"));
		assertEquals(List.of("+ " + ZIEL + " " + ROLLE_MEMBER_1, "+ " + ZIEL + " " + ROLLE_ELDER_1),
				rollenAenderungen);
	}

	@Test
	void versteckterVizeBekommtWederMemberNochElderRolle() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		mitglied(ZIEL);
		Lauf l = befehl("addmember", ANFUEHRER, "clan", CLAN1, "player", "#RTN1", "role", "hiddencoleader");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("hiddencoleader", rolleVon("#RTN1"));
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void anfuehrerMachtVizeMitElderRolleAberVizeKann_es_nicht() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		mitglied(ZIEL);
		Lauf nein = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "coLeader");
		new addmember().onSlashCommandInteraction(nein.event);
		nein.antwort();
		assertNull(clanVon("#RTN1"));
		Lauf ja = befehl("addmember", ANFUEHRER, "clan", CLAN1, "player", "#RTN1", "role", "coLeader");
		new addmember().onSlashCommandInteraction(ja.event);
		ja.antwort();
		assertEquals("coLeader", rolleVon("#RTN1"));
		assertTrue(rollenAenderungen.contains("+ " + ZIEL + " " + ROLLE_ELDER_1));
	}

	@Test
	void fuehrungsrollenVergibtNurWerHoeherIst() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		for (String[] f : new String[][] { { VIZE, "leader" }, { VIZE, "hiddencoleader" }, { VIZE, "coLeader" },
				{ ANFUEHRER, "leader" } }) {
			Lauf l = befehl("addmember", f[0], "clan", CLAN1, "player", "#RTN1", "role", f[1]);
			new addmember().onSlashCommandInteraction(l.event);
			l.antwort();
			assertNull(clanVon("#RTN1"), f[0] + " darf " + f[1] + " nicht vergeben");
		}
		Lauf l = befehl("addmember", ADMIN, "clan", CLAN1, "player", "#RTN1", "role", "leader");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("leader", rolleVon("#RTN1"));
	}

	@Test
	void unbekannteRolleUndUnbekannterClanUndBereitsImClan() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		Lauf l = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "god");
		new addmember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("gültige Rolle"));
		Lauf k = befehl("addmember", VIZE, "clan", "#RTNEIN", "player", "#RTN1", "role", "member");
		new addmember().onSlashCommandInteraction(k.event);
		assertTrue(k.antwort().contains("existiert nicht"));
		spieler("#RTIN", ANDERER, CLAN2, "member");
		Lauf m = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTIN", "role", "member");
		new addmember().onSlashCommandInteraction(m.event);
		assertTrue(m.antwort().contains("bereits in einem Clan"));
		assertEquals(CLAN2, clanVon("#RTIN"));
		Lauf n = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTUNBEKANNT", "role", "member");
		new addmember().onSlashCommandInteraction(n.event);
		assertTrue(n.antwort().contains("nicht verlinkt"));
	}

	@Test
	void vizeAusAnderemClanDarfNichtHinzufuegen() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		spieler("#RTV9", "9100000000000000031", CLAN2, "coLeader");
		user("9100000000000000031", false);
		Lauf l = befehl("addmember", "9100000000000000031", "clan", CLAN1, "player", "#RTN1", "role", "member");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertNull(clanVon("#RTN1"));
	}

	@Test
	void nutzerNichtAufDemServerBekommtKeineRolleEintragSteht() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		Lauf l = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "member");
		new addmember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("existiert nicht auf dem Server"));
		assertEquals("member", rolleVon("#RTN1"));
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void hatMemberRolleSchonWirdSieNichtDoppeltVergeben() throws Exception {
		spieler("#RTN1", ZIEL, null, null);
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("addmember", VIZE, "clan", CLAN1, "player", "#RTN1", "role", "member");
		new addmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(List.of(), rollenAenderungen);
	}

	// -------------------------------------------------------------- editmember

	@Test
	void befoerderungZumAeltestenGibtElderRolle() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("editmember", VIZE, "player", "#RTM1", "role", "admin");
		new editmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("admin", rolleVon("#RTM1"));
		assertEquals(List.of("+ " + ZIEL + " " + ROLLE_ELDER_1), rollenAenderungen);
	}

	@Test
	void degradierungNimmtElderRolleAberNichtMitZweitkonto() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("editmember", VIZE, "player", "#RTE1", "role", "member");
		new editmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("member", rolleVon("#RTE1"));
		assertEquals(List.of("- " + ZIEL + " " + ROLLE_ELDER_1), rollenAenderungen);

		rollenAenderungen.clear();
		spieler("#RTE2", ANDERER, CLAN1, "admin");
		spieler("#RTE3", ANDERER, CLAN1, "admin");
		mitglied(ANDERER, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf k = befehl("editmember", VIZE, "player", "#RTE2", "role", "member");
		new editmember().onSlashCommandInteraction(k.event);
		k.antwort();
		assertEquals(List.of(), rollenAenderungen, "Zweitkonto ist noch Ältester");
	}

	@Test
	void vizeKannWederVizeNochAnfuehrerBearbeitenNochFuehrungVergeben() throws Exception {
		spieler("#RTV2", ZIEL, CLAN1, "coLeader");
		spieler("#RTM1", ANDERER, CLAN1, "member");
		for (String[] f : new String[][] { { "#RTV2", "member" }, { "#RTLEAD", "member" }, { "#RTM1", "coLeader" },
				{ "#RTM1", "leader" }, { "#RTM1", "hiddencoleader" } }) {
			Lauf l = befehl("editmember", VIZE, "player", f[0], "role", f[1]);
			new editmember().onSlashCommandInteraction(l.event);
			l.antwort();
		}
		assertEquals("coLeader", rolleVon("#RTV2"));
		assertEquals("leader", rolleVon("#RTLEAD"));
		assertEquals("member", rolleVon("#RTM1"));
	}

	@Test
	void adminKannAnfuehrerUmstufen() throws Exception {
		spieler("#RTL2", ZIEL, CLAN1, "leader");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("editmember", ADMIN, "player", "#RTL2", "role", "member");
		new editmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("member", rolleVon("#RTL2"));
		assertEquals(List.of("- " + ZIEL + " " + ROLLE_ELDER_1), rollenAenderungen);
	}

	@Test
	void vizeZuVerstecktemVizeNimmtElderRolleHiddenZurueckGibtSie() throws Exception {
		spieler("#RTV2", ZIEL, CLAN1, "coLeader");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("editmember", ANFUEHRER, "player", "#RTV2", "role", "hiddencoleader");
		new editmember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals("hiddencoleader", rolleVon("#RTV2"));
		assertEquals(List.of("- " + ZIEL + " " + ROLLE_ELDER_1), rollenAenderungen);
		rollenAenderungen.clear();
		Lauf k = befehl("editmember", ANFUEHRER, "player", "#RTV2", "role", "coLeader");
		new editmember().onSlashCommandInteraction(k.event);
		k.antwort();
		assertEquals(List.of("+ " + ZIEL + " " + ROLLE_ELDER_1), rollenAenderungen);
	}

	@Test
	void editmemberNutzerNichtAufServerUndFremderClan() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		Lauf l = befehl("editmember", VIZE, "player", "#RTM1", "role", "admin");
		new editmember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("existiert nicht auf dem Server"));
		assertEquals("admin", rolleVon("#RTM1"));

		spieler("#RTM2", ANDERER, CLAN2, "member");
		Lauf k = befehl("editmember", VIZE, "player", "#RTM2", "role", "admin");
		new editmember().onSlashCommandInteraction(k.event);
		k.antwort();
		assertEquals("member", rolleVon("#RTM2"), "Vize von Clan 1 darf Clan 2 nicht ändern");
	}

	// ---------------------------------------------------------- transfermember

	@Test
	void verschiebenTauschtMemberRollenUndSetztMitglied() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		spieler("#RTV9", "9100000000000000031", CLAN2, "coLeader");
		user("9100000000000000031", false);
		// ADMIN ist in beiden Clans stark
		Lauf l = befehl("transfermember", ADMIN, "player", "#RTE1", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(CLAN2, clanVon("#RTE1"));
		assertEquals("member", rolleVon("#RTE1"));
		assertTrue(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_MEMBER_1));
		assertTrue(rollenAenderungen.contains("- " + ZIEL + " " + ROLLE_ELDER_1));
		assertTrue(rollenAenderungen.contains("+ " + ZIEL + " " + ROLLE_MEMBER_2));
		assertFalse(rollenAenderungen.contains("+ " + ZIEL + " " + ROLLE_ELDER_2), "Rolle im neuen Clan ist Mitglied");
	}

	@Test
	void zweitkontoImAltenClanBehaeltAlteRollen() throws Exception {
		spieler("#RTE1", ZIEL, CLAN1, "admin");
		spieler("#RTE2", ZIEL, CLAN1, "admin");
		mitglied(ZIEL, ROLLE_MEMBER_1, ROLLE_ELDER_1);
		Lauf l = befehl("transfermember", ADMIN, "player", "#RTE1", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(List.of("+ " + ZIEL + " " + ROLLE_MEMBER_2), rollenAenderungen);
	}

	@Test
	void vizeInNurEinemClanBekommtAnfrageUndNichtsPassiert() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		mitglied(ZIEL, ROLLE_MEMBER_1);
		Lauf l = befehl("transfermember", VIZE, "player", "#RTM1", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Transfer-Anfrage"));
		assertEquals(CLAN1, clanVon("#RTM1"));
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void vizeDarfAnfuehrerNichtAnfragenIrgendwohin() throws Exception {
		spieler("#RTL2", ZIEL, CLAN1, "leader");
		Lauf l = befehl("transfermember", VIZE, "player", "#RTL2", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(CLAN1, clanVon("#RTL2"));
		assertEquals("leader", rolleVon("#RTL2"));
	}

	@Test
	void ohneRangInBeidenClansAbgewiesen() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		spieler("#RTX", ANDERER, CLAN1, "admin");
		Lauf l = befehl("transfermember", ANDERER, "player", "#RTM1", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("mindestens Vize-Anführer"));
		assertEquals(CLAN1, clanVon("#RTM1"));
	}

	@Test
	void gleicherClanUndUnbekannterZielclan() throws Exception {
		spieler("#RTM1", ZIEL, CLAN1, "member");
		Lauf l = befehl("transfermember", ADMIN, "player", "#RTM1", "clan", CLAN1);
		new transfermember().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("gleichen Clan"));
		Lauf k = befehl("transfermember", ADMIN, "player", "#RTM1", "clan", "#RTNEIN");
		new transfermember().onSlashCommandInteraction(k.event);
		assertTrue(k.antwort().contains("existiert nicht"));
		assertEquals(CLAN1, clanVon("#RTM1"));
	}

	@Test
	void anfuehrerKontoEinesAdminsBleibtBeimVerschiebenGeschuetzt() throws Exception {
		spieler("#RTADL", ADMIN, CLAN1, "leader");
		spieler("#RTV9", "9100000000000000031", CLAN2, "coLeader");
		user("9100000000000000031", false);
		// VIZE ist nur in Clan 1: Anfrage; und selbst dann darf ein Vize den Anführer nicht anfassen
		Lauf l = befehl("transfermember", VIZE, "player", "#RTADL", "clan", CLAN2);
		new transfermember().onSlashCommandInteraction(l.event);
		l.antwort();
		assertEquals(CLAN1, clanVon("#RTADL"));
		assertEquals("leader", rolleVon("#RTADL"));
	}
}
