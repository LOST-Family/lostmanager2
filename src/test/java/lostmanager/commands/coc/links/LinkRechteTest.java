package lostmanager.commands.coc.links;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.Bot;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.IMentionable;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;

/**
 * /link, /relink, /unlink, /verify (11.12.2026, zweite Testrunde): wer darf, wer wird
 * abgelehnt und ob vor einer Ablehnung schon in die Datenbank geschrieben wird.
 * Wegwerf-DB, CoC-API-Attrappe (RollenBasis.API), Discord nur als Attrappe.
 */
class LinkRechteTest extends RollenBasis {

	static final String VIZE = "9100000000000000051";
	static final String MITGLIED = "9100000000000000052";
	static final String ADMIN = "9100000000000000053";
	static final String ZIEL = "9100000000000000054";
	static final String FREMD = "9100000000000000055";
	static final String VERIFIZIERT = "9100000000000000301";

	@BeforeEach
	void aufbauLinks() {
		user(VIZE, false);
		user(MITGLIED, false);
		user(ADMIN, true);
		spieler("#RTLVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTLMIT", MITGLIED, CLAN1, "member");
		// zwei existierende, unverknüpfte Accounts in der API
		API.put("/players/#RTL1", "{\"tag\":\"#RTL1\",\"name\":\"Frei Eins\",\"townHallLevel\":15}");
		API.put("/players/#RTL2", "{\"tag\":\"#RTL2\",\"name\":\"Frei Zwei\",\"townHallLevel\":15}");
		Role verifiziert = mock(Role.class);
		when(verifiziert.getId()).thenReturn(VERIFIZIERT);
		rollen.put(VERIFIZIERT, verifiziert);
		Bot.verified_roleid = VERIFIZIERT;
	}

	String verknuepftMit(String tag) {
		return DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, tag);
	}

	boolean gibtEs(String tag) {
		return DBUtil.getValueFromSQL("SELECT 1 FROM players WHERE coc_tag = ?", Integer.class, tag) != null;
	}

	/** Wartet auf die erste Antwort (auch für queue(Consumer), das der Lauf-Riegel nicht sieht). */
	static String warte(Lauf l) throws InterruptedException {
		for (int i = 0; i < 120 && l.antworten.isEmpty(); i++)
			Thread.sleep(50);
		assertFalse(l.antworten.isEmpty(), "Der Befehl hat nie geantwortet");
		return l.antworten.get(l.antworten.size() - 1);
	}

	static void mentionOption(Lauf l, IMentionable wer) {
		OptionMapping o = mock(OptionMapping.class);
		when(o.getAsMentionable()).thenReturn(wer);
		when(l.event.getOption("user")).thenReturn(o);
	}

	static User nutzer(String id) {
		User u = mock(User.class);
		when(u.getId()).thenReturn(id);
		return u;
	}

	static Role rolle(String id) {
		Role r = mock(Role.class);
		when(r.getId()).thenReturn(id);
		return r;
	}

	// ------------------------------------------------------------------ /link

	@Test
	void linkNurAbVize() throws Exception {
		Lauf l = befehl("link", MITGLIED, "tag", "#RTL1", "userid", ZIEL);
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Vize-Anführer"));
		assertFalse(gibtEs("#RTL1"), "abgelehnt, aber schon verknüpft");
	}

	@Test
	void unbekannterNutzerDarfNichtLinken() throws Exception {
		Lauf l = befehl("link", "9100000000000000059", "tag", "#RTL1", "userid", ZIEL);
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Vize-Anführer"));
		assertFalse(gibtEs("#RTL1"));
	}

	@Test
	void vizeLinktFreienAccountMitNutzer() throws Exception {
		Lauf l = befehl("link", VIZE, "tag", "rtl1");
		mentionOption(l, nutzer(ZIEL));
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich"), l.antworten.toString());
		assertEquals(ZIEL, verknuepftMit("#RTL1"), "Tag wird groß geschrieben und bekommt #");
	}

	@Test
	void adminDarfLinkenAuchOhneClan() throws Exception {
		Lauf l = befehl("link", ADMIN, "tag", "#RTL1", "userid", ZIEL);
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich"), l.antworten.toString());
		assertEquals(ZIEL, verknuepftMit("#RTL1"));
	}

	@Test
	void linkMitRolleStattNutzerSpeichertKeineRollenId() throws Exception {
		Lauf l = befehl("link", VIZE, "tag", "#RTL1");
		mentionOption(l, rolle("9100000000000000777"));
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("keine Rolle"), l.antworten.toString());
		assertFalse(gibtEs("#RTL1"), "Rollen-ID als discord_id gespeichert");
	}

	@Test
	void linkMitFreitextAlsUseridSpeichertNichts() throws Exception {
		for (String kaputt : new String[] { "abc", "<@" + ZIEL + ">", "", "12345" }) {
			Lauf l = befehl("link", VIZE, "tag", "#RTL1", "userid", kaputt);
			new link().onSlashCommandInteraction(l.event);
			assertTrue(warte(l).contains("gültige Nutzer-ID"), kaputt + ": " + l.antworten);
			assertFalse(gibtEs("#RTL1"), "Freitext „" + kaputt + "“ als discord_id gespeichert");
		}
	}

	@Test
	void linkMitLeerzeichenUmDieIdGeht() throws Exception {
		Lauf l = befehl("link", VIZE, "tag", "#RTL1", "userid", " " + ZIEL + " ");
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich"), l.antworten.toString());
		assertEquals(ZIEL, verknuepftMit("#RTL1"));
	}

	@Test
	void linkUeberschreibtKeineBestehendeVerknuepfung() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("link", VIZE, "tag", "#RTL1", "userid", ZIEL);
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("bereits"), l.antworten.toString());
		assertEquals(FREMD, verknuepftMit("#RTL1"));
	}

	@Test
	void linkUnbekannterAccountSchreibtNichts() throws Exception {
		Lauf l = befehl("link", VIZE, "tag", "#RTLGIBTSNICHT", "userid", ZIEL);
		new link().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("existiert nicht"));
		assertFalse(gibtEs("#RTLGIBTSNICHT"));
	}

	// ---------------------------------------------------------------- /relink

	@Test
	void relinkNurAbVize() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("relink", MITGLIED, "tag", "#RTL1", "userid", MITGLIED);
		new relink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Vize-Anführer"));
		assertEquals(FREMD, verknuepftMit("#RTL1"), "Nicht-Vize hat einen fremden Account auf sich umgelinkt");
	}

	@Test
	void vizeRelinkt() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("relink", VIZE, "tag", "#RTL1");
		mentionOption(l, nutzer(ZIEL));
		new relink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich"), l.antworten.toString());
		assertEquals(ZIEL, verknuepftMit("#RTL1"));
	}

	@Test
	void relinkMitRolleOderFreitextAendertNichts() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("relink", VIZE, "tag", "#RTL1");
		mentionOption(l, rolle("9100000000000000777"));
		new relink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("keine Rolle"), l.antworten.toString());
		assertEquals(FREMD, verknuepftMit("#RTL1"));

		Lauf l2 = befehl("relink", VIZE, "tag", "#RTL1", "userid", "jemand");
		new relink().onSlashCommandInteraction(l2.event);
		assertTrue(warte(l2).contains("gültige Nutzer-ID"), l2.antworten.toString());
		assertEquals(FREMD, verknuepftMit("#RTL1"));
	}

	@Test
	void relinkUnverknuepfterAccountVerweistAufLink() throws Exception {
		Lauf l = befehl("relink", VIZE, "tag", "#RTL1", "userid", ZIEL);
		new relink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("nicht verknüpft"));
		assertFalse(gibtEs("#RTL1"));
	}

	// ---------------------------------------------------------------- /unlink

	@Test
	void unlinkNurAbVize() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("unlink", MITGLIED, "tag", "#RTL1");
		new unlink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("Vize-Anführer"));
		assertTrue(gibtEs("#RTL1"));
	}

	@Test
	void unlinkNichtSolangeImClan() throws Exception {
		spieler("#RTL1", FREMD, CLAN2, "member");
		Lauf l = befehl("unlink", VIZE, "tag", "#RTL1");
		new unlink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("noch in einen Clan"));
		assertTrue(gibtEs("#RTL1"));
	}

	@Test
	void vizeUnlinkt() throws Exception {
		spieler("#RTL1", FREMD, null, null);
		Lauf l = befehl("unlink", VIZE, "tag", "#RTL1");
		new unlink().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich gelöscht"));
		assertFalse(gibtEs("#RTL1"));
	}

	// ---------------------------------------------------------------- /verify

	@SuppressWarnings("unchecked")
	Member verifizierer(String id) {
		Member m = mitglied(id);
		AuditableRestAction<Void> nick = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		when(m.modifyNickname(any())).thenReturn(nick);
		return m;
	}

	@Test
	void verifyMitFalschemTokenSchreibtNichts() throws Exception {
		verifizierer(ZIEL);
		API.put("/players/#RTL1/verifytoken", "{\"tag\":\"#RTL1\",\"token\":\"falsch\",\"status\":\"invalid\"}");
		Lauf l = befehl("verify", ZIEL, "tag", "#RTL1", "apitoken", "falsch");
		new verify().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("passt nicht"), l.antworten.toString());
		assertFalse(gibtEs("#RTL1"));
		assertTrue(rollenAenderungen.isEmpty());
	}

	@Test
	void verifyLinktImmerDenAusfuehrendenUndGibtVerifiziertRolle() throws Exception {
		Member m = verifizierer(ZIEL);
		API.put("/players/#RTL1/verifytoken", "{\"tag\":\"#RTL1\",\"token\":\"t\",\"status\":\"ok\"}");
		Lauf l = befehl("verify", ZIEL, "tag", "#RTL1", "apitoken", "t");
		new verify().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("erfolgreich"), l.antworten.toString());
		assertEquals(ZIEL, verknuepftMit("#RTL1"));
		verify(m).modifyNickname("Frei Eins");
		assertTrue(rollenAenderungen.contains("+ " + ZIEL + " " + VERIFIZIERT), rollenAenderungen.toString());
	}

	@Test
	void verifyUebernimmtKeinenFremdVerknuepftenAccount() throws Exception {
		verifizierer(ZIEL);
		spieler("#RTL1", FREMD, null, null);
		API.put("/players/#RTL1/verifytoken", "{\"tag\":\"#RTL1\",\"token\":\"t\",\"status\":\"ok\"}");
		Lauf l = befehl("verify", ZIEL, "tag", "#RTL1", "apitoken", "t");
		new verify().onSlashCommandInteraction(l.event);
		assertTrue(warte(l).contains("bereits"), l.antworten.toString());
		assertEquals(FREMD, verknuepftMit("#RTL1"), "gültiger Token darf eine bestehende Verknüpfung nicht kapern");
	}
}
