package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lostmanager.Bot;
import lostmanager.apiutil.ApiUtil;
import lostmanager.datawrapper.ListeningEvent.ACTIONTYPE;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.MessageEditAction;

/**
 * Kriegs- und CWL-Nachprüfung durchgespielt: wer bekommt nach Kriegsende wirklich einen
 * Kickpunkt? CoC-API als lokale Attrappe (Port 0), Discord als Mockito-Attrappe, Datenbank
 * ist die WEGWERF-Datenbank (nie die echte). Aufgerufen werden die privaten Nachprüfungen
 * des Events über Reflexion, so wie der Planer sie nach fünf Minuten aufruft.
 */
class KriegsFlussTest {

	static final String CLAN = "#KTCLAN1";
	static final String ANDERER_CLAN = "#KTCLAN2";
	static final String SIDE_CLAN = "#KTSIDE1";
	static final String KANAL = "7700000000000000001";
	static final String ENDE = "20261113T080000.000Z";
	static final Timestamp ENDE_TS = Timestamp.from(Instant.parse("2026-11-13T08:00:00Z"));

	static HttpServer api;
	static final ConcurrentHashMap<String, String> API = new ConcurrentHashMap<>();
	static final List<String> gesendet = new CopyOnWriteArrayList<>();
	static final List<String> bearbeitet = new CopyOnWriteArrayList<>();

	@BeforeAll
	static void start() throws Exception {
		api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		api.createContext("/", ex -> {
			String antwort = API.get(ex.getRequestURI().getPath());
			if (antwort == null) {
				ex.sendResponseHeaders(404, -1);
			} else {
				byte[] b = antwort.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				ex.sendResponseHeaders(200, b.length);
				ex.getResponseBody().write(b);
			}
			ex.close();
		});
		api.start();
		ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + api.getAddress().getPort());
	}

	@AfterAll
	static void ende() throws Exception {
		ApiUtil.setzeBasisUrlFuerTests(null);
		if (api != null) {
			api.stop(0);
		}
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	@SuppressWarnings("unchecked")
	@BeforeEach
	void aufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		// Andere Tests löschen member_signoffs in der gemeinsamen Wegwerf-DB: notfalls neu anlegen (Aufbau wie echt).
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, "
				+ "player_tag text NOT NULL UNIQUE, start_date timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
				+ "end_date timestamp, reason text, created_by_discord_id text NOT NULL, "
				+ "created_at timestamp DEFAULT CURRENT_TIMESTAMP, receive_pings boolean DEFAULT false)");
		ApiUtil.PAUSE.erfolg(); // andere Tests (Pausentests) können die gemeinsame API-Pause hinterlassen haben
		API.clear();
		gesendet.clear();
		bearbeitet.clear();
		CwKriegsendeStand.vergiss();
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Kriegsclan', 1)", CLAN);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Anderer Clan', 2)", ANDERER_CLAN);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Hauptclan', 3)", SIDE_CLAN);

		JDA jda = mock(JDA.class);
		SelfUser self = mock(SelfUser.class);
		when(self.getId()).thenReturn("4200000000000000001");
		when(jda.getSelfUser()).thenReturn(self);
		TextChannel kanal = mock(TextChannel.class, withSettings().extraInterfaces(MessageChannelUnion.class));
		MessageCreateAction senden = mock(MessageCreateAction.class);
		when(kanal.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			gesendet.add(i.getArgument(0).toString());
			return senden;
		});
		MessageEditAction bearbeiten = mock(MessageEditAction.class);
		when(kanal.editMessageById(anyLong(), any(CharSequence.class))).thenAnswer(i -> {
			bearbeitet.add(i.getArgument(1).toString());
			return bearbeiten;
		});
		when(jda.getTextChannelById(KANAL)).thenReturn(kanal);
		Bot.setJda(jda);
	}

	@AfterEach
	void abbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			aufraeumen();
		}
	}

	static void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM kickpoints WHERE player_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM kickpoint_reasons WHERE clan_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM cw_fillers WHERE clan_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM sideclans WHERE clan_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM clan_settings WHERE clan_tag LIKE '#KT%'");
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag LIKE '#KT%'");
	}

	// ------------------------------------------------------------------ Hilfen

	static void spieler(String tag, String clan, String rolle) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, NULL, ?, 15)", tag,
				"Name" + tag.substring(1));
		if (clan != null) {
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role, joined_at) VALUES (?, ?, ?, NOW())",
					tag, clan, rolle);
		}
	}

	/** Abmeldung in UTC-Wanduhr, relativ zu jetzt in Stunden (wie die Datenbank NOW()). */
	static void abmeldung(String tag, int vonStunden, Integer bisStunden, boolean pings) {
		DBUtil.executeUpdate(
				"INSERT INTO member_signoffs (player_tag, start_date, end_date, reason, created_by_discord_id, receive_pings) "
						+ "VALUES (?, NOW() + (? || ' hours')::interval, "
						+ (bisStunden == null ? "NULL" : "NOW() + (? || ' hours')::interval") + ", 'Test', '1', ?)",
				bisStunden == null ? new Object[] { tag, String.valueOf(vonStunden), pings }
						: new Object[] { tag, String.valueOf(vonStunden), String.valueOf(bisStunden), pings });
	}

	static List<String> kickpunkte() {
		return DBUtil.getArrayListFromSQL("SELECT player_tag FROM kickpoints WHERE player_tag LIKE '#KT%' ORDER BY player_tag",
				String.class);
	}

	static JSONObject mitglied(String tag, int angriffe) {
		JSONObject m = new JSONObject().put("tag", tag).put("name", "Name" + tag.substring(1));
		if (angriffe > 0) {
			JSONArray a = new JSONArray();
			for (int i = 0; i < angriffe; i++) {
				a.put(new JSONObject().put("stars", 2));
			}
			m.put("attacks", a);
		}
		return m;
	}

	/** Attrappe /currentwar bzw. CWL-Krieg. */
	static JSONObject krieg(String state, int sterne, int teamSize, int attacksPerMember, JSONObject... mitglieder) {
		JSONArray ms = new JSONArray();
		for (JSONObject m : mitglieder) {
			ms.put(m);
		}
		return new JSONObject().put("state", state).put("endTime", ENDE).put("teamSize", teamSize)
				.put("attacksPerMember", attacksPerMember)
				.put("clan", new JSONObject().put("tag", CLAN).put("name", "Kriegsclan").put("stars", sterne).put("members", ms))
				.put("opponent", new JSONObject().put("tag", "#GEGNER").put("name", "Gegner").put("stars", 0)
						.put("members", new JSONArray()));
	}

	static ListeningEvent kickEvent(long id, ActionValue... werte) {
		ArrayList<ActionValue> liste = new ArrayList<>(List.of(werte));
		return new ListeningEvent(id).setClanTag(CLAN).setActionType(ACTIONTYPE.KICKPOINT).setDurationUntilEnd(0L)
				.setChannelID(KANAL).setActionValues(liste);
	}

	static boolean cwNachpruefen(ListeningEvent e, long frist) throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("handleCWMissedAttacksDelayedVerification", String.class,
				Timestamp.class, ArrayList.class, long.class, String.class, ListeningEvent.class, String.class,
				long.class);
		m.setAccessible(true);
		return (boolean) m.invoke(e, CLAN, ENDE_TS, new ArrayList<String>(), 123L, KANAL, e, "ORIGINAL", frist);
	}

	static boolean cwlNachpruefen(ListeningEvent e, long frist) throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("handleCWLDayMissedAttacksDelayedVerification", String.class,
				int.class, String.class, long.class, String.class, ListeningEvent.class, String.class, long.class);
		m.setAccessible(true);
		return (boolean) m.invoke(e, CLAN, 2, "#KTWAR1", 123L, KANAL, e, "ORIGINAL", frist);
	}

	static long spaeter() {
		return System.currentTimeMillis() + 10 * 60_000L;
	}

	static long vorbei() {
		return System.currentTimeMillis() - 1000L;
	}

	static String letzteBearbeitung() {
		assertFalse(bearbeitet.isEmpty(), "Meldung wurde nicht bearbeitet");
		return bearbeitet.get(bearbeitet.size() - 1);
	}

	// ------------------------------------------------------------------ Clankrieg

	@Test
	void cwKickpunkteNurFuerWirklichPflichtigeMitFehlendenAngriffen() throws Exception {
		spieler("#KTA", CLAN, "member");        // 1/2: bekommt
		spieler("#KTB", CLAN, "member");        // 2/2: nicht
		spieler("#KTC", CLAN, "member");        // 0/2, abgemeldet: nicht
		spieler("#KTD", CLAN, "hiddencoleader"); // versteckter Vize: nicht
		spieler("#KTF", ANDERER_CLAN, "member"); // in anderem Clan der Datenbank: nicht
		spieler("#KTH", CLAN, "member");        // Abmeldung abgelaufen: bekommt
		spieler("#KTI", CLAN, "member");        // Abmeldung erst geplant: bekommt
		spieler("#KTJ", CLAN, "member");        // Abmeldung aktiv mit Pings: Meldung ja, Kickpunkt nein
		spieler("#KTK", null, null);            // nicht in der Datenbank: nicht
		abmeldung("#KTC", -24, 24, false);
		abmeldung("#KTH", -48, -1, false);
		abmeldung("#KTI", 24, 48, false);
		abmeldung("#KTJ", -24, 24, true);
		API.put("/clans/#KTCLAN1/currentwar", krieg("warEnded", 20, 10, 2, mitglied("#KTA", 1), mitglied("#KTB", 2),
				mitglied("#KTC", 0), mitglied("#KTD", 0), mitglied("#KTF", 0), mitglied("#KTH", 0), mitglied("#KTI", 0),
				mitglied("#KTJ", 0), mitglied("#KTK", 0)).toString());
		ListeningEvent e = kickEvent(-9101, new ActionValue(2L));

		assertTrue(cwNachpruefen(e, spaeter()));

		assertEquals(List.of("#KTA", "#KTH", "#KTI"), kickpunkte());
		String meldung = letzteBearbeitung();
		assertTrue(meldung.contains("Daten nach 5min überprüft"));
		assertFalse(meldung.contains("#KTD") || meldung.contains("NameKTD"), "versteckter Vize darf nicht in der Meldung stehen");
		assertTrue(meldung.contains("NameKTJ (0/2)"));
	}

	@Test
	void cwPruefungBrauchtKeinenZweitenAbrufFuerDenClannamen() throws Exception {
		spieler("#KTA", CLAN, "member");
		// /clans/{tag} liefert nichts (404), /currentwar schon: Kickpunkte müssen trotzdem fließen
		JSONObject k = krieg("warEnded", 20, 10, 2, mitglied("#KTA", 0));
		API.put("/clans/#KTCLAN1/currentwar", k.toString());
		assertTrue(cwNachpruefen(kickEvent(-9140, new ActionValue(2L)), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
		assertTrue(letzteBearbeitung().startsWith("## Kriegsclan Clankrieg"));
		// ohne Namen im Krieg: Name aus der Datenbank
		bearbeitet.clear();
		k.getJSONObject("clan").remove("name");
		API.put("/clans/#KTCLAN1/currentwar", k.toString());
		assertTrue(cwNachpruefen(kickEvent(-9141, new ActionValue(2L)), spaeter()));
		assertTrue(letzteBearbeitung().startsWith("## Kriegsclan Clankrieg"));
	}

	@Test
	void cwErfordertConfigWertNichtApiWert() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		// API sagt 2 Angriffe je Mitglied, das Event verlangt nur 1
		API.put("/clans/#KTCLAN1/currentwar", krieg("warEnded", 20, 10, 2, mitglied("#KTA", 1), mitglied("#KTB", 0)).toString());
		assertTrue(cwNachpruefen(kickEvent(-9102, new ActionValue(1L)), spaeter()));
		assertEquals(List.of("#KTB"), kickpunkte());
		assertTrue(letzteBearbeitung().contains("(0/1)"));
	}

	@Test
	void cwFillerBekommenKeinenKickpunkt() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		DBUtil.executeUpdate("INSERT INTO cw_fillers (clan_tag, player_tag, war_end_time) VALUES (?, ?, ?::timestamp)", CLAN,
				"#KTA", ENDE_TS);
		API.put("/clans/#KTCLAN1/currentwar", krieg("warEnded", 20, 10, 2, mitglied("#KTA", 0), mitglied("#KTB", 0)).toString());
		Method m = ListeningEvent.class.getDeclaredMethod("handleCWMissedAttacksDelayedVerification", String.class,
				Timestamp.class, ArrayList.class, long.class, String.class, ListeningEvent.class, String.class, long.class);
		m.setAccessible(true);
		ListeningEvent e = kickEvent(-9103, new ActionValue(2L));
		assertTrue((boolean) m.invoke(e, CLAN, ENDE_TS, new ArrayList<>(List.of("#KTA")), 1L, KANAL, e, "ORIGINAL", spaeter()));
		assertEquals(List.of("#KTB"), kickpunkte());
		// Filler-Einträge zu diesem Krieg werden danach aufgeräumt (nur ältere als 24 h vor Kriegsende)
	}

	@Test
	void cwPerfekterKriegKeineKickpunkteAußerEinstellungErlaubtEs() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", krieg("warEnded", 30, 10, 2, mitglied("#KTA", 0)).toString());
		assertTrue(cwNachpruefen(kickEvent(-9104, new ActionValue(2L)), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("Perfekter Krieg erreicht"));

		bearbeitet.clear();
		assertTrue(cwNachpruefen(kickEvent(-9105, new ActionValue(2L),
				new ActionValue(ListeningEvent.SETTING_IGNORE_PERFECT_WAR, 1L)), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
		assertTrue(letzteBearbeitung().contains("dennoch vergeben"));
	}

	@Test
	void cwNurInfoEventVergibtNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", krieg("warEnded", 20, 10, 2, mitglied("#KTA", 0)).toString());
		ListeningEvent e = new ListeningEvent(-9106).setClanTag(CLAN).setActionType(ACTIONTYPE.INFOMESSAGE)
				.setDurationUntilEnd(0L).setChannelID(KANAL)
				.setActionValues(new ArrayList<>(List.of(new ActionValue(2L))));
		assertTrue(cwNachpruefen(e, spaeter()));
		assertEquals(List.of(), kickpunkte());
	}

	@Test
	void cwNotInWarOhneStandVergibtNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", new JSONObject().put("state", "notInWar").toString());
		assertTrue(cwNachpruefen(kickEvent(-9107, new ActionValue(2L)), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("nicht mehr abrufbar"));
	}

	@Test
	void cwNotInWarMitBeendetemStandVergibtAufDemStand() throws Exception {
		spieler("#KTA", CLAN, "member");
		spieler("#KTB", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", new JSONObject().put("state", "notInWar").toString());
		CwKriegsendeStand.merke(CLAN, krieg("warEnded", 20, 10, 2, mitglied("#KTA", 1), mitglied("#KTB", 2)));
		assertTrue(cwNachpruefen(kickEvent(-9108, new ActionValue(2L)), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
	}

	@Test
	void cwNotInWarMitLaufendemStandNurWennKriegslogDieAngriffeBestaetigt() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", new JSONObject().put("state", "notInWar").toString());
		CwKriegsendeStand.merke(CLAN, krieg("inWar", 20, 10, 2, mitglied("#KTA", 1), mitglied("#KTB", 2)));

		// Kriegslog zählt mehr Angriffe (4): jemand hat nach dem Stand noch angegriffen
		API.put("/clans/#KTCLAN1/warlog", warlog(4));
		assertTrue(cwNachpruefen(kickEvent(-9109, new ActionValue(2L)), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("Keine Kickpunkte verteilt"));

		// Kriegslog bestätigt die 3 Angriffe: vergeben
		bearbeitet.clear();
		API.put("/clans/#KTCLAN1/warlog", warlog(3));
		assertTrue(cwNachpruefen(kickEvent(-9110, new ActionValue(2L)), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
		assertTrue(letzteBearbeitung().contains("laut Kriegslog vollständig"));
	}

	static String warlog(int angriffe) {
		return new JSONObject().put("items", new JSONArray().put(new JSONObject().put("endTime", ENDE).put("clan",
				new JSONObject().put("attacks", angriffe)))).toString();
	}

	@Test
	void cwKriegslogFehltWartetBisZurFristUndVergibtDannNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", new JSONObject().put("state", "notInWar").toString());
		CwKriegsendeStand.merke(CLAN, krieg("inWar", 20, 10, 2, mitglied("#KTA", 0)));
		// Kein Kriegslog (404), Frist läuft noch: false = nochmal versuchen, nichts bearbeitet
		assertFalse(cwNachpruefen(kickEvent(-9111, new ActionValue(2L)), spaeter()));
		assertTrue(bearbeitet.isEmpty());
		assertEquals(List.of(), kickpunkte());
		// Frist vorbei: abschließen ohne Kickpunkte
		assertTrue(cwNachpruefen(kickEvent(-9112, new ActionValue(2L)), vorbei()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("nicht mit dem Kriegslog abgleichen"));
	}

	@Test
	void cwApiAusfallVergibtNichtUndVermerktEs() throws Exception {
		spieler("#KTA", CLAN, "member");
		// 404 auf currentwar -> getCWJson liefert null
		assertTrue(cwNachpruefen(kickEvent(-9113, new ActionValue(2L)), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("API nicht erreichbar"));
	}

	@Test
	void cwNeuerKriegBereitsGestartetVergibtNichts() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clans/#KTCLAN1/currentwar", krieg("preparation", 0, 10, 2, mitglied("#KTA", 0)).toString());
		assertTrue(cwNachpruefen(kickEvent(-9114, new ActionValue(2L)), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("nicht zuverlässig"));
	}

	// ------------------------------------------------------------------ CWL-Tag

	@Test
	void cwlEinAngriffGenuegtUndAbgemeldeteBekommenNichts() throws Exception {
		spieler("#KTA", CLAN, "member");        // 0/1: bekommt
		spieler("#KTB", CLAN, "member");        // 1/1: nicht
		spieler("#KTC", CLAN, "member");        // abgemeldet: nicht
		spieler("#KTD", CLAN, "hiddencoleader");
		spieler("#KTH", CLAN, "member");        // Abmeldung abgelaufen: bekommt
		abmeldung("#KTC", -1, 5, false);
		abmeldung("#KTH", -10, -2, false);
		JSONObject krieg = krieg("warEnded", 5, 15, 1, mitglied("#KTA", 0), mitglied("#KTB", 1), mitglied("#KTC", 0),
				mitglied("#KTD", 0), mitglied("#KTH", 0));
		API.put("/clanwarleagues/wars/#KTWAR1", krieg.toString());
		assertTrue(cwlNachpruefen(kickEvent(-9120), spaeter()));
		assertEquals(List.of("#KTA", "#KTH"), kickpunkte());
		assertTrue(letzteBearbeitung().contains("CWL Day 3"));
	}

	@Test
	void cwlUnsereSeiteAlsOpponentWirdErkannt() throws Exception {
		spieler("#KTA", CLAN, "member");
		JSONObject k = krieg("warEnded", 5, 15, 1, mitglied("#KTX", 1));
		// Seiten tauschen: wir stehen im Feld "opponent"
		JSONObject tausch = new JSONObject().put("state", "warEnded").put("endTime", ENDE).put("teamSize", 15)
				.put("clan", k.getJSONObject("opponent"))
				.put("opponent", new JSONObject().put("tag", CLAN).put("name", "Kriegsclan").put("stars", 5)
						.put("members", new JSONArray().put(mitglied("#KTA", 0))));
		API.put("/clanwarleagues/wars/#KTWAR1", tausch.toString());
		assertTrue(cwlNachpruefen(kickEvent(-9121), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
	}

	@Test
	void cwlNochNichtBeendetWartetBisZurFrist() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clanwarleagues/wars/#KTWAR1", krieg("inWar", 5, 15, 1, mitglied("#KTA", 0)).toString());
		assertFalse(cwlNachpruefen(kickEvent(-9122), spaeter()), "vor der Frist: später nochmal");
		assertEquals(List.of(), kickpunkte());
		assertTrue(bearbeitet.isEmpty());
		assertTrue(cwlNachpruefen(kickEvent(-9123), vorbei()), "nach der Frist: Schluss, ohne Kickpunkte");
		assertEquals(List.of(), kickpunkte());
		assertTrue(letzteBearbeitung().contains("nicht zuverlässig"));
	}

	@Test
	void cwlPerfekterKriegUndEinstellung() throws Exception {
		spieler("#KTA", CLAN, "member");
		API.put("/clanwarleagues/wars/#KTWAR1", krieg("warEnded", 45, 15, 1, mitglied("#KTA", 0)).toString());
		assertTrue(cwlNachpruefen(kickEvent(-9124), spaeter()));
		assertEquals(List.of(), kickpunkte());
		assertTrue(cwlNachpruefen(kickEvent(-9125, new ActionValue(ListeningEvent.SETTING_IGNORE_PERFECT_WAR, 1L)), spaeter()));
		assertEquals(List.of("#KTA"), kickpunkte());
	}

	// ------------------------------------------------------------------ Kickpunkt-Vergabe selbst

	static void vergeben(ListeningEvent e, String spielerTag, String grund) throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("kickpunktVergeben", Player.class, String.class, String.class);
		m.setAccessible(true);
		m.invoke(e, new Player(spielerTag), grund, null);
	}

	@Test
	void kickpunktFuerSideclanSpielerLandetBeimHauptclan() throws Exception {
		DBUtil.executeUpdate("INSERT INTO sideclans (clan_tag, name, belongs_to) VALUES (?, 'Nebenclan', ?)", CLAN, SIDE_CLAN);
		spieler("#KTA", SIDE_CLAN, "member");
		vergeben(kickEvent(-9130), "#KTA", "Test");
		assertEquals(SIDE_CLAN, DBUtil.getValueFromSQL("SELECT clan_tag FROM kickpoints WHERE player_tag = '#KTA'", String.class));
	}

	@Test
	void kickpunktGrundUndAnzahlAusKonfiguriertemGrund() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('CW verpasst', ?, 3)", CLAN);
		spieler("#KTA", CLAN, "member");
		vergeben(kickEvent(-9131, new ActionValue(new KickpointReason("CW verpasst", CLAN))), "#KTA", "egal");
		assertEquals(3L, DBUtil.getValueFromSQL("SELECT amount FROM kickpoints WHERE player_tag = '#KTA'", Long.class));
		assertEquals("CW verpasst", DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE player_tag = '#KTA'", String.class));
	}

	@Test
	void ueberlangerGrundWirdAufHundertZeichenGekuerzt() throws Exception {
		spieler("#KTA", CLAN, "member");
		vergeben(kickEvent(-9132), "#KTA", "x".repeat(300));
		String d = DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE player_tag = '#KTA'", String.class);
		assertEquals(100, d.length());
		assertTrue(d.endsWith("..."));
	}

	@Test
	void kickpunktAblaufNachClanEinstellungStandard30Tage() throws Exception {
		spieler("#KTA", CLAN, "member");
		vergeben(kickEvent(-9133), "#KTA", "Test");
		Long tage = DBUtil.getValueFromSQL("SELECT ROUND(EXTRACT(EPOCH FROM (expires_at - date)) / 86400)::bigint FROM kickpoints WHERE player_tag = '#KTA'", Long.class);
		assertEquals(30L, tage);
	}

	// ------------------------------------------------------------------ Raid-Teilnahme

	static String raid(JSONObject... mitglieder) {
		JSONArray ms = new JSONArray();
		for (JSONObject m : mitglieder) {
			ms.put(m);
		}
		return new JSONObject().put("items", new JSONArray().put(new JSONObject().put("state", "ended")
				.put("startTime", "20261113T070000.000Z").put("endTime", "20261116T070000.000Z").put("members", ms))).toString();
	}

	static JSONObject raider(String tag, int angriffe) {
		return new JSONObject().put("tag", tag).put("name", "Name" + tag.substring(1)).put("attacks", angriffe)
				.put("attackLimit", 5).put("bonusAttackLimit", 1);
	}

	@SuppressWarnings("unchecked")
	static Object[] raidBauen() throws Exception {
		Method m = ListeningEvent.class.getDeclaredMethod("baueRaidTeilnahme", Clan.class, boolean.class);
		m.setAccessible(true);
		Object ergebnis;
		try {
			ergebnis = m.invoke(kickEvent(-9150), new Clan(CLAN), false);
		} catch (java.lang.reflect.InvocationTargetException e) {
			if (e.getCause() instanceof Exception ex) {
				throw ex;
			}
			throw e;
		}
		Class<?> c = ergebnis.getClass();
		java.lang.reflect.Field fm = c.getDeclaredField("message");
		java.lang.reflect.Field fk = c.getDeclaredField("kickpunkte");
		fm.setAccessible(true);
		fk.setAccessible(true);
		List<String> tags = new ArrayList<>();
		for (Object k : (List<Object>) fk.get(ergebnis)) {
			tags.add(((ListeningEvent.RaidKickpunkt) k).player().getTag());
		}
		java.util.Collections.sort(tags);
		return new Object[] { fm.get(ergebnis), tags };
	}

	@Test
	void raidKickpunkteNurFuerPflichtigeOhneAbgemeldeteVizeUndAndereClans() throws Exception {
		spieler("#KTA", CLAN, "member");         // 6/6: nichts
		spieler("#KTB", CLAN, "member");         // nicht dabei: Kickpunkt
		spieler("#KTC", CLAN, "member");         // 3/6: Kickpunkt
		spieler("#KTD", CLAN, "member");         // nicht dabei, abgemeldet: nichts
		spieler("#KTE", CLAN, "hiddencoleader"); // nicht dabei, versteckter Vize: nichts
		spieler("#KTF", null, null);             // nicht im Clan, nicht dabei: nichts
		spieler("#KTG", CLAN, "member");         // nicht dabei, abgemeldet MIT Pings: bleibt pflichtig
		spieler("#KTH", CLAN, "member");         // nicht dabei, aber in anderem LOST-Clan geraidet: kein Kickpunkt
		abmeldung("#KTD", -24, 24, false);
		abmeldung("#KTG", -24, 24, true);
		API.put("/clans/#KTCLAN1/capitalraidseasons", raid(raider("#KTA", 6), raider("#KTC", 3)));
		API.put("/clans/#KTCLAN2/capitalraidseasons", raid(raider("#KTH", 6)));
		API.put("/clans/#KTSIDE1/capitalraidseasons", raid());
		Object[] r = raidBauen();
		assertEquals(List.of("#KTB", "#KTC", "#KTG"), r[1]);
		String meldung = (String) r[0];
		assertTrue(meldung.contains("In einem anderen Lost-Clan angegriffen"));
		assertTrue(meldung.contains("NameKTH in Anderer Clan: 6/6"));
		assertTrue(meldung.contains("NameKTC"));
		assertFalse(meldung.contains("NameKTD") || meldung.contains("NameKTE") || meldung.contains("NameKTF"));
	}

	@Test
	void raidOhneDatenOderMitFehlenderAndererClanAntwortWirdWiederholtStattGestraft() throws Exception {
		spieler("#KTB", CLAN, "member");
		API.put("/clans/#KTCLAN2/capitalraidseasons", raid());
		API.put("/clans/#KTSIDE1/capitalraidseasons", raid());
		// eigener Clan: 404 -> Ersatzantwort -> werfen
		assertThrows(IllegalStateException.class, () -> raidBauen());
		// eigener Clan da, ein anderer fehlt
		API.put("/clans/#KTCLAN1/capitalraidseasons", raid(raider("#KTA", 6)));
		API.remove("/clans/#KTCLAN2/capitalraidseasons");
		assertThrows(IllegalStateException.class, () -> raidBauen());
	}
}
