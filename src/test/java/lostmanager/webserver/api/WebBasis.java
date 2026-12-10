package lostmanager.webserver.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import lostmanager.Bot;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;

/**
 * Gemeinsamer Unterbau der Web-Tests (10.12.2026): Wegwerf-Datenbank, Testdaten mit eigenen
 * Kennungen (Clans #RJC2P8/#RJC2P9, Spieler #WB…, Nutzer 93…), HTTP-Hilfen.
 * Alle Daten werden vorher und nachher gelöscht.
 */
abstract class WebBasis {

	static final String TOKEN = "wegwerf-token-web-tests";
	static final String CLAN_A = "#RJC2P8"; // gueltiger Tag (Alphabet), wird mit/ohne # normalisiert
	static final String CLAN_B = "#RJC2P9";
	static final String ADMIN = "930000000000000001";
	static final String ANFUEHRER = "930000000000000002";
	static final String VIZE = "930000000000000003";
	static final String MITGLIED = "930000000000000004";
	static final String VIZE_B = "930000000000000005";
	static final String FREI = "930000000000000006";
	static final String UNBEKANNT = "930000000000000099";
	static final String P_ANFUEHRER = "#WBP1";
	static final String P_VIZE = "#WBP2";
	static final String P_MITGLIED = "#WBP3";
	static final String P_VIZE_B = "#WBP4";
	static final String P_FREI = "#WBP5";
	static final String P_B_MITGLIED = "#WBP6";

	static final HttpClient CLIENT = HttpClient.newHttpClient();

	static final String GUILD = "930000000000009999";
	static final String ROLLE_MITGLIED_A = "930000000000000101";
	static final String ROLLE_ELDER_A = "930000000000000102";
	static final String ROLLE_EX = "930000000000000999";

	static com.sun.net.httpserver.HttpServer cocAttrappe;

	/** CoC-API-Attrappe auf freiem Port (Test-Naht ApiUtil.setzeBasisUrlFuerTests): antwortet auf alles mit 404, sofort. */
	static synchronized void cocAttrappeStarten() {
		if (cocAttrappe != null) {
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + cocAttrappe.getAddress().getPort() + "/v1");
			return;
		}
		try {
			cocAttrappe = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
			cocAttrappe.createContext("/", ex -> {
				ex.sendResponseHeaders(404, -1);
				ex.close();
			});
			cocAttrappe.start();
			// Freier Port und Umlenkung über die Test-Naht: nie die echte API, unabhängig von COC_API_BASE_URL.
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + cocAttrappe.getAddress().getPort() + "/v1");
		} catch (java.io.IOException e) {
			// Port belegt: dann nur langsamer, nie die echte API
		}
	}

	/** Alle Rollenaenderungen der Discord-Attrappe als "+ user rolle" / "- user rolle". */
	static final List<String> AENDERUNGEN = new CopyOnWriteArrayList<>();
	/** Rollen des Discord-Mitglieds der Attrappe, je Nutzer-ID. */
	static final java.util.Map<String, Member> MITGLIEDER = new java.util.HashMap<>();
	static final java.util.Map<String, Role> ROLLEN = new java.util.HashMap<>();

	/** Setzt eine JDA-Attrappe samt Gilde; Mitglieder nur fuer die Nutzer in MITGLIEDER. */
	@SuppressWarnings("unchecked")
	static void discordAttrappe() {
		AENDERUNGEN.clear();
		MITGLIEDER.clear();
		ROLLEN.clear();
		for (String id : new String[] { ROLLE_MITGLIED_A, ROLLE_ELDER_A, ROLLE_EX }) {
			Role r = mock(Role.class);
			when(r.getId()).thenReturn(id);
			ROLLEN.put(id, r);
		}
		Guild g = mock(Guild.class);
		// wie JDA: leere oder nicht numerische ID wirft
		when(g.getRoleById(any(String.class))).thenAnswer(i -> {
			String id = i.getArgument(0, String.class);
			if (id == null || !id.matches("\\d{1,20}")) {
				throw new IllegalArgumentException("ungueltige ID: " + id);
			}
			return ROLLEN.get(id);
		});
		when(g.getMemberById(any(String.class))).thenAnswer(i -> MITGLIEDER.get(i.getArgument(0, String.class)));
		when(g.addRoleToMember(any(Member.class), any(Role.class))).thenAnswer(i -> {
			Member m = i.getArgument(0);
			Role r = i.getArgument(1);
			AuditableRestAction<Void> a = mock(AuditableRestAction.class);
			org.mockito.Mockito.doAnswer(x -> {
				AENDERUNGEN.add("+ " + m.getId() + " " + r.getId());
				m.getRoles().add(r);
				return null;
			}).when(a).queue();
			return a;
		});
		when(g.removeRoleFromMember(any(Member.class), any(Role.class))).thenAnswer(i -> {
			Member m = i.getArgument(0);
			Role r = i.getArgument(1);
			AuditableRestAction<Void> a = mock(AuditableRestAction.class);
			org.mockito.Mockito.doAnswer(x -> {
				AENDERUNGEN.add("- " + m.getId() + " " + r.getId());
				m.getRoles().remove(r);
				return null;
			}).when(a).queue();
			return a;
		});
		when(g.retrieveMemberById(any(String.class))).thenAnswer(i -> {
			Member m = MITGLIEDER.get(i.getArgument(0, String.class));
			CacheRestAction<Member> a = mock(CacheRestAction.class);
			when(a.submit()).thenReturn(m != null ? CompletableFuture.completedFuture(m)
					: CompletableFuture.failedFuture(new RuntimeException("Unknown Member")));
			return a;
		});
		JDA jda = mock(JDA.class);
		when(jda.getGuildById(any(String.class))).thenAnswer(i -> GUILD.equals(i.getArgument(0)) ? g : null);
		Bot.setJda(jda);
		Bot.guild_id = GUILD;
		Bot.exmember_roleid = ROLLE_EX;
	}

	static Member mitglied(String userId, String... rollenIds) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(userId);
		when(m.getEffectiveName()).thenReturn("Nick" + userId.substring(15));
		List<Role> liste = new ArrayList<>();
		for (String id : rollenIds) {
			liste.add(ROLLEN.get(id));
		}
		when(m.getRoles()).thenReturn(liste);
		MITGLIEDER.put(userId, m);
		return m;
	}

	static void discordWeg() {
		Bot.setJda(null);
	}

	/** Verbindung zur Wegwerf-DB schliessen: spaeter laufende Tests (andere Tabellen/Zustand) sollen frisch verbinden. */
	static void trennen() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	static boolean db() {
		return VerwaltungsWegHttpTest.verbinden();
	}

	static void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM kickpoints WHERE player_tag LIKE '#WB%'");
		DBUtil.executeUpdate("DELETE FROM kickpoint_reasons WHERE clan_tag IN (?, ?)", CLAN_A, CLAN_B);
		DBUtil.executeUpdate("DELETE FROM clan_settings WHERE clan_tag IN (?, ?)", CLAN_A, CLAN_B);
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag LIKE '#WB%'");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag LIKE '#WB%'");
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#WB%'");
		DBUtil.executeUpdate("DELETE FROM listening_events WHERE clan_tag IN (?, ?)", CLAN_A, CLAN_B);
		DBUtil.executeUpdate("DELETE FROM sideclans WHERE clan_tag LIKE '#WB%'");
		DBUtil.executeUpdate("DELETE FROM guilds WHERE clan_tag IN (?, ?)", CLAN_A, CLAN_B);
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag IN (?, ?)", CLAN_A, CLAN_B);
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id LIKE '93%'");
	}

	static void aufbauen() {
		cocAttrappeStarten();
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, "
				+ "player_tag text NOT NULL UNIQUE, start_date timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
				+ "end_date timestamp, reason text, created_by_discord_id text NOT NULL, "
				+ "created_at timestamp DEFAULT CURRENT_TIMESTAMP, receive_pings boolean DEFAULT false)");
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index, badgeurl, description) VALUES (?, 'Web Eins', 1, 'http://b/1', 'Beschr')",
				CLAN_A);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Web Zwei', 2)", CLAN_B);
		DBUtil.executeUpdate("INSERT INTO clan_settings (clan_tag, max_kickpoints, min_season_wins, kickpoints_expire_after_days) VALUES (?, 6, 80, 45)",
				CLAN_A);
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('Zu spaet', ?, 2)", CLAN_A);
		user(ADMIN, true);
		for (String u : new String[] { ANFUEHRER, VIZE, MITGLIED, VIZE_B, FREI }) {
			user(u, false);
		}
		spieler(P_ANFUEHRER, ANFUEHRER, CLAN_A, "leader");
		spieler(P_VIZE, VIZE, CLAN_A, "coLeader");
		spieler(P_MITGLIED, MITGLIED, CLAN_A, "member");
		spieler(P_VIZE_B, VIZE_B, CLAN_B, "coLeader");
		spieler(P_FREI, FREI, null, null);
		spieler(P_B_MITGLIED, MITGLIED, CLAN_B, "member");
	}

	static void user(String id, boolean admin) {
		DBUtil.executeUpdate("INSERT INTO users (discord_id, name, is_admin) VALUES (?, ?, ?)", id, "N" + id.substring(15),
				admin);
	}

	static void spieler(String tag, String discordId, String clan, String rolle) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, ?, 15)", tag,
				discordId, "Name " + tag);
		if (clan != null) {
			DBUtil.executeUpdate(
					"INSERT INTO clan_members (player_tag, clan_tag, clan_role, joined_at) VALUES (?, ?, ?, NOW())", tag,
					clan, rolle);
		}
	}

	static String rolleVon(String tag) {
		return DBUtil.getValueFromSQL("SELECT clan_role FROM clan_members WHERE player_tag = ?", String.class, tag);
	}

	static String clanVon(String tag) {
		return DBUtil.getValueFromSQL("SELECT clan_tag FROM clan_members WHERE player_tag = ?", String.class, tag);
	}

	static long anzahl(String sql, Object... p) {
		Long n = DBUtil.getValueFromSQL(sql, Long.class, p);
		return n == null ? -1 : n;
	}

	static HttpResponse<String> senden(HttpRequest.Builder b) throws Exception {
		return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
	}

	static HttpRequest.Builder anfrage(int port, String pfad) {
		return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pfad));
	}
}
