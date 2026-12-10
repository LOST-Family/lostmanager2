package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.testhilfe.RollenBasis;

/** /transfermember über die Anfrage mit Bestätigung: wer darf bestätigen, veraltete und gefährliche Anfragen. */
class TransfermemberKnopfTest extends RollenBasis {

	static final String VIZE1 = "9100000000000000011";
	static final String VIZE2 = "9100000000000000012";
	static final String ZIEL = "9100000000000000021";
	static final String KEIN = "9100000000000000022";

	@BeforeEach
	void aufbau() {
		user(VIZE1, false);
		user(VIZE2, false);
		user(ZIEL, false);
		user(KEIN, false);
		spieler("#RTV1", VIZE1, CLAN1, "coLeader");
		spieler("#RTV2", VIZE2, CLAN2, "coLeader");
		spieler("#RTM1", ZIEL, CLAN1, "member");
		spieler("#RTK", KEIN, CLAN1, "member");
	}

	String id(String aktion, String spieler, String alt, String neu, String genehmigt) {
		return "tm_" + aktion + "_" + spieler + "_" + alt + "_" + neu + "_" + genehmigt;
	}

	String druecke(String komp, String wer) throws Exception {
		Lauf l = knopf(komp, wer);
		new transfermember().onButtonInteraction(l.knopfEvent);
		return l.antwort();
	}

	@Test
	void zielclanVizeBestaetigtAnfrageDesAltenClans() throws Exception {
		mitglied(ZIEL, ROLLE_MEMBER_1);
		String a = druecke(id("accept", "#RTM1", CLAN1, CLAN2, CLAN2), VIZE2);
		assertTrue(a.contains("genehmigt von"), a);
		assertEquals(CLAN2, clanVon("#RTM1"));
		assertEquals("member", rolleVon("#RTM1"));
		assertEquals(List.of("- " + ZIEL + " " + ROLLE_MEMBER_1, "+ " + ZIEL + " " + ROLLE_MEMBER_2), rollenAenderungen);
	}

	@Test
	void werNichtVizeDesZustimmendenClansIstDarfNichtBestaetigen() throws Exception {
		mitglied(ZIEL, ROLLE_MEMBER_1);
		String a = druecke(id("accept", "#RTM1", CLAN1, CLAN2, CLAN2), KEIN);
		assertTrue(a.contains("keine Berechtigung"), a);
		assertEquals(CLAN1, clanVon("#RTM1"));
		// Vize des falschen Clans (Anfrage braucht Clan 2, Vize1 sitzt in Clan 1)
		druecke(id("accept", "#RTM1", CLAN1, CLAN2, CLAN2), VIZE1);
		assertEquals(CLAN1, clanVon("#RTM1"));
		assertEquals(List.of(), rollenAenderungen);
	}

	@Test
	void veralteteAnfrageVerschiebtNichts() throws Exception {
		spieler("#RTWOANDERS", ZIEL, CLAN2, "member");
		String a = druecke(id("accept", "#RTWOANDERS", CLAN1, CLAN2, CLAN2), VIZE2);
		assertTrue(a.contains("veraltet"), a);
		assertEquals(CLAN2, clanVon("#RTWOANDERS"));
		String b = druecke(id("accept", "#RTNIEMAND", CLAN1, CLAN2, CLAN2), VIZE2);
		assertTrue(b.contains("veraltet"), b);
	}

	@Test
	void zwischenzeitlichZumAnfuehrerBefoerdertWirdNichtVonVizeVerschoben() throws Exception {
		DbHilfe.setze("UPDATE clan_members SET clan_role = 'leader' WHERE player_tag = '#RTM1'");
		// Zustimmen muss der alte Clan: Vize1 (nur Vize) darf einen Anführer nicht bewegen
		String a = druecke(id("accept", "#RTM1", CLAN1, CLAN2, CLAN1), VIZE1);
		assertTrue(a.contains("Admin sein"), a);
		assertEquals(CLAN1, clanVon("#RTM1"));
		assertEquals("leader", rolleVon("#RTM1"));
	}

	@Test
	void ablehnenAendertNichts() throws Exception {
		String a = druecke(id("decline", "#RTM1", CLAN1, CLAN2, CLAN2), VIZE2);
		assertTrue(a.contains("abgelehnt"), a);
		assertEquals(CLAN1, clanVon("#RTM1"));
	}

	@Test
	void kaputteKnopfDatenWerdenBeantwortet() throws Exception {
		String a = druecke("tm_accept_b64_%%%", VIZE2);
		assertTrue(a.contains("nicht dekodiert") || a.contains("abgelaufen"), a);
		String alt = druecke("tm_accept_#RTM1_" + CLAN1 + "_" + CLAN2, VIZE2);
		assertTrue(alt.contains("abgelaufen"), alt);
		assertEquals(CLAN1, clanVon("#RTM1"));
	}

	/** Kleine Abkürzung für direkte DB-Änderungen. */
	static final class DbHilfe {
		static void setze(String sql) {
			lostmanager.dbutil.DBUtil.executeUpdate(sql);
		}
	}
}
