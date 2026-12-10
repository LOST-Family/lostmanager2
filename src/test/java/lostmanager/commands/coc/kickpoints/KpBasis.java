package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Answers;

import com.sun.net.httpserver.HttpServer;

import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.modals.Modal;
import net.dv8tion.jda.api.interactions.modals.ModalMapping;

/**
 * Unterbau der Kickpunkt-Tests: Wegwerf-Datenbank (nie die echte), JDA-Attrappen, die
 * jede Antwort des Befehls aufschreiben, CoC-API auf einen lokalen 404-Server
 * umgelenkt (freier Port, ApiUtil.setzeBasisUrlFuerTests). Alle Testdaten tragen "#KPT" / "93..." und
 * werden vor und nach jedem Test gelöscht.
 */
public abstract class KpBasis {

	public static final String CLAN_A = "#KPTA";
	public static final String CLAN_B = "#KPTB";
	public static final String CLAN_OHNE = "#KPTOHNE";
	public static final String VIZE_A = "930000000000000001";
	public static final String VIZE_B = "930000000000000002";
	public static final String MITGLIED_A = "930000000000000003";
	public static final String ADMIN = "930000000000000004";
	public static final String SPIELER_A = "#KPTSPA";
	public static final String SPIELER_B = "#KPTSPB";
	public static final String SPIELER_OHNE = "#KPTSPO";
	public static final String SPIELER_OHNE_CLAN = "#KPTSPX";

	private static HttpServer api;

	private static synchronized void apiAttrappe() {
		if (api != null) {
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + api.getAddress().getPort() + "/v1");
			return;
		}
		try {
			api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			api.createContext("/", ex -> {
				ex.sendResponseHeaders(404, -1);
				ex.close();
			});
			api.setExecutor(null);
			api.start();
			// Freier Port und Umlenkung über die Test-Naht: nie die echte API, unabhängig von COC_API_BASE_URL.
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + api.getAddress().getPort() + "/v1");
		} catch (java.io.IOException e) {
			// Port belegt: Clan-Namen fallen dann auf die Datenbank zurück, nur langsamer
		}
	}

	@BeforeEach
	public void kpAufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		apiAttrappe();
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Kp Clan A', 1)", CLAN_A);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Kp Clan B', 2)", CLAN_B);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Kp Clan ohne Einstellungen', 3)",
				CLAN_OHNE);
		DBUtil.executeUpdate(
				"INSERT INTO clan_settings (clan_tag, max_kickpoints, kickpoints_expire_after_days, min_season_wins) VALUES (?, 6, 30, 80)",
				CLAN_A);
		DBUtil.executeUpdate(
				"INSERT INTO clan_settings (clan_tag, max_kickpoints, kickpoints_expire_after_days, min_season_wins) VALUES (?, 4, 10, 70)",
				CLAN_B);
		user(VIZE_A, false);
		user(VIZE_B, false);
		user(MITGLIED_A, false);
		user(ADMIN, true);
		spieler("#KPTV1", VIZE_A, CLAN_A, "coLeader");
		spieler("#KPTV2", VIZE_B, CLAN_B, "coLeader");
		spieler("#KPTM1", MITGLIED_A, CLAN_A, "member");
		spieler(SPIELER_A, null, CLAN_A, "member");
		spieler(SPIELER_B, null, CLAN_B, "member");
		spieler(SPIELER_OHNE, null, CLAN_OHNE, "member");
		spieler(SPIELER_OHNE_CLAN, null, null, null);
	}

	@AfterEach
	public void kpAbbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			aufraeumen();
		}
	}

	@org.junit.jupiter.api.AfterAll
	static void verbindungSchliessen() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	static void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM kickpoints WHERE clan_tag LIKE '#KPT%'");
		DBUtil.executeUpdate("DELETE FROM kickpoint_reasons WHERE clan_tag LIKE '#KPT%'");
		DBUtil.executeUpdate("DELETE FROM clan_settings WHERE clan_tag LIKE '#KPT%'");
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag LIKE '#KPT%'");
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#KPT%'");
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id LIKE '93%'");
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag LIKE '#KPT%'");
	}

	public static void user(String id, boolean admin) {
		DBUtil.executeUpdate("INSERT INTO users (discord_id, name, is_admin) VALUES (?, ?, ?)", id, "Nutzer " + id,
				admin);
	}

	public static void spieler(String tag, String discordId, String clan, String rolle) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, ?, 15)", tag,
				discordId, "Name " + tag.substring(1));
		if (clan != null) {
			DBUtil.executeUpdate(
					"INSERT INTO clan_members (player_tag, clan_tag, clan_role, joined_at) VALUES (?, ?, ?, NOW())", tag,
					clan, rolle);
		}
	}

	/** Legt einen Kickpunkt direkt an; liefert die ID. */
	public static long kickpunkt(String spieler, String clan, int menge, String grund, String tageAbGestern,
			String ablaufInTagen) {
		var r = DBUtil.executeUpdate(
				"INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, created_at, expires_at, updated_at) "
						+ "VALUES (?, ?, now() - (?::int * interval '1 day'), ?, ?, ?, now(), now() + (?::int * interval '1 day'), now())",
				spieler, clan, Integer.parseInt(tageAbGestern), menge, grund, VIZE_A, Integer.parseInt(ablaufInTagen));
		return r.getFirst();
	}

	public static long zahl(String sql, Object... p) {
		Long l = DBUtil.getValueFromSQL(sql, Long.class, p);
		return l == null ? -1 : l;
	}

	// --------------------------------------------------------------- Ereignisse

	/** Eingefangene Antworten eines Befehls. */
	public static class Lauf {
		public final List<String> antworten = new CopyOnWriteArrayList<>();
		public final List<MessageEmbed> embeds = new CopyOnWriteArrayList<>();
		public final CountDownLatch erste = new CountDownLatch(1);
		public volatile Modal modal;
		public SlashCommandInteractionEvent slash;
		public ModalInteractionEvent modalEvent;
		public ButtonInteractionEvent knopf;

		public String antwort() throws InterruptedException {
			if (!erste.await(8, TimeUnit.SECONDS)) {
				throw new AssertionError("Der Befehl hat nie geantwortet (Nutzer sähe ewig „denkt nach …“)");
			}
			return antworten.get(antworten.size() - 1);
		}

		public MessageEmbed embed() throws InterruptedException {
			antwort();
			return embeds.get(embeds.size() - 1);
		}

		/** Text des Textfelds {@code id} im gesendeten Formular. */
		public String feld(String id) {
			for (var c : modal.getComponents()) {
				for (var k : c.getComponents()) {
					if (k instanceof net.dv8tion.jda.api.interactions.components.text.TextInput t
							&& t.getId().equals(id)) {
						return t.getValue();
					}
				}
			}
			throw new AssertionError("kein Feld " + id);
		}

		void aufnehmen(Object[] args) {
			for (Object a : args) {
				if (a instanceof MessageEmbed e) {
					embeds.add(e);
					antworten.add(e.getDescription());
				} else if (a instanceof MessageEmbed[] es) {
					for (MessageEmbed e : es) {
						embeds.add(e);
						antworten.add(e.getDescription());
					}
				}
			}
		}
	}

	/** Aktion (Reply/Edit), deren queue() die Antwort als abgeschickt zählt. */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static <T> T aktion(Class<T> typ, Lauf lauf) {
		return mock(typ, inv -> {
			String n = inv.getMethod().getName();
			if (n.equals("queue")) {
				lauf.erste.countDown();
				return null;
			}
			if (inv.getMethod().getReturnType().isAssignableFrom(typ)) {
				return inv.getMock();
			}
			return Answers.RETURNS_DEFAULTS.answer(inv);
		});
	}

	private static Object abfangen(org.mockito.invocation.InvocationOnMock inv, Lauf lauf) throws Throwable {
		String n = inv.getMethod().getName();
		if (n.equals("replyEmbeds") || n.equals("editOriginalEmbeds") || n.equals("sendMessageEmbeds")) {
			lauf.aufnehmen(inv.getArguments());
			return aktion((Class<?>) inv.getMethod().getReturnType(), lauf);
		}
		if (n.equals("replyModal")) {
			lauf.modal = inv.getArgument(0);
			return aktion((Class<?>) inv.getMethod().getReturnType(), lauf);
		}
		if (n.equals("deferReply") || n.equals("deferEdit")) {
			return mock(inv.getMethod().getReturnType(), Answers.RETURNS_SELF);
		}
		return Answers.RETURNS_DEFAULTS.answer(inv);
	}

	private static InteractionHook hook(Lauf lauf) {
		return mock(InteractionHook.class, inv -> abfangen(inv, lauf));
	}

	private static net.dv8tion.jda.api.entities.User nutzer(String id) {
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(id);
		return u;
	}

	/** Slash-Befehl von {@code userId} mit den Optionen (Name, Wert, ...). */
	public static Lauf befehl(String name, String userId, String... optionen) {
		Lauf lauf = new Lauf();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class, inv -> abfangen(inv, lauf));
		when(ev.getName()).thenReturn(name);
		var u = nutzer(userId);
		when(ev.getUser()).thenReturn(u);
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			OptionMapping o = mock(OptionMapping.class);
			final String wert = optionen[i + 1];
			when(o.getAsString()).thenReturn(wert);
			when(o.getAsInt()).thenAnswer(x -> Integer.parseInt(wert));
			when(ev.getOption(optionen[i])).thenReturn(o);
		}
		var h = hook(lauf);
		when(ev.getHook()).thenReturn(h);
		lauf.slash = ev;
		return lauf;
	}

	/** Abgeschicktes Formular {@code modalId} mit Feldwerten. */
	public static Lauf formular(String modalId, String userId, Map<String, String> felder) {
		Lauf lauf = new Lauf();
		ModalInteractionEvent ev = mock(ModalInteractionEvent.class, inv -> abfangen(inv, lauf));
		when(ev.getModalId()).thenReturn(modalId);
		var u = nutzer(userId);
		when(ev.getUser()).thenReturn(u);
		for (var e : felder.entrySet()) {
			ModalMapping m = mock(ModalMapping.class);
			when(m.getAsString()).thenReturn(e.getValue());
			when(ev.getValue(e.getKey())).thenReturn(m);
		}
		var h = hook(lauf);
		when(ev.getHook()).thenReturn(h);
		lauf.modalEvent = ev;
		return lauf;
	}

	public static Lauf knopf(String komponentenId, String userId) {
		Lauf lauf = new Lauf();
		ButtonInteractionEvent ev = mock(ButtonInteractionEvent.class, inv -> abfangen(inv, lauf));
		InteractionHook h = hook(lauf);
		when(ev.getComponentId()).thenReturn(komponentenId);
		var u = nutzer(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getHook()).thenReturn(h);
		when(ev.getInteraction()).thenAnswer(i -> {
			net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction ia = mock(net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction.class);
			when(ia.getHook()).thenReturn(h);
			return ia;
		});
		lauf.knopf = ev;
		return lauf;
	}
}
