package lostmanager;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;


import lostmanager.apiutil.ApiRegistry;
import lostmanager.util.ClanGamesWindow;
import lostmanager.util.PhishTrap;
import lostmanager.commands.api.ApiCommand;
import lostmanager.commands.coc.kickpoints.clanconfig;
import lostmanager.commands.coc.kickpoints.kpadd;
import lostmanager.commands.coc.kickpoints.kpaddreason;
import lostmanager.commands.coc.kickpoints.kpclan;
import lostmanager.commands.coc.kickpoints.kpedit;
import lostmanager.commands.coc.kickpoints.kpeditreason;
import lostmanager.commands.coc.kickpoints.kpinfo;
import lostmanager.commands.coc.kickpoints.kpmember;
import lostmanager.commands.coc.kickpoints.kpremove;
import lostmanager.commands.coc.kickpoints.kpremovereason;
import lostmanager.commands.coc.links.link;
import lostmanager.commands.coc.links.playerinfo;
import lostmanager.commands.coc.links.relink;
import lostmanager.commands.coc.links.unlink;
import lostmanager.commands.coc.links.verify;
import lostmanager.commands.coc.memberlist.addmember;
import lostmanager.commands.coc.memberlist.checkroles;
import lostmanager.commands.coc.memberlist.cwlmemberstatus;
import lostmanager.commands.coc.memberlist.editmember;
import lostmanager.commands.coc.memberlist.listmembers;
import lostmanager.commands.coc.memberlist.memberstatus;
import lostmanager.commands.coc.memberlist.removemember;
import lostmanager.commands.coc.memberlist.signoff;
import lostmanager.commands.coc.memberlist.transfermember;
import lostmanager.commands.coc.util.automation.listeningevent;
import lostmanager.commands.coc.util.automation.playerevent;
import lostmanager.commands.coc.util.clanutils.cwdonator;
import lostmanager.commands.coc.util.clanutils.raidping;
import lostmanager.commands.coc.util.jsonutils.f2pcheck;
import lostmanager.commands.coc.util.jsonutils.jsonupload;
import lostmanager.commands.coc.util.jsonutils.stats;
import lostmanager.commands.coc.util.playerutils.missinghits;
import lostmanager.commands.coc.util.playerutils.setnick;
import lostmanager.commands.coc.util.playerutils.wins;
import lostmanager.commands.discord.admin.deletemessages;
import lostmanager.commands.discord.admin.reactionsrole;
import lostmanager.commands.discord.admin.restart;
import lostmanager.commands.discord.util.checkpoll;
import lostmanager.commands.discord.util.checkreacts;
import lostmanager.commands.discord.util.giveaway;
import lostmanager.commands.discord.util.roleusers;
import lostmanager.commands.discord.util.teamcheck;
import lostmanager.datawrapper.AchievementData.Type;
import lostmanager.datawrapper.Clan;
import lostmanager.datawrapper.ListeningEvent;
import lostmanager.datawrapper.Player;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.session.ShutdownEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.ChunkingFilter;
import net.dv8tion.jda.api.utils.MemberCachePolicy;

public class Bot extends ListenerAdapter {

	private static final ScheduledExecutorService schedulernames = Executors.newSingleThreadScheduledExecutor();
	// volatile: restartAllEvents tauscht den Pool, andere Threads planen darauf ein.
	public static volatile ScheduledExecutorService schedulertasks = Executors.newScheduledThreadPool(10);
	/**
	 * Feste Takte, die nur beim Start eingeplant werden (CWL-Meldungen,
	 * Stats-Kanäle). Bewusst **nicht** auf {@link #schedulertasks}: den baut
	 * {@code restartAllEvents} bei jedem angelegten oder gelöschten Event neu
	 * auf und wirft dabei alle periodischen Aufgaben weg. Am 03.10.2026 sind so
	 * die CWL-Meldungen drei Tage lang still ausgefallen - keine Tagesberichte,
	 * keine Erinnerungen an offene Angriffe -, bis der Bot neu gestartet wurde.
	 */
	private static final ScheduledExecutorService schedulerfest = Executors.newScheduledThreadPool(2);
	public static AtomicInteger activeVerificationTasks = new AtomicInteger(0);
	public static final java.net.http.HttpClient httpClient = java.net.http.HttpClient.newBuilder()
			.connectTimeout(java.time.Duration.ofSeconds(10))
			.followRedirects(java.net.http.HttpClient.Redirect.ALWAYS).build();

	private static JDA jda;
	public static String VERSION;
	public static String guild_id;
	public static String api_key;
	public static String url;
	public static String user;
	public static String password;
	public static String verified_roleid;
	public static String exmember_roleid;
	public static int webserver_port;
	public static String webserver_base_url;
	public static int rest_api_port;
	private static lostmanager.webserver.JsonUploadServer uploadServer;
	private static lostmanager.webserver.api.RestApiServer restApiServer;

	@SuppressWarnings("null")
	public static void main(String[] args) throws Exception {
		lostmanager.util.DiscordLogger.setup();
		VERSION = "2.1.0";
		guild_id = System.getenv("DISCORD_GUILD_ID");
		api_key = System.getenv("LOST_MANAGER_API_KEY");
		url = System.getenv("LOST_MANAGER_DB_URL");
		user = System.getenv("LOST_MANAGER_DB_USER");
		password = System.getenv("LOST_MANAGER_DB_PASSWORD");
		verified_roleid = System.getenv("DISCORD_VERIFIED_ROLE_ID");
		exmember_roleid = System.getenv("DISCORD_EX_MEMBER_ROLE_ID");
		// Load webserver configuration
		try {
			webserver_port = Integer.parseInt(System.getenv().getOrDefault("WEBSERVER_PORT", "8080"));
		} catch (final NumberFormatException e) {
			System.err.println("Invalid WEBSERVER_PORT, using default 8080");
			webserver_port = 8080;
		}
		webserver_base_url = System.getenv().getOrDefault("WEBSERVER_BASE_URL", "http://localhost:8080");

		// Load REST API configuration
		try {
			rest_api_port = Integer.parseInt(System.getenv().getOrDefault("REST_API_PORT", "8070"));
		} catch (final NumberFormatException e) {
			System.err.println("Invalid REST_API_PORT, using default 8070");
			rest_api_port = 8070;
		}

		String token = System.getenv("LOST_MANAGER_TOKEN");

		if (lostmanager.dbutil.Connection.checkDB()) {
			System.out.println("Verbindung zur Datenbank funktioniert.");
		} else {
			System.out.println("Verbindung zur Datenbank fehlgeschlagen.");
		}

		lostmanager.dbutil.Connection.tablesExists();
		cleanupDuplicateWinsData();

		// Start JSON Upload Server
		try {
			uploadServer = new lostmanager.webserver.JsonUploadServer(webserver_port);
			uploadServer.start();
		} catch (final IOException e) {
			System.err.println("Failed to start JSON Upload Server: " + e.getMessage());
		}

		restartAllEvents();

		lostmanager.util.PingSchutz.setzeStandard();
		JDABuilder.createDefault(token).enableIntents(GatewayIntent.GUILD_MEMBERS, GatewayIntent.MESSAGE_CONTENT)
				.setMemberCachePolicy(MemberCachePolicy.ALL).setChunkingFilter(ChunkingFilter.ALL)
				.setActivity(Activity.playing("mit deinen Kickpunkten")).addEventListeners(getListenerClassObjects())
				.build();

	}

	@SuppressWarnings("null")
	public static void registerCommands(JDA jda, String guildId) {
		Guild guild = jda.getGuildById(guildId);
		if (guild != null) {
			guild.updateCommands()
					.addCommands(Commands.slash("verify", "Verifiziere deinen Clash of Clans Account.")
							.addOption(OptionType.STRING, "tag", "Der Tag des Clash of Clans Accounts", true)
							.addOption(OptionType.STRING, "apitoken",
									"Der API-Token. Auffindbar in den Einstellungen im Spiel.", true),

							Commands.slash("link",
									"Verlinke einen Clash of Clans Account mit einem Discord User oder einer UserID.")
									.addOption(OptionType.STRING, "tag", "Der Tag des Clash of Clans Accounts", true)
									.addOption(OptionType.MENTIONABLE, "user",
											"Der User, mit dem der Account verlinkt werden soll.")
									.addOption(
											OptionType.STRING, "userid",
											"Die ID des Users, mit dem der Account verlinkt werden soll."),

							Commands.slash("relink", "Verlinke einen bereits verlinkten Clash of Clans Account neu.")
									.addOptions(new OptionData(OptionType.STRING, "tag",
											"Der Tag des Clash of Clans Accounts", true).setAutoComplete(true))
									.addOption(OptionType.MENTIONABLE, "user",
											"Der User, mit dem der Account verlinkt werden soll.")
									.addOption(
											OptionType.STRING, "userid",
											"Die ID des Users, mit dem der Account verlinkt werden soll."),

							Commands.slash("unlink", "Lösche eine Verlinkung eines Clash of Clans Accounts.")
									.addOptions(new OptionData(
											OptionType.STRING, "tag",
											"Der Spieler, wessen Verknüpfung entfernt werden soll", true)
											.setAutoComplete(true)),

							Commands.slash("restart", "Startet den Bot neu."),

							Commands.slash("missinghits", "Zeigt fehlende Angriffe für alle verlinkten Accounts an."),

							Commands.slash("addmember", "Füge einen Spieler zu einem Clan hinzu.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, zu welchem der Spieler hinzugefügt werden soll", true)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher hinzugefügt werden soll", true).setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "role",
											"Die Rolle, welche der Spieler bekommen soll", true).setAutoComplete(true)),

							Commands.slash("removemember", "Entferne einen Spieler aus seinem Clan.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher entfernt werden soll", true).setAutoComplete(true)),

							Commands.slash("listmembers", "Liste aller Spieler in einem Clan.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, welcher ausgegeben werden soll.", true).setAutoComplete(true)),

							Commands.slash("editmember", "Ändere die Rolle eines Mitglieds.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher bearbeitet werden soll.", true).setAutoComplete(true))
									.addOptions(
											new OptionData(
													OptionType.STRING, "role",
													"Die Rolle, welcher der Spieler sein soll.", true)
													.setAutoComplete(true)),
							Commands.slash("playerinfo",
									"Info eines Spielers. Bei Eingabe eines Parameters werden Infos über diesen Nutzer aufgelistet.")
									.addOptions(new OptionData(
											OptionType.MENTIONABLE, "user",
											"Der User, über welchem Informationen über verlinkte Accounts gesucht sind."))
									.addOptions(new OptionData(
											OptionType.STRING, "player",
											"Der Spieler, über welchem Informationen gesucht sind.")
											.setAutoComplete(true)),
							Commands.slash("memberstatus",
									"Status über einen Clan, welche Spieler keine Mitglieder sind und welche Mitglieder fehlen.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, welcher ausgegeben werden soll.", true).setAutoComplete(true))
									.addOptions(new OptionData(
											OptionType.STRING, "disable_rolecheck",
											"Überspringe die Rollenüberprüfung (nur 'true' als Wert)", false)
											.setAutoComplete(true)),

							Commands.slash("cwlmemberstatus",
									"Überprüfe, welche Mitglieder einer Rolle in einem bestimmten Clan sind.")
									.addOption(OptionType.ROLE, "team_role",
											"Die Rolle der Mitglieder, die überprüft werden sollen", true)
									.addOptions(new OptionData(OptionType.STRING, "cwl_clan_tag",
											"Der Clantag, des CWL-Clans", true).setAutoComplete(true)),

							Commands.slash("kpaddreason", "Erstelle einen vorgefertigten Kickpunktgrund.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, für welchen dieser erstellt wird.", true).setAutoComplete(true))
									.addOptions(
											// Autocomplete-Auswahl (Command.Choice) darf höchstens 100 Zeichen
											new OptionData(OptionType.STRING, "reason", "Der angezeigte Grund.", true)
													.setMaxLength(lostmanager.dbutil.DBManager.GRUND_MAX))
									.addOptions(new OptionData(OptionType.INTEGER, "amount",
											"Die Anzahl der Kickpunkte.", true)),

							Commands.slash("kpremovereason", "Lösche einen vorgefertigten Kickpunktgrund.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, für welchen dieser erstellt wird.", true).setAutoComplete(true))
									.addOptions(
											new OptionData(
													OptionType.STRING, "reason", "Der angezeigte Grund.", true)
													.setAutoComplete(true)),

							Commands.slash("kpeditreason",
									"Aktualisiere die Anzahl der Kickpunkte für eine Grund-Vorlage.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, für welchen dieser erstellt wird.", true).setAutoComplete(true))
									.addOptions(
											new OptionData(OptionType.STRING, "reason", "Der angezeigte Grund.", true)
													.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.INTEGER, "amount", "Die Anzahl.", true)),

							Commands.slash("kpadd", "Gebe einem Spieler Kickpunkte.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher die Kickpunkte erhält.", true).setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "reason", "Die Grund-Vorlage.")
											.setAutoComplete(true)),

							Commands.slash("kpmember", "Zeige alle Kickpunkte eines Spielers an.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher angezeigt werden soll.", true).setAutoComplete(true)),

							Commands.slash("kpremove", "Lösche einen Kickpunkt.")
									.addOptions(new OptionData(OptionType.INTEGER, "id",
											"Die ID des Kickpunkts. Ist unter /kpmember zu sehen.", true)),

							Commands.slash("kpedit", "Editiere einen Kickpunkt.")
									.addOptions(new OptionData(OptionType.INTEGER, "id",
											"Die ID des Kickpunkts. Ist unter /kpmember zu sehen.", true)),

							Commands.slash("kpinfo", "Infos über Kickpunkt-Gründe eines Clans.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Die Clan, welcher angezeigt werden soll.", true).setAutoComplete(true)),

							Commands.slash("kpclan", "Zeige die Kickpunktanzahlen aller Spieler in einem Clan.")
									.addOptions(new OptionData(
											OptionType.STRING, "clan", "Der Clan, welcher angezeigt werden soll.", true)
											.setAutoComplete(true)),

							Commands.slash("clanconfig", "Ändere Einstellungen an einem Clan.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, welcher bearbeitet werden soll.", true).setAutoComplete(true)),

							Commands.slash("cwdonator", "Zufällige Spendereinteilung für CWs.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, für welchen eingeteilt werden soll.", true)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "exclude_leaders",
											"Leader und CoLeader ausschließen (nur 'true' als Wert)", false)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "use_lists",
											"Listen-basierte Verteilung nutzen (nur 'true' als Wert)", false)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.INTEGER, "min_th",
											"Nur Spieler ab dieser Rathausstufe als Spender (reicht es nicht, wird aufgefüllt)",
											false).setRequiredRange(1, 18)),

							Commands.slash("checkreacts",
									"Überprüfe die Reaktionen einer Nachricht auf Mitglieder einer Rolle.")
									.addOption(OptionType.ROLE, "role", "Die Rolle, die überprüft werden soll", true)
									.addOption(OptionType.STRING, "message_link",
											"Die Nachrichtenlink der Nachricht, die überprüft werden soll.", true)
									.addOption(
											OptionType.STRING, "emoji", "Der Emoji, nach dem überprüft werden soll.",
											true)
									.addOption(
											OptionType.STRING, "emoji2",
											"Optionaler zweiter Emoji. Wer hiermit reagiert hat, wird separat angezeigt und nicht gepingt.",
											false),

							Commands.slash("checkpoll",
									"Überprüfe die Abstimmungen einer Umfrage auf Mitglieder einer Rolle.")
									.addOption(OptionType.ROLE, "role", "Die Rolle, die überprüft werden soll", true)
									.addOption(OptionType.STRING, "message_link",
											"Der Nachrichtenlink der Nachricht mit der Umfrage.", true),

							Commands.slash("setnick",
									"Ändert deinen Nicknamen zu deinem in-Game Namen und optional einem benutzerdefinierten Alias.")
									.addOptions(new OptionData(OptionType.STRING, "my_player",
											"Spieler-Tag des Accounts, dessen Name als Nickname gesetzt werden soll.",
											true).setAutoComplete(true))
									.addOption(
											OptionType.STRING, "alias",
											"Alias, der an deinen Namen angehängt werden soll (z.B. Pixel | [alias])."),

							Commands.slash("deletemessages",
									"Löscht Nachrichten per amount oder bis inkl. einer Message-ID im aktuellen Channel")
									.addOptions(new OptionData(
											OptionType.INTEGER, "amount",
											"Anzahl an Nachrichten, die gelöscht werden sollen.", false).setMinValue(1))
									.addOptions(new OptionData(OptionType.STRING, "messageid",
											"ID der Nachricht. Es werden alle neueren Nachrichten inkl. dieser gelöscht.",
											false)),

							// Phishing-Falle von Hand: 1 h Timeout + 30 min serverweit löschen (11.12.2026)
							Commands.slash("spam",
									"Markiert einen Account als Spammer: 1 h Timeout, Nachrichten der letzten 30 min löschen.")
									.setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MODERATE_MEMBERS))
									.addOption(OptionType.USER, "nutzer", "Der Account, der spammt", true)
									.addOptions(new OptionData(OptionType.STRING, "grund",
											"Grund (steht nur im Audit-Log)", false).setMaxLength(400)),

							Commands.slash("reactionsrole",
									"Gebe allen Benutzern, die mit einem bestimmten Emoji reagiert haben, eine Rolle")
									.addOption(OptionType.STRING, "messagelink",
											"Link zur Nachricht, deren Reaktionen überprüft werden sollen", true)
									.addOption(OptionType.STRING, "emoji", "Der Emoji, nach dem überprüft werden soll",
											true)
									.addOption(OptionType.ROLE, "role",
											"Die Rolle, die den Benutzern gegeben werden soll", true),

							Commands.slash("raidping", "Pingt alle Mitglieder, die noch fehlende Raid Angriffe haben.")
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Clan, dessen Mitglieder einen Ping erhalten sollen", true)
											.setAutoComplete(true)),

							Commands.slash("transfermember", "Transferiere einen Spieler in einen anderen Clan.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher transferiert werden soll", true)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "clan",
											"Der Clan, zu welchem der Spieler hinzugefügt werden soll", true)
											.setAutoComplete(true)),

							Commands.slash("signoff", "Melde einen Spieler für einen Zeitraum ab.")
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, welcher abgemeldet werden soll", true).setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "action",
											"Die auszuführende Aktion", true).setAutoComplete(true))
									.addOptions(new OptionData(OptionType.INTEGER, "days",
											"Anzahl der Tage (optional, leer = unbegrenzt)", false))
									.addOptions(new OptionData(OptionType.STRING, "startdate",
											"(Optional) Startdatum (DD.MM.YYYY). Ohne = sofort.", false).setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "reason",
											"Grund für die Abmeldung (optional)", false))
									.addOptions(new OptionData(OptionType.BOOLEAN, "pings",
											"Sollen Reminder-Pings (CW/Raid/Checkreacts) trotz Abmeldung gesendet werden?",
											false)),

							Commands.slash("listeningevent", "Verwalte automatische Event-Listener für Clan-Events.")
									.addSubcommands(
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("add",
													"Füge ein neues Listening Event hinzu")
													.addOptions(new OptionData(OptionType.STRING, "clan",
															"Der Clan für das Event", true).setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "type",
															"Event-Typ (cs, cw, cwlday, raid, seasonend)", true)
															.addChoices(new Command.Choice("Clan Games", "cs"),
																	new Command.Choice("Clan War", "cw"),
																	new Command.Choice("CWL Day", "cwlday"),
																	new Command.Choice("Raid", "raid"),
																	new Command.Choice("Season Ende", "seasonend")))
													.addOptions(new OptionData(OptionType.STRING, "duration",
															"Dauer/Zeitpunkt (z.B. 1h, 24h, start, 0)", true)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "actiontype",
															"Aktionstyp", true).setAutoComplete(true))
													.addOptions(new OptionData(
															OptionType.CHANNEL, "channel",
															"Discord Channel für Nachrichten", true))
													.addOptions(new OptionData(
															OptionType.STRING, "kickpoint_reason",
															"Kickpoint-Grund (erforderlich bei actiontype=kickpoint)",
															false).setAutoComplete(true)),
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("list",
													"Liste alle Listening Events auf")
													.addOptions(new OptionData(OptionType.STRING, "clan",
															"Filtere nach Clan (optional)", false)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "type",
															"Filtere nach Event-Typ (optional)", false)
															.addChoices(new Command.Choice("Clan Games", "cs"),
																	new Command.Choice("Clan War", "cw"),
																	new Command.Choice("CWL Day", "cwlday"),
																	new Command.Choice("CWL Ende", "cwlend"),
																	new Command.Choice("Raid", "raid"),
																	new Command.Choice("Season Ende", "seasonend"),
																	new Command.Choice("Festes Intervall",
																			"fixtimeinterval")))
													.addOptions(new OptionData(OptionType.STRING, "actiontype",
															"Filtere nach Aktionstyp (optional)", false)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.CHANNEL, "channel",
															"Filtere nach Ziel-Channel (optional)", false))
													.addOptions(new OptionData(OptionType.STRING, "status",
															"Filtere danach, ob das Event ansteht (optional)", false)
															.addChoices(new Command.Choice("Geplant", "scheduled"),
																	new Command.Choice("Feuerzeit vorbei", "fired"),
																	new Command.Choice("Verpasst", "missed"),
																	new Command.Choice("Wartet auf Event",
																			"waiting"))),
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("remove",
													"Lösche ein Listening Event")
													.addOptions(new OptionData(OptionType.INTEGER, "id",
															"Die ID des zu löschenden Events", true)
															.setAutoComplete(true)),
											// Nur was angegeben wird, ändert sich. Fehlen der neuen
											// Kombination Werte, kommt das Formular von add,
											// vorausgefüllt (listeningevent.handleEdit).
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("edit",
													"Ändere ein Listening Event - nur angegebene Optionen ändern sich")
													.addOptions(new OptionData(OptionType.INTEGER, "id",
															"Das Event, das geändert werden soll", true)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "clan",
															"Neuer Clan (optional)", false).setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "type",
															"Neuer Event-Typ (optional)", false)
															.addChoices(new Command.Choice("Clan Games", "cs"),
																	new Command.Choice("Clan War", "cw"),
																	new Command.Choice("CWL Day", "cwlday"),
																	new Command.Choice("Raid", "raid"),
																	new Command.Choice("Season Ende", "seasonend")))
													.addOptions(new OptionData(OptionType.STRING, "duration",
															"Neue Dauer/Zeitpunkt, z.B. 1h, 24h, start, 0 (optional)",
															false).setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "actiontype",
															"Neuer Aktionstyp (optional)", false).setAutoComplete(true))
													.addOptions(new OptionData(OptionType.CHANNEL, "channel",
															"Neuer Channel für Nachrichten (optional)", false))
													.addOptions(new OptionData(OptionType.STRING, "kickpoint_reason",
															"Neuer Kickpoint-Grund (optional)", false)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.BOOLEAN, "werte",
															"Zusatzwerte (Schwellen, Angriffe, Nachricht ...) im Formular ändern",
															false))),

							Commands.slash("playerevent",
									"Verwalte deine Spieler-Benachrichtigungen (per DM).")
									.addSubcommands(
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("add",
													"Erstelle ein neues Player Event")
													.addOptions(new OptionData(OptionType.STRING, "player",
															"Der Spieler, der überwacht werden soll", true)
															.setAutoComplete(true))
													.addOptions(new OptionData(OptionType.STRING, "type",
															"Welcher Wert überwacht wird", true)
															.addChoices(new Command.Choice("Trophäen", "trophies"))),
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("list",
													"Liste alle Player Events auf")
													.addOptions(new OptionData(OptionType.STRING, "player",
															"Filtere nach Spieler (optional)", false)
															.setAutoComplete(true)),
											new net.dv8tion.jda.api.interactions.commands.build.SubcommandData("remove",
													"Lösche ein Player Event")
													.addOptions(new OptionData(OptionType.INTEGER, "id",
															"Die ID des zu löschenden Events", true))),

							Commands.slash("teamcheck", "Überprüfe die Teamverteilung der Mitglieder.")
									.addOption(OptionType.ROLE, "memberrole",
											"Die Rolle der Mitglieder, die überprüft werden sollen", true)
									.addOption(OptionType.ROLE, "team_role_1", "Die erste Teamrolle", true)
									.addOption(OptionType.ROLE, "memberrole_2",
											"Die zweite Rolle der Mitglieder (optional)", false)
									.addOption(OptionType.ROLE, "team_role_2", "Die zweite Teamrolle (optional)", false)
									.addOption(OptionType.ROLE, "team_role_3", "Die dritte Teamrolle (optional)", false)
									.addOption(OptionType.ROLE, "team_role_4", "Die vierte Teamrolle (optional)", false)
									.addOption(OptionType.ROLE, "team_role_5", "Die fünfte Teamrolle (optional)",
											false),

							Commands.slash("role-users", "Zählt alle Mitglieder einer Rolle auf.")
									.addOption(OptionType.ROLE, "role", "Die Rolle, deren Mitglieder angezeigt werden sollen",
											true),

							Commands.slash("checkroles",
									"Überprüfe, ob Clan-Mitglieder die korrekten Discord-Rollen haben.")
									.addOptions(new OptionData(
											OptionType.STRING, "clan",
											"Der Clan, dessen Mitglieder überprüft werden sollen", true)
											.setAutoComplete(true)),

							Commands.slash("wins",
									"Zeige Wins-Statistiken für Spieler oder einen Clan in einer Season.")
									.addOptions(new OptionData(OptionType.STRING, "season",
											"Der Monat, für den die Wins angezeigt werden sollen", true)
											.setAutoComplete(true))
									.addOptions(new OptionData(OptionType.STRING, "player",
											"Der Spieler, für den die Wins angezeigt werden sollen", false)
											.setAutoComplete(true))
									.addOptions(new OptionData(
											OptionType.STRING, "clan",
											"Der Clan, für den die Wins angezeigt werden sollen", false)
											.setAutoComplete(true)),

							Commands.slash("jsonupload",
									"Generiere einen Link zum Hochladen von JSON-Daten aus dem Spiel"),

							Commands.slash("stats", "Zeige Spieler-Statistiken aus hochgeladenen JSON-Daten an")
									.addSubcommands(
											new SubcommandData("show", "Zeigt die vorhandenen Statistiken eines Spielers")
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true)
													.addOptions(new OptionData(OptionType.STRING, "stat",
															"Die anzuzeigende Statistik", true)
																	.addChoice("Buildings", "Buildings")
																	.addChoice("Decorative (BB)", "Decorative (BB)")
																	.addChoice("Decos", "Decos")
																	.addChoice("Defensive (BB)", "Defensive (BB)")
																	.addChoice("Emotes", "Emotes")
																	.addChoice("Equips", "Equips")
																	.addChoice("Helpers", "Helpers")
																	.addChoice("Guardians", "Guardians")
																	.addChoice("Heroes", "Heroes")
																	.addChoice("Heroes (BB)", "Heroes (BB)")
																	.addChoice("House Parts", "House Parts")
																	.addChoice("Obstacles", "Obstacles")
																	.addChoice("Pets", "Pets")
																	.addChoice("Sceneries", "Sceneries")
																	.addChoice("Sceneries (BB)", "Sceneries (BB)")
																	.addChoice("Sieges", "Sieges")
																	.addChoice("Skins", "Skins")
																	.addChoice("Skins (BB)", "Skins (BB)")
																	.addChoice("Spells", "Spells")
																	.addChoice("Squads", "Squads")
																	.addChoice("Traps", "Traps")
																	.addChoice("Units", "Units")
																	.addChoice("Units (BB)", "Units (BB)")),
											new SubcommandData("missing",
													"Zeigt die fehlenden Statistiken eines Spielers anhand der Full Map")
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true)
													.addOptions(new OptionData(OptionType.STRING, "stat",
															"Die anzuzeigende Statistik", true)
																	.addChoice("Buildings", "Buildings")
																	.addChoice("Decorative (BB)", "Decorative (BB)")
																	.addChoice("Decos", "Decos")
																	.addChoice("Defensive (BB)", "Defensive (BB)")
																	.addChoice("Emotes", "Emotes")
																	.addChoice("Equips", "Equips")
																	.addChoice("Helpers", "Helpers")
																	.addChoice("Guardians", "Guardians")
																	.addChoice("Heroes", "Heroes")
																	.addChoice("Heroes (BB)", "Heroes (BB)")
																	.addChoice("House Parts", "House Parts")
																	.addChoice("Obstacles", "Obstacles")
																	.addChoice("Pets", "Pets")
																	.addChoice("Sceneries", "Sceneries")
																	.addChoice("Sceneries (BB)", "Sceneries (BB)")
																	.addChoice("Sieges", "Sieges")
																	.addChoice("Skins", "Skins")
																	.addChoice("Skins (BB)", "Skins (BB)")
																	.addChoice("Spells", "Spells")
																	.addChoice("Squads", "Squads")
																	.addChoice("Traps", "Traps")
																	.addChoice("Units", "Units")
																	.addChoice("Units (BB)", "Units (BB)")),
											new SubcommandData("prices",
													"Zeigt die aufsummierten Upgrade-Kosten eines Spielers")
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true)
													.addOptions(new OptionData(OptionType.STRING, "hammerjam",
															"Kosten zum Hammer-Jam-Preis berechnen", true)
																	.addChoice("Ja", "ja")
																	.addChoice("Nein", "nein"))
													.addOptions(new OptionData(OptionType.STRING, "goldpass",
															"Kosten mit Gold-Pass-Rabatt berechnen", true)
																	.addChoice("Ja", "ja")
																	.addChoice("Nein", "nein")),
											// Nur fuer Admins: dieselbe Ansicht, aber mit den alten Preisen
											// (upgrade-price-old1 bis 3) und nur den drei Waehrungen des
											// Heimatdorfs.
											new SubcommandData("pricesold",
													"Zeigt die aufsummierten Upgrade-Kosten zu den alten Preisen")
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true)
													.addOptions(new OptionData(OptionType.STRING, "hammerjam",
															"Kosten zum Hammer-Jam-Preis berechnen", true)
																	.addChoice("Ja", "ja")
																	.addChoice("Nein", "nein"))
													.addOptions(new OptionData(OptionType.STRING, "goldpass",
															"Kosten mit Gold-Pass-Rabatt berechnen", true)
																	.addChoice("Ja", "ja")
																	.addChoice("Nein", "nein"))),

							Commands.slash("f2pcheck", "Check ob ein Spieler F2P ist.")
									.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true),
							Commands.slash("roster", "Roster-System Verwaltung")
									.addSubcommands(
											new SubcommandData("create", "Erstellt einen neuen Roster")
													.addOption(OptionType.STRING, "clan", "Der Clan für den Roster", true, true)
													.addOption(OptionType.STRING, "name", "Name des Rosters", true)
													.addOption(OptionType.STRING, "clan_2", "Zweiter Clan (optional)", false, true)
													.addOption(OptionType.STRING, "clan_3", "Dritter Clan (optional)", false, true)
													.addOption(OptionType.INTEGER, "min_town_hall", "Minimales Rathaus-Level", false)
													.addOption(OptionType.INTEGER, "delete_after", "Tage bis zur Löschung (Standard: 60, -1 für nie)", false)
													.addOption(OptionType.BOOLEAN, "only_signoff", "Nur Abmeldungen erlauben?", false),
											new SubcommandData("clone", "Kopiert die Einstellungen eines aktiven Rosters")
													.addOption(OptionType.STRING, "base_roster", "Roster zum Kopieren", true, true)
													.addOption(OptionType.STRING, "new_name", "Name des neuen Rosters", true),
											new SubcommandData("delete", "Löscht einen aktiven Roster")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true),
											new SubcommandData("modify", "Modifiziert die Einstellungen eines Rosters")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true)
													.addOption(OptionType.INTEGER, "min_town_hall", "Neues minimales Rathaus-Level", true),
											new SubcommandData("close", "Schließt die Anmeldung für einen Roster")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true),
											new SubcommandData("post", "Postet das Roster Embed mit den Buttons")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true),
											new SubcommandData("ping", "Pingt Member ohne Anmeldung")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true),
											new SubcommandData("force_signup", "Meldet einen anderen Spieler für den Roster an")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true)
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true),
											new SubcommandData("force_signoff", "Meldet einen anderen Spieler für den Roster ab")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true)
													.addOption(OptionType.STRING, "player", "Der Spieler (Tag)", true, true),
											new SubcommandData("clan_add", "Fügt einem Roster einen weiteren Clan hinzu")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true)
													.addOption(OptionType.STRING, "clan", "Der Clan", true, true),
											new SubcommandData("clan_remove", "Entfernt einen Clan aus einem Roster")
													.addOption(OptionType.STRING, "name", "Der Roster", true, true)
													.addOption(OptionType.STRING, "clan", "Der Clan", true, true)
											),

							Commands.slash("f2pcwl", "CWL-Verwaltung der beiden F2P-Clans")
									.addSubcommands(
											new SubcommandData("show", "Zeigt die Konfiguration aller fünf Teams"),
											new SubcommandData("config", "Konfiguriert ein Team")
													.addOption(OptionType.INTEGER, "team", "Teamnummer (1-5)", true)
													.addOptions(new OptionData(OptionType.STRING, "clan",
															"Clan, in dem das Team die CWL spielt", false)
															.setAutoComplete(true))
													.addOption(OptionType.ROLE, "rolle", "Discord-Teamrolle", false)
													.addOption(OptionType.CHANNEL, "team_chat", "Team-Chat", false)
													.addOption(OptionType.CHANNEL, "plan_kanal",
															"Kanal für Ankündigungen und Pläne", false)
													.addOption(OptionType.CHANNEL, "vize_kanal",
															"Planungschat der Vize für den Tagesbericht", false)
													.addOption(OptionType.STRING, "startzeit",
															"Startzeit als HH:MM, z. B. 18:00", false)
													.addOption(OptionType.USER, "zustaendig",
															"Wer sich um dieses Team kümmert", false)
													.addOption(OptionType.INTEGER, "soll_sterne",
															"Erwartete Sterne je Angriff", false)
													.addOption(OptionType.INTEGER, "groesse",
															"Sollgröße des Teams", false)
													.addOption(OptionType.INTEGER, "min_rathaus",
															"Mindest-Rathaus (normalerweise ungenutzt)", false)
													.addOption(OptionType.INTEGER, "max_kader",
															"Wie viele Spieler das Team haben darf (inkl. Bank)",
															false),
											new SubcommandData("wechselstatus",
													"Prüft für alle Teams, wer noch nicht im CWL-Clan ist"),
											new SubcommandData("aufstellung",
													"Wer an einem Kriegstag spielt und wer aussetzt")
													.addOption(OptionType.INTEGER, "team", "Teamnummer (1-5)", true)
													.addOption(OptionType.INTEGER, "tag",
															"Kriegstag 1-7 (Standard: der nächste)", false)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("start",
													"Eröffnet eine Saison und legt den Anmelde-Roster an")
													.addOption(OptionType.STRING, "saison",
															"Saison als JJJJ-MM (Standard: die nächste CWL)", false),
											new SubcommandData("ankuendigen",
													"Erzeugt die Team-Ankündigungen zum CWL-Start")
													.addOption(OptionType.STRING, "frist",
															"Beitrittsfrist, z. B. 01.09.", false)
													.addOption(OptionType.INTEGER, "team",
															"Nur dieses Team (Standard: alle)", false)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("auswertung",
													"Verdichtet die Tagesdaten zur Spielerbilanz")
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("bonus",
													"Bonus-Rangliste eines Teams")
													.addOption(OptionType.INTEGER, "team", "Teamnummer (1-5)", true)
													.addOption(OptionType.INTEGER, "anzahl",
															"Wie viele Boni vergeben werden", false)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("trockenlauf",
													"Zeigt oder setzt, ob der Bot postet oder nur mitschreibt")
													.addOption(OptionType.BOOLEAN, "an",
															"An = nur mitschreiben. Ohne Angabe wird nur angezeigt.",
															false)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("vorschlag",
													"Schlägt eine Einteilung vor")
													.addOption(OptionType.STRING, "roster",
															"Roster mit den Anmeldungen (Standard: alle Mitglieder)",
															false, true)
													.addOption(OptionType.BOOLEAN, "speichern",
															"Als Entwurf ablegen, statt nur anzuzeigen", false)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("verschiebe",
													"Schiebt einen Spieler in ein anderes Team")
													.addOptions(new OptionData(OptionType.STRING, "spieler",
															"Der Spieler", true).setAutoComplete(true))
													.addOption(OptionType.INTEGER, "team", "Zielteam (1-5)", true)
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("uebernehmen",
													"Vergibt die Teamrollen nach der gespeicherten Aufstellung")
													.addOption(OptionType.STRING, "saison",
															"Saison (Standard: die neueste)", false),
											new SubcommandData("tag", "Zeigt die Ergebnisse eines Kriegstages")
													.addOption(OptionType.INTEGER, "team", "Teamnummer (1-5)", true)
													.addOption(OptionType.INTEGER, "tag",
															"Kriegstag 1-7 (Standard: der letzte erfasste)", false)
													.addOption(OptionType.STRING, "saison",
															"Saison, z. B. 2026-09 (Standard: die neueste)", false)),

							Commands.slash("giveaway", "Giveaway-System")
									.addSubcommands(
											new SubcommandData("create", "Erstelle ein neues Giveaway")
													.addOption(OptionType.STRING, "duration", "Dauer (z.B. 30m, 2h, 5d)", true)
													.addOption(OptionType.INTEGER, "winners", "Anzahl der Gewinner", true)
													// Embed-Titel höchstens 256 Zeichen; länger warf erst NACH dem Anlegen (Review 09.12.2026)
													.addOptions(new OptionData(OptionType.STRING, "prize", "Preis / Titel des Giveaways", true)
															.setMaxLength(200)),
											new SubcommandData("end", "Beende ein Giveaway")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true),
											new SubcommandData("setwinners", "Aendert die Gewinneranzahl eines laufenden Giveaways")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
													.addOption(OptionType.INTEGER, "winners", "Neue Anzahl der Gewinner", true),
											new SubcommandData("setduration", "Aendert das Ende eines laufenden Giveaways (neue Dauer ab JETZT gerechnet)")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
													.addOption(OptionType.STRING, "duration", "Neue Restdauer ab jetzt (z.B. 30m, 2h, 5d)", true),
											new SubcommandData("participants", "Zeige die Teilnehmer eines Giveaways")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true),
											new SubcommandData("list", "Liste alle Giveaways auf")
													.addOptions(new OptionData(OptionType.STRING, "type", "Filter nach Status", false)
															.addChoice("Aktiv", "Active")
															.addChoice("Beendet", "Inactive")),
											new SubcommandData("reroll", "Lost ein neues Set an Gewinnern aus, auch wenn es beendet ist")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
													.addOption(OptionType.STRING, "who", "Gewinner, der ersetzt werden soll", false, true),
											new SubcommandData("addparticipant", "Fügt einen Teilnehmer manuell hinzu")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
													.addOption(OptionType.USER, "who", "Der Discord User, der hinzugefügt werden soll", true),
											new SubcommandData("removeparticipant", "Entfernt einen Teilnehmer manuell")
													.addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
													.addOption(OptionType.STRING, "who", "Der Teilnehmer, der entfernt werden soll", true, true)
											)

					, ApiRegistry.buildSlashCommand()).queue();
		}
	}

	private static Object[] getListenerClassObjects() {
		ArrayList<Object> classes = new ArrayList<>();

		classes.add(new Bot());
		classes.add(new verify());
		classes.add(new lostmanager.util.BeitrittVerknuepft());
		classes.add(new link());
		classes.add(new unlink());
		classes.add(new relink());
		classes.add(new restart());
		classes.add(new addmember());
		classes.add(new removemember());
		classes.add(new listmembers());
		classes.add(new editmember());
		classes.add(new playerinfo());
		classes.add(new memberstatus());
		classes.add(new cwlmemberstatus());
		classes.add(new kpaddreason());
		classes.add(new kpremovereason());
		classes.add(new kpeditreason());
		classes.add(new kpadd());
		classes.add(new kpmember());
		classes.add(new kpremove());
		classes.add(new kpedit());
		classes.add(new kpinfo());
		classes.add(new kpclan());
		classes.add(new clanconfig());
		classes.add(new cwdonator());
		classes.add(new checkreacts());
		classes.add(new checkpoll());
		classes.add(new setnick());
		classes.add(new deletemessages());
		classes.add(new lostmanager.commands.discord.admin.spam());
		classes.add(new reactionsrole());
		classes.add(new raidping());
		classes.add(new transfermember());
		classes.add(new signoff());
		classes.add(new listeningevent());
		classes.add(new playerevent());
		classes.add(new teamcheck());
		classes.add(new roleusers());
		classes.add(new checkroles());
		classes.add(new wins());
		classes.add(new missinghits());
		classes.add(new jsonupload());
		classes.add(new stats());
		classes.add(new f2pcheck());
		classes.add(new lostmanager.commands.roster.RosterCommand());
		classes.add(new lostmanager.commands.coc.f2pcwl.F2PCwlCommand());
		classes.add(new giveaway());
		classes.add(new ApiCommand());
		classes.add(new PhishTrap());
		// Army-Links lesbar machen (Ersatz fuer ClashKing, ARMYLINK_AUS=1 schaltet ab)
		classes.add(new lostmanager.util.ArmyLink());
		classes.add(new lostmanager.util.Betreuungsruf());
		// Tuerklingel fuer Keksi, standardmaessig aus (KLINGEL_AN=1 schaltet ein)
		classes.add(new lostmanager.util.Klingel());
		// Jonas' DMs als zweiter Chatweg neben WhatsApp (JONAS_DM_AUS=1 schaltet ab)
		classes.add(new lostmanager.util.JonasDm());
		// DM-Assistent: Signal fuer DMs ohne Sonderweg (DM_ASSISTENT_SIGNAL_AUS=1 schaltet ab)
		classes.add(new lostmanager.util.AssistentDm());
		// Eine Journalzeile je Slash-Befehl (nur Optionsnamen, nie Werte)
		classes.add(new lostmanager.util.BefehlsProtokoll());

		return classes.toArray();
	}

	@SuppressWarnings("null")
	@Override
	public void onReady(ReadyEvent event) {
		setJda(event.getJDA());
		lostmanager.util.DiscordLogger.setJda(event.getJDA());
		registerCommands(event.getJDA(), guild_id);
		// Start REST API Server
		try {
			restApiServer = new lostmanager.webserver.api.RestApiServer(rest_api_port);
			restApiServer.start();
		} catch (final IOException e) {
			System.err.println("Failed to start REST API Server: " + e.getMessage());
		}
		startPeriodicBackgroundTasks();
	}

	@SuppressWarnings("null")
	@Override
	public void onShutdown(ShutdownEvent event) {
		stopScheduler();
		if (uploadServer != null) {
			uploadServer.stop();
		}
		if (restApiServer != null) {
			restApiServer.stop();
		}
	}

	public static void setJda(JDA instance) {
		jda = instance;
	}

	public static JDA getJda() {
		return jda;
	}

	/** Serialisiert die Neustarts. Siehe {@link #restartAllEvents()}. */
	private static final Object NEUSTART_SPERRE = new Object();

	/**
	 * Steht auf true, solange ein Neustart angefordert, aber noch nicht begonnen
	 * hat. Fasst mehrere Anforderungen kurz hintereinander zu einer zusammen.
	 */
	private static final java.util.concurrent.atomic.AtomicBoolean NEUSTART_ANGEFORDERT =
			new java.util.concurrent.atomic.AtomicBoolean();

	/**
	 * Baut Scheduler und Einplanungen neu auf.
	 *
	 * **Laeuft nie zweimal gleichzeitig, und das ist der Kern.** Bis zum
	 * 22.09.2026 startete jeder Aufruf einfach einen Thread, der
	 * {@code schedulertasks} herunterfuhr und neu zuwies. Zwei ueberlappende
	 * Laeufe ergaben dabei zuverlaessig ein Leck:
	 *
	 * <pre>
	 * A: liest pool1, faehrt pool1 herunter, setzt pool2, startet Poller auf pool2
	 * B: liest pool1 (schon herunter), faehrt pool1 herunter (wirkungslos),
	 *    setzt pool3, startet Poller auf pool3
	 * </pre>
	 *
	 * pool2 wurde nie heruntergefahren - seine Poller liefen weiter, obwohl das
	 * Feld laengst auf pool3 zeigte. Und ueberlappen ist hier der Normalfall, nicht
	 * die Ausnahme: {@code initializeCWLastStates()} fragt fuer jeden Clan mit
	 * CW-Events die CoC-API, ein Durchlauf dauert also viele Sekunden.
	 *
	 * Die Folge war sichtbar: Keksi bekam am 22.09.2026 dieselbe
	 * Trophaeen-Aenderung vierfach als DM, im Abstand von je zwei bis vier
	 * Sekunden - vier ueberlebende Player-Event-Poller aus vier verwaisten Pools.
	 * Bei einem CW-Kickpunkt-Event waere daraus eine vierfache Bestrafung geworden.
	 *
	 * Zusaetzlich werden mehrere Anforderungen kurz hintereinander zu einer
	 * zusammengefasst: wer ueber die Website drei Events anlegt und wieder
	 * loescht, braucht keine sechs vollstaendigen Neuaufbauten mit je einer Runde
	 * CoC-API. Der wartende Lauf liest die Tabelle ohnehin frisch.
	 */
	public static void restartAllEvents() {
		// Ist schon einer angefordert und noch nicht gestartet, nimmt der unsere
		// Aenderung mit - er liest die Tabelle erst, wenn er drankommt.
		if (!NEUSTART_ANGEFORDERT.compareAndSet(false, true)) {
			return;
		}
		// Run in a separate thread to avoid crashing the bot if there are errors
		new Thread(() -> {
			synchronized (NEUSTART_SPERRE) {
				// Ab hier zaehlt eine neue Anforderung wieder, denn ab hier wird
				// gelesen: was jetzt noch dazukommt, braucht einen eigenen Lauf.
				NEUSTART_ANGEFORDERT.set(false);
				try {
					restartAllEventsInternal();
				} catch (final Exception e) {
					System.err.println("Error in restartAllEvents: " + e.getMessage());
				}
			}
		}, "RestartAllEventsThread").start();
	}

	private static void restartAllEventsInternal() {
		// Erst die Politik aendern, dann herunterfahren. Ohne das ist
		// shutdown() beim ScheduledThreadPoolExecutor **kein** Abbruch:
		// executeExistingDelayedTasksAfterShutdown steht standardmaessig auf
		// true, bereits eingeplante Aufgaben feuern also zu ihrer Zeit auch
		// aus dem heruntergefahrenen Pool heraus.
		//
		// Das war nicht theoretisch. Am 22.09.2026 hat ein Giveaway im Kanal
		// "F2P Giveaway" neunzehnmal hintereinander ausgelost und jedes Mal
		// andere Gewinner angepingt. Grund: jeder Aufruf von restartAllEvents
		// plant unten ueber scheduleAllActiveGiveaways alle laufenden
		// Giveaways erneut ein, die Einplanungen der vorigen Durchlaeufe
		// ueberlebten das shutdown() aber. Vierundzwanzig Neustarts des
		// Schedulers am Vorabend - Tests des neuen Schreibwegs fuer Listening
		// Events, die jeder restartAllEvents ausloesen - ergaben
		// vierundzwanzig Auslosungen derselben Verlosung.
		//
		// Dass die Aufgaben wirklich verschwinden, ist ausserdem genau die
		// Eigenschaft, auf der das Loeschen eines Listening Events beruht: ein
		// Event, dessen Feuerzeit unter fuenf Minuten entfernt ist, liegt
		// bereits als Aufgabe im Pool und wuerde sonst trotz geloeschter Zeile
		// feuern.
		if (schedulertasks instanceof java.util.concurrent.ScheduledThreadPoolExecutor pool) {
			pool.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
			pool.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
		}
		schedulertasks.shutdown();
		// Die ausstehenden Aufgaben des alten Pools laufen ab hier nicht mehr, ihre
		// Einträge in der Einplanung wären nur noch Altlast.
		lostmanager.util.EventEinplanung.BOT.allesVergessen();
		// Use a multi-threaded pool (matching the initial field size) so a single
		// blocked/long-running event cannot stall the polling loop or other due events.
		schedulertasks = Executors.newScheduledThreadPool(10);
		endClanGamesSavings();
		startClanGamesSavings();
		scheduleSeasonEndWinsSaving();
		scheduleSeasonStartWinsSaving();
		
		// Schedule active giveaways exactly at their end time
		lostmanager.commands.discord.util.giveaway.scheduleAllActiveGiveaways(getJda());

		// Start unified event polling system that checks all events periodically
		startEventPolling();

		// Player events watch a value instead of a point in time, so they get their
		// own poll loop on the same (freshly created) scheduler.
		lostmanager.util.PlayerEventPoller.start();
	}

	/**
	 * Execute an event with retry logic and validation
	 * 
	 * @param le         The listening event to execute
	 * @param eventId    The event ID for logging
	 * @param maxRetries Maximum number of retry attempts
	 * @param fireTarget the calculated fire time this run belongs to (raid end check)
	 */
	@SuppressWarnings("BusyWait")
	private static String executeEventWithRetry(ListeningEvent le, Long eventId, int maxRetries, long fireTarget) {
		int attempt = 0;
		boolean success = false;

		while (attempt <= maxRetries && !success) {
			try {
				System.out.println(
						"Executing event " + eventId + " (attempt " + (attempt + 1) + "/" + (maxRetries + 1) + ")");

				// Validate that the event should still fire
				if (!shouldEventFire(le, fireTarget)) {
					System.out.println("Event " + eventId + " validation failed - conditions no longer met, skipping");
					return ListeningEvent.RESULT_CONDITION_GONE;
				}

				// Execute the event
				le.fireEvent();

				// If we reach here, event fired successfully
				System.out.println("Event " + eventId + " executed successfully");
				success = true;

			} catch (final Exception e) {
				System.err.println("Event " + eventId + " execution failed (attempt " + (attempt + 1) + "/"
						+ (maxRetries + 1) + "): " + e.getMessage());

				// If not the last attempt, wait before retrying
				if (attempt < maxRetries) {
					long waitTime = (long) Math.pow(2, attempt) * 5000; // 5s, 10s, 20s
					System.err.println("Retrying event " + eventId + " in " + (waitTime / 1000) + " seconds...");
					try {
						Thread.sleep(waitTime);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
						System.err.println("Event " + eventId + " retry interrupted");
						return ListeningEvent.RESULT_ERROR;
					}
				} else {
					System.err.println("Event " + eventId + " failed after " + (maxRetries + 1) + " attempts");
				}
			}
			attempt++;
		}
		return success ? ListeningEvent.RESULT_FIRED : ListeningEvent.RESULT_ERROR;
	}

	/**
	 * Runs an event and records what came of it, so the list command can tell a
	 * firing that delivered from one that ran and found nothing worth posting from
	 * one that never happened at all.
	 *
	 * @param le         the event
	 * @param fireTarget the calculated fire time this run belongs to
	 */
	private static void runAndRecord(ListeningEvent le, long fireTarget) {
		// Die Feuerzeit beanspruchen, bevor gearbeitet wird. Ein CWL-Tag-Handler
		// braucht knapp eine Minute, und der Anspruch ist das, was einen
		// dazwischen startenden Poll-Durchlauf daran hindert, dieselbe Feuerung
		// ein zweites Mal einzuplanen - bei einem Kickpunkt-Event hiesse das,
		// Leute doppelt zu bestrafen.
		//
		// Seit dem 22.09.2026 ist der Anspruch ein bedingtes UPDATE statt eines
		// blossen Schreibens. Vorher war er nur eine Notiz: zwei Laeufe konnten
		// beide die Bedingung pruefen, beide schreiben und beide arbeiten. Genau
		// das ist an dem Tag passiert, als verwaiste Scheduler mehrere Poller
		// gleichzeitig laufen liessen.
		try {
			if (!le.claimFiring(fireTarget, SAME_OCCASION_TOLERANCE)) {
				System.out.println("Event " + le.getId() + " ist fuer diese Feuerzeit bereits beansprucht, "
						+ "dieser Lauf tut nichts.");
				return;
			}
		} catch (final Exception e) {
			System.err.println("Event " + le.getId() + " NICHT gefeuert, Anspruch gescheitert: " + e.getMessage());
			return;
		}

		String result = ListeningEvent.RESULT_ERROR;
		try {
			result = executeEventWithRetry(le, le.getId(), 3, fireTarget);
		} catch (final Exception e) {
			System.err.println("Error executing event " + le.getId() + ": " + e.getMessage());
		} finally {
			try {
				le.markFireResult(result);
			} catch (final Exception e) {
				System.err.println("Could not record firing of event " + le.getId() + ": " + e.getMessage());
			}
		}
	}

	/**
	 * Two calculated fire times this close together are the same firing occasion,
	 * only re-read after the CoC API nudged a war end time. Consecutive occasions of
	 * one event are a CWL day, a war or a raid weekend apart, so six hours separates
	 * the two cases with room to spare.
	 */
	public static final long SAME_OCCASION_TOLERANCE = 6 * 60 * 60 * 1000L;

	/**
	 * How late an event may be and still be worth firing. A reminder is bounded by
	 * its own lead time - a "15 minutes left" ping half an hour late would be about
	 * a war that is already over - and nothing waits longer than half an hour.
	 *
	 * The old code used a flat five minutes and, worse, remembered the event as
	 * handled once it fell past that, so a single slow or API-throttled poll cycle
	 * dropped the reminder for good without printing anything.
	 */
	public static long latenessToleranceFor(ListeningEvent le) {
		long cap = 30 * 60 * 1000L;
		long duration = le.getDurationUntilEnd();
		return duration > 0 ? Math.min(cap, duration) : cap;
	}

	/**
	 * Holt den letzten, schon vergangenen Anlass eines Events nach oder vermerkt
	 * ihn als ausgelassen, falls er nie bearbeitet wurde (Backlog 16.11.2026,
	 * Frage 2). Dedupliziert wird wie überall über {@code last_fire_target} und den
	 * Anspruch in {@link #runAndRecord}.
	 *
	 * @return true, wenn das Event in diesem Durchlauf damit erledigt ist
	 */
	static boolean verpasstenAnlassBehandeln(ListeningEvent le, long jetzt, java.util.Set<Long> scheduledEvents,
			java.util.Map<Long, Long> scheduledEventTimestamps) {
		final Long vorige = le.getVorigeFeuerzeit(jetzt);
		// Erst ohne Datenbank aussieben: fast immer gibt es nichts Junges zu prüfen.
		if (vorige == null || vorige > jetzt || jetzt - vorige > SAME_OCCASION_TOLERANCE) {
			return false;
		}
		final long toleranz = latenessToleranceFor(le);
		final long id = le.getId();
		switch (lostmanager.util.VerpassteFeuerzeit.pruefe(vorige, le.getLastFireTarget(), jetzt, toleranz,
				SAME_OCCASION_TOLERANCE)) {
			case NACHHOLEN -> {
				System.out.println("Nachgeholt: Event " + id + " (" + le.getListeningType() + ", clan "
						+ le.getClanTag() + ") hatte seinen Anlass vor " + ((jetzt - vorige) / 60000)
						+ " min verpasst, feuert jetzt");
				scheduledEvents.add(id);
				scheduledEventTimestamps.put(id, vorige);
				lostmanager.util.EventEinplanung.Eintrag eintrag = lostmanager.util.EventEinplanung.BOT.einplanen(id,
						vorige);
				eintrag.setFuture(schedulertasks
						.submit(lostmanager.util.EventEinplanung.BOT.aufgabe(eintrag, () -> runAndRecord(le, vorige))));
				return true;
			}
			case AUSLASSEN -> {
				System.err.println("Skipping event " + id + " (" + le.getListeningType() + ", clan " + le.getClanTag()
						+ "): fire time missed by " + ((jetzt - vorige) / 1000 / 60) + " minutes, tolerance is "
						+ (toleranz / 1000 / 60) + " minutes (vergangener Anlass, Poller lief nicht)");
				le.markFired(vorige, ListeningEvent.RESULT_LATE_SKIPPED);
				return false;
			}
			default -> {
				return false;
			}
		}
	}

	/**
	 * Validate if an event should still fire by checking current state
	 * 
	 * @param le         The listening event
	 * @param fireTarget the calculated fire time this run belongs to
	 * @return true if the event should fire, false otherwise
	 */
	private static boolean shouldEventFire(ListeningEvent le, long fireTarget) {
		try {
			Clan clan = new Clan(le.getClanTag());

			// Check based on event type
			switch (le.getListeningType()) {
				case CS -> {
					// Clan Games events should fire regardless (they check historical data)
					return true;
				}
				case SEASONEND -> {
					// Season wins events work on stored achievement data, no live state needed
					return true;
				}
				case CW -> {
					// Check if clan war is actually active
					Boolean cwActive = clan.isCWActive();
					if (clan.didApiRequestFail()) {
						System.err.println("CW event validation: API request failed - could not confirm war state, "
								+ "firing event to avoid skipping a real one");
						return true;
					}
					if (cwActive == null || !cwActive) {
						System.out.println("CW event validation: No active clan war");
						return false;
					}
					return true;
				}
				case CWLDAY -> {
					// Check if CWL is active
					Boolean cwlActive = clan.isCWLActive();
					if (clan.didApiRequestFail()) {
						System.err.println("CWL event validation: API request failed - could not confirm CWL state, "
								+ "firing event to avoid skipping a real one");
						return true;
					}
					if (cwlActive == null || !cwlActive) {
						System.out.println("CWL event validation: No active CWL");
						return false;
					}
					return true;
				}
				case RAID -> {
					// Check if raid is active
					boolean raidActive = clan.RaidActive();
					if (clan.didApiRequestFail()) {
						System.err.println("Raid event validation: API request failed - could not confirm raid state, "
								+ "firing event to avoid skipping a real one");
						return true;
					}
					// Raidfails events fire exactly at raid end - the API may already report
					// state "ended" at that point, so "ongoing" must not be required here.
					// The handler itself validates the raid state.
					if (le.getActionType() == ListeningEvent.ACTIONTYPE.RAIDFAILS) {
						return true;
					}
					if (raidActive) {
						return true;
					}
					// Ein Event zum Raid-Ende darf auch feuern, wenn die API den Raid schon als
					// "ended" meldet - solange es derselbe Raid ist (Ende passt zur Feuerzeit).
					// Vorher fiel die Endauswertung dann still aus (condition_gone).
					if (ListeningEvent.raidEndauswertungZulassen(le.getDurationUntilEnd(),
							clan.getRaidEndTimeMillis(), fireTarget)) {
						System.out.println("Raid event validation: Raid already ended, but it is the raid this "
								+ "end-of-raid event belongs to - firing");
						return true;
					}
					System.out.println("Raid event validation: No active raid");
					return false;
				}
				case FIXTIMEINTERVAL -> {
					// Fixed time events should always fire
					return true;
				}
				default -> {
					// Unknown types should fire (conservative approach)
					return true;
				}
			}
		} catch (final Exception e) {
			// If validation fails, log but allow event to fire (conservative approach)
			System.err.println("Event validation check failed: " + e.getMessage() + " - allowing event to fire");
			return true;
		}
	}

	/**
	 * Unified event polling system that checks all events periodically Checks every
	 * 2 minutes and schedules events that are within 5 minutes of firing This
	 * handles all event types uniformly including CW start triggers
	 */
	private static void startEventPolling() {
		// Track which events have been scheduled to avoid duplicate scheduling
		final java.util.Set<Long> scheduledEvents = java.util.concurrent.ConcurrentHashMap.newKeySet();
		// Track timestamps of scheduled events to allow cleanup of old ones
		final java.util.Map<Long, Long> scheduledEventTimestamps = new java.util.concurrent.ConcurrentHashMap<>();
		// Welche Start-Auslöser je Clan in diesem Krieg schon feuerten: statisch
		// (FIRED_START_EVENTS), damit ein Neuaufbau (restartAllEvents) sie nicht vergisst –
		// der alte Poll-Durchlauf läuft nach shutdown() noch zu Ende und überlappt mit dem
		// neuen (Review 09.12.2026).
		final java.util.Map<String, java.util.Set<Long>> firedStartEvents = FIRED_START_EVENTS;

		Runnable pollingTask = () -> {
			// Review 09.12.2026: restartAllEvents läuft beim Start vor dem Discord-Login. Ein
			// fälliges Event feuerte dann ohne Bot, die Meldung ging verloren (der Sendefehler
			// wird geschluckt, also keine Wiederholung) und die Feuerzeit galt als verbraucht.
			// Wie PlayerEventPoller: Takt auslassen, der nächste kommt nach 2 min.
			if (getJda() == null) {
				return;
			}
			try {
				String sql = "SELECT id FROM listening_events";
				ArrayList<Long> ids = DBUtil.getArrayListFromSQL(sql, Long.class);

				// Fresh every cycle: shared within a cycle to save requests, thrown away
				// afterwards so no event is ever scheduled off stale war data.
				final java.util.Map<String, lostmanager.datawrapper.Clan> clanCache = new java.util.HashMap<>();

				long currentTime = System.currentTimeMillis();
				long schedulingThreshold = 5 * 60 * 1000; // 5 minutes in milliseconds
				long cleanupThreshold = 60 * 60 * 1000; // 1 hour - events scheduled this long ago can be cleaned up

				// Clean up old scheduled events (events whose fire time has passed by more than
				// 1 hour)
				java.util.Iterator<java.util.Map.Entry<Long, Long>> iterator = scheduledEventTimestamps.entrySet()
						.iterator();
				while (iterator.hasNext()) {
					java.util.Map.Entry<Long, Long> entry = iterator.next();
					Long eventId = entry.getKey();
					Long fireTime = entry.getValue();

					// If the event's fire time has passed by more than 1 hour, remove it
					if (fireTime != null && fireTime < (currentTime - cleanupThreshold)) {
						scheduledEvents.remove(eventId);
						iterator.remove();
					}
				}

				// First pass: Group start events by clan for batch processing
				// Map to group start events by clan tag
				java.util.Map<String, java.util.List<Long>> cwStartEventsByClan = new java.util.HashMap<>();
				// Track clan state updates to apply after processing all events
				java.util.Map<String, String> clanStateUpdates = new java.util.HashMap<>();

				for (final Long id : ids) {
					try {
						ListeningEvent le = new ListeningEvent(id);
						long duration = le.getDurationUntilEnd();

						// Handle "start" triggers (duration = -1) specially
						if (duration == -1) {
							// For start triggers, group by clan for batch processing
							if (le.getListeningType() == ListeningEvent.LISTENINGTYPE.CW) {
								String clanTag = le.getClanTag();
								cwStartEventsByClan.computeIfAbsent(clanTag, _ -> new java.util.ArrayList<>()).add(id);
							}
							continue; // Don't process start triggers as regular time-based events yet
						}

						// Skip if already handed to the scheduler in this run
						if (scheduledEvents.contains(id)) {
							continue;
						}

						// Share one Clan per tag for the whole cycle. Clan memoises its API
						// lookups, so this turns "one league group request plus a full war tag
						// scan per event" into "per clan" - with 65 CWL events across 17 clans
						// that is the difference between a cycle that fits in its two minute
						// period and one that does not.
						le.withCachedClan(clanCache.computeIfAbsent(le.getClanTag(),
								lostmanager.datawrapper.Clan::new));

						// For regular time-based events, check timestamp
						Long timestamp = le.getTimestamp();

						// Steht der aktuelle Anlass nicht unmittelbar an, könnte der vorige
						// verpasst sein (CWL-Tag, Saisonende, Clanspiele, Raid springen sofort
						// zum nächsten) - siehe VerpassteFeuerzeit.
						long pruefzeit = System.currentTimeMillis();
						if ((timestamp == null || timestamp == Long.MAX_VALUE
								|| timestamp - pruefzeit > schedulingThreshold)
								&& verpasstenAnlassBehandeln(le, pruefzeit, scheduledEvents, scheduledEventTimestamps)) {
							continue;
						}

						// Skip if timestamp is null or invalid
						if (timestamp == null || timestamp == Long.MAX_VALUE) {
							continue;
						}

						// Already dealt with for this firing occasion? Compared with a wide
						// tolerance because the CoC API shifts war end times by minutes while a
						// war runs, while two consecutive occasions of the same event are a day
						// or more apart. This lives in the database rather than in memory so a
						// restart cannot replay a reminder that already went out.
						Long lastTarget = le.getLastFireTarget();
						if (lastTarget != null && Math.abs(lastTarget - timestamp) < SAME_OCCASION_TOLERANCE) {
							continue;
						}

						// Use fresh current time for calculation to avoid processing delays
						long timeUntilFire = timestamp - System.currentTimeMillis();

						if (timeUntilFire > schedulingThreshold) {
							continue; // not due yet, a later cycle will pick it up
						}

						if (timeUntilFire > 0) {
							System.out.println(
									"Scheduling event " + id + " to fire in " + (timeUntilFire / 1000) + " seconds");
							scheduledEvents.add(id);
							scheduledEventTimestamps.put(id, timestamp);
							// Über die Einplanung, damit /listeningevent edit diese Aufgabe
							// verlässlich verwerfen kann - siehe EventEinplanung.
							lostmanager.util.EventEinplanung.Eintrag eintrag = lostmanager.util.EventEinplanung.BOT
									.einplanen(id, timestamp);
							eintrag.setFuture(schedulertasks.schedule(
									lostmanager.util.EventEinplanung.BOT.aufgabe(eintrag,
											() -> runAndRecord(le, timestamp)),
									timeUntilFire, TimeUnit.MILLISECONDS));
						} else {
							long lateBy = -timeUntilFire;
							long tolerance = latenessToleranceFor(le);
							if (lateBy <= tolerance) {
								System.out.println("Firing overdue event " + id + " immediately ("
										+ (lateBy / 1000 / 60) + " min late)");
								scheduledEvents.add(id);
								scheduledEventTimestamps.put(id, timestamp);
								lostmanager.util.EventEinplanung.Eintrag eintrag = lostmanager.util.EventEinplanung.BOT
										.einplanen(id, timestamp);
								eintrag.setFuture(schedulertasks.submit(lostmanager.util.EventEinplanung.BOT
										.aufgabe(eintrag, () -> runAndRecord(le, timestamp))));
							} else {
								// This is the case that used to disappear without a trace: too
								// late to be useful, so still not fired - but now said out loud
								// and written down, so the list command can show it.
								System.err.println("Skipping event " + id + " (" + le.getListeningType() + ", clan "
										+ le.getClanTag() + "): fire time missed by " + (lateBy / 1000 / 60)
										+ " minutes, tolerance is " + (tolerance / 1000 / 60) + " minutes");
								scheduledEvents.add(id);
								scheduledEventTimestamps.put(id, timestamp);
								le.markFired(timestamp, ListeningEvent.RESULT_LATE_SKIPPED);
							}
						}
					} catch (final Exception e) {
						System.err.println("Error processing event " + id + ": " + e.getMessage());
						System.out.println(e.getMessage());
					}
				}

				// Second pass: Check clan war states ONCE per clan and fire all start events
				// for that clan
				for (java.util.Map.Entry<String, java.util.List<Long>> entry : cwStartEventsByClan.entrySet()) {
					String clanTag = entry.getKey();
					java.util.List<Long> eventIds = entry.getValue();

					try {
						lostmanager.datawrapper.Clan clan = clanCache.computeIfAbsent(clanTag,
								lostmanager.datawrapper.Clan::new);

						// Get last known state (only once per clan)
						String lastState = getCWLastState(clanTag);

						// Get current state (only once per clan)
						org.json.JSONObject cwJson = clan.getCWJson();
						if (cwJson == null) {
							System.err.println("No war state for clan " + clanTag + " this cycle, skipping its "
									+ eventIds.size() + " start event(s)");
							continue;
						}
						String currentState = cwJson.getString("state");
						// Zustand frisch gesehen: ein Neuaufbau darf den gemerkten Zustand behalten.
						cwZustandGesehen(clanTag, System.currentTimeMillis());

						// Check if war just started (only once per clan). Aus "unbekannt" (keine
						// API-Antwort seit dem Start) zählt ein laufender Krieg nur, wenn seine
						// Vorbereitung nach dem Bot-Start begann - siehe KriegsstartErkennung.
						boolean warJustStarted = lostmanager.util.KriegsstartErkennung.istKriegsstart(lastState,
								currentState,
								lostmanager.util.KriegsstartErkennung
										.zeitLesen(cwJson.optString("preparationStartTime", null)),
								BOT_START_MILLIS);
						if (!warJustStarted && lastState.isEmpty()
								&& lostmanager.util.KriegsstartErkennung.laeuft(currentState)) {
							// Krieg lief schon vor dem Start: nur den Zustand nachtragen, damit
							// das Ende und der nächste Start wieder erkannt werden.
							setCWLastState(clanTag, currentState);
							System.out.println("CW state for clan " + clanTag + " first seen as " + currentState
									+ " (war already running before start, no start events)");
						}

						// Fire all start events for this clan if war just started
						if (warJustStarted) {
							System.out.println("CW Start detected for clan " + clanTag + ", firing " + eventIds.size()
									+ " events");
							// Mark state for update AFTER all events are processed
							clanStateUpdates.put(clanTag, currentState);

							// Get or create set of fired events for this clan
							java.util.Set<Long> clanFiredEvents = firedStartEvents.computeIfAbsent(clanTag,
									_ -> java.util.concurrent.ConcurrentHashMap.newKeySet());

							// Fire all events that haven't been fired yet for this war
							final Long kriegsEnde = lostmanager.util.KriegsstartErkennung
									.zeitLesen(cwJson.optString("endTime", null));
							for (final Long eventId : eventIds) {
								// add() statt contains()+add(): zwei überlappende Poller dürfen
								// denselben Auslöser nicht beide feuern.
								if (clanFiredEvents.add(eventId)) {
									System.out.println("Firing start event " + eventId + " for clan " + clanTag);
									startAusloeserFeuern(eventId, clanTag, kriegsEnde);
								} else {
									System.out.println("Start event " + eventId
											+ " already fired for current war in clan " + clanTag + ", skipping");
								}
							}
						} else if (lostmanager.util.KriegsstartErkennung.laeuft(currentState)) {
							// Krieg läuft, Start nicht (mehr) als Übergang sichtbar: nachholen, was für
							// diesen Krieg nachweislich noch nicht lief (Backlog 16.11.2026, Frage 3).
							startAusloeserNachholen(clanTag, eventIds, cwJson, currentState);
						} else if (currentState.equals("notInWar") || currentState.equals("warEnded")) {
							// War ended, clear fired events for this clan to allow re-firing on next war
							firedStartEvents.remove(clanTag);
							START_OHNE_KRIEGSENDE.removeAll(eventIds); // gehören zum beendeten Krieg
							String previousState = getCWLastState(clanTag);
							if (!previousState.equals("notInWar") && !previousState.equals("warEnded")) {
								setCWLastState(clanTag, currentState);
								System.out.println("CW ended for clan " + clanTag + ", updated state from "
										+ previousState + " to notInWar");
							}
						}
					} catch (final Exception e) {
						// Was JSONException only, so a null war response threw an NPE straight
						// past this handler and aborted the whole poll cycle - every event not
						// yet reached that round simply never got looked at.
						System.err.println("Error checking war state for clan " + clanTag + ": " + e);
					}
				}

				// Apply clan state updates after processing all events
				for (java.util.Map.Entry<String, String> entry : clanStateUpdates.entrySet()) {
					setCWLastState(entry.getKey(), entry.getValue());
					System.out.println("Updated CW state for clan " + entry.getKey() + " to " + entry.getValue());
				}
			} catch (final Exception e) {
				System.err.println("Error in event polling: " + e.getMessage());
				System.out.println(e.getMessage());
			}
		};

		// Initialize CW states for start trigger detection
		initializeCWLastStates();

		// Run immediately on startup, then every 2 minutes
		schedulertasks.scheduleAtFixedRate(lostmanager.util.TaktSchutz.sicher("Event-Polling", pollingTask), 0, 2,
				TimeUnit.MINUTES);
		System.out.println("Event polling system started - checking every 2 minutes");
	}

	/**
	 * Initialize CW last states to current state to prevent false start triggers on
	 * restart
	 */
	private static void initializeCWLastStates() {
		// Get all clans with CW events (not just start triggers)
		String sql = "SELECT DISTINCT clan_tag FROM listening_events WHERE listeningtype = 'cw'";
		ArrayList<String> clanTags = DBUtil.getArrayListFromSQL(sql, String.class);

		for (final String clanTag : clanTags) {
			try {
				lostmanager.datawrapper.Clan clan = new lostmanager.datawrapper.Clan(clanTag);
				org.json.JSONObject cwJson = clan.getCWJson();
				// Keine Antwort (API-Wartung, 403, Netz) heißt NICHT "notInWar": der Zustand
				// bleibt unbekannt. Am 18.11.2026 trug ein Neustart während einer Wartung hier
				// überall notInWar ein, und die zurückkehrenden laufenden Kriege feuerten ihre
				// Start-Auslöser erneut. Der erste erfolgreiche Abruf im Polling trägt nach.
				String currentState = cwJson == null ? null : cwJson.optString("state", null);
				if (currentState == null || currentState.isEmpty()) {
					System.out.println("CW state for clan " + clanTag + " unknown at startup (no API answer)");
					continue;
				}

				// Nur, wenn noch kein Zustand bekannt ist. restartAllEvents (jede
				// Event-Änderung über Befehl/Website) ruft das hier auch auf; vorher
				// überschrieb es den bekannten Zustand mit dem aktuellen, und ein Krieg,
				// der seit dem letzten Poll begonnen hatte, galt nie als Start – CW-Spender
				// und Filler fielen für ihn aus (Review 09.12.2026).
				if (startzustandMerken(clanTag, currentState, System.currentTimeMillis())) {
					System.out.println("Initialized CW state for clan " + clanTag + ": " + currentState);
				}
			} catch (final Exception e) {
				System.err.println("Error initializing CW state for clan " + clanTag + ": " + e);
			}
		}
	}

	/** Startzeit der JVM - Kriege, deren Vorbereitung davor begann, sind kein Start. */
	private static final long BOT_START_MILLIS = java.lang.management.ManagementFactory.getRuntimeMXBean()
			.getStartTime();

	// Simple in-memory storage for last war states
	// Concurrent: alter und neuer Poller laufen nach restartAllEvents kurz parallel.
	private static final java.util.Map<String, String> cwLastStates = new java.util.concurrent.ConcurrentHashMap<>();

	private static final java.util.Map<String, java.util.Set<Long>> FIRED_START_EVENTS = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Feuert einen CW-Start-Auslöser für den Krieg, der um {@code kriegsEnde} endet -
	 * genau einmal je Krieg, festgehalten in {@code last_fire_target}. Vorher lag das
	 * nur im Speicher ({@link #FIRED_START_EVENTS}); nach einem Neustart wusste
	 * niemand, ob der Filler für den laufenden Krieg schon erfasst war.
	 *
	 * @param kriegsEnde Ende des Kriegs laut API, null wenn nicht lesbar (dann ohne
	 *                   Vermerk, wie bisher)
	 */
	static void startAusloeserFeuern(final Long eventId, final String clanTag, final Long kriegsEnde) {
		// Start-Auslöser laufen sofort und bewusst nicht über die Einplanung: verworfen
		// wäre der Kriegsbeginn für diesen Krieg verpasst.
		if (kriegsEnde != null) {
			START_GEFEUERT_FUER.put(eventId, kriegsEnde);
		} else {
			START_OHNE_KRIEGSENDE.add(eventId);
		}
		startAusloeserAusfuehren(() -> {
			final ListeningEvent le = new ListeningEvent(eventId);
			boolean vermerkt = false;
			if (kriegsEnde != null) {
				try {
					if (!le.claimFiring(kriegsEnde, SAME_OCCASION_TOLERANCE)) {
						System.out.println("Start event " + eventId + " für clan " + clanTag
								+ " ist für diesen Krieg schon gelaufen, dieser Lauf tut nichts.");
						return;
					}
					vermerkt = true;
				} catch (final Exception e) {
					// Datenbank weg: lieber feuern als den Krieg verlieren (wie vor dem Vermerk).
					System.err.println("Start event " + eventId + ": Vermerk nicht speicherbar, feuere trotzdem: "
							+ e.getMessage());
				}
			}
			final boolean ohneAnspruch = kriegsEnde != null && !vermerkt;
			// Wiederholt an Ort und Stelle: der nächste Poll erkennt diesen Kriegsstart
			// nicht noch einmal (siehe StartAusloeser).
			final int versuche = lostmanager.util.StartAusloeser.mitWiederholung("start trigger " + eventId,
					le::fireEvent, lostmanager.util.StartAusloeser.WARTEZEITEN_MS, Thread::sleep);
			if (versuche > 0) {
				System.out.println("Successfully fired start event " + eventId + " for clan " + clanTag
						+ (versuche > 1 ? " (Versuch " + versuche + ")" : ""));
			}
			if (vermerkt) {
				le.markFireResult(versuche > 0 ? ListeningEvent.RESULT_FIRED : ListeningEvent.RESULT_ERROR);
			} else if (ohneAnspruch) {
				// Zweitprüfung 10.12.2026: ohne Vermerk hielte ein Neustart im selben Krieg den
				// Auslöser für „nicht gelaufen“ und holte ihn nach (Spender lost neu aus).
				// Die Datenbank ist inzwischen vielleicht zurück: jetzt nachtragen.
				le.markFired(kriegsEnde, versuche > 0 ? ListeningEvent.RESULT_FIRED : ListeningEvent.RESULT_ERROR);
			}
		});
	}

	/**
	 * Backlog 16.11.2026, Frage 3: Begann die Vorbereitung, während der Bot neu
	 * startete, trägt {@link #initializeCWLastStates} schon „preparation“ ein, und
	 * der Übergang wird nie gesehen. Filler fehlten dann in cw_fillers und bekämen am
	 * Kriegsende den Kickpunkt; der CW-Spender lief nicht.
	 *
	 * Nachgeholt wird nur, was einen Vermerk hat und für diesen Krieg nachweislich
	 * nicht lief ({@link #startNachholen}). Der Anspruch in
	 * {@link #startAusloeserFeuern} verhindert ein zweites Feuern auch zwischen zwei
	 * überlappenden Pollern.
	 */
	private static void startAusloeserNachholen(String clanTag, java.util.List<Long> eventIds,
			org.json.JSONObject cwJson, String zustand) {
		final Long kriegsEnde = lostmanager.util.KriegsstartErkennung.zeitLesen(cwJson.optString("endTime", null));
		if (kriegsEnde == null) {
			return;
		}
		for (final Long eventId : eventIds) {
			if (START_OHNE_KRIEGSENDE.remove(eventId)) {
				// Beim Start war das Kriegsende nicht lesbar, gefeuert wurde trotzdem: der Lauf
				// gehört zu diesem Krieg. Vermerk nachtragen statt ein zweites Mal feuern
				// (Zweitprüfung 10.12.2026).
				START_GEFEUERT_FUER.put(eventId, kriegsEnde);
				try {
					new ListeningEvent(eventId).markFired(kriegsEnde, ListeningEvent.RESULT_FIRED);
				} catch (final Exception e) {
					System.err.println("Start event " + eventId + ": Vermerk nicht nachtragbar: " + e.getMessage());
				}
				continue;
			}
			Long hierGefeuert = START_GEFEUERT_FUER.get(eventId);
			if (hierGefeuert != null && Math.abs(hierGefeuert - kriegsEnde) < SAME_OCCASION_TOLERANCE) {
				// In diesem Prozess für diesen Krieg schon gefeuert - auch wenn der Vermerk in
				// der Datenbank scheiterte. Spart nebenbei die Abfrage in jedem Poll.
				continue;
			}
			try {
				ListeningEvent le = new ListeningEvent(eventId);
				if (!startNachholen(le.getActionType(), zustand, le.getLastFireTarget(), kriegsEnde)) {
					continue;
				}
				System.out.println("Start-Auslöser " + eventId + " für clan " + clanTag + " nachgeholt: Krieg läuft ("
						+ zustand + "), für ihn noch nicht gelaufen (Beginn nicht gesehen, etwa beim Neustart)");
				startAusloeserFeuern(eventId, clanTag, kriegsEnde);
			} catch (final Exception e) {
				System.err.println("Start-Auslöser " + eventId + " für clan " + clanTag + " nicht nachholbar: " + e);
			}
		}
	}

	/**
	 * Ob ein Start-Auslöser für den laufenden Krieg nachgeholt wird.
	 *
	 * @param letztesZiel {@code last_fire_target}: Ende des Kriegs, für den er zuletzt
	 *                    lief. null = noch nie mit Vermerk gelaufen (neu angelegt oder
	 *                    vor dieser Änderung) - dann nicht, sonst feuerte nach dem
	 *                    Ausliefern jeder Spender für den laufenden Krieg ein zweites Mal
	 *                    und loste neu aus.
	 */
	static boolean startNachholen(ListeningEvent.ACTIONTYPE art, String zustand, Long letztesZiel, long kriegsEnde) {
		if (letztesZiel == null || Math.abs(letztesZiel - kriegsEnde) < SAME_OCCASION_TOLERANCE) {
			return false;
		}
		if (art == ListeningEvent.ACTIONTYPE.CWDONATOR) {
			// Spenden helfen nur in der Vorbereitung.
			return "preparation".equals(zustand);
		}
		return lostmanager.util.KriegsstartErkennung.laeuft(zustand);
	}

	/** Für welches Kriegsende (ms) ein Start-Auslöser in diesem Prozess zuletzt feuerte. */
	private static final java.util.Map<Long, Long> START_GEFEUERT_FUER = new java.util.concurrent.ConcurrentHashMap<>();

	/** Start-Auslöser, die feuerten, als das Kriegsende nicht lesbar war - Vermerk folgt beim nächsten Poll. */
	private static final java.util.Set<Long> START_OHNE_KRIEGSENDE = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * Ein Start-Auslöser darf nicht verloren gehen: läuft der Poll noch im alten,
	 * schon heruntergefahrenen Pool (restartAllEvents), wiese execute() ihn ab.
	 */
	private static void startAusloeserAusfuehren(Runnable aufgabe) {
		try {
			schedulertasks.execute(aufgabe);
		} catch (final java.util.concurrent.RejectedExecutionException e) {
			new Thread(aufgabe, "Startausloeser-Ersatz").start();
		}
	}

	/**
	 * Wann der gemerkte Zustand eines Clans zuletzt bestätigt wurde (Poll mit
	 * API-Antwort oder Eintrag beim Aufbau). Zweitprüfung 09.12.2026: Der Poll
	 * frischt nur Clans MIT Start-Auslöser auf. Bei allen anderen blieb der
	 * Zustand vom Bot-Start stehen; kam später ein Start-Auslöser dazu, galt ein
	 * längst laufender Krieg als „gerade begonnen“ (notInWar → inWar) und feuerte.
	 */
	private static final java.util.Map<String, Long> cwZustandStand = new java.util.concurrent.ConcurrentHashMap<>();

	/** So lange gilt ein gemerkter Zustand als frisch (Poll alle 2 min, Puffer für API-Pausen). */
	static final long CW_ZUSTAND_FRISCH_MS = 60 * 60 * 1000L;

	static void cwZustandGesehen(String clanTag, long jetzt) {
		cwZustandStand.put(clanTag, jetzt);
	}

	/**
	 * Trägt den Zustand beim (Neu-)Aufbau ein – außer ein frisch bestätigter ist
	 * schon bekannt: den behalten, sonst ginge ein Kriegsbeginn seit dem letzten
	 * Poll verloren. Ein veralteter (vom Poll nie aufgefrischter) wird ersetzt.
	 */
	static boolean startzustandMerken(String clanTag, String zustand, long jetzt) {
		Long stand = cwZustandStand.get(clanTag);
		if (cwLastStates.containsKey(clanTag) && stand != null && jetzt - stand <= CW_ZUSTAND_FRISCH_MS) {
			return false;
		}
		cwLastStates.put(clanTag, zustand);
		cwZustandStand.put(clanTag, jetzt);
		return true;
	}

	/** Nur für Tests. */
	static String cwZustand(String clanTag) {
		return getCWLastState(clanTag);
	}

	private static String getCWLastState(String clanTag) {
		return cwLastStates.getOrDefault(clanTag, "");
	}

	private static void setCWLastState(String clanTag, String state) {
		cwLastStates.put(clanTag, state);
	}

	public static void endClanGamesSavings() {
		long nowMillis = System.currentTimeMillis();
		ZonedDateTime zdt = getNext28thAt12pm();
		long endMillis = zdt.toInstant().toEpochMilli();
		long enddelay = Math.max(endMillis - nowMillis, 0);

		String sql = "SELECT coc_tag FROM players";

		Timestamp timestampend = Timestamp.from(zdt.toInstant());

		// Je Spieler abgesichert und mit garantierter Neueinplanung, siehe Stichtagslauf.
		schedulertasks.schedule(lostmanager.util.Stichtagslauf.mitNeueinplanung("Clanspiele Endstand", () -> {
			System.out.println("Es werden alle Clanspieldaten übertragen...");
			lostmanager.util.Stichtagslauf.fuerAlle(DBUtil.getArrayListFromSQL(sql, String.class),
					tag -> new Player(tag).addAchievementDataToDB(Type.CLANGAMES_POINTS, timestampend),
					"Clanspiele Endstand");
		}, Bot::endClanGamesSavings), enddelay, TimeUnit.MILLISECONDS);
	}

	/**
	 * Takes a clan games baseline for every player that does not have one yet for
	 * the running window.
	 *
	 * {@link #startClanGamesSavings()} only snapshots at the exact moment the games
	 * begin, so a bot that was restarted over that minute would leave the whole
	 * database without a baseline - and every member would then look like they
	 * scored zero points. This runs periodically while the games are on and closes
	 * that gap. It also gives members who joined mid-games a baseline, so they are
	 * measured on what they could actually still earn.
	 */
	public static void backfillClanGamesBaselines() {
		try {
			ClanGamesWindow window = ClanGamesWindow.current(System.currentTimeMillis());
			if (window == null) {
				return; // Games are not running
			}

			String existsSql = "SELECT 1 FROM achievement_data WHERE player_tag = ? AND type = 'CLANGAMES_POINTS' "
					+ "AND time >= ? AND time < ? LIMIT 1";
			int backfilled = 0;

			for (String tag : DBUtil.getArrayListFromSQL("SELECT coc_tag FROM players", String.class)) {
				try {
					Integer exists = DBUtil.getValueFromSQL(existsSql, Integer.class, tag,
							window.getBaselineLookupStart(), window.getEndTimestamp());
					if (exists != null) {
						continue;
					}
					new Player(tag).addAchievementDataToDB(Type.CLANGAMES_POINTS,
							new Timestamp(System.currentTimeMillis()));
					backfilled++;
				} catch (final Exception e) {
					System.err.println(
							"Error backfilling clan games baseline for player " + tag + ": " + e.getMessage());
				}
			}

			if (backfilled > 0) {
				System.out.println("Clan games baselines backfilled for " + backfilled + " players (window "
						+ window.getKey() + ")");
			}
		} catch (final Exception e) {
			System.err.println("Error during clan games baseline backfill: " + e.getMessage());
		}
	}

	/**
	 * Writes down who is in the current clan war lineup of every clan.
	 *
	 * The CoC API has no war history per player - warlog only reports clan level
	 * results - so participation cannot be looked up after the fact and has to be
	 * recorded while a war is running. Battle day alone lasts 24 hours and this
	 * runs every 2 hours, so no war can slip through between two passes.
	 *
	 * Only regular clan wars are recorded. CWL rounds are deliberately left out:
	 * one CWL week would otherwise add seven wars and drown out any threshold.
	 */
	/** Zeilen desselben Kriegs unter einer verschobenen, älteren oder neueren Endzeit. */
	public static final String CW_ALTE_ENDZEIT_AUFRAEUMEN = "DELETE FROM cw_participation WHERE clan_tag = ? AND war_type = 'cw' "
			+ "AND war_end_time <> ? AND war_end_time > ?::timestamp - INTERVAL '"
			+ lostmanager.datawrapper.ListeningEvent.CW_GLEICHER_KRIEG + "' AND war_end_time < ?::timestamp + INTERVAL '"
			+ lostmanager.datawrapper.ListeningEvent.CW_GLEICHER_KRIEG + "'";

	public static void recordClanWarParticipation() {
		try {
			String sql = "INSERT INTO cw_participation "
					+ "(clan_tag, player_tag, war_end_time, war_type, attacks_used, attacks_available) "
					+ "VALUES (?, ?, ?, 'cw', ?, ?) "
					+ "ON CONFLICT (clan_tag, player_tag, war_end_time) DO UPDATE SET "
					+ "attacks_used = EXCLUDED.attacks_used, attacks_available = EXCLUDED.attacks_available";

			DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
					.withZone(java.time.ZoneOffset.UTC);

			for (String clanTag : DBUtil.getArrayListFromSQL("SELECT tag FROM clans", String.class)) {
				try {
					Clan clan = new Clan(clanTag);
					if (!clan.isCWActive()) {
						continue;
					}

					org.json.JSONObject cwJson = clan.getCWJson();
					if (cwJson == null) {
						continue; // API call failed, nothing to judge the lineup by
					}
					String state = cwJson.optString("state", "");
					// Before battle day the lineup can still change
					if (!state.equals("inWar") && !state.equals("warEnded")) {
						continue;
					}
					if (!cwJson.has("endTime") || !cwJson.has("clan")) {
						continue;
					}

					java.sql.Timestamp warEnd = java.sql.Timestamp.from(
							java.time.Instant.from(formatter.parse(cwJson.getString("endTime"))));
					int attacksPerMember = cwJson.optInt("attacksPerMember", 2);

					org.json.JSONArray members = cwJson.getJSONObject("clan").getJSONArray("members");
					for (int i = 0; i < members.length(); i++) {
						org.json.JSONObject member = members.getJSONObject(i);
						int used = member.has("attacks") ? member.getJSONArray("attacks").length() : 0;
						DBUtil.executeUpdate(sql, clanTag, member.getString("tag"), warEnd, used, attacksPerMember);
					}
					// Hat Supercell die Endzeit verschoben, liegt derselbe Krieg noch unter der alten
					// Endzeit - erst nach dem vollständigen Schreiben wegräumen, damit ein Abbruch
					// mittendrin nichts verliert. Am Kampftag ändert sich die Aufstellung nicht.
					DBUtil.executeUpdate(CW_ALTE_ENDZEIT_AUFRAEUMEN, clanTag, warEnd, warEnd, warEnd);
				} catch (final Exception e) {
					System.err.println("Error recording war participation for clan " + clanTag + ": "
							+ e.getMessage());
				}
			}
		} catch (final Exception e) {
			System.err.println("Error during war participation recording: " + e.getMessage());
		}
	}

	public static void startClanGamesSavings() {
		long nowMillis = System.currentTimeMillis();
		ZonedDateTime zdt = getNext22thAt7am();
		long startMillis = zdt.toInstant().toEpochMilli();
		long startdelay = Math.max(startMillis - nowMillis, 0);

		String sql = "SELECT coc_tag FROM players";

		Timestamp timestampstart = Timestamp.from(zdt.toInstant());

		// Je Spieler abgesichert und mit garantierter Neueinplanung, siehe Stichtagslauf.
		schedulertasks.schedule(lostmanager.util.Stichtagslauf.mitNeueinplanung("Clanspiele Startstand", () -> {
			System.out.println("Es werden alle Clanspieldaten übertragen...");
			int gescheitert = lostmanager.util.Stichtagslauf.fuerAlle(DBUtil.getArrayListFromSQL(sql, String.class),
					tag -> new Player(tag).addAchievementDataToDB(Type.CLANGAMES_POINTS, timestampstart),
					"Clanspiele Startstand");
			// Wer leer ausging, bekäme seinen Startwert sonst erst beim nächsten
			// Zwei-Stunden-Lauf - und gälte ab einer Stunde nach Beginn als "zu spät
			// erfasst" (ClanGamesWindow.getBaselineLateAfter), also als nicht wertbar.
			// Deshalb zweimal innerhalb der ersten Stunde nachfassen; der Nachtrag
			// fragt nur Spieler ab, denen ein Startwert fehlt.
			if (gescheitert > 0) {
				schedulertasks.schedule(Bot::backfillClanGamesBaselines, 10, TimeUnit.MINUTES);
				schedulertasks.schedule(Bot::backfillClanGamesBaselines, 40, TimeUnit.MINUTES);
			}
		}, Bot::startClanGamesSavings), startdelay, TimeUnit.MILLISECONDS);
	}

	public static void scheduleSeasonEndWinsSaving() {
		Timestamp seasonEndTime = lostmanager.util.SeasonUtil.fetchSeasonEndTime();

		long nowMillis = System.currentTimeMillis();
		long seasonEndMillis = seasonEndTime.getTime();
		long delay = Math.max(seasonEndMillis - nowMillis, 0);

		System.out.println("Season end wins tracking scheduled for: " + seasonEndTime);

		String sql = "SELECT coc_tag FROM players";

		// mitNeueinplanung: ohne finally endete die Kette bei einem Error still (Review 09.12.2026).
		schedulertasks.schedule(lostmanager.util.Stichtagslauf.mitNeueinplanung("Saisonende-Siege", () -> {
			System.out.println("Saving all player wins at season end...");
			for (String tag : DBUtil.getArrayListFromSQL(sql, String.class)) {
				try {
					Player p = new Player(tag);
					p.addAchievementDataToDB(Type.WINS, seasonEndTime);
				} catch (final Exception e) {
					System.err.println("Error saving wins for player " + tag + ": " + e.getMessage());
				}
			}
		}, Bot::scheduleSeasonEndWinsSaving), delay, TimeUnit.MILLISECONDS);
	}

	/**
	 * Clean up duplicate WINS data entries, keeping only the first (earliest) entry
	 * per player per month. This removes duplicates that may have accumulated from
	 * bot restarts before the deduplication check was implemented.
	 * 
	 * SAFETY: Only deletes duplicates within the same player-month combination.
	 * Always keeps at least one record (the earliest) per player per month.
	 */
	private static void cleanupDuplicateWinsData() {
		try {
			System.out.println("Checking for duplicate WINS data to clean up...");

			// SQL to delete duplicate WINS entries, keeping only the earliest timestamp per
			// player per month
			// This uses a CTE (Common Table Expression) to:
			// 1. Rank all WINS records per player per month by timestamp (earliest = 1)
			// 2. Delete all records where rank > 1 (i.e., not the earliest)
			String cleanupSql = "WITH ranked_data AS (" + "  SELECT id, " + "         ROW_NUMBER() OVER ("
					+ "           PARTITION BY player_tag, DATE_TRUNC('month', time) " + "           ORDER BY time ASC"
					+ "         ) as rn " + "  FROM achievement_data " + "  WHERE type = 'WINS'" + ") "
					+ "DELETE FROM achievement_data " + "WHERE id IN (" + "  SELECT id FROM ranked_data WHERE rn > 1"
					+ ")";

			// First, check how many duplicates exist
			String countSql = "WITH ranked_data AS (" + "  SELECT id, " + "         ROW_NUMBER() OVER ("
					+ "           PARTITION BY player_tag, DATE_TRUNC('month', time) " + "           ORDER BY time ASC"
					+ "         ) as rn " + "  FROM achievement_data " + "  WHERE type = 'WINS'" + ") "
					+ "SELECT COUNT(*) FROM ranked_data WHERE rn > 1";

			Long duplicateCount = DBUtil.getValueFromSQL(countSql, Long.class);

			if (duplicateCount != null && duplicateCount > 0) {
				System.out.println("Found " + duplicateCount + " duplicate WINS records to delete...");

				// Execute the cleanup
				var result = DBUtil.executeUpdate(cleanupSql);

				if (result != null && result.getSecond() != null) {
					System.out.println("Successfully deleted " + result.getSecond() + " duplicate WINS records");
				} else {
					System.out.println("Cleanup completed");
				}
			} else {
				System.out.println("No duplicate WINS records found - database is clean");
			}
		} catch (final Exception e) {
			System.err.println("Error during duplicate WINS data cleanup: " + e.getMessage());
			System.out.println(e.getMessage());
			// Don't throw - allow bot to continue starting even if cleanup fails
		}
	}

	/**
	 * Check if season start data already exists for the given timestamp by querying
	 * any player's achievement data
	 * 
	 * @param seasonStartTime The timestamp to check
	 * @return true if data exists for this timestamp, false otherwise
	 */
	private static boolean hasSeasonStartData(Timestamp seasonStartTime) {
		try {
			// Check if any player has WINS data recorded for this exact timestamp
			// We only need to check one entry since season start saves are done for all
			// players at once
			String checkSql = "SELECT COUNT(*) FROM achievement_data WHERE type = 'WINS' AND time = ?";
			Long count = DBUtil.getValueFromSQL(checkSql, Long.class, seasonStartTime);

			if (count != null && count > 0) {
				System.out.println("Found " + count + " existing season start records for " + seasonStartTime);
				return true;
			}
			return false;
		} catch (final Exception e) {
			System.err.println("Error checking for existing season start data: " + e.getMessage());
			// If we can't determine, return false to allow save (safer default)
			return false;
		}
	}

	public static void scheduleSeasonStartWinsSaving() {
		Timestamp seasonStartTime = lostmanager.util.SeasonUtil.fetchSeasonStartTime();

		long nowMillis = System.currentTimeMillis();
		long seasonStartMillis = seasonStartTime.getTime();

		String sql = "SELECT coc_tag FROM players";

		// If the season start time has already passed, check if data already exists
		// This handles the case where the bot starts after season has begun
		if (seasonStartMillis <= nowMillis) {
			// Check if we already have data for this season start
			// If we do, skip saving and just schedule the next check
			if (hasSeasonStartData(seasonStartTime)) {
				System.out.println("Season start data for " + seasonStartTime + " already exists, skipping save.");
				// Schedule check for next season start in 24 hours
				long delayUntilNextCheck = 24 * 60 * 60 * 1000L;
				System.out.println("Will check again in 24 hours for next season start");
				schedulertasks.schedule(() -> scheduleSeasonStartWinsSaving(), delayUntilNextCheck,
						TimeUnit.MILLISECONDS);
				return;
			}

			System.out.println("Season already started at " + seasonStartTime + ", saving wins data immediately...");

			// Execute immediately in a separate thread to not block startup
			schedulertasks.execute(() -> {
				System.out.println("Saving all player wins for current season start...");
				for (String tag : DBUtil.getArrayListFromSQL(sql, String.class)) {
					try {
						Player p = new Player(tag);
						p.addAchievementDataToDB(Type.WINS, seasonStartTime);
					} catch (final Exception e) {
						System.err.println("Error saving wins for player " + tag + ": " + e.getMessage());
					}
				}
				System.out.println("Finished saving player wins for season start.");
			});

			// Schedule check for next season start in 24 hours
			long delayUntilNextCheck = 24 * 60 * 60 * 1000L;
			System.out.println("Will check again in 24 hours for next season start");
			schedulertasks.schedule(() -> scheduleSeasonStartWinsSaving(), delayUntilNextCheck, TimeUnit.MILLISECONDS);
			return;
		}

		long delay = seasonStartMillis - nowMillis;

		System.out.println("Season start wins tracking scheduled for: " + seasonStartTime);

		schedulertasks.schedule(lostmanager.util.Stichtagslauf.mitNeueinplanung("Saisonstart-Siege", () -> {
			System.out.println("Saving all player wins at season start...");
			for (String tag : DBUtil.getArrayListFromSQL(sql, String.class)) {
				try {
					Player p = new Player(tag);
					p.addAchievementDataToDB(Type.WINS, seasonStartTime);
				} catch (final Exception e) {
					System.err.println("Error saving wins for player " + tag + ": " + e.getMessage());
				}
			}
		}, Bot::scheduleSeasonStartWinsSaving), delay, TimeUnit.MILLISECONDS);
	}

	@SuppressWarnings("null")
	public static void startPeriodicBackgroundTasks() {
		System.out.println("Alle 2h werden nun die Namen aktualisiert, Clans gepulst und alte Rosters gelöscht. "
				+ System.currentTimeMillis());
		Runnable task = () -> {
		  try {

			// Clean expired rosters
			try {
				lostmanager.dbutil.DBUtil.executeUpdate(
						"DELETE FROM rosters WHERE delete_at IS NOT NULL AND delete_at < NOW()");
			} catch (Exception e) {
				System.err.println("Fehler beim Löschen alter Rosters: " + e.getMessage());
			}

			backfillClanGamesBaselines();
			recordClanWarParticipation();
			lostmanager.commands.coc.util.automation.F2PCwlRecorder.recordAll();

			// Update clan badges and descriptions
			String clanSql = "SELECT tag FROM clans";
			for (String clanTag : DBUtil.getArrayListFromSQL(clanSql, String.class)) {

				try {
					Clan clan = new Clan(clanTag);
					String badgeUrl = clan.getIconAPI();
					String description = clan.getDescriptionAPI();
					DBUtil.executeUpdate("UPDATE clans SET badgeUrl = ?, description = ? WHERE tag = ?", badgeUrl,
							description, clanTag);
				} catch (final Exception e) {
					System.out.println(
							"Fehler beim Badge/Description Update von Clan " + clanTag + ": " + e.getMessage());
				}
			}

			// Update User names
			String usersql = "SELECT discord_id FROM users";
			for (String id : DBUtil.getArrayListFromSQL(usersql, String.class)) {
				try {
					DBUtil.executeUpdate("UPDATE users SET name = ? WHERE discord_id = ?",
							getJda().getGuildById(guild_id).retrieveMemberById(id).submit().get().getEffectiveName(),
							id);
				} catch (final Exception e) {
					String msg = e.getMessage();
					if (msg != null && msg.contains("Unknown Member")) {
						continue;
					}
					System.out.println("Fehler beim Namenupdate von ID " + id + "; Exception: " + msg);
				}
			}

			// Update player names
			String sql = "SELECT coc_tag FROM players";
			// Bricht bei API-Pause (Wartung) mit einer Zeile ab statt je Spieler eine zu schreiben.
			lostmanager.util.SpielerNamenLauf.lauf(DBUtil.getArrayListFromSQL(sql, String.class),
					lostmanager.apiutil.ApiUtil.PAUSE::aktiv, tag -> {
						Player p = new Player(tag);
						DBUtil.executeUpdate("UPDATE players SET name = ?, townhall = ? WHERE coc_tag = ?",
								p.getNameAPI(), p.getThLevelAPI(), tag);
					}, System.out::println);
		  } catch (final Throwable t) {
			// Never let an uncaught exception propagate: scheduleAtFixedRate would otherwise
			// cancel all future runs and silently stop name/badge/roster updates for good.
			System.err.println("Unerwarteter Fehler im periodischen Hintergrund-Task: " + t.getMessage());
			t.printStackTrace();
		  }
		};
		schedulernames.scheduleAtFixedRate(task, 0, 2, TimeUnit.HOURS);

		// Die CWL-Meldungen brauchen einen feineren Takt als zwei Stunden - "30
		// Minuten vor Tagesende" liesse sich damit nicht treffen. Kosten
		// entstehen dabei keine: die Endzeiten stehen gecacht in f2pcwl_war_tags,
		// es wird nur die Datenbank gefragt und kein API-Request gestellt.
		Runnable cwlMeldungen = () -> {
			try {
				lostmanager.commands.coc.f2pcwl.F2PCwlNotifier.tick();
			} catch (final Throwable t) {
				System.err.println("Unerwarteter Fehler bei den CWL-Meldungen: " + t.getMessage());
			}
		};
		schedulerfest.scheduleAtFixedRate(cwlMeldungen, 1, 5, TimeUnit.MINUTES);

		// Zähler-Kanäle in STATS, früher ClashKing (siehe util.StatsKanaele).
		Runnable statsKanaele = () -> {
			try {
				lostmanager.util.StatsKanaele.aktualisiere();
			} catch (final Throwable t) {
				System.err.println("Unerwarteter Fehler bei den Stats-Kanälen: " + t.getMessage());
			}
		};
		schedulerfest.scheduleAtFixedRate(statsKanaele, 1, 15, TimeUnit.MINUTES);

		// Perfect Day / Trophy Hunt / Rolle Trophyhunt, eigener Takt (lostmanager.legend).
		lostmanager.legend.LegendWertung.start();

		// DM ab Kickpunkt-Schwelle: Rundlauf für vordatierte/abgelaufene Kickpunkte (util.KickpunktSchwelle).
		lostmanager.util.KickpunktSchwelle.start();
	}

	public void stopScheduler() {
		schedulernames.shutdown();
		schedulerfest.shutdown();
		schedulertasks.shutdown();
	}

	// Helpers

	public static ZonedDateTime getNext22thAt7am() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 22, 7, 0, 0, 0);

		// Wenn jetzt >= 22. um 07:00 Uhr dann nächsten Monat nehmen
		if (!now.isBefore(target)) {
			month++;
			if (month > 12) {
				month = 1;
				year++;
			}
			target = LocalDateTime.of(year, month, 22, 7, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	public static ZonedDateTime getNext28thAt12pm() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 28, 12, 0, 0, 0);

		// Wenn jetzt >= 28. um 12:00 Uhr dann nächsten Monat nehmen
		if (!now.isBefore(target)) {
			month++;
			if (month > 12) {
				month = 1;
				year++;
			}
			target = LocalDateTime.of(year, month, 28, 12, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	public static ZonedDateTime getPrevious22thAt7am() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 22, 7, 0, 0, 0);

		// Wenn jetzt < 22. um 07:00 Uhr, dann vorherigen Monat nehmen
		if (now.isBefore(target)) {
			month--;
			if (month < 1) {
				month = 12;
				year--;
			}
			target = LocalDateTime.of(year, month, 22, 7, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	public static ZonedDateTime getPrevious28thAt12pm() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 28, 12, 0, 0, 0);

		// Wenn jetzt < 28. um 12:00 Uhr, dann vorherigen Monat nehmen
		if (now.isBefore(target)) {
			month--;
			if (month < 1) {
				month = 12;
				year--;
			}
			target = LocalDateTime.of(year, month, 28, 12, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	/**
	 * Get next 28th at 13:00 (1pm) - used for listening events to ensure API data
	 * has propagated This is 1 hour after the actual clan games end time
	 */
	public static ZonedDateTime getNext28thAt1pm() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 28, 13, 0, 0, 0);

		// Wenn jetzt >= 28. um 13:00 Uhr dann nächsten Monat nehmen
		if (!now.isBefore(target)) {
			month++;
			if (month > 12) {
				month = 1;
				year++;
			}
			target = LocalDateTime.of(year, month, 28, 13, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	/**
	 * Get previous 28th at 13:00 (1pm) - used for listening events
	 */
	public static ZonedDateTime getPrevious28thAt1pm() {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Europe/Berlin"));
		int year = now.getYear();
		int month = now.getMonthValue();

		LocalDateTime target = LocalDateTime.of(year, month, 28, 13, 0, 0, 0);

		// Wenn jetzt < 28. um 13:00 Uhr, dann vorherigen Monat nehmen
		if (now.isBefore(target)) {
			month--;
			if (month < 1) {
				month = 12;
				year--;
			}
			target = LocalDateTime.of(year, month, 28, 13, 0, 0, 0);
		}

		ZonedDateTime zdt = target.atZone(ZoneId.of("Europe/Berlin"));
		return zdt;
	}

	public static File getRunningJarDirectory() {
		try {
			// Der Ort, von dem die Klasse oder JAR geladen wurde
			File jarFile = new File(Bot.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			File dir;
			if (jarFile.isFile()) {
				// Wenn die Anwendung als JAR gestartet wurde, ist jarFile eine Datei
				dir = jarFile.getParentFile();
			} else {
				// Wenn dies aus IDE oder als .class Datei läuft, ist es ein Verzeichnis
				dir = jarFile;
			}
			return dir;
		} catch (final URISyntaxException e) {
			System.out.println(e.getMessage());
			return null; // oder Fallback
		}
	}
}

