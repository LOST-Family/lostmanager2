package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lostmanager.Bot;
import lostmanager.datawrapper.ListeningEvent;
import lostmanager.datawrapper.Player;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.KickpunktSchwelle;
import lostmanager.webserver.api.ManagementApiHandler;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.SelfUser;

/**
 * DM an den Spieler ab der Kickpunkt-Schwelle des Clans (util.KickpunktSchwelle): alle Schreibwege, Übergang,
 * genau einmal, Zurücksetzen, Ablauf/Zukunft, keine DM-Welle, Versandfehler. Wegwerf-Datenbank aus KpBasis,
 * DMs nur über eine Attrappe (nie echte DMs).
 */
class KickpunktDmTest extends KpBasis {

	static final String DM_ID = "930000000000000010";
	static final String DM_SPIELER = "#KPTDM1";
	static final String DM_SPIELER2 = "#KPTDM2";
	static final String DM_ID2 = "930000000000000011";

	/** Eingefangene DMs: Discord-ID und Text. */
	static final List<String[]> DMS = new CopyOnWriteArrayList<>();
	static volatile Throwable fehlerModus;

	static final String TOKEN = "wegwerf-token-kpdm";
	static HttpServer server;
	final HttpClient client = HttpClient.newHttpClient();
	JDA jdaVorher;

	@BeforeAll
	static void starten() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/manage/", new ManagementApiHandler(TOKEN));
		server.start();
	}

	@AfterAll
	static void stoppen() {
		server.stop(0);
		KickpunktSchwelle.setzeZustellerFuerTests(null);
	}

	@BeforeEach
	void dmAufbau() {
		KickpunktSchwelle.sicherstellen();
		DMS.clear();
		fehlerModus = null;
		KickpunktSchwelle.setzeZustellerFuerTests((id, text, ergebnis) -> {
			DMS.add(new String[] { id, text });
			ergebnis.accept(fehlerModus);
		});
		DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag LIKE '#KPT%'");
		spieler(DM_SPIELER, DM_ID, CLAN_A, "member");
		spieler(DM_SPIELER2, DM_ID2, CLAN_A, "member");
		schwelle(CLAN_A, 6);
		// Rundlauf hat schon einmal gelaufen (sonst merkt der erste nur still vor)
		lauf("now() - interval '10 minutes'");
		jdaVorher = Bot.getJda();
	}

	@AfterEach
	void dmAbbau() throws Exception {
		KickpunktSchwelle.versandAbwarten();
		DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag LIKE '#KPT%'");
		Bot.setJda(jdaVorher);
	}

	// ------------------------------------------------------------------ Hilfen

	static void schwelle(String clan, int s) {
		assertNotNull(DBUtil.executeUpdate("UPDATE clan_settings SET kickpoint_dm_threshold = ? WHERE clan_tag = ?", s, clan));
	}

	static void lauf(String ausdruck) {
		if (ausdruck == null) {
			DBUtil.executeUpdate("DELETE FROM kickpunkt_dm_lauf");
		} else {
			DBUtil.executeUpdate("INSERT INTO kickpunkt_dm_lauf (id, zuletzt) VALUES (1, " + ausdruck
					+ ") ON CONFLICT (id) DO UPDATE SET zuletzt = EXCLUDED.zuletzt");
		}
	}

	static String heute() {
		return LocalDate.now(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
	}

	static String tagIn(int tage) {
		return LocalDate.now(ZoneId.of("Europe/Berlin")).plusDays(tage).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
	}

	/** /kpadd über das Formular, wie Discord es abschickt. Liefert die Antwort des Befehls. */
	static String kpadd(String spieler, int menge, String grund) throws Exception {
		return kpadd(spieler, menge, grund, heute());
	}

	static String kpadd(String spieler, int menge, String grund, String datum) throws Exception {
		Lauf l = formular("kpadd", VIZE_A, Map.of("reason", grund, "amount", "" + menge, "date", datum, "tag", spieler));
		new kpadd().onModalInteraction(l.modalEvent);
		String a = l.antwort();
		KickpunktSchwelle.versandAbwarten();
		return a;
	}

	static long merker(String spieler) {
		return zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ?", spieler);
	}

	HttpResponse<String> post(String pfad, JSONObject rumpf) throws Exception {
		return client.send(HttpRequest.newBuilder(
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/manage/" + pfad))
				.header("Authorization", "Bearer " + TOKEN).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(rumpf.toString())).build(), HttpResponse.BodyHandlers.ofString());
	}

	static JSONObject j(Object... kv) {
		JSONObject o = new JSONObject();
		for (int i = 0; i < kv.length; i += 2) {
			o.put((String) kv[i], kv[i + 1]);
		}
		return o;
	}

	static List<String> dmsAn(String id) {
		List<String> l = new ArrayList<>();
		for (String[] d : DMS) {
			if (d[0].equals(id)) {
				l.add(d[1]);
			}
		}
		return l;
	}

	// ------------------------------------------------------------------ Übergang und genau einmal

	@Test
	void uebergangPerKpaddLoestGenauEineDmAus() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW vergessen", "3", "20");
		String a = kpadd(DM_SPIELER, 1, "Raid vergessen");
		assertTrue(a.contains("Der Kickpunkt wurde hinzugefügt"), a);
		assertEquals(1, DMS.size(), "genau eine DM beim Übergang 5 → 6");
		String text = DMS.get(0)[1];
		assertEquals(DM_ID, DMS.get(0)[0]);
		assertTrue(text.contains("Name KPTDM1"), text);
		assertTrue(text.contains("Kp Clan A"), text);
		assertTrue(text.contains("6 aktive Kickpunkte"), text);
		assertTrue(text.contains("Höchstzahl im Clan: 6"), text);
		assertTrue(text.contains("CW vergessen") && text.contains("Raid vergessen"), text);
		assertTrue(text.contains("läuft ab am"), text);
		assertTrue(text.contains("aktiver") && text.contains("Clanführung"), text);
		assertFalse(text.contains(VIZE_A), "nie, wer ihn eingetragen hat");
		assertTrue(text.length() <= 2000);

		// schon darüber: weiterer Kickpunkt → keine zweite DM
		kpadd(DM_SPIELER, 2, "Noch einer");
		assertEquals(1, DMS.size(), "kein Doppelversand");
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ? AND mit_dm AND zugestellt", DM_SPIELER));
	}

	@Test
	void unterDerSchwelleKeineDm() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 3, "CW", "1", "20");
		kpadd(DM_SPIELER, 2, "Raid");
		assertEquals(0, DMS.size());
		assertEquals(0, merker(DM_SPIELER));
	}

	@Test
	void merkerUeberstehtNeustart() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, DMS.size());
		// "Neustart": Rundlauf ohne jeden Zustand im Speicher, dann weiterer Kickpunkt
		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		kpadd(DM_SPIELER, 1, "Noch einer");
		assertEquals(1, DMS.size(), "Merker liegt in der Datenbank, nicht im Speicher");
	}

	@Test
	void zuruecksetzenNachLoeschenUndErneutGenauEine() throws Exception {
		long alt = kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, DMS.size());
		assertEquals(1, merker(DM_SPIELER));

		// /kpremove senkt auf 1 → Merker weg
		Lauf l = befehl("kpremove", VIZE_A, "id", "" + alt);
		new kpremove().onSlashCommandInteraction(l.slash);
		assertTrue(l.antwort().contains("gelöscht"), l.antworten.toString());
		assertEquals(0, merker(DM_SPIELER), "zurückgesetzt");

		kpadd(DM_SPIELER, 4, "Wieder");
		assertEquals(1, DMS.size(), "1 + 4 = 5 < 6");
		kpadd(DM_SPIELER, 1, "Und noch");
		assertEquals(2, DMS.size(), "neue Überschreitung → wieder genau eine DM");
	}

	@Test
	void gleichzeitigeVergabenGebenEineDm() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		ExecutorService pool = Executors.newFixedThreadPool(6);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> f = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			final int n = i;
			f.add(pool.submit(() -> {
				start.await();
				return KickpunktSchwelle.aendern(DM_SPIELER, () -> DBUtil.executeUpdate(
						"INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, created_at, expires_at, updated_at) "
								+ "VALUES (?, ?, now(), 1, ?, ?, now(), now() + interval '20 days', now())",
						DM_SPIELER, CLAN_A, "Parallel " + n, VIZE_A));
			}));
		}
		start.countDown();
		for (var x : f) {
			assertNotNull(x.get(20, TimeUnit.SECONDS));
		}
		pool.shutdown();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(11, zahl("SELECT sum(amount)::bigint FROM kickpoints WHERE player_tag = ?", DM_SPIELER));
		assertEquals(1, DMS.size(), "sechs gleichzeitige Vergaben, eine DM");
	}

	// ------------------------------------------------------------------ Ablauf und Zukunft

	@Test
	void abgelaufeneZaehlenNicht() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at, updated_at) VALUES (?, ?, now() - interval '40 days', 5, 'alt', ?, now(), "
				+ "now() - interval '1 day', now())", DM_SPIELER, CLAN_A, VIZE_A);
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(0, DMS.size(), "abgelaufene 5 zählen nicht");
	}

	@Test
	void vordatierterZaehltErstAbSeinemDatumImRundlauf() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 4, "CW", "1", "20");
		// Website: Kickpunkt mit Datum in drei Tagen
		HttpResponse<String> r = post("kickpoints/add",
				j("discordUserId", VIZE_A, "playerTag", DM_SPIELER, "reason", "Später", "amount", 3, "date", tagIn(3)));
		assertEquals(200, r.statusCode(), r.body());
		long id = new JSONObject(r.body()).getLong("kickpointId");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size(), "zählt erst ab seinem Datum");

		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size(), "Rundlauf vor dem Datum: nichts");

		// Zeit vergeht: das Datum ist seit dem letzten Rundlauf erreicht
		DBUtil.executeUpdate("UPDATE kickpoints SET date = now() - interval '1 minute', created_at = now() - interval '3 days' WHERE id = ?", id);
		lauf("now() - interval '10 minutes'");
		assertEquals(1, KickpunktSchwelle.rundlauf());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "Übergang durch Zeit → DM");
		assertTrue(DMS.get(0)[1].contains("Später"), DMS.get(0)[1]);

		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "nächster Rundlauf: kein Doppelversand");
	}

	@Test
	void ablaufImRundlaufSetztZurueck() throws Exception {
		long alt = kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, DMS.size());
		DBUtil.executeUpdate("UPDATE kickpoints SET expires_at = now() - interval '1 minute' WHERE id = ?", alt);
		KickpunktSchwelle.rundlauf();
		assertEquals(0, merker(DM_SPIELER), "Ablauf unter die Schwelle setzt zurück");
		kpadd(DM_SPIELER, 5, "Neu");
		assertEquals(2, DMS.size(), "danach wieder genau eine");
	}

	@Test
	void abgelaufenerMerkerOhneRundlaufGiltNichtMehr() throws Exception {
		long alt = kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, DMS.size());
		// abgelaufen, aber noch kein Rundlauf dazwischen: Merker ist veraltet
		DBUtil.executeUpdate("UPDATE kickpoints SET expires_at = now() - interval '1 minute' WHERE id = ?", alt);
		assertEquals(1, merker(DM_SPIELER));
		kpadd(DM_SPIELER, 5, "Neu");
		assertEquals(2, DMS.size(), "1 → 6 ist eine neue Überschreitung, auch ohne Rundlauf dazwischen");
	}

	@Test
	void ablaufUndVordatierterZwischenZweiRundlaeufenGibtNeueDm() throws Exception {
		long alt = kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, DMS.size());
		// seit dem Merker: der alte läuft ab (6 → 1), dann wird ein vordatierter über 5 aktiv (→ 6), kein Schreibzugriff
		DBUtil.executeUpdate("UPDATE kickpunkt_dm SET gesetzt_am = now() - interval '9 minutes' WHERE player_tag = ?", DM_SPIELER);
		DBUtil.executeUpdate("UPDATE kickpoints SET expires_at = now() - interval '5 minutes' WHERE id = ?", alt);
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at, updated_at) VALUES (?, ?, now() - interval '2 minutes', 5, 'Vordatiert', ?, "
				+ "now() - interval '3 days', now() + interval '20 days', now())", DM_SPIELER, CLAN_A, VIZE_A);
		DBUtil.executeUpdate("UPDATE kickpoints SET created_at = now() - interval '3 days' WHERE player_tag = ?", DM_SPIELER);
		lauf("now() - interval '10 minutes'");
		assertEquals(1, KickpunktSchwelle.rundlauf(), "Merker war veraltet: neue Überschreitung");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(2, DMS.size());
	}

	/** Prüfer-Befund C: /kpedit kürzt nach einem Ablauf einen alten Kickpunkt, der Spieler war nie unter der Schwelle. */
	@Test
	void nachgerechneterTiefstandNachKpeditGibtKeineZweiteDm() throws Exception {
		long a = kickpunkt(DM_SPIELER, CLAN_A, 1, "A", "1", "20");
		long b = kickpunkt(DM_SPIELER, CLAN_A, 3, "B", "1", "20");
		kickpunkt(DM_SPIELER, CLAN_A, 1, "C", "1", "20");
		kpadd(DM_SPIELER, 2, "D"); // 5 → 7
		assertEquals(1, DMS.size());
		DBUtil.executeUpdate("UPDATE kickpoints SET created_at = now() - interval '2 days' WHERE player_tag = ?", DM_SPIELER);
		DBUtil.executeUpdate("UPDATE kickpunkt_dm SET gesetzt_am = now() - interval '1 hour' WHERE player_tag = ?", DM_SPIELER);
		lauf("now() - interval '10 minutes'");
		// vor 7 min: A läuft ab (echt 7 → 6)
		DBUtil.executeUpdate("UPDATE kickpoints SET expires_at = now() - interval '7 minutes' WHERE id = ?", a);
		kpadd(DM_SPIELER, 1, "E"); // 6 → 7, Merker bleibt
		// /kpedit kürzt B von 3 auf 2 (echt 7 → 6)
		String datum = LocalDate.now(ZoneId.of("Europe/Berlin")).minusDays(1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
		Lauf l = formular("kpedit_" + b, VIZE_A, Map.of("reason", "B", "amount", "2", "date", datum));
		new kpedit().onModalInteraction(l.modalEvent);
		l.antwort();
		assertEquals(1, merker(DM_SPIELER));
		// nachgerechnet bei Ablauf von A: B=2 + C=1 + D=2 = 5 (E noch nicht da) – den Tiefstand gab es nie
		assertEquals(0, KickpunktSchwelle.rundlauf(), "keine zweite DM für einen nie dagewesenen Tiefstand");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size());
	}

	@Test
	void ablaufVorDemMerkerGibtKeineZweiteDm() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at, updated_at) VALUES (?, ?, now() - interval '2 days', 1, 'A', ?, "
				+ "now() - interval '2 days', now() - interval '8 minutes', now())", DM_SPIELER, CLAN_A, VIZE_A);
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at, updated_at) VALUES (?, ?, now() - interval '2 days', 4, 'B', ?, "
				+ "now() - interval '2 days', now() + interval '20 days', now())", DM_SPIELER, CLAN_A, VIZE_A);
		lauf("now() - interval '10 minutes'"); // damals 5, seit 8 min 4
		kpadd(DM_SPIELER, 2, "Raid"); // 4 → 6
		assertEquals(1, DMS.size());
		assertEquals(0, KickpunktSchwelle.rundlauf(), "der Tiefstand vor dem Merker gehört zu dieser Überschreitung");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size());
	}

	@Test
	void langeLueckeSeitDemLetztenRundlaufMerktNurVor() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 4, "CW", "1", "20");
		DBUtil.executeUpdate("INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, "
				+ "created_at, expires_at, updated_at) VALUES (?, ?, now() - interval '1 day', 3, 'Während Rückweg', ?, "
				+ "now() - interval '1 day', now() + interval '20 days', now())", DM_SPIELER, CLAN_A, VIZE_A);
		DBUtil.executeUpdate("UPDATE kickpoints SET created_at = now() - interval '1 day' WHERE player_tag = ?", DM_SPIELER);
		lauf("now() - interval '3 days'");
		assertEquals(0, KickpunktSchwelle.rundlauf(), "nach Tagen ohne Rundlauf keine verspätete Welle");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size());
		assertEquals(1, merker(DM_SPIELER));
	}

	@Test
	void nichtAbgeschickteDmWirdNachDemStartNachgeliefert() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 6, "CW", "1", "20");
		kickpunkt(DM_SPIELER2, CLAN_A, 6, "CW", "1", "20");
		DBUtil.executeUpdate("UPDATE kickpoints SET created_at = now() - interval '1 day' WHERE player_tag LIKE '#KPTDM%'");
		// Merker steht, Versand nie gelaufen (Neustart dazwischen); DM_SPIELER2: zu alt
		DBUtil.executeUpdate("INSERT INTO kickpunkt_dm (player_tag, clan_tag, schwelle, summe, mit_dm, gesetzt_am) VALUES (?, ?, 6, 6, true, now() - interval '3 minutes')",
				DM_SPIELER, CLAN_A);
		DBUtil.executeUpdate("INSERT INTO kickpunkt_dm (player_tag, clan_tag, schwelle, summe, mit_dm, gesetzt_am) VALUES (?, ?, 6, 6, true, now() - interval '2 hours')",
				DM_SPIELER2, CLAN_A);
		KickpunktSchwelle.neuerStartFuerTests();
		// nach dem Start gesetzt: DM dieses Prozesses ist unterwegs, nicht nachliefern
		spieler("#KPTDM3", "930000000000000012", CLAN_A, "member");
		kickpunkt("#KPTDM3", CLAN_A, 6, "CW", "1", "20");
		DBUtil.executeUpdate("INSERT INTO kickpunkt_dm (player_tag, clan_tag, schwelle, summe, mit_dm, gesetzt_am) VALUES (?, ?, 6, 6, true, now() + interval '1 second')",
				"#KPTDM3", CLAN_A);
		lauf("now() - interval '10 minutes'");
		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "nur die frische von vor dem Start wird nachgeliefert: " + DMS.size());
		assertEquals(DM_ID, DMS.get(0)[0]);
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ? AND zugestellt", DM_SPIELER));
		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "nur einmal je Start");
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	@Test
	void echterJdaWegSchicktOhneErwaehnungen() throws Exception {
		JDA jda = mock(JDA.class);
		var nutzer = mock(net.dv8tion.jda.api.entities.User.class);
		var kanal = mock(net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel.class);
		var nutzerHolen = mock(net.dv8tion.jda.api.requests.restaction.CacheRestAction.class);
		var kanalOeffnen = mock(net.dv8tion.jda.api.requests.restaction.CacheRestAction.class);
		var senden = mock(net.dv8tion.jda.api.requests.restaction.MessageCreateAction.class,
				org.mockito.Answers.RETURNS_SELF);
		List<Object> erwaehnungen = new CopyOnWriteArrayList<>();
		List<String> texte = new CopyOnWriteArrayList<>();
		when(jda.retrieveUserById(DM_ID)).thenReturn(nutzerHolen);
		when(nutzerHolen.flatMap(org.mockito.ArgumentMatchers.any())).thenAnswer(
				i -> ((java.util.function.Function) i.getArgument(0)).apply(nutzer));
		when(nutzer.openPrivateChannel()).thenReturn(kanalOeffnen);
		when(kanalOeffnen.flatMap(org.mockito.ArgumentMatchers.any())).thenAnswer(
				i -> ((java.util.function.Function) i.getArgument(0)).apply(kanal));
		when(kanal.sendMessage(org.mockito.ArgumentMatchers.any(CharSequence.class))).thenAnswer(i -> {
			texte.add(i.getArgument(0).toString());
			return senden;
		});
		when(senden.setAllowedMentions(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> {
			erwaehnungen.add(i.getArgument(0));
			return senden;
		});
		org.mockito.Mockito.doAnswer(i -> {
			((java.util.function.Consumer) i.getArgument(0)).accept(null);
			return null;
		}).when(senden).queue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
		Bot.setJda(jda);
		List<Throwable> ergebnis = new CopyOnWriteArrayList<>();
		KickpunktSchwelle.JDA_ZUSTELLER.senden(DM_ID, "Hallo <@1> @everyone", e -> ergebnis.add(e == null ? new Exception("ok") : e));
		assertEquals(List.of("Hallo <@1> @everyone"), texte);
		assertEquals(1, erwaehnungen.size());
		assertTrue(((java.util.Collection<?>) erwaehnungen.get(0)).isEmpty(), "keine Erwähnung erlaubt");
		assertEquals("ok", ergebnis.get(0).getMessage());

		Bot.setJda(null);
		ergebnis.clear();
		KickpunktSchwelle.JDA_ZUSTELLER.senden(DM_ID, "x", ergebnis::add);
		assertTrue(ergebnis.get(0) instanceof IllegalStateException, "ohne JDA: Fehler statt Absturz");
	}

	// ------------------------------------------------------------------ keine DM-Welle

	@Test
	void ersterRundlaufMerktNurVor() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 8, "CW", "1", "20");
		kickpunkt(DM_SPIELER2, CLAN_A, 7, "CW", "1", "20");
		lauf(null);
		assertEquals(0, KickpunktSchwelle.rundlauf());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size(), "erster Rundlauf nach der Auslieferung: keine Welle");
		assertEquals(1, merker(DM_SPIELER));
		assertEquals(1, merker(DM_SPIELER2));
		assertEquals(0, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag LIKE '#KPT%' AND mit_dm"));
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm_lauf"));
	}

	@Test
	void einschaltenPerClanconfigOhneWelle() throws Exception {
		schwelle(CLAN_A, 0);
		kickpunkt(DM_SPIELER, CLAN_A, 8, "CW", "1", "20");
		Lauf l = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "30", "max", "9", "wins", "80", "dm", "6"));
		new clanconfig().onModalInteraction(l.modalEvent);
		String a = l.antwort();
		assertTrue(a.contains("DM an Spieler ab: 6 Kickpunkten"), a);
		assertTrue(a.contains("1 Spieler liegen schon darüber"), a);
		assertEquals(6, KickpunktSchwelle.schwelle(CLAN_A));
		assertEquals(1, merker(DM_SPIELER));
		KickpunktSchwelle.rundlauf();
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(0, DMS.size(), "wer beim Einschalten schon darüber lag, bekommt keine");
	}

	@Test
	void senkenPerWebsiteOhneWelleUndAnhebenSetztZurueck() throws Exception {
		schwelle(CLAN_A, 10);
		kickpunkt(DM_SPIELER, CLAN_A, 7, "CW", "1", "20");
		HttpResponse<String> r = post("clanconfig", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80, "kickpointDmThreshold", 6));
		assertEquals(200, r.statusCode(), r.body());
		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size(), "Senken 10 → 6 bei 7: keine DM");
		assertEquals(1, merker(DM_SPIELER));

		r = post("clanconfig", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80, "kickpointDmThreshold", 9));
		assertEquals(200, r.statusCode(), r.body());
		assertEquals(0, merker(DM_SPIELER), "Anheben auf 9 bei 7: Merker weg");
		HttpResponse<String> a = post("kickpoints/add",
				j("discordUserId", VIZE_A, "playerTag", DM_SPIELER, "reason", "Web", "amount", 2, "date", heute()));
		assertEquals(200, a.statusCode());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "7 → 9 über die Website: DM");
	}

	@Test
	void ausGibtNieEineDm() throws Exception {
		schwelle(CLAN_A, 0);
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 10, "Viel");
		KickpunktSchwelle.rundlauf();
		KickpunktSchwelle.versandAbwarten();
		assertEquals(0, DMS.size());
		assertEquals(0, merker(DM_SPIELER));
	}

	@Test
	void ausschaltenLoeschtMerker() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		kpadd(DM_SPIELER, 1, "Raid");
		assertEquals(1, merker(DM_SPIELER));
		schwelle(CLAN_A, 0);
		assertEquals(0, KickpunktSchwelle.schwelleGesetzt(CLAN_A));
		assertEquals(0, merker(DM_SPIELER));
	}

	// ------------------------------------------------------------------ übrige Schreibwege

	@Test
	void kpeditUeberDieSchwelleLoestAus() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 4, "CW", "1", "20");
		long id = kickpunkt(DM_SPIELER, CLAN_A, 1, "Raid", "1", "20");
		String datum = LocalDate.now(ZoneId.of("Europe/Berlin")).minusDays(1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
		Lauf l = formular("kpedit_" + id, VIZE_A, Map.of("reason", "Raid", "amount", "3", "date", datum));
		new kpedit().onModalInteraction(l.modalEvent);
		assertTrue(l.antwort().contains("bearbeitet"), l.antworten.toString());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "4 + 3 = 7 per /kpedit");

		// und zurück unter die Schwelle
		l = formular("kpedit_" + id, VIZE_A, Map.of("reason", "Raid", "amount", "1", "date", datum));
		new kpedit().onModalInteraction(l.modalEvent);
		l.antwort();
		assertEquals(0, merker(DM_SPIELER), "/kpedit zurück auf 5 setzt zurück");
	}

	@Test
	void kpeditInDieZukunftSetztZurueck() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		long id = kickpunkt(DM_SPIELER, CLAN_A, 1, "Raid", "1", "20");
		// direkt in die DB geschrieben (an jedem Befehl vorbei): der Rundlauf erkennt den Übergang
		assertEquals(1, KickpunktSchwelle.rundlauf());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size());
		assertEquals(1, merker(DM_SPIELER));
		Lauf l = formular("kpedit_" + id, VIZE_A, Map.of("reason", "Raid", "amount", "1", "date", tagIn(5)));
		new kpedit().onModalInteraction(l.modalEvent);
		l.antwort();
		assertEquals(0, merker(DM_SPIELER), "vordatiert zählt nicht mehr: 5 < 6, Merker weg");
		assertEquals(1, DMS.size());
	}

	@Test
	void websiteBearbeitenUndLoeschen() throws Exception {
		kickpunkt(DM_SPIELER, CLAN_A, 4, "CW", "1", "20");
		long id = kickpunkt(DM_SPIELER, CLAN_A, 1, "Raid", "1", "20");
		String datum = LocalDate.now(ZoneId.of("Europe/Berlin")).minusDays(1).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
		HttpResponse<String> r = post("kickpoints/edit",
				j("discordUserId", VIZE_A, "id", id, "reason", "Raid", "amount", 2, "date", datum));
		assertEquals(200, r.statusCode(), r.body());
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size(), "Website-Bearbeiten 4 + 2 = 6");
		r = post("kickpoints/remove", j("discordUserId", VIZE_A, "id", id));
		assertEquals(200, r.statusCode(), r.body());
		assertEquals(0, merker(DM_SPIELER), "Website-Löschen setzt zurück");
	}

	@Test
	void listeningEventAutomatikLoestAus() throws Exception {
		JDA jda = mock(JDA.class);
		SelfUser self = mock(SelfUser.class);
		when(self.getId()).thenReturn("4200000000000000001");
		when(jda.getSelfUser()).thenReturn(self);
		Bot.setJda(jda);
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, "
				+ "player_tag text NOT NULL UNIQUE, start_date timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
				+ "end_date timestamp, reason text, created_by_discord_id text NOT NULL, "
				+ "created_at timestamp DEFAULT CURRENT_TIMESTAMP, receive_pings boolean DEFAULT false)");
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		ListeningEvent e = new ListeningEvent(987654321L).setClanTag(CLAN_A).setActionValues(new ArrayList<>());
		Method m = ListeningEvent.class.getDeclaredMethod("addKickpointForPlayer", Player.class, String.class);
		m.setAccessible(true);
		m.invoke(e, new Player(DM_SPIELER), "CW-Angriffe verpasst");
		KickpunktSchwelle.versandAbwarten();
		assertEquals(6, zahl("SELECT sum(amount)::bigint FROM kickpoints WHERE player_tag = ?", DM_SPIELER));
		assertEquals(1, DMS.size(), "Automatik 5 → 6");
		assertTrue(DMS.get(0)[1].contains("CW\\-Angriffe verpasst"), DMS.get(0)[1]); // Markdown entschärft, Discord zeigt „CW-Angriffe“
		assertFalse(DMS.get(0)[1].contains("4200000000000000001"), "Bot-ID als Ersteller steht nicht drin");
	}

	/**
	 * Quelltext-Probe: jeder Schreibzugriff auf die Tabelle kickpoints in src/main steht in einem
	 * KickpunktSchwelle.aendern(...) – ein neuer Weg daran vorbei fiele hier auf.
	 */
	@Test
	void alleSchreibwegeLaufenUeberDieGemeinsameStelle() throws Exception {
		Pattern schreiben = Pattern.compile("(INSERT INTO|UPDATE|DELETE FROM)\\s+kickpoints\\b", Pattern.CASE_INSENSITIVE);
		int gefunden = 0;
		List<String> ohne = new ArrayList<>();
		try (Stream<Path> s = Files.walk(Path.of("src/main/java"))) {
			for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
				if (p.endsWith("KickpunktSchwelle.java")) {
					continue;
				}
				List<String> zeilen = Files.readAllLines(p);
				for (int i = 0; i < zeilen.size(); i++) {
					Matcher mm = schreiben.matcher(zeilen.get(i));
					if (mm.find()) {
						gefunden++;
						boolean drin = false;
						for (int k = Math.max(0, i - 8); k <= i; k++) {
							if (zeilen.get(k).contains("KickpunktSchwelle.aendern(")) {
								drin = true;
							}
						}
						if (!drin) {
							ohne.add(p.getFileName() + ":" + (i + 1));
						}
					}
				}
			}
		}
		assertTrue(gefunden >= 9, "erwartet: 3× INSERT, 4× UPDATE, 2× DELETE, gefunden " + gefunden);
		assertEquals(List.of(), ohne, "Schreibzugriffe an KickpunktSchwelle vorbei");
	}

	// ------------------------------------------------------------------ Versandfehler

	@Test
	void geschlosseneDmsLassenDenKickpunktUnberuehrt() throws Exception {
		fehlerModus = new RuntimeException("Cannot send messages to this user");
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		String a = kpadd(DM_SPIELER, 1, "Raid");
		assertTrue(a.contains("Der Kickpunkt wurde hinzugefügt"), a);
		assertEquals(6, zahl("SELECT sum(amount)::bigint FROM kickpoints WHERE player_tag = ?", DM_SPIELER));
		assertEquals(1, DMS.size(), "einmal versucht");
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ? AND zugestellt = false", DM_SPIELER));
		fehlerModus = null;
		kpadd(DM_SPIELER, 1, "Noch");
		assertEquals(1, DMS.size(), "kein neuer Versuch bei jedem weiteren Kickpunkt");
	}

	@Test
	void ohneVerknuepftenNutzerNurLogzeile() throws Exception {
		kickpunkt(SPIELER_A, CLAN_A, 5, "CW", "1", "20");
		String a = kpadd(SPIELER_A, 1, "Raid");
		assertTrue(a.contains("Der Kickpunkt wurde hinzugefügt"), a);
		assertEquals(0, DMS.size(), "niemand zum Anschreiben");
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ? AND zugestellt = false", SPIELER_A));
	}

	@Test
	void zustellerWirftBerührtNichts() throws Exception {
		KickpunktSchwelle.setzeZustellerFuerTests((id, text, ergebnis) -> {
			throw new IllegalStateException("Discord weg");
		});
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		String a = kpadd(DM_SPIELER, 1, "Raid");
		assertTrue(a.contains("Der Kickpunkt wurde hinzugefügt"), a);
		assertEquals(1, zahl("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ? AND zugestellt = false", DM_SPIELER));
	}

	@Test
	void versandBlockiertDenBefehlNicht() throws Exception {
		CountDownLatch frei = new CountDownLatch(1);
		CountDownLatch drin = new CountDownLatch(1);
		KickpunktSchwelle.setzeZustellerFuerTests((id, text, ergebnis) -> {
			drin.countDown();
			try {
				frei.await(20, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			DMS.add(new String[] { id, text });
			ergebnis.accept(null);
		});
		kickpunkt(DM_SPIELER, CLAN_A, 5, "CW", "1", "20");
		try {
			Lauf l = formular("kpadd", VIZE_A, Map.of("reason", "Raid", "amount", "1", "date", heute(), "tag", DM_SPIELER));
			new kpadd().onModalInteraction(l.modalEvent);
			assertTrue(l.antwort().contains("Der Kickpunkt wurde hinzugefügt"), "Antwort, obwohl Discord hängt");
			assertTrue(drin.await(10, TimeUnit.SECONDS), "Versand läuft nebenher");
			assertEquals(0, DMS.size());
		} finally {
			frei.countDown();
		}
		KickpunktSchwelle.versandAbwarten();
		assertEquals(1, DMS.size());
	}

	// ------------------------------------------------------------------ Einstellung

	@Test
	void clanconfigFormularZeigtUndPrueftDieSchwelle() throws Exception {
		Lauf l = befehl("clanconfig", VIZE_A, "clan", CLAN_A);
		new clanconfig().onSlashCommandInteraction(l.slash);
		assertNotNull(l.modal, l.antworten.toString());
		assertEquals("6", l.feld("dm"));
		assertEquals(4, l.modal.getComponents().size());

		Lauf falsch = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "30", "max", "6", "wins", "80", "dm", "-2"));
		new clanconfig().onModalInteraction(falsch.modalEvent);
		assertTrue(falsch.antwort().contains("DM-Schwelle"), falsch.antworten.toString());
		assertEquals(6, KickpunktSchwelle.schwelle(CLAN_A));

		Lauf leer = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "30", "max", "6", "wins", "80", "dm", " "));
		new clanconfig().onModalInteraction(leer.modalEvent);
		assertTrue(leer.antwort().contains("DM an Spieler ab: aus"), leer.antworten.toString());
		assertEquals(0, KickpunktSchwelle.schwelle(CLAN_A));

		// Formular von vor der Auslieferung (ohne Feld "dm"): Schwelle bleibt, wie sie ist
		schwelle(CLAN_A, 7);
		Lauf alt = formular("clanconfig_" + CLAN_A, VIZE_A, Map.of("days", "30", "max", "6", "wins", "80"));
		new clanconfig().onModalInteraction(alt.modalEvent);
		assertTrue(alt.antwort().contains("DM an Spieler ab: 7"), alt.antworten.toString());
		assertEquals(7, KickpunktSchwelle.schwelle(CLAN_A));
	}

	@Test
	void clanconfigOhneRechtAendertNichts() throws Exception {
		Lauf l = befehl("clanconfig", VIZE_B, "clan", CLAN_A);
		new clanconfig().onSlashCommandInteraction(l.slash);
		assertNull(l.modal, "Vize eines anderen Clans bekommt kein Formular");
		assertTrue(l.antwort().contains("Vize"));
		HttpResponse<String> r = post("clanconfig", j("discordUserId", VIZE_B, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80, "kickpointDmThreshold", 1));
		assertEquals(403, r.statusCode());
		assertEquals(6, KickpunktSchwelle.schwelle(CLAN_A));
	}

	@Test
	void websiteClanconfigFeldOptionalUndGeprueft() throws Exception {
		HttpResponse<String> r = post("clanconfig", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80));
		assertEquals(200, r.statusCode(), r.body());
		assertEquals(6, KickpunktSchwelle.schwelle(CLAN_A), "ohne Feld bleibt die Schwelle");
		assertEquals(400, post("clanconfig", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80, "kickpointDmThreshold", -1)).statusCode());
		assertEquals(400, post("clanconfig", j("discordUserId", VIZE_A, "clanTag", CLAN_A, "maxKickpoints", 9,
				"kickpointsExpireAfterDays", 30, "minSeasonWins", 80, "kickpointDmThreshold", "sechs")).statusCode());
		assertEquals(6, KickpunktSchwelle.schwelle(CLAN_A));
	}

	@Test
	void alterCodeOhneSpalteLaeuftWeiter() {
		// KpBasis legt clan_settings mit dem alten INSERT (ohne neue Spalte) an: Vorgabe 0 = aus
		assertEquals(0, KickpunktSchwelle.schwelle(CLAN_B));
		assertEquals("0", DBUtil.getValueFromSQL(
				"SELECT column_default FROM information_schema.columns WHERE table_name = 'clan_settings' AND column_name = 'kickpoint_dm_threshold'",
				String.class));
	}

	// ------------------------------------------------------------------ Text

	@Test
	void textBleibtUnterDerGrenzeAuchBeiVielenLangenGruenden() {
		List<KickpunktSchwelle.Punkt> viele = new ArrayList<>();
		var jetzt = java.time.OffsetDateTime.now();
		for (int i = 0; i < 80; i++) {
			viele.add(new KickpunktSchwelle.Punkt("Grund " + i + " " + "x".repeat(90), 1, jetzt, jetzt.plusDays(30)));
		}
		String t = KickpunktSchwelle.text("Spieler", "#ABC", "LOST 6", 80, 9L, viele);
		assertTrue(t.length() <= 2000, "Länge " + t.length());
		assertTrue(t.contains("weitere"), t);
		assertTrue(t.endsWith("Clanführung."), "Schluss bleibt erhalten");

		String riesig = KickpunktSchwelle.text("N".repeat(5000), "#ABC", "LOST 6", 6, 9L, viele);
		assertTrue(riesig.length() <= 2000);
	}

	@Test
	void textEntschaerftMarkdownUndSagtEinzahl() {
		var jetzt = java.time.OffsetDateTime.now();
		String t = KickpunktSchwelle.text("**fett**_x", "#ABC", "LOST`6", 1, null,
				List.of(new KickpunktSchwelle.Punkt("~~weg~~ <@123>", 1, jetzt, jetzt.plusDays(3))));
		assertTrue(t.contains("\\*\\*fett\\*\\*\\_x"), t);
		assertTrue(t.contains("LOST\\`6"), t);
		assertTrue(t.contains("\\~\\~weg\\~\\~"), t);
		assertTrue(t.contains("<@123\\>"), "Erwähnung im Grund ist entschärft: " + t);
		assertTrue(t.contains("1 aktiven Kickpunkt"), t);
		assertTrue(t.contains("1 Punkt,"), t);
		assertFalse(t.contains("Höchstzahl"), "ohne Höchstzahl keine Angabe");
	}
}
