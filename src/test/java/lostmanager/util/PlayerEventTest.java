package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.Bot;
import lostmanager.commands.coc.util.automation.playerevent;
import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.datawrapper.PlayerListeningEvent;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;

/**
 * Spieler-Events (Beobachter auf einen Spielerwert, Meldung per DM an den Besitzer):
 * {@link PlayerListeningEvent}, der Takt {@link PlayerEventPoller} und der Befehl
 * {@code /playerevent}. Wegwerf-Datenbank, CoC-API-Attrappe und Discord-Attrappe aus
 * {@link RollenBasis}; DMs werden mitgeschrieben statt verschickt.
 */
class PlayerEventTest extends RollenBasis {

	static final String SPIELER = "#RTPE0001";
	static final String SPIELER2 = "#RTPE0002";
	static final String NUTZER = "9100000000000005001";
	static final String NUTZER2 = "9100000000000005002";
	static final String VIZE = "9100000000000005003";

	/** Zugestellte DMs als "nutzer|Titel|Beschreibung". */
	final List<String> dms = new CopyOnWriteArrayList<>();
	/** Nutzer, deren DMs zu sind. */
	final List<String> dmsZu = new CopyOnWriteArrayList<>();

	@SuppressWarnings("unchecked")
	@BeforeEach
	void dmAttrappe() {
		pfAufraeumen();
		dms.clear();
		dmsZu.clear();
		JDA jda = Bot.getJda();
		when(jda.retrieveUserById(anyString())).thenAnswer(i -> {
			String id = i.getArgument(0, String.class);
			User u = mock(User.class);
			CacheRestAction<PrivateChannel> oeffnen = mock(CacheRestAction.class);
			PrivateChannel pc = mock(PrivateChannel.class);
			when(pc.sendMessageEmbeds(any(MessageEmbed.class))).thenAnswer(j -> {
				MessageEmbed e = j.getArgument(0);
				MessageCreateAction a = mock(MessageCreateAction.class);
				when(a.complete()).thenAnswer(k -> {
					if (dmsZu.contains(id)) {
						throw new IllegalStateException("Cannot send messages to this user");
					}
					dms.add(id + "|" + e.getTitle() + "|" + e.getDescription());
					return null;
				});
				return a;
			});
			when(oeffnen.complete()).thenReturn(pc);
			when(u.openPrivateChannel()).thenReturn(oeffnen);
			CacheRestAction<User> abrufen = mock(CacheRestAction.class);
			when(abrufen.complete()).thenReturn(u);
			return abrufen;
		});
	}

	@AfterEach
	void pfAbbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			pfAufraeumen();
		}
	}

	private void pfAufraeumen() {
		DBUtil.executeUpdate("DELETE FROM player_listening_events WHERE player_tag LIKE '#RT%' OR user_id LIKE '91%'");
	}

	private static String spielerJson(String tag, Object trophaeen) {
		JSONObject j = new JSONObject().put("tag", tag).put("name", "Name " + tag);
		if (trophaeen != null) {
			j.put("trophies", trophaeen);
		}
		return j.toString();
	}

	private void apiSpieler(String tag, Object trophaeen) {
		API.put("/players/" + tag, spielerJson(tag, trophaeen));
	}

	private static void takt() throws Exception {
		Method m = PlayerEventPoller.class.getDeclaredMethod("poll");
		m.setAccessible(true);
		m.invoke(null);
	}

	private static Long letzterWert(long id) {
		return DBUtil.getValueFromSQL("SELECT last_value FROM player_listening_events WHERE id = ?", Long.class, id);
	}

	// ------------------------------------------------------------------ Werte lesen

	@Test
	void wertAusDerApiAntwort() {
		PlayerListeningEvent.LISTENINGTYPE t = PlayerListeningEvent.LISTENINGTYPE.TROPHIES;
		assertEquals(5123L, t.readValue(new JSONObject(spielerJson("#X", 5123))));
		assertNull(t.readValue(new JSONObject(spielerJson("#X", null))), "Feld fehlt");
		assertNull(t.readValue(new JSONObject().put("trophies", JSONObject.NULL)), "Feld null");
		assertNull(t.readValue(new JSONObject().put("trophies", "viele")), "keine Zahl");
		assertNull(t.readValue(null));
		assertEquals(t, PlayerListeningEvent.LISTENINGTYPE.fromString("TROPHIES"));
		assertEquals(t, PlayerListeningEvent.LISTENINGTYPE.fromString("Trophies"));
		assertNull(PlayerListeningEvent.LISTENINGTYPE.fromString("elixier"));
		assertNull(PlayerListeningEvent.LISTENINGTYPE.fromString(null));
		assertEquals(PlayerListeningEvent.ACTIONTYPE.DM, PlayerListeningEvent.ACTIONTYPE.fromString("dm"));
		assertNull(PlayerListeningEvent.ACTIONTYPE.fromString("kanal"));
	}

	@Test
	void zahlenDeutschGruppiert() {
		assertEquals("12.345", PlayerListeningEvent.formatNumber(12345));
		assertEquals("-1.234", PlayerListeningEvent.formatNumber(-1234));
		assertEquals("0", PlayerListeningEvent.formatNumber(0));
	}

	// ------------------------------------------------------------------ Speichern

	@Test
	void anlegenLesenLoeschen() {
		Long mitBasis = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, new ArrayList<>(), 5000L);
		Long ohneBasis = PlayerListeningEvent.create(SPIELER2, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, null);
		assertNotNull(mitBasis);
		assertNotNull(ohneBasis);
		PlayerListeningEvent a = PlayerListeningEvent.getById(mitBasis);
		assertEquals(5000L, a.getLastValue());
		assertNotNull(a.getLastChecked(), "mit Basis gilt der Wert als gemessen");
		assertEquals(NUTZER, a.getUserID());
		assertEquals(PlayerListeningEvent.ACTIONTYPE.DM, a.getActionType());
		PlayerListeningEvent b = PlayerListeningEvent.getById(ohneBasis);
		assertNull(b.getLastValue());
		assertNull(b.getLastChecked());
		assertTrue(b.getActionValues().isEmpty());
		assertEquals(2, PlayerListeningEvent.getForUser(NUTZER).size());
		assertEquals(1, PlayerListeningEvent.getForPlayer(SPIELER).size());
		assertTrue(PlayerListeningEvent.delete(mitBasis));
		assertFalse(PlayerListeningEvent.delete(mitBasis), "zweimal löschen geht nicht");
		assertNull(PlayerListeningEvent.getById(mitBasis));
	}

	@Test
	void beanspruchenNurMitDemGelesenenWert() {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, null);
		PlayerListeningEvent pe = PlayerListeningEvent.getById(id);
		assertTrue(pe.claimObservation(null, 100), "erste Sichtung: alter Wert NULL");
		assertFalse(pe.claimObservation(null, 120), "ein zweiter Lauf mit demselben alten Wert geht leer aus");
		assertTrue(pe.claimObservation(100L, 120));
		assertEquals(120L, letzterWert(id));
	}

	@Test
	void unbekannterTypMeldetNichts() {
		DBUtil.executeUpdate("INSERT INTO player_listening_events (player_tag, listeningtype, actiontype, user_id) "
				+ "VALUES (?, 'elixier', 'dm', ?)", SPIELER, NUTZER);
		DBUtil.executeUpdate("INSERT INTO player_listening_events (player_tag, listeningtype, actiontype, user_id) "
				+ "VALUES (?, 'trophies', 'kanal', ?)", SPIELER2, NUTZER);
		for (PlayerListeningEvent pe : PlayerListeningEvent.getForUser(NUTZER)) {
			assertFalse(pe.fireEvent(1, 2, new lostmanager.datawrapper.Player(pe.getPlayerTag())));
		}
		assertTrue(dms.isEmpty());
	}

	// ------------------------------------------------------------------ Takt

	@Test
	void ersteSichtungNimmtNurDieBasis() throws Exception {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, null);
		apiSpieler(SPIELER, 5000);
		takt();
		assertEquals(5000L, letzterWert(id));
		assertTrue(dms.isEmpty());
	}

	@Test
	void aenderungGehtPerDmAnDenBesitzer() throws Exception {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 5000L);
		apiSpieler(SPIELER, 5000);
		takt();
		assertTrue(dms.isEmpty(), "gleicher Wert: keine Meldung");
		apiSpieler(SPIELER, 5050);
		takt();
		assertEquals(1, dms.size());
		assertTrue(dms.get(0).startsWith(NUTZER + "|"));
		assertTrue(dms.get(0).contains("5.000 → **5.050** (+50)"), dms.get(0));
		assertEquals(5050L, letzterWert(id));
		apiSpieler(SPIELER, 4980);
		takt();
		assertTrue(dms.get(1).contains("5.050 → **4.980** (-70)"), dms.get(1));
		takt();
		assertEquals(2, dms.size(), "dieselbe Änderung wird nicht zweimal gemeldet");
	}

	@Test
	void ohneApiAntwortBleibtDerWertStehen() throws Exception {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 5000L);
		takt(); // 404
		assertEquals(5000L, letzterWert(id));
		apiSpieler(SPIELER, null); // Feld fehlt
		takt();
		assertEquals(5000L, letzterWert(id));
		apiSpieler(SPIELER, 5100);
		takt();
		assertEquals(1, dms.size(), "die Änderung kommt beim nächsten erfolgreichen Takt");
	}

	@Test
	void geschlosseneDmsLoesenNichtJedenTaktNeuAus() throws Exception {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 5000L);
		dmsZu.add(NUTZER);
		apiSpieler(SPIELER, 5200);
		takt();
		assertEquals(5200L, letzterWert(id), "Wert ist fortgeschrieben, obwohl die DM nicht ankam");
		dmsZu.clear();
		takt();
		assertTrue(dms.isEmpty());
	}

	@Test
	void zweiBeobachterEinesSpielersMeldenGetrennt() throws Exception {
		PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 5000L);
		PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER2, null, 4000L);
		apiSpieler(SPIELER, 5000);
		takt();
		assertEquals(1, dms.size(), "nur der zweite Beobachter sieht eine Änderung");
		assertTrue(dms.get(0).startsWith(NUTZER2 + "|"));
		assertTrue(dms.get(0).contains("4.000 → **5.000** (+1.000)"), dms.get(0));
	}

	@Test
	void ohneDiscordFaelltDerTaktAus() throws Exception {
		Long id = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 5000L);
		apiSpieler(SPIELER, 5300);
		JDA jda = Bot.getJda();
		Bot.setJda(null);
		try {
			takt();
		} finally {
			Bot.setJda(jda);
		}
		assertEquals(5000L, letzterWert(id), "der Wert darf nicht an einer nicht meldbaren Änderung vorbeiziehen");
		takt();
		assertEquals(1, dms.size());
	}

	// ------------------------------------------------------------------ /playerevent

	private Lauf pe(String sub, String userId, String... optionen) throws Exception {
		Lauf lauf = befehl("playerevent", userId, optionen);
		when(lauf.event.getSubcommandName()).thenReturn(sub);
		when(lauf.event.deferReply(true)).thenReturn(mock(ReplyCallbackAction.class));
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			if (optionen[i].equals("id")) {
				OptionMapping o = lauf.event.getOption("id");
				final String wert = optionen[i + 1];
				when(o.getAsLong()).thenAnswer(x -> Long.parseLong(wert));
			}
		}
		String methode = switch (sub) {
			case "add" -> "handleAdd";
			case "list" -> "handleList";
			default -> "handleRemove";
		};
		Method m = playerevent.class.getDeclaredMethod(methode,
				net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent.class);
		m.setAccessible(true);
		try {
			m.invoke(new playerevent(), lauf.event);
		} catch (InvocationTargetException e) {
			throw new AssertionError("Befehl warf", e.getCause());
		}
		return lauf;
	}

	@Test
	void eigenesKontoDarfJederBeobachten() throws Exception {
		user(NUTZER, false);
		spieler(SPIELER, NUTZER, CLAN1, "member");
		apiSpieler(SPIELER, 4321);
		// Kleinbuchstaben und O statt 0 werden wie im Spiel gelesen
		String antwort = pe("add", NUTZER, "player", "rtpeOOO1", "type", "trophies").antwort();
		assertTrue(antwort.contains("4.321"), antwort);
		ArrayList<PlayerListeningEvent> alle = PlayerListeningEvent.getForUser(NUTZER);
		assertEquals(1, alle.size());
		assertEquals(SPIELER, alle.get(0).getPlayerTag());
		assertEquals(4321L, alle.get(0).getLastValue(), "Basis aus dem Anlegen");
		assertEquals(1, dms.size(), "Bestätigung kam per DM");
		String doppelt = pe("add", NUTZER, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(doppelt.contains("bereits"), doppelt);
		assertEquals(1, PlayerListeningEvent.getForUser(NUTZER).size());
	}

	@Test
	void fremdesKontoNurAbVize() throws Exception {
		user(NUTZER, false);
		user(NUTZER2, false);
		user(VIZE, false);
		spieler(SPIELER, NUTZER, CLAN1, "member");
		spieler(SPIELER2, NUTZER2, CLAN1, "member");
		spieler("#RTPE0003", VIZE, CLAN2, "coLeader");
		apiSpieler(SPIELER, 4321);
		String antwort = pe("add", NUTZER2, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(antwort.contains("eigenen"), antwort);
		assertTrue(PlayerListeningEvent.getForUser(NUTZER2).isEmpty());
		String vize = pe("add", VIZE, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(vize.contains("4.321"), vize);
		assertEquals(1, PlayerListeningEvent.getForUser(VIZE).size());
	}

	@Test
	void ohneZustellbareDmWirdNichtsAngelegt() throws Exception {
		user(NUTZER, false);
		spieler(SPIELER, NUTZER, CLAN1, "member");
		apiSpieler(SPIELER, 4321);
		dmsZu.add(NUTZER);
		String antwort = pe("add", NUTZER, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(antwort.contains("keine DM"), antwort);
		assertTrue(PlayerListeningEvent.getForUser(NUTZER).isEmpty(), "zurückgerollt");
	}

	@Test
	void unbekannterSpielerOderWertOhneAnlegen() throws Exception {
		user(NUTZER, false);
		spieler(SPIELER, NUTZER, CLAN1, "member");
		String antwort = pe("add", NUTZER, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(antwort.contains("nicht über die API"), antwort);
		apiSpieler(SPIELER, null);
		antwort = pe("add", NUTZER, "player", SPIELER, "type", "trophies").antwort();
		assertTrue(antwort.contains("keinen Wert"), antwort);
		antwort = pe("add", NUTZER, "player", SPIELER, "type", "elixier").antwort();
		assertTrue(antwort.contains("Unbekannter Typ"), antwort);
		assertTrue(PlayerListeningEvent.getForUser(NUTZER).isEmpty());
	}

	@Test
	void listeZeigtNurEigeneAusserFuerVize() throws Exception {
		user(NUTZER, false);
		user(NUTZER2, false);
		user(VIZE, false);
		spieler("#RTPE0003", VIZE, CLAN2, "leader");
		PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 1000L);
		PlayerListeningEvent.create(SPIELER2, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER2, null, null);
		String eigen = pe("list", NUTZER).antwort();
		assertTrue(eigen.contains(SPIELER) && !eigen.contains(SPIELER2), eigen);
		assertFalse(eigen.contains("DM an"), "Mitglieder sehen keine Empfänger");
		assertTrue(eigen.contains("1.000"), eigen);
		String vize = pe("list", VIZE).antwort();
		assertTrue(vize.contains(SPIELER) && vize.contains(SPIELER2), vize);
		assertTrue(vize.contains("<@" + NUTZER2 + ">"), vize);
		assertTrue(vize.contains("noch nicht gemessen"), vize);
		String gefiltert = pe("list", NUTZER, "player", SPIELER2).antwort();
		assertTrue(gefiltert.contains("Keine Events"), "fremde bleiben auch mit Filter unsichtbar: " + gefiltert);
	}

	@Test
	void langeListeBleibtUnterDerEmbedGrenze() throws Exception {
		user(VIZE, false);
		spieler("#RTPE0003", VIZE, CLAN2, "leader");
		for (int i = 0; i < 80; i++) {
			DBUtil.executeUpdate("INSERT INTO player_listening_events (player_tag, listeningtype, actiontype, user_id, "
					+ "last_value) VALUES (?, 'trophies', 'dm', ?, ?)", String.format("#RTPL%04d", i), NUTZER,
					1_000_000L + i);
		}
		String vize = pe("list", VIZE).antwort();
		assertTrue(vize.length() <= 4096, "Länge " + vize.length());
		assertTrue(vize.contains("weitere"), vize.substring(vize.length() - 100));
	}

	@Test
	void loeschenNurBesitzerOderVize() throws Exception {
		user(NUTZER, false);
		user(NUTZER2, false);
		user(VIZE, false);
		spieler("#RTPE0003", VIZE, CLAN2, "coLeader");
		Long a = PlayerListeningEvent.create(SPIELER, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 1000L);
		Long b = PlayerListeningEvent.create(SPIELER2, PlayerListeningEvent.LISTENINGTYPE.TROPHIES,
				PlayerListeningEvent.ACTIONTYPE.DM, NUTZER, null, 1000L);
		String fremd = pe("remove", NUTZER2, "id", String.valueOf(a)).antwort();
		assertTrue(fremd.contains("nicht löschen"), fremd);
		assertNotNull(PlayerListeningEvent.getById(a));
		assertTrue(pe("remove", NUTZER, "id", String.valueOf(a)).antwort().contains("erfolgreich"));
		assertNull(PlayerListeningEvent.getById(a));
		assertTrue(pe("remove", VIZE, "id", String.valueOf(b)).antwort().contains("erfolgreich"));
		assertTrue(pe("remove", NUTZER, "id", String.valueOf(b)).antwort().contains("existiert nicht"));
	}
}
