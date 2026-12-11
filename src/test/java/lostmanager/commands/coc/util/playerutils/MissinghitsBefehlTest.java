package lostmanager.commands.coc.util.playerutils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

/**
 * /missinghits von außen: verlinkte Accounts eines Nutzers, CoC-API als lokale Attrappe
 * (CW, CWL-Kriegstag, Raid), Wegwerf-DB. Geprüft wird, was als fehlend gemeldet wird.
 */
class MissinghitsBefehlTest extends RollenBasis {

	static final String NUTZER = "9100000000000000701";
	static final DateTimeFormatter API_ZEIT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
			.withZone(ZoneOffset.UTC);

	static String inStunden(int h) {
		return API_ZEIT.format(Instant.now().plusSeconds(h * 3600L + 120));
	}

	static JSONObject mitglied(String tag, int angriffe) {
		JSONArray a = new JSONArray();
		for (int i = 0; i < angriffe; i++) {
			a.put(new JSONObject().put("stars", 3));
		}
		JSONObject m = new JSONObject().put("tag", tag).put("name", tag).put("mapPosition", 1);
		if (angriffe > 0) {
			m.put("attacks", a);
		}
		return m;
	}

	static void cw(String clan, String state, JSONObject... mitglieder) {
		JSONArray m = new JSONArray();
		for (JSONObject x : mitglieder) {
			m.put(x);
		}
		API.put("/clans/" + clan + "/currentwar", new JSONObject().put("state", state).put("attacksPerMember", 2)
				.put("endTime", inStunden(5)).put("clan", new JSONObject().put("tag", clan).put("members", m))
				.put("opponent", new JSONObject().put("tag", "#GEGNER").put("members", new JSONArray())).toString());
	}

	static void spielerApi(String tag, String clan) {
		JSONObject p = new JSONObject().put("tag", tag).put("name", "Name " + tag).put("achievements", new JSONArray());
		if (clan != null) {
			p.put("clan", new JSONObject().put("tag", clan));
		}
		API.put("/players/" + tag, p.toString());
	}

	String missinghits(String wer) throws Exception {
		Lauf l = befehl("missinghits", wer);
		when(l.event.deferReply(true)).thenReturn(mock(ReplyCallbackAction.class));
		new missinghits().onSlashCommandInteraction(l.event);
		long ende = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(20);
		while (System.currentTimeMillis() < ende) {
			for (String a : l.antworten) {
				if (a != null && !a.contains("In Bearbeitung")) {
					return a;
				}
			}
			Thread.sleep(20);
		}
		throw new AssertionError("Der Befehl hat nie geantwortet: " + l.antworten);
	}

	@Test
	void ohneVerlinkteAccounts() throws Exception {
		user(NUTZER, false);
		assertTrue(missinghits(NUTZER).contains("keine verlinkten"));
	}

	@Test
	void fehlenderCwAngriffUndFertigerZweitaccount() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spieler("#RTMH2", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", CLAN1);
		spielerApi("#RTMH2", CLAN1);
		cw(CLAN1, "inWar", mitglied("#RTMH1", 1), mitglied("#RTMH2", 2));
		String a = missinghits(NUTZER);
		assertTrue(a.contains("### Name #RTMH1 (Testclan Eins)"), a);
		assertTrue(a.contains("**Clan War:** 1 Angriff(e) fehlen (5h"), a);
		assertFalse(a.contains("#RTMH2"), "fertiger Account fehlt: " + a);
	}

	@Test
	void vorbereitungstagIstNochNichtFehlend() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", CLAN1);
		cw(CLAN1, "preparation", mitglied("#RTMH1", 0));
		assertTrue(missinghits(NUTZER).contains("keine fehlenden Angriffe"));
	}

	@Test
	void cwlTagOhneAngriff() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", CLAN1);
		API.put("/clans/" + CLAN1 + "/currentwar/leaguegroup", new JSONObject().put("state", "inWar")
				.put("rounds", new JSONArray().put(new JSONObject().put("warTags", new JSONArray().put("#RTK1")))
						.put(new JSONObject().put("warTags", new JSONArray().put("#RTK2"))))
				.toString());
		JSONObject wir = new JSONObject().put("tag", CLAN1).put("members", new JSONArray().put(mitglied("#RTMH1", 0)));
		JSONObject gegner = new JSONObject().put("tag", "#GEGNER").put("members", new JSONArray());
		API.put("/clanwarleagues/wars/#RTK1", new JSONObject().put("state", "warEnded").put("clan", gegner)
				.put("opponent", wir).toString());
		API.put("/clanwarleagues/wars/#RTK2", new JSONObject().put("state", "inWar").put("endTime", inStunden(3))
				.put("clan", gegner).put("opponent", wir).toString());
		String a = missinghits(NUTZER);
		assertTrue(a.contains("**CWL Tag 2:** 1 Angriff fehlt (3h"), a);
	}

	@Test
	void raidMitBonusangriff() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", CLAN1);
		API.put("/clans/" + CLAN1 + "/capitalraidseasons", new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("state", "ongoing").put("endTime", inStunden(30)).put("members",
						new JSONArray().put(new JSONObject().put("tag", "#RTMH1").put("attacks", 5)
								.put("attackLimit", 5).put("bonusAttackLimit", 1)))))
				.toString());
		String a = missinghits(NUTZER);
		assertTrue(a.contains("**Raid:** 1 Angriff(e) fehlen (1d 6h"), a);
	}

	@Test
	void raidNochGarNichtAngegriffen() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", CLAN1);
		API.put("/clans/" + CLAN1 + "/capitalraidseasons", new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("state", "ongoing").put("endTime", inStunden(2)).put("members",
						new JSONArray())))
				.toString());
		String a = missinghits(NUTZER);
		assertTrue(a.contains("**Raid:** Noch nicht angegriffen (2h"), a);
	}

	@Test
	void imNebenclanAngegriffenGiltAlsFertig() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spielerApi("#RTMH1", "#RTSIDE1");
		DBUtil.executeUpdate("INSERT INTO sideclans (clan_tag, name, belongs_to) VALUES ('#RTSIDE1', 'Neben', ?)", CLAN1);
		// Raid im Hauptclan läuft, der Spieler hat aber im Nebenclan alles gemacht
		API.put("/clans/" + CLAN1 + "/capitalraidseasons", new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("state", "ongoing").put("endTime", inStunden(2)).put("members",
						new JSONArray())))
				.toString());
		API.put("/clans/#RTSIDE1/capitalraidseasons", new JSONObject().put("items", new JSONArray()
				.put(new JSONObject().put("state", "ongoing").put("endTime", inStunden(2)).put("members",
						new JSONArray().put(new JSONObject().put("tag", "#RTMH1").put("attacks", 6)
								.put("attackLimit", 6).put("bonusAttackLimit", 0)))))
				.toString());
		String a = missinghits(NUTZER);
		assertTrue(a.contains("keine fehlenden Angriffe"), a);
	}

	@Test
	void profilNichtAbrufbarKipptNichtDenGanzenBericht() throws Exception {
		user(NUTZER, false);
		spieler("#RTMH1", NUTZER, CLAN1, "member");
		spieler("#RTMH2", NUTZER, CLAN1, "member");
		// #RTMH2 hat kein Profil (404: gesperrt, gelöscht, Tag falsch). Vorher warf
		// getClanAPI eine NPE und der ganze Befehl meldete nur „Ein Fehler ist aufgetreten“.
		spielerApi("#RTMH1", CLAN1);
		cw(CLAN1, "inWar", mitglied("#RTMH1", 0), mitglied("#RTMH2", 1));
		String a = missinghits(NUTZER);
		assertFalse(a.contains("Fehler ist aufgetreten"), a);
		assertTrue(a.contains("### Name #RTMH1 (Testclan Eins)") && a.contains("2 Angriff(e) fehlen"), a);
		assertTrue(a.contains("### Name #RTMH2 (Testclan Eins)") && a.contains("1 Angriff(e) fehlen"),
				"über den Clan aus der Datenbank trotzdem gefunden: " + a);
	}
}
