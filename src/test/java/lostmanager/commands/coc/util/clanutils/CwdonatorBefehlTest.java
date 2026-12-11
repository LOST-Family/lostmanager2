package lostmanager.commands.coc.util.clanutils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;

/**
 * /cwdonator von außen: Slash-Befehl als Attrappe, CoC-API als lokale Attrappe, Wegwerf-DB.
 * Geprüft wird, wer gelost wird (Bereiche, Abmeldungen, versteckte Vize, Ausschluss der
 * Anführer), wann gepingt wird (Vize+ im angegebenen Clan) und dass der Befehl in jedem
 * Fall antwortet.
 */
class CwdonatorBefehlTest extends RollenBasis {

	static final String VIZE = "9100000000000000501";
	static final String MITGLIED = "9100000000000000502";
	static final String SPIELER_NUTZER = "9100000000000000503";

	/** In den Kanal gesendete Texte (sendMessage), die eigentliche Auslosung. */
	final List<String> kanal = new CopyOnWriteArrayList<>();

	@AfterEach
	void listenWeg() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && lostmanager.datawrapper.F2PCwlNachtragTest.verbinden()) {
			DBUtil.executeUpdate("DELETE FROM cwdonator_lists WHERE clan_tag LIKE '#RT%'");
		}
	}

	/** Grundlage: ein Vize in CLAN1, ein einfaches Mitglied, ein Nutzer für die Kriegsspieler. */
	void grundlage() {
		user(VIZE, false);
		user(MITGLIED, false);
		user(SPIELER_NUTZER, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTMIT", MITGLIED, CLAN1, "member");
	}

	/** CW mit {@code n} Teilnehmern #RTW1..n auf den Plätzen 1..n, alle mit warPreference „in“. */
	void krieg(int n) {
		JSONArray m = new JSONArray();
		for (int i = 1; i <= n; i++) {
			m.put(new JSONObject().put("tag", "#RTW" + i).put("name", "W" + i).put("mapPosition", i)
					.put("townhallLevel", 17));
			API.put("/players/#RTW" + i, new JSONObject().put("tag", "#RTW" + i).put("warPreference", "in").toString());
		}
		API.put("/clans/" + CLAN1 + "/currentwar", new JSONObject().put("state", "preparation")
				.put("clan", new JSONObject().put("tag", CLAN1).put("members", m)).toString());
	}

	/** Startet den Befehl und wartet auf die Antwort: Fehler-Embed oder Kanalnachricht. */
	String cwdonator(String wer, String... optionen) throws Exception {
		Lauf l = befehl("cwdonator", wer, optionen);
		MessageChannelUnion k = mock(MessageChannelUnion.class, Answers.RETURNS_MOCKS);
		when(k.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			kanal.add(i.getArgument(0).toString());
			return mock(MessageCreateAction.class, Answers.RETURNS_SELF);
		});
		when(l.event.getChannel()).thenReturn(k);
		new cwdonator().onSlashCommandInteraction(l.event);
		long ende = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(15);
		while (System.currentTimeMillis() < ende) {
			if (!kanal.isEmpty()) {
				return kanal.get(0);
			}
			if (l.erste.getCount() == 0) {
				return l.antworten.get(l.antworten.size() - 1);
			}
			Thread.sleep(20);
		}
		throw new AssertionError("Der Befehl hat nie geantwortet (Antwort bliebe bei „denkt nach…“)");
	}

	/** Gelosten Spender je Bereich, z. B. "1-5" -> "W7". */
	static java.util.Map<String, String> spender(String text) {
		java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
		for (String z : text.split("\n")) {
			java.util.regex.Matcher t = java.util.regex.Pattern.compile("^(\\d+-\\d+): (W\\d+)\\(").matcher(z);
			if (t.find()) {
				m.put(t.group(1), t.group(2));
			}
		}
		return m;
	}

	static int platz(String name) {
		return Integer.parseInt(name.substring(1));
	}

	@Test
	void zehnerKriegJederBereichEinSpenderVonAusserhalb() throws Exception {
		grundlage();
		krieg(10);
		for (int runde = 0; runde < 5; runde++) {
			kanal.clear();
			String a = cwdonator(VIZE, "clan", CLAN1);
			java.util.Map<String, String> s = spender(a);
			assertEquals(List.of("1-5", "6-10"), new ArrayList<>(s.keySet()), a);
			assertTrue(platz(s.get("1-5")) >= 6, "spendet nicht für den eigenen Bereich: " + a);
			assertTrue(platz(s.get("6-10")) <= 5, "spendet nicht für den eigenen Bereich: " + a);
			assertTrue(a.contains("(Nr. " + platz(s.get("1-5")) + ")"), a);
		}
	}

	@Test
	void vizeImClanPingtMitgliedNicht() throws Exception {
		grundlage();
		krieg(5);
		// alle Kriegsspieler sind mit demselben Nutzer verlinkt
		for (int i = 1; i <= 5; i++) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
		}
		String vize = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(vize.contains("(<@" + SPIELER_NUTZER + ">)"), vize);
		kanal.clear();
		String mitglied = cwdonator(MITGLIED, "clan", CLAN1);
		assertFalse(mitglied.contains("<@" + SPIELER_NUTZER + ">"), "kein Ping für Nicht-Vize: " + mitglied);
		assertTrue(mitglied.contains("(UserID: " + SPIELER_NUTZER + ")"), mitglied);
	}

	@Test
	void vizeEinesAnderenClansPingtNicht() throws Exception {
		grundlage();
		user("9100000000000000504", false);
		spieler("#RTVIZE2", "9100000000000000504", CLAN2, "coLeader");
		krieg(5);
		for (int i = 1; i <= 5; i++) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
		}
		String a = cwdonator("9100000000000000504", "clan", CLAN1);
		assertFalse(a.contains("<@" + SPIELER_NUTZER + ">"), a);
	}

	@Test
	void unverlinkteSpielerStehenOhneIdDa() throws Exception {
		grundlage();
		krieg(5);
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("(nicht verlinkt)"), a);
		assertFalse(a.contains("<@null>"), a);
	}

	@Test
	void abgemeldeteUndVersteckteVizeWerdenNichtGelost() throws Exception {
		grundlage();
		krieg(10);
		// Plätze 1–4 und 6–9 abgemeldet bzw. versteckt: für 1–5 bleibt nur 10, für 6–10 nur 5
		for (int i : new int[] { 1, 2, 3, 6, 7, 8 }) {
			DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, created_by_discord_id) "
					+ "VALUES (?, NOW() - interval '1 day', ?)", "#RTW" + i, VIZE);
		}
		for (int i : new int[] { 4, 9 }) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role) VALUES (?, ?, 'hiddencoleader')",
					"#RTW" + i, CLAN1);
		}
		if (DBUtil.getValueFromSQL("SELECT count(*) FROM users WHERE discord_id = ?", Long.class, SPIELER_NUTZER) == 0) {
			fail("Nutzer fehlt");
		}
		String a = cwdonator(VIZE, "clan", CLAN1);
		java.util.Map<String, String> s = spender(a);
		assertEquals("W10", s.get("1-5"), a);
		assertEquals("W5", s.get("6-10"), a);
	}

	@Test
	void vordatierteAbmeldungZaehltNochNicht() throws Exception {
		grundlage();
		krieg(5);
		// 5er-Krieg: 1–3 und 4–5. Plätze 4 und 5 in einer Woche abgemeldet – heute noch dabei.
		for (int i : new int[] { 4, 5 }) {
			DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, created_by_discord_id) "
					+ "VALUES (?, NOW() + interval '7 days', ?)", "#RTW" + i, VIZE);
		}
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertNotNull(spender(a).get("1-3"), a);
	}

	@Test
	void ausgetragenerKriegsspielerSpendetNicht() throws Exception {
		grundlage();
		krieg(5);
		// Plätze 4 und 5 haben sich aus Kriegen ausgetragen: für 1–3 bleibt niemand
		for (int i : new int[] { 4, 5 }) {
			API.put("/players/#RTW" + i, new JSONObject().put("warPreference", "out").toString());
		}
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("1-3: kein geeigneter Spender verfügbar"), a);
		assertNotNull(spender(a).get("4-5"), a);
	}

	@Test
	void ohneAnfuehrerSchliesstVizeAus() throws Exception {
		grundlage();
		krieg(5);
		// Plätze 4 und 5 sind Vize: mit exclude_leaders bleibt für 1–3 niemand
		for (int i : new int[] { 4, 5 }) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role) VALUES (?, ?, 'coLeader')",
					"#RTW" + i, CLAN1);
		}
		String mit = cwdonator(VIZE, "clan", CLAN1);
		assertNotNull(spender(mit).get("1-3"), mit);
		kanal.clear();
		String ohne = cwdonator(VIZE, "clan", CLAN1, "exclude_leaders", "true");
		assertTrue(ohne.contains("1-3: kein geeigneter Spender verfügbar"), ohne);
	}

	@Test
	void spielerDatenNichtAbrufbarBefehlAntwortetTrotzdem() throws Exception {
		grundlage();
		krieg(5);
		// /players/… von Platz 4 liefert 404 (Namensänderung/Tagwechsel, API-Schluckauf):
		// vorher warf getWarPreference eine NPE, der Thread starb, die Antwort hing.
		// Plätze 4 und 5 nicht abrufbar: für 1–3 ist niemand prüfbar, 4–5 bekommt trotzdem einen.
		API.remove("/players/#RTW4");
		API.remove("/players/#RTW5");
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("1-3: kein geeigneter Spender verfügbar"), a);
		assertNotNull(spender(a).get("4-5"), a);
	}

	@Test
	void spenderEventUeberstehtNichtAbrufbareSpielerdaten() throws Exception {
		grundlage();
		krieg(5);
		// Dasselbe im automatischen Spender-Event (ListeningEvent.isEligibleDonatorForEvent):
		// vorher warf getWarPreference die NPE dort ebenso und brach die ganze Auslosung ab.
		API.remove("/players/#RTW4");
		java.util.ArrayList<lostmanager.datawrapper.Player> spieler = new lostmanager.datawrapper.Clan(CLAN1)
				.getWarMemberList();
		java.lang.reflect.Method m = lostmanager.datawrapper.ListeningEvent.class.getDeclaredMethod(
				"isEligibleDonatorForEvent", lostmanager.datawrapper.Player.class, lostmanager.util.Tuple.class,
				boolean.class, Integer.class);
		m.setAccessible(true);
		lostmanager.datawrapper.ListeningEvent ev = new lostmanager.datawrapper.ListeningEvent(0);
		lostmanager.util.Tuple<Integer, Integer> bereich = new lostmanager.util.Tuple<>(1, 3);
		for (lostmanager.datawrapper.Player p : spieler) {
			boolean erwartet = p.getTag().equals("#RTW5");
			assertEquals(erwartet, m.invoke(ev, p, bereich, false, null), p.getTag());
		}
	}

	@Test
	void kriegsgroesseOhneZuordnung() throws Exception {
		grundlage();
		krieg(12);
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("Für die Kriegsgröße 12 ist keine Spendereinteilung hinterlegt."), a);
	}

	@Test
	void keinKriegUndKeineLiga() throws Exception {
		grundlage();
		API.put("/clans/" + CLAN1 + "/currentwar", "{\"state\":\"notInWar\"}");
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("gerade nicht in einem Clankrieg"), a);
	}

	@Test
	void kriegsdatenNichtAbrufbar() throws Exception {
		grundlage();
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("nicht abrufbar"), a);
	}

	@Test
	void niemandVerfuegbar() throws Exception {
		grundlage();
		krieg(5);
		for (int i = 1; i <= 5; i++) {
			DBUtil.executeUpdate("INSERT INTO member_signoffs (player_tag, start_date, created_by_discord_id) "
					+ "VALUES (?, NOW() - interval '1 day', ?)", "#RTW" + i, VIZE);
		}
		String a = cwdonator(VIZE, "clan", CLAN1);
		assertTrue(a.contains("keine Mitglieder verfügbar"), a);
	}

	@Test
	void mindestRathausAusserhalbDesBereichs() throws Exception {
		grundlage();
		assertTrue(cwdonator(VIZE, "clan", CLAN1, "min_th", "0").contains("zwischen 1 und 18"));
		assertTrue(cwdonator(VIZE, "clan", CLAN1, "min_th", "19").contains("zwischen 1 und 18"));
	}

	@Test
	void listenNurFuerRegistrierteClans() throws Exception {
		grundlage();
		String a = cwdonator(VIZE, "clan", "#RTFREMD", "use_lists", "true");
		assertTrue(a.contains("nur auf registrierte Clans"), a);
	}

	@Test
	void fehlenderClanParameter() throws Exception {
		grundlage();
		assertTrue(cwdonator(VIZE).contains("erforderlich"));
	}

	@Test
	void listenRotierenUeberAlleBisZurNeuenRunde() throws Exception {
		grundlage();
		krieg(5);
		// Die Listen gleichen mit clan_members ab: die fünf Kriegsspieler eintragen
		for (int i = 1; i <= 5; i++) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role) VALUES (?, ?, 'member')",
					"#RTW" + i, CLAN1);
		}
		String a = cwdonator(VIZE, "clan", CLAN1, "use_lists", "true");
		java.util.Map<String, String> s = spender(a);
		assertEquals(2, s.size(), a);
		List<String> b = liste("list_b");
		assertEquals(2, b.size(), "die beiden Gelosten stehen in B: " + b);
		assertTrue(b.contains("#RT" + s.get("1-3")) && b.contains("#RT" + s.get("4-5")), b + " / " + a);
		List<String> listeA = liste("list_a");
		assertFalse(listeA.contains("#RT" + s.get("1-3")), listeA.toString());
		// Austretende fallen beim nächsten Abgleich aus beiden Listen
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag = '#RTMIT'");
		kanal.clear();
		cwdonator(VIZE, "clan", CLAN1, "use_lists", "true");
		assertFalse(liste("list_a").contains("#RTMIT"));
		assertFalse(liste("list_b").contains("#RTMIT"));
	}

	List<String> liste(String spalte) {
		String roh = DBUtil.getValueFromSQL("SELECT array_to_string(" + spalte + ", ',') FROM cwdonator_lists WHERE clan_tag = ?",
				String.class, CLAN1);
		List<String> l = new ArrayList<>();
		if (roh != null && !roh.isEmpty()) {
			for (String t : roh.split(",")) {
				l.add(t);
			}
		}
		return l;
	}

	@Test
	void fuenfzigerKriegPasstInEineNachricht() throws Exception {
		grundlage();
		krieg(50);
		for (int i = 1; i <= 50; i++) {
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", "#RTW" + i,
					SPIELER_NUTZER, "W" + i);
		}
		String a = cwdonator(VIZE, "clan", CLAN1, "min_th", "18");
		assertEquals(5, spender(a).size(), a);
		assertTrue(a.contains("aufgefüllt"), a);
		assertTrue(a.length() <= 2000, "Discord-Grenze 2000 Zeichen: " + a.length());
	}

	@Test
	void inDerCwlLostDerBefehlFuerDenVorbereitungstag() throws Exception {
		grundlage();
		API.put("/clans/" + CLAN1 + "/currentwar", "{\"state\":\"notInWar\"}");
		// 15er-CWL, Kartenplätze mit Lücken (1–18): neu durchnummeriert 1..15
		JSONArray m = new JSONArray();
		int[] plaetze = { 1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12, 13, 15, 17, 18 };
		for (int i = 0; i < plaetze.length; i++) {
			String tag = "#RTC" + plaetze[i];
			m.put(new JSONObject().put("tag", tag).put("name", "W" + (i + 1)).put("mapPosition", plaetze[i])
					.put("townhallLevel", 16));
			API.put("/players/" + tag, new JSONObject().put("warPreference", "in").toString());
		}
		API.put("/clans/" + CLAN1 + "/currentwar/leaguegroup", new JSONObject().put("state", "inWar")
				.put("rounds", new JSONArray().put(new JSONObject().put("warTags", new JSONArray().put("#RTCWL1"))))
				.toString());
		API.put("/clanwarleagues/wars/#RTCWL1", new JSONObject().put("state", "preparation")
				.put("clan", new JSONObject().put("tag", "#GEGNER").put("members", new JSONArray()))
				.put("opponent", new JSONObject().put("tag", CLAN1).put("members", m)).toString());
		String a = cwdonator(VIZE, "clan", CLAN1);
		java.util.Map<String, String> s = spender(a);
		assertEquals(List.of("1-7", "8-15"), new ArrayList<>(s.keySet()), a);
		// Name W<n> = n-ter auf der Karte; „Nr.“ ist der neu durchnummerierte Platz
		assertTrue(platz(s.get("1-7")) >= 8, a);
		assertTrue(platz(s.get("8-15")) <= 7, a);
		assertTrue(a.contains(s.get("1-7") + "(nicht verlinkt) (Nr. " + platz(s.get("1-7")) + ")"), a);
	}
}
