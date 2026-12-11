package lostmanager.datawrapper;

import lostmanager.apiutil.ApiNichtErreichbarException;
import lostmanager.apiutil.ApiUtil;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import lostmanager.Bot;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

public class Clan {

	// Identifier
	private final String clan_tag;

	// DB Index
	private Long index;

	// Names
	private String namedb;
	private String nameapi;

	// Icon and Description
	private String icondb;
	private String iconapi;
	private String descriptiondb;
	private String descriptionapi;

	// Playerlists
	private ArrayList<Player> playerlistdb;
	private ArrayList<Player> playerlistapi;

	// CW
	private Boolean cwactive;
	private ArrayList<Player> clanwarmembers;
	private Long CWEndTimeMillis;

	// Raid
	private Boolean raidactive;
	private ArrayList<Player> raidmembers;
	private Long RaidEndTimeMillis;
	private JSONObject raidJsonCache;

	// CWL
	private Boolean cwlactive;
	private Long CWLDayEndTimeMillis;
	/** Ende des zuletzt beendeten CWL-Kampftags, nebenbei in getCWLDayEndTimeMillis gefunden. */
	private Long cwlLetztesTagesende;
	private boolean cwlTageGelesen;
	private Long CWLEndTimeMillis;
	private ArrayList<Player> cwlmemberlist;

	// CS
	private Long CGEndTimeMillis;

	// Settings
	private Long max_kickpoints;
	private Long min_season_wins;
	private Integer kickpoints_expire_after_days;
	private ArrayList<KickpointReason> kickpoint_reasons;

	// Roles
	public enum Role {
		LEADER, COLEADER, ELDER, MEMBER
	}

	public Clan(String clantag) {
		// Tags reach this constructor from the API, from the database and straight from
		// user input. Normalising here means a tag that is merely missing its "#" no
		// longer 404s on every single API call. Anything that is not tag shaped is kept
		// verbatim so rows with a broken tag keep behaving exactly as before instead of
		// silently resolving to some other clan.
		String normalized = lostmanager.util.ClanTag.normalize(clantag);
		clan_tag = lostmanager.util.ClanTag.isValid(normalized) ? normalized : clantag;
	}

	public Clan refreshData() {
		// Names
		namedb = null;
		nameapi = null;

		// Icon and Description
		icondb = null;
		iconapi = null;
		descriptiondb = null;
		descriptionapi = null;

		// Playerlists
		playerlistdb = null;
		playerlistapi = null;

		// CW
		cwactive = null;
		clanwarmembers = null;
		CWEndTimeMillis = null;

		// Raid
		raidactive = null;
		raidmembers = null;
		RaidEndTimeMillis = null;

		// CWL
		cwlactive = null;
		CWLDayEndTimeMillis = null;
		cwlLetztesTagesende = null;
		cwlTageGelesen = false;
		CWLEndTimeMillis = null;
		cwlmemberlist = null;

		// CG
		CGEndTimeMillis = null;

		// Settings
		max_kickpoints = null;
		min_season_wins = null;
		kickpoints_expire_after_days = null;
		kickpoint_reasons = null;
		return this;
	}

	// Identifier

	public boolean ExistsDB() {
		String sql = "SELECT 1 FROM clans WHERE tag = ?";
		try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
			pstmt.setString(1, clan_tag);
			try (ResultSet rs = pstmt.executeQuery()) {
				return rs.next(); // true, wenn mindestens eine Zeile existiert
			}
		} catch (SQLException e) {
			System.err.println(e.getMessage());
		}
		return false;
	}

	public String getTag() {
		return clan_tag;
	}

	public Long getIndex() {
		if (index == null) {
			String sql = "SELECT index FROM clans WHERE tag = ?";
			try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
				pstmt.setString(1, clan_tag);
				try (ResultSet rs = pstmt.executeQuery()) {
					if (rs.next()) {
						index = rs.getLong("index");
					}
				}
			} catch (SQLException e) {
				System.err.println(e.getMessage());
			}
		}
		return index;
	}

	// Roles

	public String getRoleID(Role role) {
		return switch (role) {
			case LEADER -> DBUtil.getValueFromSQL("SELECT leader_role_id FROM guilds WHERE clan_tag = ?", String.class, clan_tag);
			case COLEADER -> DBUtil.getValueFromSQL("SELECT co_leader_role_id FROM guilds WHERE clan_tag = ?", String.class, clan_tag);
			case ELDER -> DBUtil.getValueFromSQL("SELECT elder_role_id FROM guilds WHERE clan_tag = ?", String.class, clan_tag);
			case MEMBER -> DBUtil.getValueFromSQL("SELECT member_role_id FROM guilds WHERE clan_tag = ?", String.class, clan_tag);
		};
	}

	// Names

	public String getInfoString() {
		return infoString(this::getNameAPI, this::getDisplayName, clan_tag);
	}

	/**
	 * Name aus der API, bei API-Ausfall der Name aus der Datenbank.
	 *
	 * Ohne den Rueckfall warf getNameAPI bei einer Wartung der CoC-API eine
	 * NullPointerException (kein JSON); /listmembers starb damit im Hintergrund-Thread
	 * und die Antwort blieb ewig bei "denkt nach" (18.11.2026, 13:03 UTC).
	 */
	static String infoString(java.util.function.Supplier<String> api, java.util.function.Supplier<String> db,
			String tag) {
		String name = null;
		try {
			name = api.get();
		} catch (RuntimeException e) {
			System.err.println("Clan-Name fuer " + tag + " nicht aus der API lesbar, nehme Datenbank: " + e);
		}
		if (name == null || name.isBlank()) {
			name = db.get();
		}
		return (name == null || name.isBlank() ? "?" : name) + " (" + tag + ")";
	}

	/**
	 * Display name from whichever table knows this clan, without touching the API.
	 *
	 * {@link #getNameDB()} only reads the main clan table, which holds the ten real
	 * clans. Every CWL side clan lives in {@code sideclans} instead, so anything
	 * printing a side clan through getNameDB alone showed a literal "null".
	 *
	 * @return the clan name, or null if neither table knows the tag.
	 */
	public String getDisplayName() {
		String name = getNameDB();
		if (name != null && !name.isBlank()) {
			return name;
		}
		String sideName = DBUtil.getValueFromSQL("SELECT name FROM sideclans WHERE clan_tag = ?", String.class,
				clan_tag);
		return sideName != null && !sideName.isBlank() ? sideName : null;
	}

	public String getNameDB() {
		if (namedb == null) {
			String sql = "SELECT name FROM clans WHERE tag = ?";
			try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
				pstmt.setString(1, clan_tag);
				try (ResultSet rs = pstmt.executeQuery()) {
					if (rs.next()) {
						namedb = rs.getString("name");
					}
				}
			} catch (SQLException e) {
				System.err.println(e.getMessage());
			}
		}
		return namedb;
	}

	public String getNameAPI() {
		if (nameapi == null) {
			JSONObject jsonobject = new JSONObject(getJson());
			nameapi = jsonobject.getString("name");
		}
		return nameapi;
	}

	// Icon

	public String getIconDB() {
		if (icondb == null) {
			String sql = "SELECT badgeUrl FROM clans WHERE tag = ?";
			try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
				pstmt.setString(1, clan_tag);
				try (ResultSet rs = pstmt.executeQuery()) {
					if (rs.next()) {
						icondb = rs.getString("badgeUrl");
					}
				}
			} catch (SQLException e) {
				System.err.println(e.getMessage());
			}
		}
		return icondb;
	}

	public String getIconAPI() {
		if (iconapi == null) {
			JSONObject jsonobject = new JSONObject(getJson());
			if (jsonobject.has("badgeUrls") && !jsonobject.isNull("badgeUrls")) {
				JSONObject badgeUrls = jsonobject.getJSONObject("badgeUrls");
				if (badgeUrls.has("large") && !badgeUrls.isNull("large")) {
					iconapi = badgeUrls.getString("large");
				}
			}
		}
		return iconapi;
	}

	// Description

	public String getDescriptionDB() {
		if (descriptiondb == null) {
			String sql = "SELECT description FROM clans WHERE tag = ?";
			try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
				pstmt.setString(1, clan_tag);
				try (ResultSet rs = pstmt.executeQuery()) {
					if (rs.next()) {
						descriptiondb = rs.getString("description");
					}
				}
			} catch (SQLException e) {
				System.err.println(e.getMessage());
			}
		}
		return descriptiondb;
	}

	public String getDescriptionAPI() {
		if (descriptionapi == null) {
			JSONObject jsonobject = new JSONObject(getJson());
			if (jsonobject.has("description") && !jsonobject.isNull("description")) {
				descriptionapi = jsonobject.getString("description");
			}
		}
		return descriptionapi;
	}

	// Playerlists

	public ArrayList<Player> getPlayersAPI() {
		if (playerlistapi == null) {
			String json = getJson();
			if (json == null) {
				// Vorher NPE aus new JSONObject(null): /memberstatus hing dann ewig (Review 09.12.2026).
				throw new ApiNichtErreichbarException("Mitgliederliste von " + clan_tag + " nicht abrufbar");
			}
			JSONObject jsonobject = new JSONObject(json);
			JSONArray ClanMemberList = jsonobject.getJSONArray("memberList");
			playerlistapi = new ArrayList<>();
			for (int i = 0; i < ClanMemberList.length(); i++) {
				JSONObject member = ClanMemberList.getJSONObject(i);
				playerlistapi.add(new Player(member.getString("tag")).setNameAPI(member.getString("name")));
			}
		}
		return playerlistapi;
	}

	public ArrayList<Player> getPlayersDB() {
		if (playerlistdb == null) {
			String sql = "SELECT player_tag FROM clan_members WHERE clan_tag = ?";
			ArrayList<String> result = DBUtil.getArrayListFromSQL(sql, String.class, clan_tag);

			playerlistdb = new ArrayList<>();
			for (String tags : result) {
				playerlistdb.add(new Player(tags));
			}
		}
		return playerlistdb;
	}

	// Settings

	public Long getMaxKickpoints() {
		if (max_kickpoints == null) {
			String sql = "SELECT max_kickpoints FROM clan_settings WHERE clan_tag = ?";
			max_kickpoints = DBUtil.getValueFromSQL(sql, Long.class, clan_tag);
		}
		return max_kickpoints;
	}

	public Long getMinSeasonWins() {
		if (min_season_wins == null) {
			String sql = "SELECT min_season_wins FROM clan_settings WHERE clan_tag = ?";
			min_season_wins = DBUtil.getValueFromSQL(sql, Long.class, clan_tag);
		}
		return min_season_wins;
	}

	public Integer getDaysKickpointsExpireAfter() {
		if (kickpoints_expire_after_days == null) {
			String sql = "SELECT kickpoints_expire_after_days FROM clan_settings WHERE clan_tag = ?";
			kickpoints_expire_after_days = DBUtil.getValueFromSQL(sql, Integer.class, clan_tag);
		}
		return kickpoints_expire_after_days;
	}

	public ArrayList<KickpointReason> getKickpointReasons() {
		if (kickpoint_reasons == null) {
			kickpoint_reasons = new ArrayList<>();

			String sql = "SELECT name, clan_tag FROM kickpoint_reasons WHERE clan_tag = ?";
			try (PreparedStatement pstmt = Connection.getConnection().prepareStatement(sql)) {
				// Parameter setzen
				pstmt.setObject(1, clan_tag);

				try (ResultSet rs = pstmt.executeQuery()) {
					while (rs.next()) {
						kickpoint_reasons.add(new KickpointReason(rs.getString("name"), rs.getString("clan_tag")));
					}
				} catch (SQLException e) {
					System.err.println(e.getMessage());
				}
			} catch (SQLException e) {
				System.err.println(e.getMessage());
			}
		}
		return kickpoint_reasons;
	}

	// CG

	// hardcoded since no api data
	public Long getCGEndTimeMillis() {
		return getCGEndTimeMillis(System.currentTimeMillis());
	}

	/** Wie {@link #getCGEndTimeMillis()}, zu einem festen Zeitpunkt (Test-Naht). */
	public Long getCGEndTimeMillis(long jetzt) {
		if (CGEndTimeMillis == null) {
			return cgEndeNaechstes(Instant.ofEpochMilli(jetzt).atZone(ZoneId.systemDefault()));
		}
		return CGEndTimeMillis;
	}

	/**
	 * Feuerzeitpunkt der Clanspiele: der 28. um 13:00 (eine Stunde nach dem echten
	 * Ende, damit die API-Daten da sind) in der Zeitzone von {@code jetzt}. Ab dem
	 * 28. 13:00 gilt der des Folgemonats.
	 */
	static long cgEndeNaechstes(ZonedDateTime jetzt) {
		ZonedDateTime diesen = jetzt.withDayOfMonth(28).withHour(13).withMinute(0).withSecond(0).withNano(0);
		return (jetzt.isBefore(diesen) ? diesen : diesen.plusMonths(1)).toInstant().toEpochMilli();
	}

	/**
	 * Der letzte schon erreichte Clanspiel-Zeitpunkt (28. 13:00) - der Anlass, den
	 * {@link #getCGEndTimeMillis()} gerade hinter sich gelassen hat.
	 */
	public static long cgEndeVoriges(ZonedDateTime jetzt) {
		ZonedDateTime diesen = jetzt.withDayOfMonth(28).withHour(13).withMinute(0).withSecond(0).withNano(0);
		return (jetzt.isBefore(diesen) ? diesen.minusMonths(1) : diesen).toInstant().toEpochMilli();
	}

	// CWL

	public Boolean isCWLActive() {
		if (cwlactive == null) {
			JSONObject jsonObject = getCWLJson();
			String state = jsonObject.getString("state");
                        cwlactive = !(state.equals("notInWar") || state.equalsIgnoreCase("groupnotfound")
                                || state.equalsIgnoreCase("ended"));
		}
		return cwlactive;
	}

	public Long getCWLDayEndTimeMillis() {
		if (CWLDayEndTimeMillis == null) {
			cwlTageGelesen = true;
			cwlLetztesTagesende = null;
			if (isCWLActive()) {
				// Check if clan_tag is null before proceeding
				if (clan_tag == null) {
					System.err.println("Warning: clan_tag is null, cannot retrieve CWL day end time");
					CWLDayEndTimeMillis = null;
					return CWLDayEndTimeMillis;
				}

				JSONObject cwlJson = getCWLJson();

				// Check if rounds exist
				if (!cwlJson.has("rounds") || cwlJson.isNull("rounds")) {
					System.err.println("Warning: rounds field is missing or null in CWL API response");
					CWLDayEndTimeMillis = null;
					return CWLDayEndTimeMillis;
				}

				JSONArray rounds = cwlJson.getJSONArray("rounds");

				// Iterate through rounds to find the currently active war for this clan
				for (int r = 0; r < rounds.length(); r++) {
					JSONArray warTags = rounds.getJSONObject(r).getJSONArray("warTags");

					// Check each war in this round to find our clan's war
					for (int w = 0; w < warTags.length(); w++) {
						String warTag = warTags.getString(w);

						// Skip placeholder war tags
						if (warTag.equals("#0")) {
							continue;
						}

						try {
							JSONObject warData = getCWLDayJson(warTag);

							// A failed fetch comes back as {"state":"warNotFound"}. Reading
							// through it produced a second, misleading log line per timeout
							// ("JSONObject[\"clan\"] not found") that read like malformed API
							// data rather than a request that never arrived.
							if (warData == null || !warData.has("clan") || !warData.has("opponent")) {
								continue;
							}

							// Check if this war involves our clan (could be in "clan" or "opponent" field)
							JSONObject clanData = warData.getJSONObject("clan");
							JSONObject opponentData = warData.getJSONObject("opponent");
							boolean isOurWar = clanData.getString("tag").equals(clan_tag)
									|| opponentData.getString("tag").equals(clan_tag);

							if (isOurWar) {
								String state = warData.getString("state");

								// Beendete Tage davor merken: das letzte Ende ist der Anlass, den ein
								// CWL-Tag-Event zuletzt hatte (Nachholen nach Ausfall, siehe
								// ListeningEvent.getVorigeFeuerzeit).
								if (state.equals("warEnded")) {
									Long ende = cwlEndeLesen(warData);
									if (ende != null && (cwlLetztesTagesende == null || ende > cwlLetztesTagesende)) {
										cwlLetztesTagesende = ende;
									}
								}

								// If we find an active war (inWar or preparation), get its endTime
								if (state.equals("inWar") || state.equals("preparation")) {
									if (warData.has("endTime") && !warData.isNull("endTime")) {
										String endTime = warData.getString("endTime");
										DateTimeFormatter formatter = DateTimeFormatter
												.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
										Instant instant = Instant.from(formatter.parse(endTime));
										CWLDayEndTimeMillis = instant.toEpochMilli();
										return CWLDayEndTimeMillis;
									}
								}
							}
						} catch (JSONException e) {
							// Log the error for debugging and continue to next war tag
							System.err.println(
									"Warning: Error retrieving CWL war data for tag " + warTag + ": " + e.getMessage());
						}
					}
				}

				System.err.println("Warning: No active CWL war found for clan " + clan_tag);
			}
		}
		return CWLDayEndTimeMillis;
	}

	private static Long cwlEndeLesen(JSONObject warData) {
		if (!warData.has("endTime") || warData.isNull("endTime")) {
			return null;
		}
		try {
			return Instant.from(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC)
					.parse(warData.getString("endTime"))).toEpochMilli();
		} catch (final RuntimeException e) {
			return null;
		}
	}

	/**
	 * Ende des zuletzt beendeten CWL-Kampftags dieses Clans in der laufenden CWL,
	 * null wenn es keinen gibt (erster Tag, keine CWL) oder nichts lesbar war.
	 * Kostet keine eigenen Abfragen: dieselbe Runde wie
	 * {@link #getCWLDayEndTimeMillis()}, die die Tage bis zum laufenden ohnehin liest.
	 */
	public Long getCWLLetztesTagesendeMillis() {
		if (!cwlTageGelesen) {
			getCWLDayEndTimeMillis();
		}
		return cwlLetztesTagesende;
	}

	/**
	 * Endzeit der gesamten CWL, also des letzten Kriegstages.
	 *
	 * War vorher ein leerer Rumpf, der die Endzeit des <i>laufenden Tages</i>
	 * zurueckgab - oder null. Der Eventtyp CWLEND konnte damit nie richtig
	 * feuern.
	 *
	 * Gesucht wird die spaeteste Endzeit ueber alle Runden, in denen der eigene
	 * Clan auftaucht. Ueber die Runden rueckwaerts zu gehen spart Requests: die
	 * letzte ausgeloste Runde ist fast immer die gesuchte.
	 */
	public Long getCWLEndTimeMillis() {
		if (CWLEndTimeMillis != null) {
			return CWLEndTimeMillis;
		}
		if (clan_tag == null || !isCWLActive()) {
			return null;
		}

		JSONObject cwlJson = getCWLJson();
		if (!cwlJson.has("rounds") || cwlJson.isNull("rounds")) {
			return null;
		}
		JSONArray rounds = cwlJson.getJSONArray("rounds");
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
				.withZone(ZoneOffset.UTC);

		for (int r = rounds.length() - 1; r >= 0; r--) {
			JSONArray warTags = rounds.getJSONObject(r).optJSONArray("warTags");
			if (warTags == null) {
				continue;
			}
			for (int w = 0; w < warTags.length(); w++) {
				String warTag = warTags.getString(w);
				if (warTag.equals("#0")) {
					continue; // Runde noch nicht ausgelost
				}
				try {
					JSONObject warData = getCWLDayJson(warTag);
					if (!warData.has("clan") || !warData.has("opponent")) {
						continue;
					}
					boolean isOurWar = warData.getJSONObject("clan").getString("tag").equals(clan_tag)
							|| warData.getJSONObject("opponent").getString("tag").equals(clan_tag);
					if (!isOurWar || !warData.has("endTime") || warData.isNull("endTime")) {
						continue;
					}
					CWLEndTimeMillis = Instant
							.from(formatter.parse(warData.getString("endTime"))).toEpochMilli();
					return CWLEndTimeMillis;
				} catch (final JSONException e) {
					System.err.println("Warning: Error retrieving CWL war data for tag " + warTag + ": "
							+ e.getMessage());
				}
			}
		}
		return null;
	}

	public ArrayList<Player> getCWLMemberList() {
		if (cwlmemberlist == null) {
			cwlmemberlist = new ArrayList<>();
			JSONObject jsonObject = getCWLJson();
			String state = jsonObject.getString("state");
			if (state.equals("notInWar") || state.equalsIgnoreCase("groupnotfound")) {
				return null;
			}
			JSONArray clans = jsonObject.getJSONArray("clans");
			for (int i = 0; i < clans.length(); i++) {
				JSONObject clan = clans.getJSONObject(i);
				JSONArray ClanWarMemberList = clan.getJSONArray("members");
				for (int j = 0; j < ClanWarMemberList.length(); j++) {
					JSONObject member = ClanWarMemberList.getJSONObject(j);
					String tag = member.getString("tag");
					String name = member.getString("name");
					Player p = new Player(tag).setNameAPI(name);
					cwlmemberlist.add(p);
				}
			}
		}
		return cwlmemberlist;
	}

	// Raid

	public boolean RaidActive() {
		if (raidactive == null) {
			JSONObject jsonObject = getRaidJson();
			if (!jsonObject.has("items") || jsonObject.isNull("items")
					|| jsonObject.getJSONArray("items").length() == 0) {
				raidactive = false;
				RaidEndTimeMillis = null;
				return raidactive;
			}
			JSONArray items = jsonObject.getJSONArray("items");
			JSONObject currentitem = items.getJSONObject(0);
			String state = currentitem.optString("state", "ended");
			raidactive = state.equals("ongoing");

			// endtimelogic here to prevent double api requests if in same result
			// Check if endTime exists and is not null
			if (currentitem.has("endTime") && !currentitem.isNull("endTime")) {
				String endTime = currentitem.getString("endTime");
				DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
						.withZone(ZoneOffset.UTC);
				Instant instant = Instant.from(formatter.parse(endTime));
				RaidEndTimeMillis = instant.toEpochMilli();
			} else {
				System.err.println("Warning: endTime field is missing or null in Raid API response");
				RaidEndTimeMillis = null;
			}
		}
		return raidactive;
	}

	public ArrayList<Player> getRaidMemberList() {
		if (raidmembers == null) {
			raidmembers = new ArrayList<>();
			JSONObject jsonObject = getRaidJson();
			if (!jsonObject.has("items") || jsonObject.isNull("items")
					|| jsonObject.getJSONArray("items").length() == 0) {
				raidactive = false;
				return raidmembers;
			}
			JSONArray items = jsonObject.getJSONArray("items");
			JSONObject currentitem = items.getJSONObject(0);
			String state = currentitem.optString("state", "ended");
			raidactive = state.equals("ongoing");
			if (!currentitem.has("members") || currentitem.isNull("members"))
				return raidmembers;
			JSONArray members = currentitem.getJSONArray("members");

			for (int i = 0; i < members.length(); i++) {
				JSONObject member = members.getJSONObject(i);
				String tag = member.getString("tag");
				String name = member.getString("name");
				int attacks = member.optInt("attacks", member.optInt("attackCount", 0));
				int attackLimit = member.optInt("attackLimit", 6);
				int bonusAttackLimit = member.optInt("bonusAttackLimit", 0);
				int capitalResourcesLooted = member.optInt("capitalResourcesLooted", 0);
				Player p = new Player(tag).setNameAPI(name).setCurrentRaidAttacks(attacks)
						.setCurrentRaidAttackLimit(attackLimit).setCurrentRaidBonusAttackLimit(bonusAttackLimit)
						.setCurrentGoldLooted(capitalResourcesLooted);
				raidmembers.add(p);
			}
		}
		return raidmembers;
	}

	public Long getRaidEndTimeMillis() {
		if (RaidEndTimeMillis == null) {
			RaidActive();
		}
		return RaidEndTimeMillis;
	}

	// CW

	/**
	 * Helper method to perform HTTP requests with retry logic
	 * 
	 * @param url        The URL to request
	 * @param maxRetries Maximum number of retry attempts
	 * @return HttpResponse or null if all retries failed
	 */
	// Tracks whether the most recent CoC API request failed (timeout / network error /
	// exhausted retries) rather than returning a real HTTP response. Event validation uses
	// this to avoid treating an unreachable API as "condition not met" and skipping a fire.
	private boolean apiRequestFailed = false;

	/** @return true if the most recent API request failed to get any HTTP response. */
	public boolean didApiRequestFail() {
		return apiRequestFailed;
	}

	private HttpResponse<String> performHttpRequestWithRetry(String url, int maxRetries) {
		HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
				.timeout(java.time.Duration.ofSeconds(15))
				.header("Authorization", "Bearer " + ApiUtil.apiKey()).header("Accept", "application/json").GET().build();

		// Assume failure until we actually receive a real HTTP response. This lets callers
		// (e.g. event validation) distinguish "the API answered" from "the call failed",
		// instead of a timeout being silently masked as a "no active raid/war" default.
		apiRequestFailed = true;

		// Läuft eine Pause wegen API-Ausfall (Wartung), gar nicht erst fragen.
		if (ApiUtil.PAUSE.gesperrt()) {
			return null;
		}
		int letzterStatus = 0;

		int attempt = 0;
		while (attempt <= maxRetries) {
			try {
				HttpResponse<String> response = Bot.httpClient.send(request, HttpResponse.BodyHandlers.ofString());

				// If successful (200) or client error (4xx), return immediately (no retry for
				// client errors except 429)
				if (ApiUtil.istZugangsfehler(response.statusCode(), response.body())) {
					// Key/IP passt nicht: Ausfall, nicht „kein Krieg“ (apiRequestFailed bleibt true).
					System.err.println("CoC-API verweigert den Zugang (Key/IP) für " + url);
					return null;
				}
				if (response.statusCode() == 200 || (response.statusCode() >= 400 && response.statusCode() < 500
						&& response.statusCode() != 429)) {
					apiRequestFailed = false;
					ApiUtil.PAUSE.erfolg();
					return response;
				}

				letzterStatus = response.statusCode();
				// For server errors (5xx) or throttling (429), retry
				if (attempt < maxRetries) {
					long waitTime = (long) Math.pow(2, attempt) * 1000; // Exponential backoff: 1s, 2s, 4s
					if (response.statusCode() == 429) {
						System.err.println("Request throttled (429), retrying in " + waitTime + "ms (attempt "
								+ (attempt + 1) + "/" + maxRetries + ")");
					} else {
						System.err.println("Request failed with status " + response.statusCode() + ", retrying in "
								+ waitTime + "ms (attempt " + (attempt + 1) + "/" + maxRetries + ")");
					}
					try {
						TimeUnit.MILLISECONDS.sleep(waitTime);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
						return null;
					}
				}
			} catch (IOException | InterruptedException e) {
				if (attempt < maxRetries) {
					long waitTime = (long) Math.pow(2, attempt) * 1000; // Exponential backoff
					boolean isConnectionReset = e.getMessage() != null && e.getMessage().contains("Connection reset");
					if (!isConnectionReset) {
						System.err.println("Request failed with exception: " + e.getMessage() + ", retrying in " + waitTime
								+ "ms (attempt " + (attempt + 1) + "/" + maxRetries + ")");
					}
					try {
						TimeUnit.MILLISECONDS.sleep(waitTime);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
						return null;
					}
				} else {
					System.err.println(e.getMessage());
					// Auch Netzfehler/Zeitüberschreitung nach allen Versuchen ist ein Ausfall:
					// vorher griff die Pause nur bei 5xx, und bei hartem Proxy-/Netzausfall
					// kostete JEDE Abfrage bis zu 4 × 15 s (Review 09.12.2026).
					if (e instanceof IOException) {
						ApiUtil.PAUSE.ausfall(-1);
					}
					return null;
				}
			}
			attempt++;
		}

		if (letzterStatus >= 500) {
			ApiUtil.PAUSE.ausfall(letzterStatus);
		}
		System.err.println("All retry attempts failed for URL: " + url);
		return null;
	}

	public Boolean isCWActive() {
		if (cwactive == null) {
			String json;

			// Check if clan_tag is null before encoding
			if (clan_tag == null) {
				System.err.println("Clan tag is null, cannot check CW status");
				cwactive = false;
				return cwactive;
			}

			String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
			String url = ApiUtil.basisUrl() + "/clans/" + encodedTag + "/currentwar";

			// Use retry logic with up to 3 attempts
			HttpResponse<String> response = performHttpRequestWithRetry(url, 3);

			// Check if response is null before accessing it
			if (response != null && response.statusCode() == 200) {
				String responseBody = response.body();
				// Einfacher JSON-Name-Parser ohne Bibliotheken:
				json = responseBody;
			} else {
				if (response != null && response.statusCode() != 404) {
					// Only log errors for non-404 responses (404 is expected when no war is active)
					System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
					System.err.println("Antwort: " + response.body());
				} else if (response == null && !ApiUtil.PAUSE.aktiv()) {
					System.err.println("Fehler beim Abrufen: response is null");
				}
				json = null;
			}

			if (json != null) {
				JSONObject jsonObject = new JSONObject(json);
				String state = jsonObject.getString("state");
                                cwactive = !state.equalsIgnoreCase("notInWar");

				if (cwactive) {
					// CW Endtime logic here to prevent double api request if in same result
					// Check if endTime exists and is not null
					if (jsonObject.has("endTime") && !jsonObject.isNull("endTime")) {
						String endTime = jsonObject.getString("endTime");
						DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
								.withZone(ZoneOffset.UTC);
						Instant instant = Instant.from(formatter.parse(endTime));
						CWEndTimeMillis = instant.toEpochMilli();
					} else {
						System.err.println("Warning: endTime field is missing or null in CW API response");
						CWEndTimeMillis = null;
					}
				}
			} else {
				// If json is null, set cwactive to false to prevent further errors
				cwactive = false;
			}
		}
		return cwactive;
	}

	public ArrayList<Player> getWarMemberList() {
		if (clanwarmembers == null) {
			JSONObject jsonObject = getCWJson();
			// Keine Antwort der API (Ausfall/Wartung) ist nicht "nicht im Krieg" und auch
			// keine leere Kriegsliste: werfen, und das Feld erst nach vollständigem Lesen
			// setzen. Vorher blieb nach der NPE hier eine LEERE Liste im Objekt stehen, die
			// der nächste Aufruf als "Krieg ohne Teilnehmer" zurückgab.
			if (jsonObject == null) {
				throw new ApiNichtErreichbarException("Kriegsdaten von " + clan_tag + " nicht abrufbar");
			}
			String state = jsonObject.getString("state");
			if (state.equals("notInWar")) {
				return null;
			}
			ArrayList<Player> liste = new ArrayList<>();
			JSONObject WarClan = jsonObject.getJSONObject("clan");
			JSONArray ClanWarMemberList = WarClan.getJSONArray("members");

			for (int i = 0; i < ClanWarMemberList.length(); i++) {
				JSONObject member = ClanWarMemberList.getJSONObject(i);
				String tag = member.getString("tag");
				String name = member.getString("name");
				int warmapposition = member.getInt("mapPosition");
				Player p = new Player(tag).setNameAPI(name).setWarMapPosition(warmapposition);
				if (member.has("townhallLevel")) {
					p.setWarThLevel(member.getInt("townhallLevel"));
				}
				liste.add(p);
			}
			clanwarmembers = liste;
		}
		return clanwarmembers;
	}

	public Long getCWEndTimeMillis() {
		if (CWEndTimeMillis == null) {
			isCWActive();
		}
		return CWEndTimeMillis;
	}

	public JSONObject getCWLJson() {
		String json;

		// Check if clan_tag is null before encoding
		if (clan_tag == null) {
			System.err.println("Clan tag is null, cannot retrieve CWL data");
			return new JSONObject("{\"state\":\"groupnotfound\"}");
		}

		String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clans/" + encodedTag + "/currentwar/leaguegroup";

		// Use retry logic with up to 3 attempts
		HttpResponse<String> response = performHttpRequestWithRetry(url, 3);

		// Check if response is null before accessing it
		if (response != null && response.statusCode() == 200) {
			String responseBody = response.body();
			// Einfacher JSON-Name-Parser ohne Bibliotheken:
			json = responseBody;
		} else {
			if (response != null && response.statusCode() != 404) {
				// Only log errors for non-404 responses (404 is expected when no CWL is active)
				System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
				System.err.println("Antwort: " + response.body());
			} else if (response == null && !ApiUtil.PAUSE.aktiv()) {
				System.err.println("Fehler beim Abrufen: response is null");
			}
			json = null;
		}

		if (json != null) {
			JSONObject jsonObject = new JSONObject(json);
			return jsonObject;
		} else {
			// Return a default JSONObject indicating no war
			return new JSONObject("{\"state\":\"groupnotfound\"}");
		}
	}

	/**
	 * Die letzten Einträge des Kriegslogs, oder null (Log privat, API nicht erreichbar).
	 * Dient der Prüfung nach Kriegsende als Gegenprobe der Angriffszahl.
	 */
	public JSONObject getWarLogJson(int limit) {
		if (clan_tag == null) {
			return null;
		}
		String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clans/" + encodedTag + "/warlog?limit=" + limit;
		HttpResponse<String> response = performHttpRequestWithRetry(url, 3);
		if (response != null && response.statusCode() == 200) {
			return new JSONObject(response.body());
		}
		if (response != null && response.statusCode() != 403 && response.statusCode() != 404) {
			System.err.println("Kriegslog " + clan_tag + ": HTTP " + response.statusCode());
		}
		return null;
	}

	public JSONObject getCWJson() {
		String json;

		// Check if clan_tag is null before encoding
		if (clan_tag == null) {
			System.err.println("Clan tag is null, cannot retrieve CW data");
			return null;
		}

		String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clans/" + encodedTag + "/currentwar";

		// Use retry logic with up to 3 attempts
		HttpResponse<String> response = performHttpRequestWithRetry(url, 3);

		// Check if response is null before accessing it
		if (response != null && response.statusCode() == 200) {
			String responseBody = response.body();
			// Einfacher JSON-Name-Parser ohne Bibliotheken:
			json = responseBody;
		} else {
			if (response != null && response.statusCode() != 404 && response.statusCode() != 403
					&& response.statusCode() != 429) {
				// Only log errors for non-404 responses (404 is expected when no war is active)
				System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
				System.err.println("Antwort: " + response.body());
			} else if (response == null && !ApiUtil.PAUSE.aktiv()) {
				System.err.println("Fehler beim Abrufen: response is null");
			}
			json = null;
		}

		if (json != null) {
			JSONObject jsonObject = new JSONObject(json);
			return jsonObject;
		} else {
			// Return a default JSONObject indicating no war
			return null;
		}
	}

	private JSONObject getRaidJson() {
		if (raidJsonCache != null) {
			return raidJsonCache;
		}

		String json;

		// Check if clan_tag is null before encoding
		if (clan_tag == null) {
			System.err.println("Clan tag is null, cannot retrieve Raid data");
			return new JSONObject("{\"items\":[{\"state\":\"ended\"}]}");
		}

		String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clans/" + encodedTag + "/capitalraidseasons?limit=1";

		// Use retry logic with up to 3 attempts
		HttpResponse<String> response = performHttpRequestWithRetry(url, 3);

		// Check if response is null before accessing it
		if (response != null && response.statusCode() == 200) {
			String responseBody = response.body();
			// Einfacher JSON-Name-Parser ohne Bibliotheken:
			json = responseBody;
		} else {
			if (response != null && response.statusCode() != 404) {
				// Only log errors for non-404 responses (404 is expected when no raid data is
				// available)
				System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
				System.err.println("Antwort: " + response.body());
			} else if (response == null && !ApiUtil.PAUSE.aktiv()) {
				System.err.println("Fehler beim Abrufen: response is null");
			}
			json = null;
		}

		if (json != null) {
			raidJsonCache = new JSONObject(json);
		} else {
			// Return a default JSONObject indicating no active raid
			raidJsonCache = new JSONObject("{\"items\":[{\"state\":\"ended\"}]}");
		}
		return raidJsonCache;
	}

	public JSONObject getRaidJsonFull() {
		return getRaidJson();
	}

	/**
	 * Fetches one CWL war.
	 *
	 * This was the only CoC call in the class without retries: one timeout and the
	 * war was written off. That matters more here than anywhere else, because the
	 * caller scans round by round for its own clan's war - lose the one request that
	 * would have matched and the whole CWL day end time comes back null, which the
	 * event poller reads as "no CWL running" and skips the reminder in silence.
	 */
	public static JSONObject getCWLDayJson(String warTag) {
		String json;

		String encodedTag = java.net.URLEncoder.encode(warTag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clanwarleagues/wars/" + encodedTag;

		HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
				.timeout(java.time.Duration.ofSeconds(15))
				.header("Authorization", "Bearer " + ApiUtil.apiKey()).header("Accept", "application/json").GET().build();

		HttpResponse<String> response = null;
		// Exactly one retry. The poll cycle walks a lot of these in a row, so the cost
		// of a failure is bounded at roughly two timeouts rather than three or more -
		// and in practice the second attempt is the one that lands.
		final int maxRetries = 1;
		for (int attempt = 0; attempt <= maxRetries; attempt++) {
			try {
				response = Bot.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
				// 4xx other than throttling is a real answer - retrying cannot change it
				if (response.statusCode() == 200
						|| (response.statusCode() >= 400 && response.statusCode() < 500
								&& response.statusCode() != 429)) {
					break;
				}
			} catch (IOException | InterruptedException e) {
				response = null;
				if (e instanceof InterruptedException) {
					Thread.currentThread().interrupt();
					System.err.println("Warning: CWL war fetch for " + warTag + " interrupted");
					break;
				}
				if (attempt == maxRetries) {
					System.err.println("Warning: Failed to fetch CWL war data for " + warTag + " after "
							+ (maxRetries + 1) + " attempts: " + e.getMessage());
				}
			}
			if (attempt < maxRetries) {
				try {
					TimeUnit.MILLISECONDS.sleep(1000L << attempt); // 1s, 2s
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					break;
				}
			}
		}

		if (response != null && response.statusCode() == 200) {
			String responseBody = response.body();
			// Einfacher JSON-Name-Parser ohne Bibliotheken:
			json = responseBody;
		} else {
			if (response != null) {
				System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
				System.err.println("Antwort: " + response.body());
			}
			json = null;
		}

		if (json != null) {
			JSONObject jsonObject = new JSONObject(json);
			return jsonObject;
		} else {
			return new JSONObject("{\"state\":\"warNotFound\"}");
		}
	}

	public String getJson() {
		// Check if clan_tag is null before encoding
		if (clan_tag == null) {
			System.err.println("Clan tag is null, cannot retrieve clan data");
			return null;
		}

		// URL-kodieren des Spieler-Tags (# -> %23)
		String encodedTag = java.net.URLEncoder.encode(clan_tag, java.nio.charset.StandardCharsets.UTF_8);
		String url = ApiUtil.basisUrl() + "/clans/" + encodedTag;

		// Use retry logic with up to 3 attempts
		HttpResponse<String> response = performHttpRequestWithRetry(url, 3);

		// Check if response is null before accessing it
		if (response != null && response.statusCode() == 200) {
			String responseBody = response.body();
			// Einfacher JSON-Name-Parser ohne Bibliotheken:
			return responseBody;
		} else {
			if (response != null && response.statusCode() != 404) {
				// Only log errors for non-404 responses (404 is expected when clan is not
				// found)
				System.err.println("Fehler beim Abrufen: HTTP " + response.statusCode());
				System.err.println("Antwort: " + response.body());
			} else if (response == null && !ApiUtil.PAUSE.aktiv()) {
				System.err.println("Fehler beim Abrufen: response is null");
			}
			return null;
		}
	}

}
