package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.Bot;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;

/** /kpinfo, /kpclan, /kpmember, /clanconfig: Anzeigen und Einstellungen. */
class KpAnzeigeTest extends KpBasis {

	private JDA vorherigeJda;

	@BeforeEach
	void jda() {
		vorherigeJda = Bot.getJda();
		Bot.setJda(mock(JDA.class));
	}

	@AfterEach
	void jdaWeg() {
		Bot.setJda(vorherigeJda);
		DBUtil.executeUpdate("DROP TRIGGER IF EXISTS kpt_cs ON clan_settings");
	}

	// ------------------------------------------------------------------ kpinfo

	@Test
	void kpinfoZeigtGruendeUndEinstellungen() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('CW vergessen', ?, 3)", CLAN_A);
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('Spende', ?, 1)", CLAN_A);
		Lauf l = befehl("kpinfo", MITGLIED_A, "clan", CLAN_A);
		new kpinfo().onSlashCommandInteraction(l.slash);
		var e = l.embed();
		assertTrue(e.getDescription().contains("CW vergessen"), e.getDescription());
		assertTrue(e.getDescription().contains("Spende"));
		assertEquals(3, e.getFields().size());
		assertEquals("30 Tage", e.getFields().get(0).getValue());
		assertEquals("6 Kickpunkte", e.getFields().get(1).getValue());
		assertEquals("80 Wins", e.getFields().get(2).getValue());
	}

	@Test
	void kpinfoOhneGruendeUndOhneEinstellungen() throws Exception {
		Lauf l = befehl("kpinfo", MITGLIED_A, "clan", CLAN_OHNE);
		new kpinfo().onSlashCommandInteraction(l.slash);
		var e = l.embed();
		assertTrue(e.getDescription().contains("Keine anzuzeigenden"));
		assertEquals("/", e.getFields().get(0).getValue());
		Lauf weg = befehl("kpinfo", MITGLIED_A, "clan", "#KPTNIE");
		new kpinfo().onSlashCommandInteraction(weg.slash);
		assertTrue(weg.antwort().contains("existiert nicht"));
		Lauf ohne = befehl("kpinfo", MITGLIED_A);
		new kpinfo().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antwort().contains("erforderlich"));
	}

	// ------------------------------------------------------------------ kpclan

	@Test
	void kpclanSummiertNurAktiveUndSortiertAbsteigend() throws Exception {
		kickpunkt(SPIELER_A, CLAN_A, 2, "a", "5", "20");
		kickpunkt(SPIELER_A, CLAN_A, 1, "b", "5", "20");
		kickpunkt(SPIELER_A, CLAN_A, 9, "abgelaufen", "50", "-1");
		kickpunkt("#KPTM1", CLAN_A, 4, "c", "3", "20");
		kickpunkt(SPIELER_B, CLAN_B, 5, "anderer Clan", "3", "20");
		Lauf l = befehl("kpclan", VIZE_A, "clan", CLAN_A);
		new kpclan().onSlashCommandInteraction(l.slash);
		String t = l.antwort();
		assertTrue(t.contains("#KPTM1)") || t.contains("KPTM1"), t);
		assertTrue(t.indexOf("KPTM1") < t.indexOf("KPTSPA"), "4 vor 3: " + t);
		assertTrue(t.contains(": 4 Kickpunkte") && t.contains(": 3 Kickpunkte"), t);
		assertFalse(t.contains("KPTSPB"), "anderer Clan bleibt draußen");
		assertFalse(t.contains("12"), "abgelaufene zählen nicht");
	}

	@Test
	void kpclanEinzahlKickpunktUndKnopf() throws Exception {
		kickpunkt(SPIELER_A, CLAN_A, 1, "a", "5", "20");
		Lauf l = befehl("kpclan", VIZE_A, "clan", CLAN_A);
		new kpclan().onSlashCommandInteraction(l.slash);
		assertTrue(l.antwort().contains(": 1 Kickpunkt\n"), l.antwort());
		Lauf k = knopf("kpclan_" + CLAN_A, VIZE_A);
		new kpclan().onButtonInteraction(k.knopf);
		Thread.sleep(500);
		assertTrue(k.antwort().contains(": 1 Kickpunkt"), k.antworten.toString());
		Lauf weg = befehl("kpclan", VIZE_A, "clan", "#KPTNIE");
		new kpclan().onSlashCommandInteraction(weg.slash);
		assertTrue(weg.antwort().contains("existiert nicht"));
		Lauf ohne = befehl("kpclan", VIZE_A);
		new kpclan().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antwort().contains("erforderlich"));
		Lauf fremd = knopf("anderer_Knopf", VIZE_A);
		new kpclan().onButtonInteraction(fremd.knopf);
		assertTrue(fremd.antworten.isEmpty());
	}

	// ---------------------------------------------------------------- kpmember

	@Test
	void kpmemberZeigtAktiveKickpunkte() throws Exception {
		long id = kickpunkt(SPIELER_A, CLAN_A, 2, "CW vergessen", "5", "20");
		kickpunkt(SPIELER_A, CLAN_A, 3, "alt", "60", "-2");
		Lauf l = befehl("kpmember", VIZE_A, "player", SPIELER_A);
		new kpmember().onSlashCommandInteraction(l.slash);
		String t = l.antwort();
		assertTrue(t.contains("Kickpunkt #" + id), t);
		assertTrue(t.contains("CW vergessen"));
		assertTrue(t.contains("Gesamt: 2/6"), t);
		assertTrue(t.contains("(Vergangene und aktuelle Kickpunkte):**\n5"), "Gesamtanzahl 2 + 3: " + t);
		assertTrue(t.contains("von Unbekannt"), "Ersteller nicht auf dem Server");
		assertFalse(t.contains("alt\n"), "abgelaufener nicht in der Liste");
	}

	@Test
	void kpmemberOhneKickpunkteOhneClanUndKnopf() throws Exception {
		Lauf l = befehl("kpmember", VIZE_A, "player", SPIELER_A);
		new kpmember().onSlashCommandInteraction(l.slash);
		assertTrue(l.antwort().contains("keine aktiven Kickpunkte"));
		Lauf x = befehl("kpmember", VIZE_A, "player", SPIELER_OHNE_CLAN);
		new kpmember().onSlashCommandInteraction(x.slash);
		assertTrue(x.antwort().contains("in keinem Clan"));
		Lauf ohne = befehl("kpmember", VIZE_A);
		new kpmember().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antwort().contains("erforderlich"));
		Lauf k = knopf("kpmember_" + SPIELER_A, VIZE_A);
		new kpmember().onButtonInteraction(k.knopf);
		Thread.sleep(500);
		assertTrue(k.antworten.get(k.antworten.size() - 1).contains("keine aktiven Kickpunkte"), k.antworten.toString());
	}

	/** Viele Kickpunkte sprengen Discords Embed-Grenze (4096): Kurzfassung statt keiner Antwort. */
	@Test
	void kpmemberKuerztBeiZuvielenKickpunkten() throws Exception {
		for (int i = 0; i < 40; i++) {
			kickpunkt(SPIELER_A, CLAN_A, 1, "Ein recht langer Grund Nummer " + i, "5", "20");
		}
		Lauf l = befehl("kpmember", VIZE_A, "player", SPIELER_A);
		new kpmember().onSlashCommandInteraction(l.slash);
		String t = l.antwort();
		assertTrue(t.length() <= 4096, "Länge " + t.length());
		assertTrue(t.contains("Gesamt: 40/6"));
		assertTrue(t.contains("Läuft ab in:"));
	}

	// -------------------------------------------------------------- clanconfig

	@Test
	void clanconfigSlashFormularUndRechte() throws Exception {
		Lauf ok = befehl("clanconfig", VIZE_A, "clan", CLAN_A);
		new clanconfig().onSlashCommandInteraction(ok.slash);
		assertNotNull(ok.modal);
		assertEquals("30", ok.feld("days"));
		assertEquals("6", ok.feld("max"));
		assertEquals("80", ok.feld("wins"));
		Lauf neu = befehl("clanconfig", ADMIN, "clan", CLAN_OHNE);
		new clanconfig().onSlashCommandInteraction(neu.slash);
		assertNotNull(neu.modal);
		assertNull(neu.feld("days"));
		Lauf fremd = befehl("clanconfig", VIZE_B, "clan", CLAN_A);
		new clanconfig().onSlashCommandInteraction(fremd.slash);
		assertNull(fremd.modal);
		assertTrue(fremd.antworten.get(0).contains("Vize-Anführer"));
		Lauf ohne = befehl("clanconfig", VIZE_A);
		new clanconfig().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antworten.get(0).contains("erforderlich"));
	}

	@Test
	void clanconfigFormularSchreibtNeuUndAendert() throws Exception {
		Lauf neu = formular("clanconfig_" + CLAN_OHNE, ADMIN, Map.of("days", "45", "max", "8", "wins", "90"));
		new clanconfig().onModalInteraction(neu.modalEvent);
		assertTrue(neu.antwort().contains("45 Tage") && neu.antwort().contains("8"), neu.antwort());
		assertEquals(45, zahl("SELECT kickpoints_expire_after_days::bigint FROM clan_settings WHERE clan_tag = ?", CLAN_OHNE));
		Lauf alt = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "20", "max", "5", "wins", "60"));
		new clanconfig().onModalInteraction(alt.modalEvent);
		assertTrue(alt.antwort().contains("20 Tage"), alt.antwort());
		assertEquals(5, zahl("SELECT max_kickpoints FROM clan_settings WHERE clan_tag = ?", CLAN_A));
		assertEquals(60, zahl("SELECT min_season_wins FROM clan_settings WHERE clan_tag = ?", CLAN_A));
		Lauf schlecht = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "x", "max", "5", "wins", "60"));
		new clanconfig().onModalInteraction(schlecht.modalEvent);
		assertTrue(schlecht.antwort().contains("Zahlen"));
		assertEquals(20, zahl("SELECT kickpoints_expire_after_days::bigint FROM clan_settings WHERE clan_tag = ?", CLAN_A));
	}

	@Test
	void clanconfigMeldetKeinenErfolgBeiSchreibfehler() throws Exception {
		DBUtil.executeUpdate("CREATE OR REPLACE FUNCTION kpt_sperre() RETURNS trigger AS $$ BEGIN "
				+ "RAISE EXCEPTION 'kpt: Schreibfehler erzwungen'; END $$ LANGUAGE plpgsql");
		DBUtil.executeUpdate("CREATE TRIGGER kpt_cs BEFORE UPDATE ON clan_settings FOR EACH ROW EXECUTE FUNCTION kpt_sperre()");
		Lauf l = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "20", "max", "5", "wins", "60"));
		new clanconfig().onModalInteraction(l.modalEvent);
		String t = l.antwort();
		assertEquals(30, zahl("SELECT kickpoints_expire_after_days::bigint FROM clan_settings WHERE clan_tag = ?", CLAN_A));
		assertFalse(t.contains("wurden bearbeitet"), "Erfolgsmeldung trotz Schreibfehler: " + t);
	}
}
