package lostmanager.webserver.api;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import lostmanager.Bot;
import lostmanager.datawrapper.Clan;
import lostmanager.datawrapper.KickpointReason;
import lostmanager.datawrapper.ListeningEvent;
import lostmanager.datawrapper.Player;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.ListeningEventService;
import lostmanager.webserver.api.dto.ClanDTO;
import lostmanager.webserver.api.dto.KickpointReasonDTO;
import lostmanager.webserver.api.dto.PlayerDTO;
import lostmanager.webserver.api.dto.SideclanDTO;
import lostmanager.webserver.api.dto.UserDTO;

/**
 * REST API Server for Clans, Players, and Users
 * Runs on port 8070 by default
 */
public class RestApiServer {

    private HttpServer server;
    private final int port;
    private final ObjectMapper objectMapper;
    private final String apiToken;
    private final boolean allowNoAuth;
    private final String allowedOrigin;
    /** Geheimnisdatei für POST /api/verknuepfen ({@link VerknuepfenHandler}). */
    java.nio.file.Path verknuepfenDatei = VerknuepfenHandler.standardDatei();

    public RestApiServer(int port) {
        this(port, System.getenv("REST_API_TOKEN"), "true".equalsIgnoreCase(System.getenv("REST_API_ALLOW_NO_AUTH")),
                System.getenv("REST_API_ALLOWED_ORIGIN"));
    }

    /** Test-Naht: Token, Unauth-Schalter und Origin ohne Umgebungsvariablen vorgeben. */
    RestApiServer(int port, String token, boolean allowNoAuth, String origin) {
        this.port = port;
        this.objectMapper = new ObjectMapper();
        this.apiToken = token;
        this.allowNoAuth = allowNoAuth;
        this.allowedOrigin = (origin == null || origin.isEmpty()) ? "*" : origin;

        if (this.apiToken == null || this.apiToken.isEmpty()) {
            if (allowNoAuth) {
                System.err.println("WARNING: REST_API_TOKEN is not set and REST_API_ALLOW_NO_AUTH=true. "
                        + "API endpoints are accessible WITHOUT authentication.");
            } else {
                System.err.println("WARNING: REST_API_TOKEN is not set. All API requests will be rejected with 401. "
                        + "Set REST_API_TOKEN, or set REST_API_ALLOW_NO_AUTH=true to explicitly allow unauthenticated access.");
            }
        }
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(bindAdresse(), port), 0);
        System.out.println("Lausche auf " + bindAdresse().getHostAddress() + ":" + port);

        // Register API endpoints
        // Note: More specific paths should be registered before more general paths
        server.createContext("/api/manage/", new ManagementApiHandler(apiToken));
        // Ticket-Bot: Bewerber im Ticket verifizieren (eigenes Geheimnis, nur lokal; ticket-verify 26.12.2026)
        server.createContext("/api/verknuepfen", new VerknuepfenHandler(verknuepfenDatei));
        server.createContext("/api/clans/", new ClanSpecificHandler());
        server.createContext("/api/clans", new ClansHandler());
        server.createContext("/api/sideclans", new SideclansHandler());
        server.createContext("/api/players/", new PlayerHandler());
        server.createContext("/api/users/", new UserHandler());
        server.createContext("/api/guild/channels", new GuildChannelsHandler());
        server.createContext("/api/guild", new GuildHandler());

        server.setExecutor(Executors.newFixedThreadPool(10));
        server.start();

        System.out.println("REST API Server started on port " + port);
    }

    /**
     * Handler for GET /api/sideclans
     * Returns all sideclans from DB table `sideclans` with fields
     * `clan_tag`, `name`, `belongs_to`.
     */
    private class SideclansHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                String sql = "SELECT clan_tag, name, index, belongs_to FROM sideclans ORDER BY name ASC";
                List<SideclanDTO> list = new ArrayList<>();

                try (PreparedStatement pstmt = lostmanager.dbutil.Connection.getConnection().prepareStatement(sql)) {
                    try (ResultSet rs = pstmt.executeQuery()) {
                        while (rs.next()) {
                            String tag = rs.getString("clan_tag");
                            String name = rs.getString("name");
                            String belongsTo = rs.getString("belongs_to");
                            Integer index = rs.getInt("index");
                            list.add(new SideclanDTO(tag, name, belongsTo, index));
                        }
                    }
                }

                String json = objectMapper.writeValueAsString(list);
                sendJsonResponse(exchange, 200, json);
            } catch (Exception e) { // auch RuntimeException: sonst Verbindung ohne Antwort (Review 09.12.2026)
                handleException(exchange, "SideclansHandler", e);
            }
        }
    }

    /** Tatsächlich gebundener Port (bei Port 0 der vom System vergebene); -1, solange nicht gestartet. */
    int boundPort() {
        return server == null ? -1 : server.getAddress().getPort();
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
            System.out.println("REST API Server stopped");
        }
    }

    /**
     * Handler for GET /api/clans
     * Returns all available clans
     */
    private class ClansHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Validate API token
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                // Get all clan tags from database
                ArrayList<String> clanTags = DBManager.getAllClans();

                // Convert to DTOs
                List<ClanDTO> clans = new ArrayList<>();
                for (String tag : clanTags) {
                    try {
                        Clan clan = new Clan(tag);
                        clans.add(new ClanDTO(clan));
                    } catch (Exception e) {
                        System.err.println("Error processing clan " + tag + ": " + e.getMessage());
                        // Continue with other clans
                    }
                }

                // Serialize to JSON
                String json = objectMapper.writeValueAsString(clans);
                sendJsonResponse(exchange, 200, json);

            } catch (Exception e) { // auch RuntimeException, etwa ApiNichtErreichbarException -> 503
                handleException(exchange, "ClansHandler", e);
            }
        }
    }

    /**
     * Handler for clan-specific endpoints:
     * - GET /api/clans/{tag} - clan info
     * - GET /api/clans/{tag}/members - clan members (DB only)
     * - GET /api/clans/{tag}/kickpoint-reasons - kickpoint reasons for clan
     * - GET /api/clans/{tag}/war-members - clan war participants (DB only)
     * - GET /api/clans/{tag}/raid-members - raid participants (DB only)
     * - GET /api/clans/{tag}/cwl-members - CWL participants (DB only)
     */
    private class ClanSpecificHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Validate API token
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                // Extract path
                String path = exchange.getRequestURI().getPath();
                String[] parts = path.split("/");

                // Need at least /api/clans/{tag}
                if (parts.length < 4) {
                    sendResponse(exchange, 400, "{\"error\":\"Invalid path format\"}");
                    return;
                }

                String clanTag = parts[3];

                // Validate clan exists (DB call only)
                Clan clan = new Clan(clanTag);
                if (!clan.ExistsDB()) {
                    sendResponse(exchange, 404, "{\"error\":\"Clan not found\"}");
                    return;
                }

                // Route based on sub-path
                if (parts.length >= 5) {
                    String subPath = parts[4];

                    switch (subPath) {
                        case "members" -> handleClanMembers(exchange, clan);
                        case "kickpoint-reasons" -> handleKickpointReasons(exchange, clan);
                        case "war-members" -> handleWarMembers(exchange, clan);
                        case "raid-members" -> handleRaidMembers(exchange, clan);
                        case "cwl-members" -> handleCWLMembers(exchange, clan);
                        case "listeningevents" -> handleListeningEvents(exchange, clan);
                        default -> sendResponse(exchange, 404, "{\"error\":\"Unknown endpoint\"}");
                    }
                } else {
                    // Return clan info (DB call only)
                    ClanDTO clanDTO = new ClanDTO(clan);
                    String json = objectMapper.writeValueAsString(clanDTO);
                    sendJsonResponse(exchange, 200, json);
                }

            } catch (Exception e) {
                handleException(exchange, "ClanSpecificHandler", e);
            }
        }

        private void handleClanMembers(HttpExchange exchange, Clan clan) throws Exception {
            // Return members list (DB call only - no API call)
            ArrayList<Player> members = clan.getPlayersDB();

            if (members == null) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Convert to DTOs - include player data here so not every one needs to be
            // checked
            List<PlayerDTO> playerDTOs = new ArrayList<>();
            for (Player player : members) {
                try {
                    playerDTOs.add(new PlayerDTO(player));
                } catch (Exception e) {
                    System.err.println("Error processing player " + player.getTag() + ": " + e.getMessage());
                    // Continue with other players
                }
            }

            // Serialize to JSON
            String json = objectMapper.writeValueAsString(playerDTOs);
            sendJsonResponse(exchange, 200, json);
        }

        /**
         * Die Listening Events eines Clans - samt denen seiner Nebenclans.
         *
         * Die CWL-Erinnerungen haengen an den CWL-Ablegern ("LOST 4 CWL 2"), nicht am
         * Hauptclan. Wer auf der Website den Hauptclan aufmacht, sucht sie trotzdem
         * dort, und ein Nebenclan hat auf der Seite keine eigene Ansicht.
         */
        private void handleListeningEvents(HttpExchange exchange, Clan clan) throws Exception {
            String clanTag = clan.getTag();
            ArrayList<Long> ids = DBUtil.getArrayListFromSQL(
                    "SELECT id FROM listening_events WHERE clan_tag = ? OR clan_tag IN "
                            + "(SELECT clan_tag FROM sideclans WHERE belongs_to = ? OR belongs_to_2 = ?) "
                            + "ORDER BY clan_tag, listeningtype, id",
                    Long.class, clanTag, clanTag, clanTag);

            if (ids == null || ids.isEmpty()) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Eine Clan-Instanz je Tag fuer den ganzen Aufruf. getTimestamp() fragt die
            // CoC-API nach Krieg und CWL; ohne das Teilen waeren das pro Event eigene
            // Anfragen und die Antwort braeuchte Minuten statt Sekunden. Genau so macht
            // es der Poller auch.
            java.util.Map<String, Clan> clanCache = new java.util.HashMap<>();
            JSONArray aus = new JSONArray();

            for (Long id : ids) {
                try {
                    ListeningEvent le = new ListeningEvent(id);
                    String eventClanTag = le.getClanTag();
                    le.withCachedClan(clanCache.computeIfAbsent(eventClanTag, Clan::new));

                    ListeningEvent.LISTENINGTYPE typ = le.getListeningType();
                    ListeningEvent.ACTIONTYPE aktion = le.getActionType();
                    ListeningEventService.FireInfo feuer = ListeningEventService.describeFire(le, typ);

                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("clanTag", eventClanTag);
                    o.put("clanName", clanCache.get(eventClanTag).getDisplayName());
                    o.put("clanTagValid", lostmanager.util.ClanTag.isValid(eventClanTag));
                    o.put("type", typ == null ? JSONObject.NULL : typ.name().toLowerCase());
                    o.put("duration", le.getDurationUntilEnd());
                    o.put("durationText", ListeningEventService.formatDuration(le.getDurationUntilEnd()));
                    o.put("actionType", aktion == null ? JSONObject.NULL : aktion.name().toLowerCase());
                    o.put("channelId", le.getChannelID());

                    // Ueber GuildMessageChannel statt TextChannel: die meisten Events
                    // posten in Threads, und die findet getTextChannelById nie.
                    String kanalName = null;
                    if (Bot.getJda() != null && le.getChannelID() != null) {
                        net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel kanal = Bot.getJda()
                                .getChannelById(
                                        net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel.class,
                                        le.getChannelID());
                        if (kanal != null) {
                            kanalName = kanal.getName();
                        }
                    }
                    o.put("channelName", kanalName == null ? JSONObject.NULL : kanalName);

                    String grund = ListeningEventService.configuredKickpointReason(le);
                    o.put("kickpointReason", grund == null ? JSONObject.NULL : grund);
                    String bestraft = (typ != null && aktion != null)
                            ? ListeningEventService.describePunishedViolation(typ.name().toLowerCase(),
                                    aktion.name().toLowerCase())
                            : null;
                    o.put("punishedViolation", bestraft == null ? JSONObject.NULL : bestraft);

                    String nachricht = ListeningEventService.customMessage(le);
                    o.put("customMessage", nachricht == null ? JSONObject.NULL : nachricht);

                    o.put("status", feuer.state().name());
                    o.put("statusLabel", feuer.state().getLabel());
                    o.put("fireText", feuer.text());
                    o.put("lastRun", ListeningEventService.describeLastRun(le));

                    JSONObject werte = new JSONObject();
                    for (java.util.Map.Entry<String, Long> e : ListeningEventService.decodeValues(le).entrySet()) {
                        werte.put(e.getKey(), e.getValue());
                    }
                    o.put("values", werte);

                    aus.put(o);
                } catch (Exception e) {
                    System.err.println("Error processing listening event " + id + ": " + e.getMessage());
                }
            }

            sendJsonResponse(exchange, 200, aus.toString());
        }

        private void handleKickpointReasons(HttpExchange exchange, Clan clan) throws Exception {
            // Get kickpoint reasons for the clan (DB call only)
            ArrayList<KickpointReason> reasons = clan.getKickpointReasons();

            if (reasons == null) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Convert to DTOs
            List<KickpointReasonDTO> reasonDTOs = new ArrayList<>();
            for (KickpointReason reason : reasons) {
                try {
                    reasonDTOs.add(new KickpointReasonDTO(reason));
                } catch (Exception e) {
                    System.err.println("Error processing kickpoint reason: " + e.getMessage());
                    // Continue with other reasons
                }
            }

            // Serialize to JSON
            String json = objectMapper.writeValueAsString(reasonDTOs);
            sendJsonResponse(exchange, 200, json);
        }

        private void handleWarMembers(HttpExchange exchange, Clan clan) throws Exception {
            // Get clan war members (DB call only)
            ArrayList<Player> warMembers = clan.getWarMemberList();

            if (warMembers == null) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Convert to simple tag list for performance
            List<String> tags = new ArrayList<>();
            for (Player player : warMembers) {
                tags.add(player.getTag());
            }

            // Serialize to JSON
            String json = objectMapper.writeValueAsString(tags);
            sendJsonResponse(exchange, 200, json);
        }

        private void handleRaidMembers(HttpExchange exchange, Clan clan) throws Exception {
            // Get raid members (DB call only)
            ArrayList<Player> raidMembers = clan.getRaidMemberList();

            if (raidMembers == null) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Convert to simple tag list for performance
            List<String> tags = new ArrayList<>();
            for (Player player : raidMembers) {
                tags.add(player.getTag());
            }

            // Serialize to JSON
            String json = objectMapper.writeValueAsString(tags);
            sendJsonResponse(exchange, 200, json);
        }

        private void handleCWLMembers(HttpExchange exchange, Clan clan) throws Exception {
            // Get CWL members (DB call only)
            ArrayList<Player> cwlMembers = clan.getCWLMemberList();

            if (cwlMembers == null) {
                sendJsonResponse(exchange, 200, "[]");
                return;
            }

            // Convert to simple tag list for performance
            List<String> tags = new ArrayList<>();
            for (Player player : cwlMembers) {
                tags.add(player.getTag());
            }

            // Serialize to JSON
            String json = objectMapper.writeValueAsString(tags);
            sendJsonResponse(exchange, 200, json);
        }
    }

    /**
     * Handler for GET /api/players/{tag}
     * Returns a player object with all requested data (DB call only)
     */
    private class PlayerHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Validate API token
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                // Extract player tag from path
                String path = exchange.getRequestURI().getPath();
                // Path format: /api/players/{tag}
                String[] parts = path.split("/");

                if (parts.length < 4) {
                    sendResponse(exchange, 400, "{\"error\":\"Invalid path format. Expected /api/players/{tag}\"}");
                    return;
                }

                String playerTag = parts[3];

                // Create player object
                Player player = new Player(playerTag);

                // Check if player is linked (exists in DB)
                if (!player.IsLinked()) {
                    sendResponse(exchange, 404, "{\"error\":\"Player not found\"}");
                    return;
                }

                // Convert to DTO (DB calls only)
                PlayerDTO playerDTO = new PlayerDTO(player);

                // Serialize to JSON
                String json = objectMapper.writeValueAsString(playerDTO);
                sendJsonResponse(exchange, 200, json);

            } catch (Exception e) { // auch RuntimeException, etwa ApiNichtErreichbarException -> 503
                handleException(exchange, "PlayerHandler", e);
            }
        }
    }

    /** Discord-IDs sind Snowflakes: reine Ziffern, heute 17 bis 19 Stellen (mit Luft: 15 bis 20). */
    static boolean istDiscordId(String id) {
        return id != null && id.matches("[0-9]{15,20}");
    }

    /**
     * Handler for GET /api/users/{userId}
     * Returns a user object with isAdmin and list of linked players (DB call only)
     */
    private class UserHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Validate API token
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                // Extract user ID from path
                String path = exchange.getRequestURI().getPath();
                // Path format: /api/users/{userId}
                String[] parts = path.split("/");

                if (parts.length < 4) {
                    sendResponse(exchange, 400, "{\"error\":\"Invalid path format. Expected /api/users/{userId}\"}");
                    return;
                }

                String userId = parts[3];

                // Nur echte Discord-IDs: user.isAdmin() legt für jede unbekannte ID
                // eine Zeile in users an. Eine Abfrage nach "abc" hinterließ so einen
                // Eintrag, an dem der Namensabgleich alle zwei Stunden scheiterte.
                if (!istDiscordId(userId)) {
                    sendResponse(exchange, 404, "{\"error\":\"User not found or has no linked accounts\"}");
                    return;
                }

                // Create user object
                User user = new User(userId);

                // Check if user has any linked accounts
                ArrayList<Player> linkedPlayers = user.getAllLinkedAccounts();
                if ((linkedPlayers == null || linkedPlayers.isEmpty()) && !user.isAdmin()) {
                    sendResponse(exchange, 404, "{\"error\":\"User not found or has no linked accounts\"}");
                    return;
                }

                // Convert to DTO
                UserDTO userDTO = new UserDTO(user);

                // Serialize to JSON
                String json = objectMapper.writeValueAsString(userDTO);
                sendJsonResponse(exchange, 200, json);

            } catch (Exception e) { // auch RuntimeException
                handleException(exchange, "UserHandler", e);
            }
        }
    }

    private class GuildHandler implements HttpHandler {
        @SuppressWarnings("null")
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }

            // Validate API token
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                JSONObject object = new JSONObject();
                object.put("membercount", Bot.getJda().getGuildById(Bot.guild_id).getMemberCount());
                String json = object.toString();
                sendJsonResponse(exchange, 200, json);

            } catch (Exception e) { // auch RuntimeException (getJda() null beim Start)
                handleException(exchange, "GuildHandler", e);
            }
        }
    }

    /**
     * Die Kanaele, in die der Bot schreiben kann - Textkanaele und offene Threads.
     *
     * Gebraucht fuer die Kanalauswahl der Listening Events auf der Website. Ohne
     * das muesste ein Vize die Kanal-ID von Hand aus Discord kopieren, wofuer erst
     * der Entwicklermodus an muss; damit waere die Oberflaeche nur fuer Leute
     * bedienbar, die den Umweg schon kennen.
     *
     * Archivierte Threads fehlen hier zwangslaeufig - die haelt JDA nicht im
     * Cache, obwohl der Bot dorthin senden kann. Die Website ergaenzt deshalb die
     * Kanaele, die die vorhandenen Events ohnehin schon benutzen.
     */
    private class GuildChannelsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                addCorsHeaders(exchange);
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                return;
            }
            if (!validateApiToken(exchange)) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
                return;
            }

            try {
                JSONArray aus = new JSONArray();
                net.dv8tion.jda.api.entities.Guild gilde = Bot.getJda() == null ? null
                        : Bot.getJda().getGuildById(Bot.guild_id);
                if (gilde == null) {
                    sendJsonResponse(exchange, 200, "[]");
                    return;
                }

                for (net.dv8tion.jda.api.entities.channel.concrete.TextChannel k : gilde.getTextChannels()) {
                    if (!k.canTalk()) {
                        continue;
                    }
                    JSONObject o = new JSONObject();
                    o.put("id", k.getId());
                    o.put("name", k.getName());
                    o.put("category", k.getParentCategory() == null ? JSONObject.NULL
                            : k.getParentCategory().getName());
                    o.put("thread", false);
                    aus.put(o);
                }

                for (net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel t : gilde.getThreadChannels()) {
                    if (t.isArchived() || t.isLocked()) {
                        continue;
                    }
                    JSONObject o = new JSONObject();
                    o.put("id", t.getId());
                    o.put("name", t.getName());
                    o.put("category", t.getParentChannel() == null ? JSONObject.NULL
                            : t.getParentChannel().getName());
                    o.put("thread", true);
                    aus.put(o);
                }

                sendJsonResponse(exchange, 200, aus.toString());
            } catch (Exception e) {
                handleException(exchange, "GuildChannelsHandler", e);
            }
        }
    }

    /**
     * Handle exceptions from handlers, suppressing connection reset errors
     */
    private void handleException(HttpExchange exchange, String handlerName, Exception e) {
        boolean isClientDisconnect = false;
        if (e instanceof IOException) {
            String msg = e.getMessage();
            if (msg != null && (msg.contains("Connection reset") || msg.contains("Broken pipe")
                    || msg.contains("insufficient bytes written"))) {
                isClientDisconnect = true;
            }
        }

        if (isClientDisconnect) {
            // Dies passiert sehr oft, wenn Clients (z.B. der Browser oder das Frontend) 
            // die Verbindung schließen, bevor der Server fertig geantwortet hat.
            // Ignorieren, um Log-Spam zu vermeiden:
            // System.out.println("Client disconnected in " + handlerName + ": " + e.getMessage());
        } else if (e instanceof lostmanager.apiutil.ApiNichtErreichbarException) {
            // CoC-API fällt aus (Wartung): 503 statt 500, eine Zeile statt Stacktrace,
            // und während einer laufenden Pause gar keine Zeile.
            if (!lostmanager.apiutil.ApiUtil.PAUSE.aktiv()) {
                System.err.println(handlerName + ": " + e.getMessage());
            }
            try {
                sendResponse(exchange, 503, "{\"error\":\"CoC API unavailable\"}");
            } catch (IOException ignore) {
                // Failed to send error response
            }
        } else {
            String errorMessage = String.valueOf(e);
            System.err.println("Error in " + handlerName + ": " + errorMessage);
            e.printStackTrace();
            try {
                sendResponse(exchange, 500, "{\"error\":\"Internal Server Error\"}");
            } catch (IOException ignore) {
                // Failed to send error response
            }
        }
    }

    /**
     * Validate API token from request headers
     * 
     * @return true if token is valid or no token is required, false otherwise
     */
    private boolean validateApiToken(HttpExchange exchange) {
        // If no token is configured, fail closed unless explicitly opted out via env.
        if (apiToken == null || apiToken.isEmpty()) {
            return allowNoAuth;
        }

        // Check Authorization header
        String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
        if (authHeader != null) {
            // Support both "Bearer <token>" and direct token
            if (authHeader.startsWith("Bearer ")) {
                return tokensMatch(apiToken, authHeader.substring(7));
            } else {
                return tokensMatch(apiToken, authHeader);
            }
        }

        // Check X-API-Token header
        String apiTokenHeader = exchange.getRequestHeaders().getFirst("X-API-Token");
        if (apiTokenHeader != null) {
            return tokensMatch(apiToken, apiTokenHeader);
        }

        return false;
    }

    /**
     * Constant-time comparison of the expected token against a client-provided value
     * to avoid leaking the token via timing side channels.
     */
    private static boolean tokensMatch(String expected, String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Send plain text response
     */
    private void sendResponse(HttpExchange exchange, int statusCode, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        addCorsHeaders(exchange);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    /**
     * Send JSON response
     */
    private void sendJsonResponse(HttpExchange exchange, int statusCode, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        addCorsHeaders(exchange);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    /**
     * Add CORS headers to allow cross-origin requests
     */
    private void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", allowedOrigin);
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-API-Token");
    }

    /**
     * Adresse, an die die HTTP-Server dieses Bots binden. Vorgabe ist die Schleife
     * (127.0.0.1): alle Nutzer (Website-Backend, Caddy, Wache, andere Bots) fragen
     * dort. Ohne Adresse band der Server an alle Schnittstellen und war im Heimnetz
     * und ueber die globale IPv6-Adresse erreichbar. LOSTMANAGER_API_BIND=0.0.0.0 stellt das
     * alte Verhalten wieder her.
     */
    public static InetAddress bindAdresse() throws java.net.UnknownHostException {
        final String bind = System.getenv("LOSTMANAGER_API_BIND");
        return bind == null || bind.isBlank() ? InetAddress.getLoopbackAddress() : InetAddress.getByName(bind.trim());
    }
}
