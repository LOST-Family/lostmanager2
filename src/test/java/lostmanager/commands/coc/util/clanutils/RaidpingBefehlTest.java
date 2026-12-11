package lostmanager.commands.coc.util.clanutils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.MessageEditAction;

/**
 * /raidping von außen: wer steht wo, wer wird gepingt, wer darf. CoC-API als lokale
 * Attrappe, Wegwerf-DB, Discord als Attrappe (gesendete und nachträglich bearbeitete
 * Texte werden getrennt aufgeschrieben – nur gesendete pingen).
 */
class RaidpingBefehlTest extends RollenBasis {

	static final String VIZE = "9100000000000000601";
	static final String MITGLIED = "9100000000000000602";
	static final String NUTZER = "9100000000000000603";

	final List<String> gesendet = new CopyOnWriteArrayList<>();
	final List<String> bearbeitet = new CopyOnWriteArrayList<>();

	void grundlage() {
		user(VIZE, false);
		user(MITGLIED, false);
		user(NUTZER, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTMIT", MITGLIED, CLAN1, "member");
	}

	static JSONObject raidler(String tag, String name, int angriffe, int bonus) {
		return new JSONObject().put("tag", tag).put("name", name).put("attacks", angriffe).put("attackLimit", 5)
				.put("bonusAttackLimit", bonus);
	}

	static void raid(String clan, String state, JSONObject... mitglieder) {
		JSONArray m = new JSONArray();
		for (JSONObject x : mitglieder) {
			m.put(x);
		}
		API.put("/clans/" + clan + "/capitalraidseasons", new JSONObject().put("items",
				new JSONArray().put(new JSONObject().put("state", state).put("endTime", "20261214T070000.000Z")
						.put("members", m)))
				.toString());
	}

	@SuppressWarnings("unchecked")
	String raidping(String wer, String... optionen) throws Exception {
		Lauf l = befehl("raidping", wer, optionen);
		MessageChannelUnion k = mock(MessageChannelUnion.class, Answers.RETURNS_MOCKS);
		when(k.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			String text = i.getArgument(0).toString();
			gesendet.add(text);
			MessageCreateAction aktion = mock(MessageCreateAction.class, Answers.RETURNS_SELF);
			org.mockito.Mockito.doAnswer(q -> {
				Message msg = mock(Message.class);
				when(msg.editMessage(any(CharSequence.class))).thenAnswer(e -> {
					bearbeitet.add(e.getArgument(0).toString());
					return mock(MessageEditAction.class, Answers.RETURNS_SELF);
				});
				((Consumer<Message>) q.getArgument(0)).accept(msg);
				return null;
			}).when(aktion).queue(any());
			return aktion;
		});
		when(l.event.getChannel()).thenReturn(k);
		new raidping().onSlashCommandInteraction(l.event);
		long ende = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(15);
		while (System.currentTimeMillis() < ende) {
			if (!gesendet.isEmpty()) {
				Thread.sleep(100);
				return String.join("\n", gesendet);
			}
			if (l.erste.getCount() == 0) {
				return l.antworten.get(l.antworten.size() - 1);
			}
			Thread.sleep(20);
		}
		throw new AssertionError("Der Befehl hat nie geantwortet (Antwort bliebe bei „denkt nach…“)");
	}

	@Test
	void nurVizeDesClans() throws Exception {
		grundlage();
		assertTrue(raidping(MITGLIED, "clan", CLAN1).contains("mindestens Vize-Anführer dieses Clans"));
		// Vize in CLAN2 zählt für CLAN1 nicht
		user("9100000000000000604", false);
		spieler("#RTVIZE2", "9100000000000000604", CLAN2, "coLeader");
		assertTrue(raidping("9100000000000000604", "clan", CLAN1).contains("mindestens Vize-Anführer"));
		assertTrue(raidping("9100000000000000604", "clan", CLAN2) != null);
	}

	@Test
	void adminDarfJedenClan() throws Exception {
		user("9100000000000000605", true);
		raid(CLAN1, "ongoing");
		String a = raidping("9100000000000000605", "clan", CLAN1);
		assertFalse(a.contains("mindestens Vize-Anführer"), a);
		assertTrue(a.contains("## Fehlende Raid Angriffe:"), a);
	}

	@Test
	void fehlenderParameter() throws Exception {
		grundlage();
		assertTrue(raidping(VIZE).contains("erforderlich"));
	}

	@Test
	void laufenderRaidOrdnetZuUndPingt() throws Exception {
		grundlage();
		spieler("#RTFERTIG", NUTZER, CLAN1, "member");
		spieler("#RTHALB", NUTZER, CLAN1, "member");
		spieler("#RTBONUS", NUTZER, CLAN1, "member");
		spieler("#RTNIE", NUTZER, CLAN1, "member");
		spieler("#RTHID", NUTZER, CLAN1, "hiddencoleader");
		spieler("#RTWEG", NUTZER, CLAN1, "member");
		spieler("#RTWEGPING", NUTZER, CLAN1, "member");
		spieler("#RTWOANDERS", NUTZER, CLAN1, "member");
		DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, created_by_discord_id) "
				+ "VALUES ('#RTWEG', NOW() - interval '1 day', ?)", VIZE);
		DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, created_by_discord_id, receive_pings) "
				+ "VALUES ('#RTWEGPING', NOW() - interval '1 day', ?, true)", VIZE);
		raid(CLAN1, "ongoing", raidler("#RTFERTIG", "Fertig", 5, 0), raidler("#RTHALB", "Halb", 3, 0),
				raidler("#RTBONUS", "Bonus", 5, 1), raidler("#RTVIZE", "Vize", 6, 1), raidler("#RTMIT", "Mit", 5, 0),
				raidler("#RTFREMD", "Fremd", 0, 0));
		raid(CLAN2, "ongoing", raidler("#RTWOANDERS", "Woanders", 4, 0));
		String a = raidping(VIZE, "clan", CLAN1);
		assertFalse(a.contains("Kein Ping"), a);
		String offen = a.substring(a.indexOf("### Noch offene Angriffe:"));
		assertTrue(offen.contains("Halb (<@" + NUTZER + ">): 3/5"), a);
		assertTrue(offen.contains("Bonus (<@" + NUTZER + ">): 5/6"), "Bonusangriff zählt mit: " + a);
		assertTrue(offen.indexOf("Halb") < offen.indexOf("Bonus"), "weniger Angriffe zuerst: " + a);
		assertFalse(a.contains("Fertig"), "wer fertig ist, steht nicht drin: " + a);
		assertFalse(a.contains("Fremd"), "Raidler ohne Mitgliedschaft fehlen: " + a);
		assertFalse(a.contains("Vize ("), a);
		String garNicht = a.substring(a.indexOf("### Noch gar nicht angegriffen:"), a.indexOf("### Noch offene Angriffe:"));
		assertTrue(garNicht.contains("(<@" + NUTZER + ">)"), a);
		assertTrue(garNicht.contains("#RTNIE") || garNicht.contains("Name #RTNIE"), a);
		assertTrue(garNicht.contains("Name #RTWEGPING"), "Abmeldung mit Pings wird weiter gepingt: " + a);
		assertFalse(a.contains("#RTHID"), "versteckter Vize fehlt: " + a);
		String anders = a.substring(a.indexOf("### In einem anderen Lost-Clan angegriffen:"),
				a.indexOf("### Noch gar nicht angegriffen:"));
		assertTrue(anders.contains("Woanders in Testclan Zwei: 4/5"), a);
		String ab = a.substring(a.indexOf("### Abgemeldet (keine Pings):"));
		assertTrue(ab.contains("Name #RTWEG\n") || ab.endsWith("Name #RTWEG\n") || ab.contains("Name #RTWEG"), a);
		assertFalse(ab.contains("<@"), "Abgemeldete werden nicht gepingt: " + a);
		assertTrue(bearbeitet.isEmpty(), "laufender Raid: direkt gesendet");
	}

	@Test
	void ohneLaufendenRaidKeinPing() throws Exception {
		grundlage();
		spieler("#RTHALB", NUTZER, CLAN1, "member");
		raid(CLAN1, "ended", raidler("#RTHALB", "Halb", 3, 0));
		String a = raidping(VIZE, "clan", CLAN1);
		Thread.sleep(200);
		// Gesendet wird nur ein Punkt, der Text kommt per Bearbeitung (pingt nicht)
		for (String g : gesendet) {
			assertEquals(".", g);
		}
		String text = String.join("\n", bearbeitet);
		assertTrue(text.contains("Kein Ping, da Raid aktuell nicht aktiv ist."), text);
		assertTrue(text.contains("### Teil der Angriffe gemacht:\nHalb (<@" + NUTZER + ">): 3/5"), text);
		assertNotNull(a);
	}

	@Test
	void vieleFehlendeWerdenAufNachrichtenUnter2000Verteilt() throws Exception {
		grundlage();
		for (int i = 0; i < 60; i++) {
			spieler("#RTVIEL" + i, NUTZER, CLAN1, "member");
		}
		raid(CLAN1, "ongoing");
		raidping(VIZE, "clan", CLAN1);
		Thread.sleep(300);
		assertTrue(gesendet.size() >= 2, "mehr als eine Nachricht: " + gesendet.size());
		int zeilen = 0;
		for (String g : gesendet) {
			assertTrue(g.length() <= 2000, "Länge " + g.length());
			for (String z : g.split("\n")) {
				if (z.contains("#RTVIEL")) {
					zeilen++;
				}
			}
		}
		assertEquals(60, zeilen, "niemand geht verloren");
	}
}
