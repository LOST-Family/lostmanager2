package lostmanager.testhilfe;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Answers;
import org.mockito.Mockito;

import com.sun.net.httpserver.HttpServer;

import lostmanager.Bot;
import lostmanager.datawrapper.F2PCwlNachtragTest;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageCreateAction;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;

/**
 * Gemeinsamer Unterbau der Rollen-Tests: Wegwerf-Datenbank (nie die echte), Attrappen
 * für JDA/Guild/Member/Role, die jede vergebene und genommene Rolle aufschreiben, und
 * ein Slash-Befehl-Ereignis, das die Antwort des Befehls einfängt. Die CoC-API ist
 * auf einen lokalen Server umgelenkt (tests-rollen.sh), der überall 404 liefert.
 */
public abstract class RollenBasis {

	public static final String GUILD = "9100000000000000001";
	public static final String ROLLE_MEMBER_1 = "9100000000000000101";
	public static final String ROLLE_ELDER_1 = "9100000000000000102";
	public static final String ROLLE_MEMBER_2 = "9100000000000000201";
	public static final String ROLLE_ELDER_2 = "9100000000000000202";
	public static final String ROLLE_EXMEMBER = "9100000000000000999";
	public static final String CLAN1 = "#RTCLAN1";
	public static final String CLAN2 = "#RTCLAN2";

	private static HttpServer api;
	/** Antworten der CoC-API-Attrappe: Pfad (z. B. "/clans/#RTCLAN1") -> JSON; sonst 404. */
	public static final java.util.concurrent.ConcurrentHashMap<String, String> API = new java.util.concurrent.ConcurrentHashMap<>();

	/** Alle Aufrufe von addRoleToMember/removeRoleFromMember als „+ userId roleId“ / „- userId roleId“. */
	public final List<String> rollenAenderungen = new CopyOnWriteArrayList<>();
	public Guild guild;
	public final java.util.Map<String, Member> mitglieder = new java.util.HashMap<>();
	public final java.util.Map<String, Role> rollen = new java.util.HashMap<>();

	private static synchronized void apiAttrappe() {
		if (api != null) {
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + api.getAddress().getPort() + "/v1");
			return;
		}
		try {
			api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			api.createContext("/", ex -> {
				String antwort = API.get(ex.getRequestURI().getPath().replaceFirst("^/v1", ""));
				if (antwort == null) {
					ex.sendResponseHeaders(404, -1);
				} else {
					byte[] b = antwort.getBytes(java.nio.charset.StandardCharsets.UTF_8);
					ex.getResponseHeaders().add("Content-Type", "application/json");
					ex.sendResponseHeaders(200, b.length);
					ex.getResponseBody().write(b);
				}
				ex.close();
			});
			api.setExecutor(null);
			api.start();
			// Freier Port und Umlenkung über die Test-Naht: nie die echte API, unabhängig von COC_API_BASE_URL.
			lostmanager.apiutil.ApiUtil.setzeBasisUrlFuerTests("http://127.0.0.1:" + api.getAddress().getPort() + "/v1");
		} catch (java.io.IOException e) {
			// Port belegt: die Befehle fallen beim Clan-Namen auf die Datenbank zurück, nur langsamer.
		}
	}

	@BeforeEach
	public void rollenAufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		apiAttrappe();
		API.clear();
		// Andere Tests der Suite löschen member_signoffs in der gemeinsamen Wegwerf-DB: Tabelle (Aufbau wie
		// in der echten Datenbank, pg_dump -s vom 10.12.2026) notfalls neu anlegen.
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, "
				+ "player_tag text NOT NULL UNIQUE, start_date timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
				+ "end_date timestamp, reason text, created_by_discord_id text NOT NULL, "
				+ "created_at timestamp DEFAULT CURRENT_TIMESTAMP, receive_pings boolean DEFAULT false)");
		aufraeumen();
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Testclan Eins', 1)", CLAN1);
		DBUtil.executeUpdate("INSERT INTO clans (tag, name, index) VALUES (?, 'Testclan Zwei', 2)", CLAN2);
		DBUtil.executeUpdate(
				"INSERT INTO guilds (guild_id, clan_tag, leader_role_id, co_leader_role_id, elder_role_id, member_role_id) VALUES (?, ?, ?, ?, ?, ?)",
				GUILD, CLAN1, "9100000000000000103", "9100000000000000104", ROLLE_ELDER_1, ROLLE_MEMBER_1);
		DBUtil.executeUpdate(
				"INSERT INTO guilds (guild_id, clan_tag, leader_role_id, co_leader_role_id, elder_role_id, member_role_id) VALUES (?, ?, ?, ?, ?, ?)",
				GUILD, CLAN2, "9100000000000000203", "9100000000000000204", ROLLE_ELDER_2, ROLLE_MEMBER_2);

		rollenAenderungen.clear();
		mitglieder.clear();
		rollen.clear();
		for (String id : new String[] { ROLLE_MEMBER_1, ROLLE_ELDER_1, ROLLE_MEMBER_2, ROLLE_ELDER_2, ROLLE_EXMEMBER,
				"9100000000000000103", "9100000000000000104", "9100000000000000203", "9100000000000000204" }) {
			Role r = mock(Role.class);
			when(r.getId()).thenReturn(id);
			when(r.getAsMention()).thenReturn("<@&" + id + ">");
			rollen.put(id, r);
		}
		guild = mock(Guild.class);
		// wie JDA: leere oder nicht numerische ID wirft statt null zu liefern
		when(guild.getRoleById(any(String.class))).thenAnswer(i -> {
			String id = i.getArgument(0, String.class);
			if (id == null || !id.matches("\\d{1,20}")) {
				throw new IllegalArgumentException("ungueltige ID: " + id);
			}
			return rollen.get(id);
		});
		when(guild.getMemberById(any(String.class))).thenAnswer(i -> mitglieder.get(i.getArgument(0, String.class)));
		when(guild.addRoleToMember(any(Member.class), any(Role.class))).thenAnswer(i -> {
			Member m = i.getArgument(0);
			Role r = i.getArgument(1);
			return aenderung("+ " + m.getId() + " " + r.getId(), m, r, true);
		});
		when(guild.removeRoleFromMember(any(Member.class), any(Role.class))).thenAnswer(i -> {
			Member m = i.getArgument(0);
			Role r = i.getArgument(1);
			return aenderung("- " + m.getId() + " " + r.getId(), m, r, false);
		});
		// retrieveMemberById(...).submit(): Mitglied oder fehlgeschlagene Zukunft (Nutzer nicht auf dem Server)
		when(guild.retrieveMemberById(any(String.class))).thenAnswer(i -> {
			String id = i.getArgument(0, String.class);
			net.dv8tion.jda.api.requests.restaction.CacheRestAction<Member> a = mock(
					net.dv8tion.jda.api.requests.restaction.CacheRestAction.class);
			Member m = mitglieder.get(id);
			when(a.submit()).thenReturn(m != null ? java.util.concurrent.CompletableFuture.completedFuture(m)
					: java.util.concurrent.CompletableFuture.failedFuture(new RuntimeException("Unknown Member")));
			return a;
		});
		when(guild.getId()).thenReturn(GUILD_BOT);
		for (Role r : rollen.values()) {
			when(r.getGuild()).thenReturn(guild);
		}
		JDA jda = mock(JDA.class);
		when(jda.getGuildById(any(String.class))).thenAnswer(i -> GUILD_BOT.equals(i.getArgument(0)) ? guild : null);
		Bot.setJda(jda);
		Bot.guild_id = GUILD_BOT;
		Bot.exmember_roleid = ROLLE_EXMEMBER;
	}

	/** guild_id des Bots (Umgebungsvariable DISCORD_GUILD_ID) in den Tests. */
	public static final String GUILD_BOT = "9100000000000000001";

	/** Verbindung zur Wegwerf-DB schließen, damit später laufende Tests (andere URL) nicht daran hängenbleiben. */
	@org.junit.jupiter.api.AfterAll
	static void verbindungSchliessen() throws java.sql.SQLException {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			lostmanager.dbutil.Connection.getConnection().close();
		}
	}

	@AfterEach
	public void rollenAbbau() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && F2PCwlNachtragTest.verbinden()) {
			aufraeumen();
		}
	}

	private void aufraeumen() {
		DBUtil.executeUpdate("DELETE FROM clan_members WHERE player_tag LIKE '#RT%'");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag LIKE '#RT%'");
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#RT%'");
		DBUtil.executeUpdate("DELETE FROM users WHERE discord_id LIKE '91%'");
		DBUtil.executeUpdate("DELETE FROM guilds WHERE clan_tag LIKE '#RT%'");
		DBUtil.executeUpdate("DELETE FROM sideclans WHERE clan_tag LIKE '#RT%'");
		DBUtil.executeUpdate("DELETE FROM clans WHERE tag LIKE '#RT%'");
	}

	@SuppressWarnings("unchecked")
	private AuditableRestAction<Void> aenderung(String text, Member m, Role r, boolean hinzu) {
		AuditableRestAction<Void> aktion = mock(AuditableRestAction.class);
		Mockito.doAnswer(i -> {
			rollenAenderungen.add(text);
			List<Role> liste = m.getRoles();
			if (hinzu) {
				liste.add(r);
			} else {
				liste.remove(r);
			}
			return null;
		}).when(aktion).queue();
		return aktion;
	}

	// ------------------------------------------------------------------ Daten

	public void user(String id, boolean admin) {
		DBUtil.executeUpdate("INSERT INTO users (discord_id, name, is_admin) VALUES (?, ?, ?)", id, "Nutzer " + id,
				admin);
	}

	/** Spieler mit Verknüpfung; clan/rolle null = in keinem Clan. */
	public void spieler(String tag, String discordId, String clan, String rolle) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, ?, 15)", tag,
				discordId, "Name " + tag);
		if (clan != null) {
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role, joined_at) VALUES (?, ?, ?, NOW())",
					tag, clan, rolle);
		}
	}

	public String clanVon(String tag) {
		return DBUtil.getValueFromSQL("SELECT clan_tag FROM clan_members WHERE player_tag = ?", String.class, tag);
	}

	public String rolleVon(String tag) {
		return DBUtil.getValueFromSQL("SELECT clan_role FROM clan_members WHERE player_tag = ?", String.class, tag);
	}

	/** Discord-Mitglied mit gegebenen Rollen-IDs; fehlt der Aufruf, ist der Nutzer nicht auf dem Server. */
	public Member mitglied(String userId, String... rollenIds) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(userId);
		List<Role> liste = new ArrayList<>();
		for (String id : rollenIds) {
			liste.add(rollen.get(id));
		}
		when(m.getRoles()).thenReturn(liste);
		mitglieder.put(userId, m);
		return m;
	}

	// --------------------------------------------------------------- Ereignis

	/** Eingefangene Antworten (Beschreibung des Embeds bzw. Text) eines Befehls. */
	public static class Lauf {
		public final List<String> antworten = new CopyOnWriteArrayList<>();
		public final CountDownLatch erste = new CountDownLatch(1);
		public SlashCommandInteractionEvent event;
		/** Zuletzt gesetzter Nachrichtentext (editOriginal(String)). */
		public volatile String inhalt;
		/** Direkte Antwort (replyEmbeds) war ephemeral. */
		public volatile boolean ephemeral;
		/** Ob überhaupt deferReply/deferEdit aufgerufen wurde. */
		public volatile boolean aufgeschoben;
		public net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent knopfEvent;

		public String antwort() throws InterruptedException {
			if (!erste.await(6, TimeUnit.SECONDS)) {
				throw new AssertionError("Der Befehl hat nie geantwortet (Antwort bliebe bei „denkt nach…“)");
			}
			return antworten.get(antworten.size() - 1);
		}
	}

	/** Slash-Befehl von {@code userId} mit den Optionen (Name, Wert, ...). */
	public Lauf befehl(String name, String userId, String... optionen) {
		Lauf lauf = new Lauf();
		SlashCommandInteractionEvent ev = mock(SlashCommandInteractionEvent.class);
		when(ev.getName()).thenReturn(name);
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getGuild()).thenReturn(guild);
		for (int i = 0; i + 1 < optionen.length; i += 2) {
			OptionMapping o = mock(OptionMapping.class);
			when(o.getAsString()).thenReturn(optionen[i + 1]);
			final String wert = optionen[i + 1];
			when(o.getAsInt()).thenAnswer(x -> Integer.parseInt(wert));
			when(o.getAsBoolean()).thenReturn(Boolean.parseBoolean(optionen[i + 1]));
			when(ev.getOption(optionen[i])).thenReturn(o);
		}
		ReplyCallbackAction defer = mock(ReplyCallbackAction.class);
		when(ev.deferReply()).thenAnswer(i -> {
			lauf.aufgeschoben = true;
			return defer;
		});
		when(ev.replyEmbeds(any(MessageEmbed.class), any(MessageEmbed[].class)))
				.thenAnswer(i -> direkteAntwort(lauf, i.getArgument(0, MessageEmbed.class)));
		InteractionHook hook = hookFuer(lauf);
		when(ev.getHook()).thenReturn(hook);
		MessageChannelUnion kanal = mock(MessageChannelUnion.class, Answers.RETURNS_MOCKS);
		when(ev.getChannel()).thenReturn(kanal);
		lauf.event = ev;
		return lauf;
	}

	/** Antwort ohne Aufschub: schreibt den Text auf, merkt setEphemeral(true), queue() zählt als Antwort. */
	public static ReplyCallbackAction direkteAntwort(Lauf lauf, MessageEmbed e) {
		return mock(ReplyCallbackAction.class, inv -> {
			String n = inv.getMethod().getName();
			if (n.equals("setEphemeral")) {
				lauf.ephemeral = Boolean.TRUE.equals(inv.getArgument(0));
			}
			if (n.equals("queue") && inv.getArguments().length == 0) {
				// erst hier aufschreiben: dann ist setEphemeral schon durch
				lauf.antworten.add(e.getDescription());
				lauf.erste.countDown();
				return null;
			}
			return Answers.RETURNS_SELF.answer(inv);
		});
	}

	/** Hook, der Antworten (editOriginal*, sendMessageEmbeds) im Lauf aufschreibt. */
	@SuppressWarnings("unchecked")
	public static InteractionHook hookFuer(Lauf lauf) {
		InteractionHook hook = mock(InteractionHook.class, inv -> {
			if (inv.getMethod().getName().equals("sendMessageEmbeds")) {
				Object erstes = inv.getArgument(0);
				if (erstes instanceof MessageEmbed e) {
					lauf.antworten.add(e.getDescription());
				}
				WebhookMessageCreateAction<net.dv8tion.jda.api.entities.Message> neu = mock(
						WebhookMessageCreateAction.class, Answers.RETURNS_SELF);
				return neu;
			}
			return Answers.RETURNS_DEFAULTS.answer(inv);
		});
		WebhookMessageEditAction<net.dv8tion.jda.api.entities.Message> edit = mock(WebhookMessageEditAction.class,
				inv -> {
					String n = inv.getMethod().getName();
					if (n.equals("queue") && inv.getArguments().length == 0) {
						lauf.erste.countDown();
						return null;
					}
					if (n.equals("setEmbeds") && inv.getArguments().length > 0
							&& inv.getArgument(0) instanceof MessageEmbed e) {
						lauf.antworten.add(e.getDescription());
					}
					return Answers.RETURNS_SELF.answer(inv);
				});
		when(hook.editOriginalEmbeds(any(MessageEmbed[].class))).thenAnswer(i -> {
			lauf.antworten.add(i.getArgument(0, MessageEmbed.class).getDescription());
			return edit;
		});
		when(hook.editOriginal(any(String.class))).thenAnswer(i -> {
			lauf.inhalt = i.getArgument(0, String.class);
			lauf.antworten.add(lauf.inhalt);
			return edit;
		});
		return hook;
	}

	/** Knopfdruck von {@code userId}; die Antwort steht im Lauf, {@code lauf.event} ist null. */
	public Lauf knopf(String komponentenId, String userId) {
		Lauf lauf = new Lauf();
		net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent ev = mock(
				net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent.class);
		when(ev.getComponentId()).thenReturn(komponentenId);
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(userId);
		when(ev.getUser()).thenReturn(u);
		when(ev.getGuild()).thenReturn(guild);
		when(ev.deferReply()).thenReturn(mock(ReplyCallbackAction.class));
		when(ev.deferEdit()).thenAnswer(i -> {
			lauf.aufgeschoben = true;
			return mock(net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction.class);
		});
		when(ev.replyEmbeds(any(MessageEmbed.class), any(MessageEmbed[].class)))
				.thenAnswer(i -> direkteAntwort(lauf, i.getArgument(0, MessageEmbed.class)));
		InteractionHook knopfHook = hookFuer(lauf);
		when(ev.getHook()).thenReturn(knopfHook);
		net.dv8tion.jda.api.entities.Message nachricht = mock(net.dv8tion.jda.api.entities.Message.class);
		net.dv8tion.jda.api.requests.restaction.MessageEditAction bearbeiten = mock(
				net.dv8tion.jda.api.requests.restaction.MessageEditAction.class, Answers.RETURNS_SELF);
		when(nachricht.editMessageComponents()).thenReturn(bearbeiten);
		when(ev.getMessage()).thenReturn(nachricht);
		lauf.knopfEvent = ev;
		return lauf;
	}

	/** Rollen-Option (getAsRole) für einen Befehl. */
	public static void rolleOption(Lauf lauf, String name, Role rolle) {
		OptionMapping o = mock(OptionMapping.class);
		when(o.getAsRole()).thenReturn(rolle);
		when(lauf.event.getOption(name)).thenReturn(o);
	}

	/** Wartet, bis ein Befehl nach dem Antworten seine Rollenänderungen fertig hat (Thread läuft weiter). */
	public static void kurzWarten() throws InterruptedException {
		Thread.sleep(300);
	}
}
