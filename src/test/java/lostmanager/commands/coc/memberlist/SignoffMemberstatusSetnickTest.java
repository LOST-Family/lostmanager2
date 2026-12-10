package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.commands.coc.util.playerutils.setnick;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;

/** /signoff, /memberstatus (jetziger Stand) und /setnick gegen Wegwerf-DB, API- und Discord-Attrappen. */
class SignoffMemberstatusSetnickTest extends RollenBasis {

	static final String VIZE = "9100000000000000011";
	static final String ZIEL = "9100000000000000021";

	void grundlage() {
		user(VIZE, false);
		user(ZIEL, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTM1", ZIEL, CLAN1, "member");
	}

	private String signoff(String wer, String... opt) throws Exception {
		Lauf l = befehl("signoff", wer, opt);
		new signoff().onSlashCommandInteraction(l.event);
		return l.antwort();
	}

	// ----------------------------------------------------------------- signoff

	@Test
	void signoffErstellenInfoVerlaengernBeenden() throws Exception {
		grundlage();
		String a = signoff(VIZE, "player", "#RTM1", "action", "create", "days", "3", "reason", "Urlaub");
		assertTrue(a.contains("erfolgreich erstellt"), a);
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM member_signoffs WHERE player_tag = '#RTM1'", Long.class));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "create").contains("bereits abgemeldet"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "info").contains("Urlaub"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "extend", "days", "2").contains("verlängert"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "end").contains("beendet"));
		assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM member_signoffs WHERE player_tag = '#RTM1'", Long.class));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "end").contains("nicht abgemeldet"));
	}

	@Test
	void signoffUngueltigeEingabenWerdenBeantwortet() throws Exception {
		grundlage();
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "create", "days", "0").contains("größer als 0"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "create", "startdate", "morgen").contains("Ungültiges Startdatum"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "tanzen").contains("Unbekannte Aktion"));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "extend", "days", "1").contains("nicht abgemeldet"));
		assertTrue(signoff(VIZE, "player", "#RTM1").contains("erforderlich"));
		assertTrue(signoff(VIZE, "player", "#RTNIEMAND", "action", "info").contains("in keinem Clan"));
	}

	@Test
	void signoffNurVizeDesEigenenClans() throws Exception {
		grundlage();
		assertTrue(signoff(ZIEL, "player", "#RTM1", "action", "create").contains("mindestens Vize-Anführer"));
		user("9100000000000000031", false);
		spieler("#RTV9", "9100000000000000031", CLAN2, "coLeader");
		assertTrue(signoff("9100000000000000031", "player", "#RTM1", "action", "create").contains("mindestens Vize-Anführer"));
		assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM member_signoffs WHERE player_tag = '#RTM1'", Long.class));
	}

	@Test
	void signoffGeplantErstDannAktiv() throws Exception {
		grundlage();
		String morgen = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Berlin")).plusDays(5)
				.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"));
		signoff(VIZE, "player", "#RTM1", "action", "create", "startdate", morgen);
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "create").contains("schon eine Abmeldung ab " + morgen));
		assertTrue(signoff(VIZE, "player", "#RTM1", "action", "info").contains("geplant"));
	}

	// ------------------------------------------------------------ memberstatus

	private String memberstatus(String... opt) throws Exception {
		Lauf l = befehl("memberstatus", VIZE, opt);
		new memberstatus().onSlashCommandInteraction(l.event);
		return l.antwort();
	}

	@Test
	void memberstatusVergleichtDatenbankMitIngame() throws Exception {
		grundlage();
		spieler("#RTWEG", "9100000000000000022", CLAN1, "member"); // ingame nicht mehr im Clan
		spieler("#RTHID", "9100000000000000023", CLAN1, "hiddencoleader"); // versteckt: nie „ingame weg“
		spieler("#RTROL", "9100000000000000024", CLAN1, "member"); // ingame Ältester
		API.put("/clans/" + CLAN1, "{\"name\":\"Testclan Eins\",\"memberList\":["
				+ "{\"tag\":\"#RTM1\",\"name\":\"M1\"},{\"tag\":\"#RTROL\",\"name\":\"Rol\"},"
				+ "{\"tag\":\"#RTVIZE\",\"name\":\"Vize\"},{\"tag\":\"#RTFREMD\",\"name\":\"Fremd\"}]}");
		API.put("/players/#RTM1", "{\"role\":\"member\",\"name\":\"M1\"}");
		API.put("/players/#RTROL", "{\"role\":\"admin\",\"name\":\"Rol\"}");
		API.put("/players/#RTVIZE", "{\"role\":\"coLeader\",\"name\":\"Vize\"}");
		String a = memberstatus("clan", CLAN1);
		String ohneIngame = a.substring(a.indexOf("**Mitglied, ingame nicht im Clan:**"), a.indexOf("**Kein Mitglied"));
		assertTrue(ohneIngame.contains("#RTWEG"), a);
		assertFalse(ohneIngame.contains("#RTHID"), "versteckter Vize fehlt ingame mit Absicht");
		String keinMitglied = a.substring(a.indexOf("**Kein Mitglied"), a.indexOf("**Im Clan, falsche Rolle"));
		assertTrue(keinMitglied.contains("#RTFREMD"), a);
		String rolle = a.substring(a.indexOf("**Im Clan, falsche Rolle"));
		assertTrue(rolle.contains("#RTROL") && rolle.contains("Ingame: Elder") && rolle.contains("Datenbank: Member"), a);
		assertFalse(rolle.contains("#RTVIZE"), "Rolle stimmt");
		assertFalse(rolle.contains("#RTM1"), "Rolle stimmt");
		// ohne Rollenprüfung fehlt der Abschnitt
		assertFalse(memberstatus("clan", CLAN1, "disable_rolecheck", "true").contains("falsche Rolle"));
	}

	@Test
	void memberstatusBeiApiAusfallMeldetFehlerStattZuHaengen() throws Exception {
		grundlage();
		String a = memberstatus("clan", CLAN1);
		assertTrue(a.contains("antwortet gerade nicht"), a);
	}

	// ----------------------------------------------------------------- setnick

	private String setnick(String wer, String... opt) throws Exception {
		Lauf l = befehl("setnick", wer, opt);
		new setnick().onSlashCommandInteraction(l.event);
		return l.antwort();
	}

	@SuppressWarnings("unchecked")
	@Test
	void setnickSetztNurDenEigenenAccountAlsNickname() throws Exception {
		grundlage();
		API.put("/players/#RTM1", "{\"role\":\"member\",\"name\":\"Kurz\"}");
		Member m = mitglied(ZIEL);
		AuditableRestAction<Void> aktion = org.mockito.Mockito.mock(AuditableRestAction.class);
		org.mockito.Mockito.when(m.modifyNickname(org.mockito.ArgumentMatchers.anyString())).thenReturn(aktion);
		Lauf l = befehl("setnick", ZIEL, "my_player", "#RTM1", "alias", "Alias");
		org.mockito.Mockito.when(guild.getMember(l.event.getUser())).thenReturn(m);
		new setnick().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Kurz | Alias"), l.antwort());
		org.mockito.Mockito.verify(m).modifyNickname("Kurz | Alias");

		// fremdes Konto: nichts wird gesetzt
		String fremd = setnick(VIZE, "my_player", "#RTM1");
		assertTrue(fremd.contains("mit dir verlinkt"), fremd);
		assertTrue(setnick(ZIEL, "my_player", "#RTNIEMAND").contains("deiner Accounts"));
		assertTrue(setnick(ZIEL).contains("verpflichtend"));
	}

	@Test
	void setnickAblehnungDurchDiscordWirdGemeldet() throws Exception {
		grundlage();
		API.put("/players/#RTM1", "{\"role\":\"member\",\"name\":\"Kurz\"}");
		Lauf l = befehl("setnick", ZIEL, "my_player", "#RTM1"); // guild.getMember liefert null (Nutzer weg)
		new setnick().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("Fehler aufgetreten"));
	}
}
