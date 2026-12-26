package lostmanager.datawrapper;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;

import org.json.JSONObject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lostmanager.Bot;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.ClanGamesWindow;
import lostmanager.util.MessageUtil;
import lostmanager.util.Tuple;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.json.JSONException;

public class ListeningEvent {

	public enum LISTENINGTYPE {
		CW, RAID, CWLDAY, CS, FIXTIMEINTERVAL, CWLEND, SEASONEND
	}

	public enum ACTIONTYPE {
		INFOMESSAGE, CUSTOMMESSAGE, KICKPOINT, CWDONATOR, FILLER, RAIDFAILS, STARFAILS, STARFAILS_KICKPOINT,
		CWCOUNT, CWCOUNT_KICKPOINT
	}

	// Keys of the named settings stored in actionvalues (ActionValue.kind.setting).
	// Unlike the positional value entries these can be added without changing how
	// existing events are read.

	/** Hand out kickpoints for missed attacks even when the war was perfect. */
	public static final String SETTING_IGNORE_PERFECT_WAR = "ignore_perfect_war";
	/** Hand out raid district kickpoints even if the data could not be verified. */
	public static final String SETTING_RAID_FORCE_KICKPOINTS = "raid_force_kickpoints";
	/** Minimum season wins; falls back to the clan setting min_season_wins. */
	public static final String SETTING_WINS_THRESHOLD = "wins_threshold";
	/**
	 * Number of bad attacks a player may make before being punished. 0 punishes
	 * every bad attack, which is how star fail events behaved before this existed.
	 * The budget is counted per war for clan wars and across the whole CWL season
	 * for CWL.
	 */
	public static final String SETTING_STARFAILS_FREE_HITS = "starfails_free_hits";
	/**
	 * Monatsauswertungen (Season Wins, CW-Anzahl, Clanspiele): ab wie vielen Tagen
	 * Abmeldung (ohne Pings) im gewerteten Zeitraum jemand ausgenommen ist. Fehlt
	 * die Einstellung, zählt wie bisher nur, ob er im Augenblick der Auswertung
	 * abgemeldet ist. Siehe {@link lostmanager.util.AbmeldeRegel}.
	 */
	public static final String SETTING_SIGNOFF_MIN_DAYS = "signoff_min_days";
	/** Minimum number of clan wars a member has to be in the lineup of per season. */
	public static final String SETTING_CW_MIN_COUNT = "cw_min_count";
	/**
	 * CW donator only: minimum town hall level of the donators. Missing = any.
	 * Ranges without such a donator are filled from everybody else.
	 */
	public static final String SETTING_CWDONATOR_MIN_TH = "cwdonator_min_th";

	private final Long id;
	private String clan_tag;
	private LISTENINGTYPE listeningtype;
	private Long durationuntilend; // in ms
	private ACTIONTYPE actiontype;
	private String channelid;
	private ArrayList<ActionValue> actionvalues;

	private Long timestamptofire;

	/**
	 * Clan instance used only to work out {@link #getTimestamp()}. The poller hands
	 * every event of the same clan the same instance so the war and CWL lookups
	 * behind it happen once per poll cycle instead of once per event - sixty five
	 * CWL events across seventeen clans meant sixty five league group requests plus
	 * a full war tag scan each, which is what pushed a cycle well past its two
	 * minute period.
	 *
	 * Deliberately not used by {@link #fireEvent()}: a message must be built from
	 * war data fetched at firing time, otherwise a member who attacked while the
	 * event sat in the scheduler would still be reported as missing.
	 */
	private Clan cachedClan;

	public ListeningEvent refreshData() {
		clan_tag = null;
		listeningtype = null;
		durationuntilend = null;
		actiontype = null;
		channelid = null;
		actionvalues = null;
		timestamptofire = null;
		cachedClan = null;
		return this;
	}

	/**
	 * Share an already fetched {@link Clan} for the timestamp calculation. Only
	 * safe for callers that resolve all events of one clan in one go.
	 */
	public ListeningEvent withCachedClan(Clan clan) {
		this.cachedClan = clan;
		return this;
	}

	public ListeningEvent(long id) {
		this.id = id;
	}

	public ListeningEvent setClanTag(String clan_tag) {
		this.clan_tag = clan_tag;
		return this;
	}

	public ListeningEvent setListeningType(LISTENINGTYPE type) {
		this.listeningtype = type;
		return this;
	}

	public ListeningEvent setDurationUntilEnd(Long l) {
		this.durationuntilend = l;
		return this;
	}

	public ListeningEvent setActionType(ACTIONTYPE type) {
		this.actiontype = type;
		return this;
	}

	public ListeningEvent setChannelID(String channelid) {
		this.channelid = channelid;
		return this;
	}

	public ListeningEvent setActionValues(ArrayList<ActionValue> list) {
		this.actionvalues = list;
		return this;
	}

	public long getID() {
		return id;
	}

	public Long getId() {
		return id;
	}

	public String getClanTag() {
		if (clan_tag == null) {
			clan_tag = DBUtil.getValueFromSQL("SELECT clan_tag FROM listening_events WHERE id = ?", String.class, id);
		}
		return clan_tag;
	}

	public LISTENINGTYPE getListeningType() {
		if (listeningtype == null) {
			String type = DBUtil.getValueFromSQL("SELECT listeningtype FROM listening_events WHERE id = ?",
					String.class, id);
			if (type == null) {
				System.err.println("Warning: Listening event " + id + " has null listeningtype in database");
				return null;
			}
			switch (type.toLowerCase()) {
				case "cw" -> listeningtype = LISTENINGTYPE.CW;
				case "raid" -> listeningtype = LISTENINGTYPE.RAID;
				case "cwl", "cwlday" -> listeningtype = LISTENINGTYPE.CWLDAY;
                                case "cs" -> listeningtype = LISTENINGTYPE.CS;
                                case "fixtimeinterval" -> listeningtype = LISTENINGTYPE.FIXTIMEINTERVAL;
                                case "cwlend" -> listeningtype = LISTENINGTYPE.CWLEND;
                                case "seasonend" -> listeningtype = LISTENINGTYPE.SEASONEND;
                                default -> {
                                    System.err.println("Warning: Unknown listeningtype '" + type + "' for event " + id);
                                    listeningtype = null;
                        }
			}
		}
		return listeningtype;
	}

	public long getDurationUntilEnd() {
		if (durationuntilend == null) {
			durationuntilend = DBUtil.getValueFromSQL("SELECT listeningvalue FROM listening_events WHERE id = ?",
					Long.class, id);
		}
		return durationuntilend;
	}

	public ACTIONTYPE getActionType() {
		if (actiontype == null) {
			String type = DBUtil.getValueFromSQL("SELECT actiontype FROM listening_events WHERE id = ?", String.class,
					id);
			actiontype = type.equals("infomessage") ? ACTIONTYPE.INFOMESSAGE
					: type.equals("custommessage") ? ACTIONTYPE.CUSTOMMESSAGE
							: type.equals("kickpoint") ? ACTIONTYPE.KICKPOINT
									: type.equals("cwdonator") ? ACTIONTYPE.CWDONATOR
											: type.equals("filler") ? ACTIONTYPE.FILLER
													: type.equals("raidfails") ? ACTIONTYPE.RAIDFAILS
															: type.equals("starfails") ? ACTIONTYPE.STARFAILS
																	: type.equals("starfails_kickpoint") ? ACTIONTYPE.STARFAILS_KICKPOINT
											: type.equals("cwcount") ? ACTIONTYPE.CWCOUNT
													: type.equals("cwcount_kickpoint") ? ACTIONTYPE.CWCOUNT_KICKPOINT : null;
		}
		return actiontype;
	}

	public String getChannelID() {
		if (channelid == null) {
			channelid = DBUtil.getValueFromSQL("SELECT channel_id FROM listening_events WHERE id = ?", String.class,
					id);
		}
		return channelid;
	}

	public ArrayList<ActionValue> getActionValues() {
		if (actionvalues == null) {
			String json = DBUtil.getValueFromSQL("SELECT actionvalues FROM listening_events WHERE id = ?", String.class,
					id);
			try {
				actionvalues = parseActionValues(json);
			} catch (JsonProcessingException e) {
				System.err.println("Error parsing actionvalues JSON for event " + id + ": " + e.getMessage());
				actionvalues = new ArrayList<>();
			}
		}
		return actionvalues;
	}

	/**
	 * Liest die Aktionswerte eines Events. {@code custommessage}-Events speichern
	 * statt einer Liste ein Objekt ({@code {"message": "…"}}); das ist kein
	 * Fehler, sie haben schlicht keine Aktionswerte. Leer oder {@code null}
	 * genauso.
	 *
	 * @throws JsonProcessingException nur bei wirklich kaputtem JSON
	 */
	static ArrayList<ActionValue> parseActionValues(String json) throws JsonProcessingException {
		if (json == null || json.isBlank()) {
			return new ArrayList<>();
		}
		ObjectMapper mapper = new ObjectMapper();
		com.fasterxml.jackson.databind.JsonNode knoten = mapper.readTree(json);
		if (knoten == null || !knoten.isArray()) {
			return new ArrayList<>();
		}
		return mapper.convertValue(knoten, new TypeReference<ArrayList<ActionValue>>() {
		});
	}

	/**
	 * Reads a named setting ({@link ActionValue.kind#setting}) from the action
	 * values. Named settings are looked up by key instead of by position, so a new
	 * option can be added without shifting the meaning of the positional
	 * {@link ActionValue.kind#value} entries that older events rely on.
	 *
	 * @return the configured value, or {@code defaultValue} if the event has no
	 *         such setting
	 */
	public Long getSetting(String key, Long defaultValue) {
		ArrayList<ActionValue> avs = getActionValues();
		if (avs == null || key == null) {
			return defaultValue;
		}
		for (ActionValue av : avs) {
			if (av.getSaved() == ActionValue.kind.setting && key.equals(av.getKey()) && av.getValue() != null) {
				return av.getValue();
			}
		}
		return defaultValue;
	}

	/**
	 * Reads a named setting as a flag. The config modals use 1 -> yes and 2 -> no,
	 * so anything other than 1 counts as "off".
	 */
	public boolean getFlag(String key, boolean defaultValue) {
		Long raw = getSetting(key, null);
		if (raw == null) {
			return defaultValue;
		}
		return raw == 1L;
	}

	/**
	 * Nimmt eine Abmeldung den Spieler von der Auswertung des Zeitraums [von, bis)
	 * aus? Ohne {@link #SETTING_SIGNOFF_MIN_DAYS} genau wie bisher (Stichtag).
	 */
	boolean abmeldungNimmtAus(String playerTag, long von, long bis) {
		MemberSignoff signoff = new MemberSignoff(playerTag);
		boolean jetzt = signoff.isActive() && !signoff.isReceivePings();
		Long mindestTage = getSetting(SETTING_SIGNOFF_MIN_DAYS, null);
		if (mindestTage == null || mindestTage <= 0) {
			return jetzt;
		}
		// Bei einer Erinnerung vor dem Ende zählt nur, was schon vergangen ist.
		long ende = Math.min(bis, System.currentTimeMillis());
		java.util.List<lostmanager.util.AbmeldeRegel.Zeitraum> zeitraeume = MemberSignoff.zeitraeume(playerTag,
				new java.sql.Timestamp(von), new java.sql.Timestamp(ende));
		if (zeitraeume == null) {
			return jetzt; // Verlauf nicht lesbar: lieber wie bisher als gar nicht
		}
		return lostmanager.util.AbmeldeRegel.ausgenommen(mindestTage, jetzt,
				lostmanager.util.AbmeldeRegel.abgedeckt(zeitraeume, von, ende));
	}

	public Long getTimestamp() {
		return getTimestamp(System.currentTimeMillis());
	}

	/**
	 * Wie {@link #getTimestamp()}, aber zu einem festen Zeitpunkt {@code jetzt} -
	 * Test-Naht für Clanspiele und Saisonende, die sonst die Systemuhr lesen.
	 * Kriegs-, CWL- und Raid-Zeiten kommen ohnehin aus der API.
	 */
	Long getTimestamp(long jetzt) {
		if (timestamptofire == null) {
			// Special case for "start" triggers (duration = -1)
			if (getDurationUntilEnd() == -1) {
				// Start triggers don't have a specific timestamp - they fire on state change
				return Long.MAX_VALUE; // Return far future to prevent scheduling
			}

			// Check if listening type is null
			LISTENINGTYPE type = getListeningType();
			if (type == null) {
				System.err.println("Warning: Cannot calculate timestamp for event " + id + " with null listeningtype");
				return Long.MAX_VALUE;
			}

			Clan c = cachedClan != null ? cachedClan : new Clan(getClanTag());
			Long endTimeMillis;
			switch (type) {
				case CS -> {
                                    endTimeMillis = c.getCGEndTimeMillis(jetzt);
                                    if (endTimeMillis != null) {
                                        timestamptofire = endTimeMillis - getDurationUntilEnd();
                                    }
                        }
				case CW -> {
                                    endTimeMillis = c.getCWEndTimeMillis();
                                    if (endTimeMillis != null) {
                                        timestamptofire = endTimeMillis - getDurationUntilEnd();
                                    }
                        }
				case CWLDAY -> {
                                    endTimeMillis = c.getCWLDayEndTimeMillis();
                                    if (endTimeMillis != null) {
                                        timestamptofire = endTimeMillis - getDurationUntilEnd();
                                    }
                        }
				case RAID -> {
                                    // Only while a raid is actually running. RaidActive() records the end
                                    // time of the most recent raid season whatever its state, so once the
                                    // weekend is over getRaidEndTimeMillis keeps handing back last
                                    // weekend's end - which reads as an event days overdue rather than one
                                    // waiting for the next raid. CW and CWL already gate their end times
                                    // this way; raid was the one that did not.
                                    if (c.RaidActive()) {
                                        endTimeMillis = c.getRaidEndTimeMillis();
                                        if (endTimeMillis != null) {
                                            timestamptofire = endTimeMillis - getDurationUntilEnd();
                                        }
                                    }
                        }
				case SEASONEND -> {
                                    // Season = calendar month, same definition the /wins command uses
                                    endTimeMillis = lostmanager.util.SeasonUtil.seasonEnd(java.time.YearMonth
                                            .from(Instant.ofEpochMilli(jetzt).atOffset(ZoneOffset.UTC))).getTime();
                                    timestamptofire = endTimeMillis - getDurationUntilEnd();
                        }
				case FIXTIMEINTERVAL -> timestamptofire = getDurationUntilEnd();
				case CWLEND -> {
                        }
				default -> {
                        }
			}

			// If timestamptofire is still null, return a far future time to prevent
			// scheduling errors (this is expected when no war/raid is active)
			if (timestamptofire == null) {
				return Long.MAX_VALUE;
			}
		}
		return timestamptofire;
	}

	/**
	 * Feuerzeit des letzten, schon vergangenen Anlasses - nur für Typen, bei denen
	 * {@link #getTimestamp()} nach dem Anlass sofort zum nächsten springt und ein
	 * verpasster Anlass deshalb nie als überfällig auftaucht: CWL-Tag (der nächste
	 * Kampftag), Saisonende (der nächste Monat), Clanspiele (der nächste 28.) und
	 * Raid (nach dem Ende gar keiner). Beim CW bleibt der beendete Krieg als
	 * {@code warEnded} stehen, dort greift die normale Toleranz.
	 *
	 * Backlog 16.11.2026, Frage 2: lief der Bot im Fenster vor so einem Anlass nicht
	 * (Neustart, Absturz, API-Ausfall genau zur Feuerzeit), fiel die Auswertung ohne
	 * jede Spur aus. Der Poller vergleicht das hier mit {@code last_fire_target}.
	 *
	 * @return Feuerzeit in ms, null wenn es keinen gibt oder der Typ ihn nicht braucht
	 */
	public Long getVorigeFeuerzeit(long jetzt) {
		Long dauer = getDurationUntilEnd();
		LISTENINGTYPE type = getListeningType();
		if (dauer == null || dauer < 0 || type == null) {
			return null;
		}
		Long ende = switch (type) {
			case SEASONEND -> lostmanager.util.SeasonUtil
					.seasonStart(java.time.YearMonth.from(Instant.ofEpochMilli(jetzt).atOffset(ZoneOffset.UTC)))
					.getTime();
			case CS -> Clan.cgEndeVoriges(Instant.ofEpochMilli(jetzt).atZone(java.time.ZoneId.systemDefault()));
			case CWLDAY -> (cachedClan != null ? cachedClan : new Clan(getClanTag())).getCWLLetztesTagesendeMillis();
			case RAID -> {
				Clan c = cachedClan != null ? cachedClan : new Clan(getClanTag());
				// Nur nach dem Raid: während er läuft, liefert getTimestamp() den Anlass.
				yield c.RaidActive() || c.didApiRequestFail() ? null : c.getRaidEndTimeMillis();
			}
			default -> null;
		};
		return ende == null ? null : ende - dauer;
	}

	// ---------------------------------------------------------------------------
	// Firing bookkeeping
	//
	// The list command used to derive "already fired" purely from the calculated
	// fire time being in the past, which says nothing about whether the handler ran
	// or whether anything was ever posted. Nothing was recorded, so an event that
	// the poller silently dropped looked exactly like one that had delivered. These
	// four columns close that gap and double as the deduplication key that lets the
	// poller catch up on a late event without risking a second firing.
	// ---------------------------------------------------------------------------

	/** Claimed by the poller and currently executing. */
	public static final String RESULT_RUNNING = "running";
	/** The handler ran and was allowed to do its work. */
	public static final String RESULT_FIRED = "fired";
	/** Fire time was missed by more than the event tolerates; deliberately not run. */
	public static final String RESULT_LATE_SKIPPED = "late_skipped";
	/** Handler ran but the clan event it reports on was no longer running. */
	public static final String RESULT_CONDITION_GONE = "condition_gone";
	/** Handler threw on every attempt. */
	public static final String RESULT_ERROR = "error";
	/**
	 * Backfilled when this bookkeeping was introduced: the fire time had already
	 * passed under the previous version, which kept no record of what it had sent.
	 * Written once so the wider catch-up window could not repost reminders that had
	 * already gone out.
	 */
	public static final String RESULT_PRE_DEPLOY = "pre_deploy";

	/** The fire time the event was last acted on for, in epoch millis. */
	public Long getLastFireTarget() {
		return DBUtil.getValueFromSQL("SELECT last_fire_target FROM listening_events WHERE id = ?", Long.class, id);
	}

	/** When the event was last acted on, in epoch millis. */
	public Long getLastFiredAt() {
		return DBUtil.getValueFromSQL("SELECT last_fired_at FROM listening_events WHERE id = ?", Long.class, id);
	}

	/** One of the {@code RESULT_*} constants, or null if the event never ran. */
	public String getLastFireResult() {
		return DBUtil.getValueFromSQL("SELECT last_fire_result FROM listening_events WHERE id = ?", String.class, id);
	}

	/** When this event last actually posted something, in epoch millis. */
	public Long getLastMessageAt() {
		return DBUtil.getValueFromSQL("SELECT last_message_at FROM listening_events WHERE id = ?", Long.class, id);
	}

	/**
	 * Record that the event was dealt with for a given fire time.
	 *
	 * @param fireTarget the calculated fire time this decision belongs to
	 * @param result     one of the {@code RESULT_*} constants
	 */
	/**
	 * Beansprucht diese Feuerzeit - genau einmal.
	 *
	 * Das bedingte UPDATE traegt dieselbe Bedingung, nach der der Poller
	 * entscheidet, ob ein Event fuer diesen Anlass schon erledigt ist: liegt
	 * {@code last_fire_target} naeher als die Toleranz an der neuen Feuerzeit,
	 * war schon jemand da. Weil Pruefen und Schreiben hier ein einziger Schritt
	 * sind, kann kein zweiter Lauf dazwischenrutschen.
	 *
	 * Vorher war das ein blosses Schreiben, und der Schutz bestand allein darin,
	 * dass es normalerweise nur einen Poller gibt. Am 22.09.2026 gab es durch
	 * verwaiste Scheduler mehrere gleichzeitig.
	 *
	 * @param fireTarget die berechnete Feuerzeit, zu der dieser Lauf gehoert
	 * @param toleranz   Abstand in ms, innerhalb dessen zwei Feuerzeiten
	 *                   denselben Anlass meinen
	 * @return true, wenn dieser Lauf den Anlass bekommen hat
	 */
	public boolean claimFiring(long fireTarget, long toleranz) {
		// DBUtil liefert bei einem SQL-Fehler null. Das ist NICHT „schon beansprucht“:
		// vorher endete ein Event so still (Log „bereits beansprucht“), wenn die
		// Datenbank genau zur Feuerzeit nicht antwortete (Review 09.12.2026).
		for (int versuch = 1;; versuch++) {
			Tuple<Long, Integer> ergebnis = DBUtil.executeUpdate(
					"UPDATE listening_events SET last_fire_target = ?, last_fired_at = ?, last_fire_result = ? "
							+ "WHERE id = ? AND (last_fire_target IS NULL OR abs(last_fire_target - ?) >= ?)",
					fireTarget, System.currentTimeMillis(), RESULT_RUNNING, id, fireTarget, toleranz);
			if (ergebnis != null && ergebnis.getSecond() != null) {
				return ergebnis.getSecond() == 1;
			}
			if (versuch >= ANSPRUCH_VERSUCHE) {
				throw new IllegalStateException("Anspruch für Event " + id + " nicht speicherbar (Datenbankfehler)");
			}
			try {
				Thread.sleep(ANSPRUCH_PAUSE_MS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Anspruch für Event " + id + " unterbrochen", e);
			}
		}
	}

	static int ANSPRUCH_VERSUCHE = 3;
	static long ANSPRUCH_PAUSE_MS = 2000;

	public void markFired(long fireTarget, String result) {
		DBUtil.executeUpdate(
				"UPDATE listening_events SET last_fire_target = ?, last_fired_at = ?, last_fire_result = ? WHERE id = ?",
				fireTarget, System.currentTimeMillis(), result, id);
	}

	/**
	 * Update only the outcome of a run that {@link #markFired} already claimed.
	 * Leaving {@code last_fired_at} at the moment the run started is what lets the
	 * list command tell whether a message that went out belongs to that run.
	 */
	public void markFireResult(String result) {
		DBUtil.executeUpdate("UPDATE listening_events SET last_fire_result = ? WHERE id = ?", result, id);
	}

	/**
	 * Record that something was actually posted to the channel. Called from the send
	 * helpers so every path is covered, including the handlers that decide mid-way
	 * that there is nothing worth reporting and post nothing at all.
	 */
	private void markMessageSent() {
		try {
			DBUtil.executeUpdate("UPDATE listening_events SET last_message_at = ? WHERE id = ?",
					System.currentTimeMillis(), id);
		} catch (final Exception e) {
			// Bookkeeping must never break the delivery it is recording
			System.err.println("Could not record message timestamp for event " + id + ": " + e.getMessage());
		}
	}

	public void fireEvent() {
		System.out.println("Starting fireEvent for event ID " + getId() + ", type: " + getListeningType() + ", clan: "
				+ getClanTag());

		try {
			LISTENINGTYPE type = getListeningType();
			if (type == null) {
				System.err.println("Error: Cannot fire event " + getId() + " with null listeningtype");
				return;
			}

			Clan clan = new Clan(getClanTag());

			// Eigene Nachricht: braucht keine Kriegs-/Spieldaten, nur den passenden Kopf.
			// Raids haben ihren eigenen Zweig (handleRaidEvent), alle anderen Typen
			// hatten bisher keinen und feuerten ohne Post.
			if (getActionType() == ACTIONTYPE.CUSTOMMESSAGE && type != LISTENINGTYPE.RAID) {
				handleCustomMessage(clan, type);
				System.out.println("Completed fireEvent for event ID " + getId());
				return;
			}

			switch (type) {
				case CS -> handleClanGamesEvent(clan);

				case CW -> handleClanWarEvent(clan);

				case CWLDAY -> handleCWLDayEvent(clan);

				case RAID -> handleRaidEvent(clan);

				case SEASONEND -> {
					// The listening type says WHEN, the action type says WHAT is checked
					if (getActionType() == ACTIONTYPE.CWCOUNT
							|| getActionType() == ACTIONTYPE.CWCOUNT_KICKPOINT) {
						handleSeasonCWCountEvent(clan);
					} else {
						handleSeasonWinsEvent(clan);
					}
				}

				case FIXTIMEINTERVAL -> {
                        }

				default -> {
                        }
			}
                    // For custom timed events

			System.out.println("Completed fireEvent for event ID " + getId());
		} catch (Exception e) {
			System.err.println("Error in fireEvent for event ID " + getId() + ": " + e.getMessage());
			throw e; // Re-throw to be caught by retry logic
		}
	}

	/**
	 * The baseline a player's clan games points are measured against: the earliest
	 * "Games Champion" snapshot belonging to a window.
	 */
	private static class ClanGamesBaseline {
		final int points;
		/** True when the snapshot was taken after the window had already started. */
		final boolean late;

		ClanGamesBaseline(int points, boolean late) {
			this.points = points;
			this.late = late;
		}
	}

	/**
	 * Looks up the baseline of a player for the given clan games window.
	 *
	 * The snapshot is matched against the whole window instead of one exact
	 * instant, so a baseline that was taken a bit late (bot restart, member joined
	 * mid-games) is still found. The earliest snapshot wins, because that is the
	 * one closest to the real starting value.
	 *
	 * @return the baseline, or null if the player has no snapshot for this window
	 */
	private static ClanGamesBaseline getClanGamesBaseline(String playerTag, ClanGamesWindow window) {
		String timeSql = "SELECT time FROM achievement_data "
				+ "WHERE player_tag = ? AND type = 'CLANGAMES_POINTS' AND time >= ? AND time < ? "
				+ "ORDER BY time ASC LIMIT 1";
		java.sql.Timestamp takenAt = DBUtil.getValueFromSQL(timeSql, java.sql.Timestamp.class, playerTag,
				window.getBaselineLookupStart(), window.getEndTimestamp());

		if (takenAt == null) {
			return null;
		}

		String pointsSql = "SELECT data::text::integer FROM achievement_data "
				+ "WHERE player_tag = ? AND type = 'CLANGAMES_POINTS' AND time = ? LIMIT 1";
		Integer points = DBUtil.getValueFromSQL(pointsSql, Integer.class, playerTag, takenAt);

		if (points == null) {
			return null;
		}

		return new ClanGamesBaseline(points, takenAt.after(window.getBaselineLateAfter()));
	}

	/**
	 * Current "Games Champion" value of a player, or null if it cannot be read.
	 *
	 * The player's API name is filled in from the same response, because
	 * {@link Player#getNameAPI()} would otherwise trigger a second request for
	 * every single member.
	 */
	private static Integer getCurrentClanGamesPoints(Player player) {
		try {
			String json = player.getJson();
			if (json == null) {
				return null;
			}
			JSONObject playerJson = new JSONObject(json);
			if (playerJson.has("name")) {
				player.setNameAPI(playerJson.getString("name"));
			}

			org.json.JSONArray achievements = playerJson.getJSONArray("achievements");
			for (int i = 0; i < achievements.length(); i++) {
				org.json.JSONObject achievement = achievements.getJSONObject(i);
				if (achievement.getString("name").equals("Games Champion")) {
					return achievement.getInt("value");
				}
			}
		} catch (JSONException e) {
			System.err.println("Error reading clan games points for player " + player.getTag() + ": " + e.getMessage());
		}
		return null;
	}

	/**
	 * Formats a remaining duration in the style the war and raid messages use,
	 * e.g. "**2d** **6h** ". Clan games run for days, so days are included.
	 *
	 * @return the formatted value including a trailing space, ready to be followed
	 *         by "verbleibend"
	 */
	private static String formatRemaining(long millis) {
		int totalMinutes = (int) (millis / 60000);
		int days = totalMinutes / (60 * 24);
		int hours = (totalMinutes / 60) % 24;
		int minutes = totalMinutes % 60;

		StringBuilder sb = new StringBuilder();
		if (days > 0) {
			sb.append("**").append(days).append("d** ");
		}
		if (hours > 0) {
			sb.append("**").append(hours).append("h** ");
		}
		// Minutes only matter when the end is close enough for them to be useful
		if (minutes > 0 && days == 0) {
			sb.append("**").append(minutes).append("m** ");
		}
		if (sb.length() == 0) {
			sb.append("**<1m** ");
		}
		return sb.toString();
	}

	/** Result of one clan games evaluation. */
	private static class ClanGamesResult {
		final String message;
		final boolean hasViolations;
		final ArrayList<Tuple<Player, Integer>> playersToPenalize;
		/** No member could be rated at all - the baseline snapshot is missing. */
		final boolean baselineMissingForEveryone;

		ClanGamesResult(String message, boolean hasViolations, ArrayList<Tuple<Player, Integer>> playersToPenalize,
				boolean baselineMissingForEveryone) {
			this.message = message;
			this.hasViolations = hasViolations;
			this.playersToPenalize = playersToPenalize;
			this.baselineMissingForEveryone = baselineMissingForEveryone;
		}
	}

	/**
	 * Evaluates the clan games for the given window.
	 *
	 * Points earned are the difference between the current "Games Champion" value
	 * and the baseline taken at the start of the window. Members without a usable
	 * baseline are reported separately and never punished - their measured value
	 * would be too low through no fault of their own, either because the bot did
	 * not snapshot in time or because they joined the clan mid-games.
	 */
	private ClanGamesResult buildClanGamesResult(Clan clan, int threshold, ClanGamesWindow window,
			boolean isVerificationPhase) {

		StringBuilder violationLines = new StringBuilder();
		StringBuilder unratedLines = new StringBuilder();
		ArrayList<Tuple<Player, Integer>> playersToPenalize = new ArrayList<>();
		int rated = 0;
		int unrated = 0;

		for (Player p : clan.getPlayersDB()) {
			// Hidden co-leaders do not have to participate in clan games
			if (p.isHiddenColeader()) {
				continue;
			}

			// Skip signed-off members
			// Abmeldung: Stichtag oder Zeitraum, je nach signoff_min_days (AbmeldeRegel)
			if (abmeldungNimmtAus(p.getTag(), window.getStartMillis(), window.getEndMillis())) {
				continue;
			}

			ClanGamesBaseline baseline = getClanGamesBaseline(p.getTag(), window);
			Integer currentPoints = baseline != null ? getCurrentClanGamesPoints(p) : null;

			if (baseline == null || baseline.late || currentPoints == null) {
				unrated++;
				unratedLines.append("- ").append(p.getNameAPI());
				if (baseline == null) {
					unratedLines.append(" (kein Startwert)");
				} else if (baseline.late) {
					unratedLines.append(" (Startwert zu spät erfasst");
					if (currentPoints != null) {
						unratedLines.append(", seitdem ").append(Math.max(currentPoints - baseline.points, 0))
								.append(" Punkte");
					}
					unratedLines.append(")");
				} else {
					unratedLines.append(" (aktuelle Punkte nicht abrufbar)");
				}
				unratedLines.append("\n");
				continue;
			}

			rated++;
			int difference = Math.max(currentPoints - baseline.points, 0);

			if (difference < threshold) {
				violationLines.append("- ").append(p.getNameAPI()).append(": ").append(difference).append("/")
						.append(threshold).append(" Punkte");
				if (p.getUser() != null && !isVerificationPhase) {
					violationLines.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				violationLines.append("\n");
				playersToPenalize.add(new Tuple<>(p, difference));
			}
		}

		// A window where nobody could be rated means the baseline job did not run -
		// punishing the whole clan for that would be wrong, so nothing is handed out
		boolean baselineMissingForEveryone = rated == 0 && unrated > 0;

		// While the games are still running this is a reminder, not a verdict - the
		// wording has to reflect that nobody has failed anything yet
		long remainingMillis = window.getEndMillis() - System.currentTimeMillis();
		boolean isReminder = !isVerificationPhase && remainingMillis > 0;

		StringBuilder message = new StringBuilder();
		message.append("## Clan Games - ").append(clan.getInfoString()).append("\n");
		if (isReminder) {
			message.append(formatRemaining(remainingMillis)).append("verbleibend\n");
		} else {
			message.append("**Clan Games beendet.**\n");
		}
		message.append("**Ziel:** ").append(threshold).append(" Punkte\n\n");

		boolean hasViolations = violationLines.length() > 0 && !baselineMissingForEveryone;

		if (baselineMissingForEveryone) {
			message.append(
					"**Keine Auswertung möglich - für keinen Spieler existiert ein Startwert.**\n")
					.append("Es werden keine Kickpunkte vergeben.\n");
		} else if (hasViolations) {
			message.append(isReminder ? "### Noch offen\n" : "### Ziel nicht erreicht\n").append(violationLines);
		} else {
			message.append(isReminder
					? "Alle gewerteten Mitglieder haben das Ziel bereits erreicht.\n"
					: "Alle gewerteten Mitglieder haben das Ziel erreicht.\n");
		}

		if (unratedLines.length() > 0) {
			message.append("\n### Keine Wertung (kein Startwert / zu spät dazugekommen)\n").append(unratedLines);
		}

		return new ClanGamesResult(message.toString(), hasViolations,
				baselineMissingForEveryone ? new ArrayList<>() : playersToPenalize, baselineMissingForEveryone);
	}

	/**
	 * Das Clanspiel-Fenster, zu dem ein Clanspiel-Event gehört, das jetzt feuert.
	 *
	 * Gemessen wird am Anlass (Feuerzeit + Dauer, also der 28. 13:00), nicht an der
	 * Feuerzeit selbst. Vorher hieß es {@code currentOrPrevious(jetzt)}: eine Erinnerung
	 * mit mehr als gut sechs Tagen Vorlauf feuert vor dem Fensterbeginn (22. 07:00
	 * Berlin), bekam so das Fenster des Vormonats, das schon vorbei ist - und lief als
	 * Endauswertung des Vormonats (Meldung „beendet“, bei Kickpunkt-Events ein zweites
	 * Mal Kickpunkte für denselben Monat).
	 */
	static ClanGamesWindow clanGamesFenster(long jetzt, long dauer) {
		return ClanGamesWindow.currentOrPrevious(jetzt + Math.max(0L, dauer));
	}

	private void handleClanGamesEvent(Clan clan) {
		// Get threshold from action values (default 4000)
		int threshold = 4000;
		for (ActionValue av : getActionValues()) {
			if (av.getSaved() == ActionValue.kind.value && av.getValue() != null) {
				threshold = av.getValue().intValue();
				break;
			}
		}

		ClanGamesWindow window = clanGamesFenster(System.currentTimeMillis(), getDurationUntilEnd());
		ClanGamesResult result = buildClanGamesResult(clan, threshold, window, false);

		// A missing baseline is always worth reporting - otherwise a kickpoint event
		// would silently do nothing and nobody would notice the data gap
		if (!result.hasViolations && !result.baselineMissingForEveryone
				&& getActionType() != ACTIONTYPE.INFOMESSAGE) {
			return;
		}

		// Reminders during the games are posted as-is; only the final evaluation gets
		// a verification pass before kickpoints are handed out
		boolean isEndOfGamesEvent = System.currentTimeMillis() >= window.getEndMillis();
		if (!isEndOfGamesEvent) {
			sendMessageInChunks(result.message);
			return;
		}

		Message sentMessage = sendMessageToChannelAndReturn(truncateForDiscord(result.message));
		// Auch ohne gesendete Meldung prüfen und Kickpunkte vergeben; die Prüfung postet
		// dann neu statt zu bearbeiten (Review 09.12.2026, siehe nachpruefNachrichtId).
		final Long messageId = nachpruefNachrichtId(sentMessage);
		final String channelId = getChannelID();
		final String clanTag = clan.getTag();
		final String originalMessage = result.message;
		final ListeningEvent thisEvent = this;
		final int finalThreshold = threshold;
		final ClanGamesWindow finalWindow = window;

		// Verify after 5 minutes before handing out kickpoints, so a hiccup of the
		// CoC API at fire time cannot produce wrong kickpoints
		lostmanager.Bot.activeVerificationTasks.incrementAndGet();
		ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
		scheduler.schedule(() -> {
			try {
				handleClanGamesDelayedVerification(clanTag, messageId, channelId, thisEvent, originalMessage,
						finalThreshold, finalWindow);
			} catch (Exception e) {
				System.err.println("Error in delayed clan games verification: " + e.getMessage());
			} finally {
				lostmanager.Bot.activeVerificationTasks.decrementAndGet();
				scheduler.shutdown();
			}
		}, 5, TimeUnit.MINUTES);

		System.out.println("Scheduled 5-minute clan games verification for clan " + clanTag + " (window "
				+ window.getKey() + ")");
	}

	/**
	 * Re-evaluates the clan games with fresh data and hands out the kickpoints.
	 */
	private void handleClanGamesDelayedVerification(String clanTag, Long messageId, String channelId,
			ListeningEvent event, String originalMessage, int threshold, ClanGamesWindow window) {

		System.out.println("Starting 5-minute clan games verification for clan " + clanTag);

		try {
			Clan clan = new Clan(clanTag);
			ClanGamesResult result = buildClanGamesResult(clan, threshold, window, true);

			editMessageInChannel(channelId, messageId,
					truncateForDiscord(result.message, "\n*Daten nach 5min überprüft*"));

			boolean shouldProcessKickpoints = result.hasViolations && event.getActionType() == ACTIONTYPE.KICKPOINT;
			if (shouldProcessKickpoints) {
				for (Tuple<Player, Integer> entry : result.playersToPenalize) {
					addKickpointForPlayer(entry.getFirst(),
							"Clan Games nicht erreicht (" + entry.getSecond() + "/" + threshold + ")");
				}
			}

			System.out.println("Completed 5-minute clan games verification for clan " + clanTag + " (kickpoints="
					+ shouldProcessKickpoints + ")");

		} catch (Exception e) {
			System.err.println("Error in clan games delayed verification for clan " + clanTag + ": " + e.getMessage());
			try {
				editMessageInChannel(channelId, messageId, truncateForDiscord(originalMessage,
						"\n*Fehler bei der 5-Minuten-Überprüfung. Keine Kickpunkte vergeben.*"));
			} catch (Exception e2) {
				System.err.println("Failed to update message with error: " + e2.getMessage());
			}
		}
	}

	/**
	 * Die Saison, zu der ein Saisonende-Event gehört, das jetzt feuert: gemessen am
	 * Anlass (Feuerzeit + Dauer = Monatsanfang UTC), nicht an der Feuerzeit. Vorher
	 * {@code evaluatedSeason(jetzt)}: eine Erinnerung, die in den ersten zwölf Stunden
	 * eines Monats feuert (Vorlauf ≈ Monatslänge, z. B. 30d im 30-Tage-Monat), fiel in
	 * die Nachfrist des Saisonwechsels, bekam die schon beendete Vormonatssaison und lief
	 * als deren Endauswertung - bei Kickpunkt-Events ein zweites Mal Kickpunkte.
	 */
	static java.time.YearMonth saisonFuer(long jetzt, long dauer) {
		return lostmanager.util.SeasonUtil.evaluatedSeason(jetzt + Math.max(0L, dauer));
	}

	/**
	 * Reports every member below the required amount of season wins and - for
	 * kickpoint events - hands out kickpoints for it.
	 *
	 * The wins of a season are the difference of the "Conqueror" achievement
	 * between the start of the month and now, exactly like the /wins command
	 * computes it. Members without a usable baseline (no data, or linked after the
	 * season had already started) are listed separately and never punished, because
	 * their number would be too low through no fault of their own.
	 */
	private void handleSeasonWinsEvent(Clan clan) {
		// Threshold from the event itself, otherwise the clan-wide setting
		Long threshold = getSetting(SETTING_WINS_THRESHOLD, null);
		if (threshold == null) {
			threshold = clan.getMinSeasonWins();
		}
		if (threshold == null || threshold <= 0) {
			System.out.println("Skipping season wins event " + getId() + " for clan " + clan.getTag()
					+ " - no threshold configured (neither on the event nor as min_season_wins)");
			return;
		}

		// The season being judged - at the boundary the calendar month has already
		// rolled over, so "current month" would be the new, still empty season
		java.time.YearMonth season = saisonFuer(System.currentTimeMillis(), getDurationUntilEnd());
		long seasonEndMillis = lostmanager.util.SeasonUtil.seasonEnd(season).getTime();
		boolean seasonOver = System.currentTimeMillis() >= seasonEndMillis;

		java.time.ZoneId zone = java.time.ZoneId.systemDefault();
		java.time.ZonedDateTime startOfSeason = season.atDay(1).atStartOfDay(zone);
		java.time.ZonedDateTime startOfNextSeason = startOfSeason.plusMonths(1);

		StringBuilder violationLines = new StringBuilder();
		StringBuilder unratedLines = new StringBuilder();
		ArrayList<Player> playersToPenalize = new ArrayList<>();

		for (Player p : clan.getPlayersDB()) {
			// Hidden co-leaders are exempt from all requirements
			if (p.isHiddenColeader()) {
				continue;
			}

			// Skip signed-off members
			// Abmeldung: Stichtag oder Zeitraum, je nach signoff_min_days (AbmeldeRegel)
			if (abmeldungNimmtAus(p.getTag(), lostmanager.util.SeasonUtil.seasonStart(season).getTime(), seasonEndMillis)) {
				continue;
			}

			Player.WinsData winsData;
			try {
				// Measured against the baseline of the judged season, not of whatever
				// month the clock happens to be in
				winsData = p.getMonthlyWins(season.getYear(), season.getMonthValue(), true, startOfSeason,
						startOfNextSeason, zone);
			} catch (Exception e) {
				System.err.println("Error reading season wins for player " + p.getTag() + ": " + e.getMessage());
				winsData = null;
			}

			// No baseline or linked mid-season - report only, never punish
			if (winsData == null || winsData.wins == null || winsData.hasWarning) {
				unratedLines.append("- ").append(p.getNameAPI());
				if (winsData != null && winsData.wins != null) {
					unratedLines.append(" (").append(winsData.wins).append(" seit Verlinkung)");
				}
				unratedLines.append("\n");
				continue;
			}

			if (winsData.wins < threshold) {
				violationLines.append("- ").append(p.getNameAPI()).append(": ").append(winsData.wins).append("/")
						.append(threshold);
				if (p.getUser() != null) {
					violationLines.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				violationLines.append("\n");
				playersToPenalize.add(p);
			}
		}

		boolean hasViolations = violationLines.length() > 0;
		if (!hasViolations && getActionType() != ACTIONTYPE.INFOMESSAGE) {
			return;
		}

		StringBuilder message = new StringBuilder();
		message.append("## Season Wins - ").append(clan.getInfoString()).append("\n");
		if (seasonOver) {
			message.append("**Season beendet.**\n");
		} else {
			message.append(formatRemaining(seasonEndMillis - System.currentTimeMillis()))
					.append("verbleibend\n");
		}
		message.append("**Minimum:** ").append(threshold).append(" Wins\n\n");

		if (hasViolations) {
			message.append(seasonOver ? "### Nicht erreicht\n" : "### Noch offen\n")
					.append(violationLines);
		} else {
			message.append("Alle Mitglieder haben das Minimum erreicht.\n");
		}

		if (unratedLines.length() > 0) {
			message.append("\n### Keine Wertung (zu spät verlinkt / keine Daten)\n").append(unratedLines);
		}

		sendMessageInChunks(message.toString());

		// Reminders during the season must never punish - the season is not over yet
		if (seasonOver && getActionType() == ACTIONTYPE.KICKPOINT) {
			for (Player p : playersToPenalize) {
				addKickpointForPlayer(p, "Season Wins nicht erreicht");
			}
		}
	}

	/**
	 * Zählt die Clankriege eines Spielers in einer Season. Verschiebt Supercell die Endzeit eines
	 * laufenden Kriegs (Wartungspause), stand derselbe Krieg früher unter zwei Endzeiten in
	 * cw_participation (35 Paare bis 16.11.2026, Verschiebung höchstens 2 h; echte Kriege desselben
	 * Clans liegen mindestens ~46 h auseinander). Endzeiten desselben Clans, die weniger als
	 * {@link #CW_GLEICHER_KRIEG} hinter der vorigen liegen, zählen deshalb als ein Krieg.
	 * Parameter: player_tag, die Clan-Tags, Season-Beginn, Season-Ende.
	 */
	static String cwAnzahlSql(String placeholders) {
		return "SELECT COUNT(*) AS war_count FROM ("
				+ "SELECT war_end_time, LAG(war_end_time) OVER (PARTITION BY clan_tag ORDER BY war_end_time) AS vorige "
				+ "FROM (SELECT DISTINCT clan_tag, war_end_time FROM cw_participation "
				+ "WHERE player_tag = ? AND war_type = 'cw' AND clan_tag IN (" + placeholders + ") "
				+ "AND war_end_time >= ? AND war_end_time < ?) kriege) mit_vorigem "
				+ "WHERE vorige IS NULL OR war_end_time - vorige >= INTERVAL '" + CW_GLEICHER_KRIEG + "'";
	}

	/** Endzeiten desselben Clans, die näher beieinander liegen, gehören zu einem Krieg. */
	public static final String CW_GLEICHER_KRIEG = "12 hours";

	/**
	 * Reports every member who was in the lineup of fewer clan wars this season
	 * than required and - for kickpoint events - hands out kickpoints for it.
	 *
	 * Participation comes from cw_participation, which the background task fills
	 * while wars are running; the CoC API cannot be asked after the fact. Only
	 * regular clan wars count, CWL rounds are not recorded for this on purpose.
	 *
	 * Being in the lineup is what counts, not whether the attacks were used -
	 * missed attacks are already punished by the clan war events, and a member
	 * should not be hit twice for the same war.
	 */
	private void handleSeasonCWCountEvent(Clan clan) {
		Long required = getSetting(SETTING_CW_MIN_COUNT, null);
		if (required == null || required <= 0) {
			System.out.println("Skipping season CW count event " + getId() + " for clan " + clan.getTag()
					+ " - no minimum configured");
			return;
		}

		// The season being judged - see handleSeasonWinsEvent for why this is not
		// simply the current calendar month
		java.time.YearMonth season = saisonFuer(System.currentTimeMillis(), getDurationUntilEnd());
		java.sql.Timestamp seasonStart = lostmanager.util.SeasonUtil.seasonStart(season);
		java.sql.Timestamp seasonEnd = lostmanager.util.SeasonUtil.seasonEnd(season);
		boolean seasonOver = System.currentTimeMillis() >= seasonEnd.getTime();

		// Clans the player may have warred in - the event clan plus the clans it
		// belongs to, mirroring how kickpoints resolve sideclans
		ArrayList<String> clanTags = new ArrayList<>();
		clanTags.add(clan.getTag());
		for (String column : new String[] { "belongs_to", "belongs_to_2" }) {
			String parent = DBUtil.getValueFromSQL("SELECT " + column + " FROM sideclans WHERE clan_tag = ?",
					String.class, clan.getTag());
			if (parent != null && !parent.isEmpty() && !clanTags.contains(parent)) {
				clanTags.add(parent);
			}
		}
		String placeholders = String.join(",", java.util.Collections.nCopies(clanTags.size(), "?"));

		// If recording only started during the season, the counts are incomplete
		// through no fault of the members - report, but never punish
		java.sql.Timestamp firstRecorded = DBUtil.getValueFromSQL(
				"SELECT MIN(war_end_time) AS first_recorded FROM cw_participation WHERE clan_tag IN (" + placeholders + ")",
				java.sql.Timestamp.class, clanTags.toArray());
		boolean historyIncomplete = firstRecorded == null || firstRecorded.after(seasonStart);

		StringBuilder violationLines = new StringBuilder();
		StringBuilder unratedLines = new StringBuilder();
		ArrayList<Tuple<Player, Integer>> playersToPenalize = new ArrayList<>();

		for (Player p : clan.getPlayersDB()) {
			if (p.isHiddenColeader()) {
				continue;
			}

			// Abmeldung: Stichtag oder Zeitraum, je nach signoff_min_days (AbmeldeRegel)
			if (abmeldungNimmtAus(p.getTag(), seasonStart.getTime(), seasonEnd.getTime())) {
				continue;
			}

			Object[] params = new Object[clanTags.size() + 3];
			params[0] = p.getTag();
			for (int i = 0; i < clanTags.size(); i++) {
				params[i + 1] = clanTags.get(i);
			}
			params[clanTags.size() + 1] = seasonStart;
			params[clanTags.size() + 2] = seasonEnd;

			Long count = DBUtil.getValueFromSQL(cwAnzahlSql(placeholders), Long.class, params);
			int wars = count != null ? count.intValue() : 0;

			// Someone who joined after the season began could not have played them all
			java.sql.Timestamp joinedAt = DBUtil.getValueFromSQL(
					"SELECT joined_at FROM clan_members WHERE player_tag = ?", java.sql.Timestamp.class, p.getTag());
			boolean joinedMidSeason = joinedAt != null && joinedAt.after(seasonStart);

			if (joinedMidSeason) {
				unratedLines.append("- ").append(p.getNameAPI()).append(": ").append(wars).append(" CWs")
						.append(" (erst seit dem ")
						.append(new java.text.SimpleDateFormat("dd.MM.").format(joinedAt))
						.append(" im Clan)\n");
				continue;
			}

			if (wars < required) {
				violationLines.append("- ").append(p.getNameAPI()).append(": ").append(wars).append("/")
						.append(required).append(" CWs");
				if (p.getUser() != null) {
					violationLines.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				violationLines.append("\n");
				playersToPenalize.add(new Tuple<>(p, wars));
			}
		}

		boolean hasViolations = violationLines.length() > 0 && !historyIncomplete;

		if (!hasViolations && !historyIncomplete && getActionType() != ACTIONTYPE.CWCOUNT) {
			return;
		}

		StringBuilder message = new StringBuilder();
		message.append("## CW-Teilnahme - ").append(clan.getInfoString()).append("\n");
		if (seasonOver) {
			message.append("**Season beendet.**\n");
		} else {
			message.append(formatRemaining(seasonEnd.getTime() - System.currentTimeMillis()))
					.append("verbleibend\n");
		}
		message.append("**Minimum:** ").append(required).append(" CWs in dieser Season\n\n");

		if (historyIncomplete) {
			message.append("**Keine Auswertung möglich - die Aufzeichnung der CW-Teilnahme läuft erst seit ")
					.append(firstRecorded == null ? "kurzem"
							: new java.text.SimpleDateFormat("dd.MM.yyyy").format(firstRecorded))
					.append(".**\nDiese Season wird noch nicht gewertet, es werden keine Kickpunkte vergeben.\n");
			if (violationLines.length() > 0) {
				message.append("\n### Unter dem Minimum (nur zur Info)\n").append(violationLines);
			}
		} else if (hasViolations) {
			message.append(seasonOver ? "### Minimum nicht erreicht\n" : "### Noch offen\n")
					.append(violationLines);
		} else {
			message.append("Alle gewerteten Mitglieder haben das Minimum erreicht.\n");
		}

		if (unratedLines.length() > 0) {
			message.append("\n### Keine Wertung (mitten in der Season dazugekommen)\n").append(unratedLines);
		}

		sendMessageInChunks(message.toString());

		// Reminders during the season must never punish
		if (seasonOver && hasViolations && getActionType() == ACTIONTYPE.CWCOUNT_KICKPOINT) {
			for (Tuple<Player, Integer> entry : playersToPenalize) {
				addKickpointForPlayer(entry.getFirst(),
						"Zu wenige CWs (" + entry.getSecond() + "/" + required + ")");
			}
		}
	}

	private void handleClanWarEvent(Clan clan) {
		if (!clan.isCWActive()) {
			// Antwortet die API nicht, ist das kein „kein Krieg“: werfen, damit die
			// Wiederholung greift und das Event sonst als Fehler statt als „fired“ endet.
			if (clan.didApiRequestFail()) {
				throw new IllegalStateException("CW-Status für " + clan.getTag() + " nicht abrufbar (API-Ausfall)");
			}
			return;
		}

		org.json.JSONObject cwJson = clan.getCWJson();
		if (cwJson == null) {
			// isCWActive() already said there is a war, so a null here is the API
			// failing, not the absence of a war. Throwing puts it back into the retry
			// loop instead of quietly returning as if the event had been handled.
			throw new IllegalStateException(
					"No clan war data for " + clan.getTag() + " while firing event " + getId());
		}
		String state = cwJson.getString("state");

		if (getActionType() == ACTIONTYPE.STARFAILS || getActionType() == ACTIONTYPE.STARFAILS_KICKPOINT) {
			if (state.equals("inWar") || state.equals("warEnded")) {
				handleCWBadAttacks(clan, cwJson);
			}
			return;
		}

		// Check if it's a "filler" or "cwdonator" action at start
		boolean isFillerAction = getActionType() == ACTIONTYPE.FILLER;
		boolean isCWDonatorAction = getActionType() == ACTIONTYPE.CWDONATOR;

		if (!isFillerAction && !isCWDonatorAction) {
			// Also check action values for backward compatibility
			for (ActionValue av : getActionValues()) {
				if (av.getSaved() == ActionValue.kind.type && av.getType() == ActionValue.ACTIONVALUETYPE.FILLER) {
					isFillerAction = true;
					break;
				}
			}
		}

		if ((isFillerAction || isCWDonatorAction)) {
			if (isCWDonatorAction) {
				handleCWDonator(clan);
			} else {
				handleCWFiller(clan, cwJson);
			}
		} else if (state.equals("inWar") || state.equals("warEnded")) {
			handleCWMissedAttacks(clan, cwJson);
		}
	}

	/**
	 * Ein CWL-Spender-Event, das näher als das am Tagesende feuert, wartet aufs
	 * Umschalten der API (siehe {@link #handleCWDonator}).
	 */
	static final long CWL_SPENDER_NAH_AM_ENDE_MS = TimeUnit.MINUTES.toMillis(15);
	/** Ein Vorbereitungskrieg, der früher als das beginnt, ist zum Spenden zu spät. */
	static final long CWL_SPENDER_MIN_VORLAUF_MS = TimeUnit.MINUTES.toMillis(5);

	private void handleCWDonator(Clan clan) {
		// Execute cwdonator command logic automatically
		boolean cwl = getListeningType() == LISTENINGTYPE.CWLDAY;
		if (!cwl) {
			cwDonatorAuslosen(clan, clan.getWarMemberList(), false);
			return;
		}
		// In der CWL meldet /currentwar "notInWar"; gespendet wird für den Krieg in
		// Vorbereitung (Wunsch Erik, LOST 8, 06.12.2026).
		if (getDurationUntilEnd() >= CWL_SPENDER_NAH_AM_ENDE_MS) {
			ArrayList<Player> liste = cwlSpenderAufstellung(clan);
			if (liste != null) {
				cwDonatorAuslosen(clan, liste, true);
				return;
			}
			// Kein passender Vorbereitungskrieg. Häufigster Fall: Vorlauf 1d feuert genau
			// zum Beginn des Kampftags (Tagesende - 24 h), und der Vorbereitungskrieg des
			// nächsten Tages legt die API erst Sekunden bis Minuten danach an (08.12.2026,
			// Event 341: gefeuert 08:33:20, Krieg angelegt 08:33:26). Also nachfragen.
		}
		// Genau zum Tagesende (Dauer 0) zeigt die API meist noch den alten Stand: Der
		// Krieg, der jetzt beginnt, steht noch als "preparation" da, der neue
		// Vorbereitungstag fehlt. Auch dann nachfragen, bis er da ist.
		cwlSpenderNachfragen();
	}

	/**
	 * Steht im Journal, wenn nach der Nachfrist kein Vorbereitungskrieg da ist. Bewusst
	 * nicht im Kanal: Am letzten CWL-Tag ist das der Normalfall, und eine Meldung
	 * „nichts ausgelost“ war den Anführern nur Lärm (Jonas, 09.12.2026: „ziemlich
	 * unnötig“). In den Kanal schreibt der Spender nur, wenn er wirklich auslost –
	 * oder wenn das Auslosen selbst scheitert ({@link #cwDonatorAuslosen}).
	 */
	static final String CWL_SPENDER_KEIN_KRIEG = "kein Krieg in Vorbereitung, nichts auszulosen (am letzten CWL-Tag normal)";

	/**
	 * Fragt alle {@link #CWL_PRUEF_ABSTAND_S} s nach, bis ein Vorbereitungskrieg da ist
	 * (höchstens {@link #CWL_PRUEFFRIST_MS}); findet sich keiner – etwa am letzten Tag –,
	 * steht das nur im Journal.
	 */
	private void cwlSpenderNachfragen() {
		final long frist = System.currentTimeMillis() + CWL_PRUEFFRIST_MS;
		final String clanTag = getClanTag();
		lostmanager.Bot.activeVerificationTasks.incrementAndGet();
		cwlNachpruefen(Executors.newSingleThreadScheduledExecutor(), CWL_PRUEF_ABSTAND_S, () -> {
			Clan frisch = new Clan(clanTag);
			return cwlSpenderPruefschritt(clanTag, () -> cwlSpenderAufstellung(frisch),
					liste -> cwDonatorAuslosen(frisch, liste, true), System.currentTimeMillis(), frist,
					System.out::println);
		});
		System.out.println("CWL-Spender " + clanTag + ": noch kein Krieg in Vorbereitung, frage bis zu "
				+ TimeUnit.MILLISECONDS.toMinutes(CWL_PRUEFFRIST_MS) + " min nach");
	}

	/**
	 * Ein Nachfrage-Schritt des CWL-Spenders. Liefert {@code true}, wenn fertig
	 * (ausgelost oder Frist um), sonst {@code false} (weiter nachfragen). Ohne
	 * Vorbereitungskrieg geht nach der Frist nur eine Zeile ins Journal, nichts in
	 * den Kanal.
	 */
	static boolean cwlSpenderPruefschritt(String clanTag, java.util.function.Supplier<ArrayList<Player>> aufstellung,
			java.util.function.Consumer<ArrayList<Player>> auslosen, long jetzt, long frist,
			java.util.function.Consumer<String> journal) {
		ArrayList<Player> liste = aufstellung.get();
		if (liste != null) {
			auslosen.accept(liste);
			return true;
		}
		if (jetzt >= frist) {
			journal.accept("CWL-Spender " + clanTag + ": " + CWL_SPENDER_KEIN_KRIEG);
			return true;
		}
		return false;
	}

	private static ArrayList<Player> cwlSpenderAufstellung(Clan clan) {
		return lostmanager.commands.coc.util.clanutils.cwdonator.cwlTagesaufstellung(clan.getTag(),
				clan.getCWLJson(), Clan::getCWLDayJson, true,
				System.currentTimeMillis() + CWL_SPENDER_MIN_VORLAUF_MS);
	}

	private void cwDonatorAuslosen(Clan clan, ArrayList<Player> originalList, boolean cwl) {
		String art = cwl ? "CWL" : "CW";
		if (originalList == null) {
			return; // Can't execute if no war members
		}

		int cwsize = originalList.size();
		ArrayList<Player> warMemberList = new ArrayList<>(originalList);

		// Filter hidden co-leaders
		warMemberList.removeIf(p -> p.isHiddenColeader());

		// Filter signed-off members
		warMemberList.removeIf(p -> {
			MemberSignoff signoff = new MemberSignoff(p.getTag());
			return signoff.isActive();
		});

		if (warMemberList.isEmpty()) {
			sendMessageToChannel(
					art + "-Spender konnte nicht ausgelost werden: Es sind keine geeigneten Mitglieder verfügbar.");
			return;
		}

		// Check action values for parameters (backwards compatible)
		boolean useLists = false;
		boolean excludeLeaders = false;

		for (ActionValue av : getActionValues()) {
			if (av.getSaved() == ActionValue.kind.value && av.getValue() != null) {
				if (av.getValue() == 1L) {
					useLists = true;
				}
				if (av.getValue() == 2L) {
					excludeLeaders = true;
				}
			}
		}

		Long minThWert = getSetting(SETTING_CWDONATOR_MIN_TH, null);
		Integer minTh = minThWert != null ? minThWert.intValue() : null;

		// Use the same mapping logic as cwdonator command
		HashMap<Integer, ArrayList<lostmanager.util.Tuple<Integer, Integer>>> mappings = getCWDonatorMappings();
		ArrayList<lostmanager.util.Tuple<Integer, Integer>> currentmap = mappings.get(cwsize);

		if (currentmap == null) {
			sendMessageToChannel(art + "-Donator kann nicht ausgeführt werden: Keine Zuordnung für Kriegsgröße " + cwsize);
			return;
		}

		StringBuilder message = new StringBuilder();
		message.append("## ").append(cwl ? "CWL-Spender für den nächsten Kriegstag" : "CW-Spender")
				.append(" (automatisch)\n\n");
		message.append("Folgende Mitglieder wurden zufällig als Spender ausgewählt:\n");
		if (minTh != null) {
			message.append("Mindest-Rathaus: ").append(minTh).append("\n");
		}
		message.append("\n");
		int aufgefuellt = 0;

		// If using lists, initialize/sync them
		if (useLists) {
			initializeAndSyncListsForEvent(getClanTag(), clan);
		}

		for (lostmanager.util.Tuple<Integer, Integer> map : currentmap) {
			// Erst nur Spieler ab der Mindest-RH; gibt es für diesen Bereich keinen,
			// wird wie bisher aus allen aufgefüllt (lieber vollständig als Lücken).
			Player chosen = pickDonatorForEvent(warMemberList, map, excludeLeaders, useLists, minTh);
			boolean unterMinTh = false;
			if (chosen == null && minTh != null) {
				chosen = pickDonatorForEvent(warMemberList, map, excludeLeaders, useLists, null);
				unterMinTh = chosen != null;
			}

			if (chosen == null) {
				message.append(map.getFirst()).append("-").append(map.getSecond())
						.append(": kein geeigneter Spender verfügbar\n");
				continue;
			}

			int mapposition = chosen.getWarMapPosition();
			warMemberList.remove(chosen);
			message.append(map.getFirst()).append("-").append(map.getSecond()).append(": ").append(chosen.getNameAPI());
			if (chosen.getUser() != null) {
				message.append(" (<@").append(chosen.getUser().getUserID()).append(">)");
			} else {
				message.append(" (nicht verlinkt)");
			}
			message.append(" (Nr. ").append(mapposition).append(")");
			if (unterMinTh) {
				aufgefuellt++;
				message.append(" – RH ").append(lostmanager.commands.coc.util.clanutils.cwdonator.rhText(chosen.getWarThLevel())).append(", aufgefüllt");
			}
			message.append("\n");
		}
		if (aufgefuellt > 0) {
			message.append("\n-# Nicht genug Spieler ab RH ").append(minTh).append(": ").append(aufgefuellt)
					.append(aufgefuellt == 1 ? " Bereich wurde" : " Bereiche wurden")
					.append(" mit niedrigerem RH aufgefüllt.\n");
		}

		sendMessageToChannel(message.toString());
	}

	/** Ein Spender für den Bereich, mit oder ohne A/B-Listen; minTh null = ohne Mindest-RH. */
	private Player pickDonatorForEvent(ArrayList<Player> warMemberList, lostmanager.util.Tuple<Integer, Integer> map,
			boolean excludeLeaders, boolean useLists, Integer minTh) {
		if (useLists) {
			return pickPlayerFromListAForEvent(getClanTag(), warMemberList, map, excludeLeaders, minTh);
		}
		return pickRandomEligibleForEvent(warMemberList, map, excludeLeaders, minTh);
	}

	private HashMap<Integer, ArrayList<lostmanager.util.Tuple<Integer, Integer>>> getCWDonatorMappings() {
		// Same mapping logic as cwdonator command

		HashMap<Integer, ArrayList<Tuple<Integer, Integer>>> mappings = new HashMap<>();
		ArrayList<Tuple<Integer, Integer>> size5 = new ArrayList<>();
		size5.add(new Tuple<>(1, 3));
		size5.add(new Tuple<>(4, 5));
		ArrayList<Tuple<Integer, Integer>> size10 = new ArrayList<>();
		size10.add(new Tuple<>(1, 5));
		size10.add(new Tuple<>(6, 10));
		ArrayList<Tuple<Integer, Integer>> size15 = new ArrayList<>();
		size15.add(new Tuple<>(1, 7));
		size15.add(new Tuple<>(8, 15));
		ArrayList<Tuple<Integer, Integer>> size20 = new ArrayList<>();
		size20.add(new Tuple<>(1, 10));
		size20.add(new Tuple<>(11, 20));
		ArrayList<Tuple<Integer, Integer>> size25 = new ArrayList<>();
		size25.add(new Tuple<>(1, 9));
		size25.add(new Tuple<>(10, 17));
		size25.add(new Tuple<>(18, 25));
		ArrayList<Tuple<Integer, Integer>> size30 = new ArrayList<>();
		size30.add(new Tuple<>(1, 10));
		size30.add(new Tuple<>(11, 20));
		size30.add(new Tuple<>(21, 30));
		ArrayList<Tuple<Integer, Integer>> size35 = new ArrayList<>();
		size35.add(new Tuple<>(1, 9));
		size35.add(new Tuple<>(10, 18));
		size35.add(new Tuple<>(19, 27));
		size35.add(new Tuple<>(28, 35));
		ArrayList<Tuple<Integer, Integer>> size40 = new ArrayList<>();
		size40.add(new Tuple<>(1, 10));
		size40.add(new Tuple<>(11, 20));
		size40.add(new Tuple<>(21, 30));
		size40.add(new Tuple<>(31, 40));
		ArrayList<Tuple<Integer, Integer>> size45 = new ArrayList<>();
		size45.add(new Tuple<>(1, 9));
		size45.add(new Tuple<>(10, 18));
		size45.add(new Tuple<>(19, 27));
		size45.add(new Tuple<>(28, 36));
		size45.add(new Tuple<>(37, 45));
		ArrayList<Tuple<Integer, Integer>> size50 = new ArrayList<>();
		size50.add(new Tuple<>(1, 10));
		size50.add(new Tuple<>(11, 20));
		size50.add(new Tuple<>(21, 30));
		size50.add(new Tuple<>(31, 40));
		size50.add(new Tuple<>(41, 50));
		mappings.put(5, size5);
		mappings.put(10, size10);
		mappings.put(15, size15);
		mappings.put(20, size20);
		mappings.put(25, size25);
		mappings.put(30, size30);
		mappings.put(35, size35);
		mappings.put(40, size40);
		mappings.put(45, size45);
		mappings.put(50, size50);

		return mappings;
	}

	private void handleCWFiller(Clan clan, org.json.JSONObject cwJson) {
		// Get war members and check preferences
		org.json.JSONObject clanData = cwJson.getJSONObject("clan");
		org.json.JSONArray members = clanData.getJSONArray("members");

		// Calculate war end time to associate fillers with this specific war
		String endTimeStr = cwJson.getString("endTime");
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
		Instant instant = Instant.from(formatter.parse(endTimeStr));
		java.time.OffsetDateTime endTime = java.time.OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);

		java.util.LinkedHashMap<String, String> namen = new java.util.LinkedHashMap<>();
		for (int i = 0; i < members.length(); i++) {
			org.json.JSONObject member = members.getJSONObject(i);
			namen.put(member.getString("tag"), member.optString("name", null));
		}

		FillerPruefung pruefung = fillerPruefen(new ArrayList<>(namen.keySet()), tag -> {
			Player player = new Player(tag);
			// Hidden co-leaders are skipped
			if (player.isHiddenColeader()) {
				return null;
			}
			// Opted out (warPreference = "out") = filler
			return !player.getWarPreference();
		}, FILLER_PAUSEN_MS, Thread::sleep);

		// Save fillers to database for this war. Wer nicht prüfbar war, kommt mit hinein:
		// ohne cw_fillers-Eintrag bekäme er am Kriegsende für fehlende Angriffe den
		// Kickpunkt, obwohl niemand weiß, ob er Filler war (Backlog 16.11.2026, Frage 3).
		java.sql.Timestamp endTimeTs = java.sql.Timestamp.from(endTime.toInstant());
		ArrayList<String> zuSpeichern = new ArrayList<>(pruefung.filler);
		zuSpeichern.addAll(pruefung.unpruefbar);
		for (String tag : zuSpeichern) {
			// Store with war end time as identifier
			DBUtil.executeUpdate(
					"INSERT INTO cw_fillers (clan_tag, player_tag, war_end_time) VALUES (?, ?, ?) ON CONFLICT (clan_tag, player_tag, war_end_time) DO NOTHING",
					clan.getTag(), tag, endTimeTs);
		}

		sendMessageToChannel(fillerMeldung(clan.getInfoString(), pruefung, namen));
	}

	/** Pausen vor dem 2. und 3. Durchgang über die Spieler, deren Profil nicht kam. */
	static long[] FILLER_PAUSEN_MS = { 20_000L, 60_000L };

	/** Ergebnis der Filler-Prüfung, Reihenfolge wie in der Kriegsaufstellung. */
	static final class FillerPruefung {
		final ArrayList<String> filler = new ArrayList<>();
		/** Profil auch nach allen Durchgängen nicht lesbar (API-Ausfall, Feld fehlt). */
		final ArrayList<String> unpruefbar = new ArrayList<>();
	}

	@FunctionalInterface
	interface KriegsVorliebe {
		/** true = Filler (ausgetragen), false = nicht, null = übergehen. Wirft, wenn nicht lesbar. */
		Boolean istFiller(String tag) throws Exception;
	}

	/**
	 * Prüft jeden Spieler; wessen Profil nicht kam, wird nach einer Pause erneut
	 * gefragt. Vorher fiel ein Spieler bei der ersten gescheiterten Abfrage still
	 * heraus und stand nicht in cw_fillers (18.11.2026: zwölf Spieler nach einer
	 * API-Wartung, „Error checking war preference … null“).
	 */
	static FillerPruefung fillerPruefen(java.util.List<String> tags, KriegsVorliebe vorliebe, long[] pausen,
			lostmanager.util.StartAusloeser.Warten warten) {
		java.util.Map<String, Boolean> ergebnis = new java.util.HashMap<>();
		java.util.Set<String> uebergehen = new java.util.HashSet<>();
		ArrayList<String> offen = new ArrayList<>(tags);
		for (int durchgang = 0; !offen.isEmpty(); durchgang++) {
			if (durchgang > 0) {
				if (durchgang > pausen.length) {
					break;
				}
				System.out.println("Filler: " + offen.size() + " Profil(e) nicht lesbar, neuer Versuch in "
						+ pausen[durchgang - 1] / 1000 + " s");
				try {
					warten.warten(pausen[durchgang - 1]);
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			ArrayList<String> nochOffen = new ArrayList<>();
			for (String tag : offen) {
				try {
					Boolean filler = vorliebe.istFiller(tag);
					if (filler == null) {
						uebergehen.add(tag);
					} else {
						ergebnis.put(tag, filler);
					}
				} catch (final Exception e) {
					System.err.println("Error checking war preference for player " + tag + " (Durchgang "
							+ (durchgang + 1) + "): " + e);
					nochOffen.add(tag);
				}
			}
			offen = nochOffen;
		}
		FillerPruefung p = new FillerPruefung();
		java.util.Set<String> unpruefbar = new java.util.HashSet<>(offen);
		for (String tag : tags) {
			if (unpruefbar.contains(tag)) {
				p.unpruefbar.add(tag);
			} else if (Boolean.TRUE.equals(ergebnis.get(tag)) && !uebergehen.contains(tag)) {
				p.filler.add(tag);
			}
		}
		return p;
	}

	static String fillerMeldung(String clanInfo, FillerPruefung p, java.util.Map<String, String> namen) {
		StringBuilder message = new StringBuilder("## Filler in ").append(clanInfo).append("\n\n");
		if (p.filler.isEmpty()) {
			message.append("Keine Filler gefunden.\n");
		}
		for (String tag : p.filler) {
			message.append("- ").append(spielerText(tag, namen)).append("\n");
		}
		if (!p.unpruefbar.isEmpty()) {
			message.append("\n⚠️ Nicht prüfbar (Profil nicht abrufbar), zählen vorsichtshalber als Filler - bitte von Hand prüfen:\n");
			for (String tag : p.unpruefbar) {
				message.append("- ").append(spielerText(tag, namen)).append("\n");
			}
		}
		return message.toString().stripTrailing();
	}

	private static String spielerText(String tag, java.util.Map<String, String> namen) {
		String name = namen.get(tag);
		return name == null || name.isEmpty() ? tag : name + " (" + tag + ")";
	}

	/**
	 * Räumt nur Filler ÄLTERER Kriege weg, nie die des gerade endenden. Bis 16.11.2026 löschte
	 * ein Kriegsende-Event ohne Verstoß sofort die Liste dieses Kriegs; hat der Clan zwei solche
	 * Events (Pflicht 1 und Pflicht 2, feuern in derselben Sekunde), las das zweite danach eine
	 * leere Liste und führte Filler als „0/x“ – mit Kickpunkt nach der 5-Minuten-Prüfung
	 * (15.11.2026, #2QC0QQPQ2, Events 226/227). Gesucht wird ohnehin nur ±24 h um das Kriegsende.
	 */
	static final String CW_FILLER_AUFRAEUMEN = "DELETE FROM cw_fillers WHERE clan_tag = ? AND war_end_time < ?::timestamp - INTERVAL '24 hours'";

	private void handleCWMissedAttacks(Clan clan, org.json.JSONObject cwJson) {
		// Get required attacks from action values (default to attacksPerMember from
		// API)
		int requiredAttacks = getRequiredAttacksFromConfig(cwJson);

		// Get war end time to match with fillers
		String endTimeStr = cwJson.getString("endTime");
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
		Instant instant = Instant.from(formatter.parse(endTimeStr));
		java.time.OffsetDateTime endTime = java.time.OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
		java.sql.Timestamp endTimeTs = java.sql.Timestamp.from(endTime.toInstant());

		// Get list of fillers for this war (within 24 hours to handle API time shifts)
		String fillerSql = "SELECT player_tag FROM cw_fillers WHERE clan_tag = ? AND war_end_time > ?::timestamp - INTERVAL '24 hours' AND war_end_time < ?::timestamp + INTERVAL '24 hours'";
		ArrayList<String> fillerTags = DBUtil.getArrayListFromSQL(fillerSql, String.class, clan.getTag(), endTimeTs, endTimeTs);

		// Build initial message with missed attacks data
		CWMissedAttacksResult result = buildCWMissedAttacksMessage(clan, cwJson, requiredAttacks, fillerTags, false);

		// Determine if this is an end-of-war event (duration = 0)
		boolean isEndOfWarEvent = getDurationUntilEnd() <= 0;

		if (isEndOfWarEvent && result.hasMissedAttacks) {
			// At end of war: send initial message, then schedule 5-minute verification
			// Don't process kickpoints yet - wait for verification
			Message sentMessage = sendMessageToChannelAndReturn(result.message);

			{ // Review 09.12.2026: Prüfung auch ohne gesendete Meldung (Block war „if (sentMessage != null)“)
				// Store references needed for the delayed update
				final String clanTag = clan.getTag();
				final java.sql.Timestamp finalEndTimeTs = endTimeTs;
				final ArrayList<String> finalFillerTags = fillerTags;
				final long messageId = nachpruefNachrichtId(sentMessage);
				final String channelId = getChannelID();
				final ListeningEvent thisEvent = this;
				final String originalMessage = result.message; // Store original message for fallback

				// Bis zur Prüfung den Krieg weiter beobachten und den letzten vollständigen Stand
				// merken: sucht der Clan direkt neu, liefert die API nach 5 Minuten nur noch
				// notInWar ohne Mitglieder (12./13.11.2026).
				CwKriegsendeStand.merke(clanTag, cwJson);
				CwKriegsendeStand.beobachte(clanTag, endTimeTs.getTime(),
						System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(10));

				// Prüfung nach 5 Minuten; fehlt der Krieg dann noch im Kriegslog, wird bis
				// CW_PRUEFFRIST_MS alle CWL_PRUEF_ABSTAND_S Sekunden nachgefasst.
				final long frist = System.currentTimeMillis() + CW_PRUEFFRIST_MS;
				lostmanager.Bot.activeVerificationTasks.incrementAndGet();
				cwlNachpruefen(Executors.newSingleThreadScheduledExecutor(), 300,
						() -> handleCWMissedAttacksDelayedVerification(clanTag, finalEndTimeTs,
								finalFillerTags, messageId, channelId, thisEvent, originalMessage, frist));

				System.out.println("Scheduled 5-minute CW missed attacks verification for clan " + clanTag);
			}
		} else if (isEndOfWarEvent && !result.hasMissedAttacks) {
			// End of war but no missed attacks - nothing to send or schedule
			// Clean up fillers - safe to delete here since no verification will occur (within 24 hours)
			DBUtil.executeUpdate(CW_FILLER_AUFRAEUMEN, clan.getTag(),
					endTimeTs);
		} else {
			// Not end of war (e.g., reminder during war) - use original behavior
			if (result.hasMissedAttacks) {
				sendMessageInChunks(result.message);
			}
		}
	}

	/**
	 * Handles the delayed verification of CW missed attacks after 5 minutes.
	 * Fetches fresh data, updates the message, and processes kickpoints if
	 * appropriate.
	 */
	private boolean handleCWMissedAttacksDelayedVerification(String clanTag,
			java.sql.Timestamp endTimeTs, ArrayList<String> fillerTags, long messageId, String channelId,
			ListeningEvent event, String originalMessage, long frist) {

		System.out.println("Starting 5-minute CW verification for clan " + clanTag);

		try {
			// Fetch fresh clan war data
			Clan clan = new Clan(clanTag);
			org.json.JSONObject cwJson = clan.getCWJson();
			if (cwJson == null) {
				// No fresh data to verify against. Say so on the message and hand out
				// nothing - reading through the null used to throw an NPE that ended this
				// task without a word and left the message unverified forever.
				System.err.println("CW verification for clan " + clanTag
						+ " could not fetch war data, leaving the original message in place");
				editMessageInChannel(channelId, messageId, originalMessage
						+ "\n\n*Daten konnten nach 5min nicht überprüft werden (API nicht erreichbar)*");
				return true;
			}
			String currentState = cwJson.getString("state");

			// Only "warEnded" still carries the finished war with its member list.
			// "notInWar" means the clan is already searching again: the API then returns
			// no "clan.members", and counting it as reliable threw
			// JSONObject["members"] not found (12./13.11.2026). Same rule as the CWL check.
			boolean dataIsReliable = currentState.equals("warEnded");

			// Daten, nach denen geprüft wird, und der Vermerk dazu
			org.json.JSONObject pruefDaten = dataIsReliable ? cwJson : null;
			String vermerk = "\n\n*Daten nach 5min überprüft*";
			String unzuverlaessigVermerk = null;

			if (!dataIsReliable) {
				// Sucht der Clan schon neu, den letzten vollständigen Stand vor Kriegsende nehmen
				// (CwKriegsendeStand) - aber nur, wenn er sicher alle Angriffe enthält.
				CwKriegsendeStand.Stand stand = CwKriegsendeStand.fuer(clanTag, endTimeTs.getTime());
				Integer lautLog = null;
				if (stand != null && !stand.beendet()) {
					lautLog = CwKriegsendeStand.angriffeLautKriegslog(clan.getWarLogJson(5), endTimeTs.getTime());
				}
				CwKriegsendeStand.Urteil urteil = CwKriegsendeStand.beurteile(stand, lautLog);
				System.out.println("CW verification for clan " + clanTag + ": state=" + currentState
						+ ", gemerkter Stand " + (stand == null ? "keiner"
								: stand.state() + " mit " + stand.angriffe() + " Angriffen")
						+ ", Kriegslog " + lautLog + " -> " + urteil);
				String standZeit = stand == null ? "" : "<t:" + (stand.abgerufenUm() / 1000) + ":T>";
				switch (urteil) {
					case ENDGUELTIG -> {
						pruefDaten = stand.json();
						vermerk = "\n\n*Daten nach Kriegsende überprüft (Stand von " + standZeit
								+ ", bevor der Clan neu gesucht hat)*";
					}
					case VOLLSTAENDIG_LAUT_KRIEGSLOG -> {
						pruefDaten = stand.json();
						vermerk = "\n\n*Daten aus dem letzten Stand vor Kriegsende (" + standZeit
								+ "), laut Kriegslog vollständig (" + lautLog + " Angriffe)*";
					}
					case KRIEGSLOG_FEHLT -> {
						if (System.currentTimeMillis() < frist) {
							System.out.println("CW verification for clan " + clanTag
									+ ": Krieg noch nicht im Kriegslog, neuer Versuch in " + CWL_PRUEF_ABSTAND_S + "s");
							return false;
						}
						unzuverlaessigVermerk = "\n\n*Der Clan sucht schon den nächsten Krieg. Der letzte Stand vor Kriegsende ("
								+ standZeit + ") ließ sich nicht mit dem Kriegslog abgleichen – keine Kickpunkte verteilt.*";
					}
					case UNVOLLSTAENDIG -> unzuverlaessigVermerk = "\n\n*Der Clan sucht schon den nächsten Krieg. Der letzte Stand vor Kriegsende ("
							+ standZeit + ") zählt " + stand.angriffe() + " Angriffe, der Kriegslog " + lautLog
							+ " – wer danach noch angegriffen hat, ist nicht zu sehen. Keine Kickpunkte verteilt.*";
					case KEIN_STAND -> {
						// unverändert wie bisher
					}
				}
			}

			String updatedMessage;
			boolean shouldProcessKickpoints;
			CWMissedAttacksResult result = null;
			// Re-fetch required attacks from event's action values to ensure the configured
			// setting is preserved
			// This prevents the setting from being lost and reverting to the API's
			// attacksPerMember value
			int actualRequiredAttacks = pruefDaten != null ? event.getRequiredAttacksFromConfig(pruefDaten) : 0;

			if (pruefDaten != null) {
				// Data is reliable - build updated message with fresh data
				result = buildCWMissedAttacksMessage(clan, pruefDaten, actualRequiredAttacks, fillerTags, true);
				
				org.json.JSONObject clanData = pruefDaten.getJSONObject("clan");
				boolean isPerfectWar = clanData.has("stars") && pruefDaten.has("teamSize") &&
									   clanData.getInt("stars") == pruefDaten.getInt("teamSize") * 3;
				// Optional per-event override: normally a perfect war exempts everyone,
				// but a clan can choose to hand out kickpoints for missed attacks anyway.
				boolean ignorePerfectWar = event.getFlag(SETTING_IGNORE_PERFECT_WAR, false);

				if (isPerfectWar && !ignorePerfectWar) {
					updatedMessage = result.message + vermerk + "\n**Perfekter Krieg erreicht! Keine Kickpunkte verteilt.**";
					shouldProcessKickpoints = false;
				} else {
					updatedMessage = result.message + vermerk;
					if (isPerfectWar) {
						updatedMessage += "\n**Perfekter Krieg – Kickpunkte werden dennoch vergeben (Einstellung).**";
					}
					shouldProcessKickpoints = result.hasMissedAttacks && event.getActionType() == ACTIONTYPE.KICKPOINT;
				}
			} else if (unzuverlaessigVermerk != null) {
				updatedMessage = originalMessage + unzuverlaessigVermerk;
				shouldProcessKickpoints = false;
			} else {
				// New war has already started - data is not reliable
				// Use the original message content and just append a warning
				// Don't try to build a new message as the API would return data for the new war
				updatedMessage = originalMessage
						+ (currentState.equals("notInWar")
								? "\n\n*Daten nach 5min nicht mehr abrufbar, da der Clan schon den nächsten Krieg sucht*"
								: "\n\n*Daten sind nicht zuverlässig, da Krieg direkt wieder gestartet wurde*");
				shouldProcessKickpoints = false; // Don't process kickpoints with unreliable data
			}

			// Edit the original message
			editMessageInChannel(channelId, messageId, updatedMessage);

			// Process kickpoints if appropriate
			if (shouldProcessKickpoints && result != null) {
				for (PlayerMissedAttacks pma : result.playersWithMissedAttacks) {
					addKickpointForPlayer(pma.player,
							"CW Angriffe verpasst (" + pma.attacks + "/" + actualRequiredAttacks + ")");
				}
			}

			// Clean up fillers after processing (within 24 hours to handle API time shifts)
			DBUtil.executeUpdate(CW_FILLER_AUFRAEUMEN, clanTag, endTimeTs);

			System.out.println("Completed 5-minute CW verification for clan " + clanTag + " (dataReliable="
					+ (pruefDaten != null) + ", kickpoints=" + shouldProcessKickpoints + ")");
			return true;

		} catch (Exception e) {
			System.err.println("Error in CW delayed verification for clan " + clanTag + ": " + e.getMessage());
			// On error, try to update the message with an error note appended to original
			try {
				editMessageInChannel(channelId, messageId, originalMessage
						+ "\n\n*Fehler bei der 5-Minuten-Überprüfung. Daten möglicherweise nicht aktuell.*");
			} catch (Exception e2) {
				System.err.println("Failed to update message with error: " + e2.getMessage());
			}

			// Still clean up fillers even on error (within 24 hours)
			try {
				DBUtil.executeUpdate(CW_FILLER_AUFRAEUMEN, clanTag,
						endTimeTs);
			} catch (Exception e3) {
				System.err.println("Failed to delete fillers on error: " + e3.getMessage());
			}
			return true;
		}
	}

	/**
	 * Höchstens so lange nach Kriegsende wird auf den Krieg im Kriegslog gewartet, wenn der
	 * Clan schon neu sucht und nur der letzte inWar-Stand vorliegt (Kriegslog cacht 120 s).
	 */
	private static final long CW_PRUEFFRIST_MS = TimeUnit.MINUTES.toMillis(15);

	/**
	 * Helper class to store missed attacks result
	 */
	private static class CWMissedAttacksResult {
		String message;
		boolean hasMissedAttacks;
		ArrayList<PlayerMissedAttacks> playersWithMissedAttacks;

		CWMissedAttacksResult(String message, boolean hasMissedAttacks, ArrayList<PlayerMissedAttacks> players) {
			this.message = message;
			this.hasMissedAttacks = hasMissedAttacks;
			this.playersWithMissedAttacks = players;
		}
	}

	/**
	 * Helper class to store player missed attacks info
	 */
	private static class PlayerMissedAttacks {
		Player player;
		int attacks;

		PlayerMissedAttacks(Player player, int attacks) {
			this.player = player;
			this.attacks = attacks;
		}
	}

	/**
	 * Builds the CW missed attacks message from the war data.
	 * 
	 * @param clan                The clan
	 * @param cwJson              The clan war JSON data
	 * @param requiredAttacks     Required number of attacks
	 * @param fillerTags          List of filler player tags to exclude
	 * @param isVerificationPhase Whether this is the 5-minute verification phase
	 * @return CWMissedAttacksResult containing the message and list of players
	 */
	private CWMissedAttacksResult buildCWMissedAttacksMessage(Clan clan, org.json.JSONObject cwJson,
			int requiredAttacks, ArrayList<String> fillerTags, boolean isVerificationPhase) {

		org.json.JSONObject clanData = cwJson.getJSONObject("clan");
		org.json.JSONArray members = clanData.getJSONArray("members");

		StringBuilder message = new StringBuilder();
		// Name aus dem Krieg selbst (steht schon vor uns); getNameAPI ist ein eigener Abruf, dessen Ausfall
		// (NPE) die ganze Prüfung samt Kickpunkten abbrach, obwohl die Kriegsdaten da waren.
		String clanName = clanData.optString("name", "");
		if (clanName.isEmpty()) {
			clanName = clan.getDisplayName() != null ? clan.getDisplayName() : clan.getTag();
		}
		message.append("## ").append(clanName).append(" Clankrieg - ");

		if (!isVerificationPhase && getDurationUntilEnd() > 0) {
			int secondsLeft = (int) (getDurationUntilEnd() / 1000);
			int minutesLeft = secondsLeft / 60;
			int hoursLeft = minutesLeft / 60;

			secondsLeft = secondsLeft % 60;
			minutesLeft = minutesLeft % 60;

			if (hoursLeft > 0) {
				message.append(" **").append(hoursLeft).append("h**");
			}
			if (minutesLeft > 0) {
				message.append(" **").append(minutesLeft).append("m**");
			}
			if (secondsLeft > 0) {
				message.append(" **").append(secondsLeft).append("s**");
			}
			message.append(" verbleibend\n");
		} else {
			message.append("**Krieg beendet.**\n");
		}
		message.append("*abzüglich Filler, wenn abgespeichert* \n\n");

		boolean hasMissedAttacks = false;
		ArrayList<PlayerMissedAttacks> playersWithMissedAttacks = new ArrayList<>();

		for (int i = 0; i < members.length(); i++) {
			org.json.JSONObject member = members.getJSONObject(i);
			String tag = member.getString("tag");
			String name = member.getString("name");

			int attacks = 0;
			if (member.has("attacks")) {
				attacks = member.getJSONArray("attacks").length();
			}

			if (attacks < requiredAttacks) {
				// Check if this player is a filler
				boolean isFiller = fillerTags.contains(tag);

				// Skip fillers from missed attacks reporting
				if (isFiller) {
					continue;
				}

				Player p = new Player(tag);
				// Skip hidden co-leaders
				if (p.isHiddenColeader()) {
					continue;
				}

				hasMissedAttacks = true;
				message.append("- ");

				if (!isVerificationPhase && getDurationUntilEnd() > 0) {
					MemberSignoff signoff = new MemberSignoff(tag);
					if (p.getUser() != null && (!signoff.isActive() || signoff.isReceivePings())) {
						message.append("(<@").append(p.getUser().getUserID()).append(">) ");
					}
				}
				message.append(name).append(" (").append(attacks).append("/").append(requiredAttacks).append(")");
				message.append("\n");

				playersWithMissedAttacks.add(new PlayerMissedAttacks(p, attacks));
			}
		}

		return new CWMissedAttacksResult(message.toString(), hasMissedAttacks, playersWithMissedAttacks);
	}

	/**
	 * Sends a message to the channel and returns the Message object for later
	 * editing.
	 */
	@SuppressWarnings("null")
	private Message sendMessageToChannelAndReturn(String message) {
		String channelId = getChannelID();
		if (channelId != null && !channelId.isEmpty()) {
			try {
				MessageChannelUnion channel = MessageUtil.getChannelById(channelId);
				if (channel != null) {
					// Use complete() instead of queue() to get the message synchronously
					// Über 2000 Zeichen warf JDA, die Meldung fehlte – und mit ihr bis zum
					// 09.12.2026 die ganze Nachprüfung samt Kickpunkten (Starfails langer Kriege).
					Message sent = channel.sendMessage(truncateForDiscord(message)).complete();
					markMessageSent();
					return sent;
				}
			} catch (Exception e) {
				System.err.println("Failed to send message to channel " + channelId + ": " + e.getMessage());
			}
		}
		return null;
	}

	/**
	 * ID der Meldung, die die Nachprüfung später bearbeitet; {@code 0}, wenn sie nicht
	 * gesendet wurde. Dann postet {@link #editMessageInChannel} das Ergebnis neu.
	 * Vorher entfiel bei gescheitertem Senden die Nachprüfung und mit ihr jeder
	 * Kickpunkt (Review 09.12.2026).
	 */
	static long nachpruefNachrichtId(Message gesendet) {
		return gesendet != null ? gesendet.getIdLong() : 0L;
	}

	/**
	 * Edits an existing message in the channel. Ohne Meldung (ID {@code <= 0}, siehe
	 * {@link #nachpruefNachrichtId}) wird der Inhalt neu gepostet.
	 */
	@SuppressWarnings("null")
	private void editMessageInChannel(String channelId, long messageId, String newContent) {
		if (channelId != null && !channelId.isEmpty()) {
			try {
				MessageChannelUnion channel = MessageUtil.getChannelById(channelId);
				if (channel != null && messageId <= 0) {
					channel.sendMessage(truncateForDiscord(newContent)).queue(null,
							error -> System.err.println("Prüfergebnis nicht gepostet: " + error.getMessage()));
				} else if (channel != null) {
					// Zweitprüfung 09.12.2026: Senden kürzt seit heute, Bearbeiten noch nicht – bei
					// langen Kriegen warf editMessageById (> 2000 Zeichen) und die Meldung blieb
					// auf dem ungeprüften Stand stehen. Bereits gekürzter Text bleibt unverändert.
					channel.editMessageById(messageId, truncateForDiscord(newContent)).queue(
							_ -> System.out.println("Successfully edited message " + messageId),
							error -> System.err
									.println("Failed to edit message " + messageId + ": " + error.getMessage()));
				}
			} catch (Exception e) {
				System.err.println("Failed to edit message in channel " + channelId + ": " + e.getMessage());
			}
		}
	}

	/**
	 * Höchster Abstand zwischen Ende des gewählten Kriegs und dem Zielzeitpunkt. Ein
	 * Event feuert höchstens 30 min zu spät; ein Abstand von Stunden heißt, es wurde
	 * ein anderer Kampftag (meist der von gestern, 24 h) gewählt.
	 */
	static final long CWL_RUNDE_MAX_ABSTAND_MS = 6 * 60 * 60 * 1000L;

	/**
	 * Review 09.12.2026: Scheiterte der Abruf des heutigen CWL-Kriegs, wählte
	 * handleCWLDayEvent einfach den nächstgelegenen – den beendeten Krieg von gestern
	 * – und vergab dessen Kickpunkte ein zweites Mal (heute: keine).
	 *
	 * @return {@code null}, wenn die Wahl taugt, sonst der Grund, warum nicht
	 * @throws IllegalStateException wenn ein Abruf scheiterte (Wiederholung soll greifen)
	 */
	static String cwlRundenWahlPruefen(int zielRunde, long abstandMs, boolean abrufGescheitert, String clanTag) {
		boolean passt = zielRunde >= 0 && abstandMs <= CWL_RUNDE_MAX_ABSTAND_MS;
		if (passt) {
			return null;
		}
		if (abrufGescheitert) {
			throw new IllegalStateException("CWL-Kampftag für " + clanTag
					+ " nicht sicher bestimmbar: mindestens ein Kriegsabruf scheiterte (API-Ausfall)");
		}
		return zielRunde < 0 ? "kein laufender oder beendeter Krieg gefunden"
				: "nächster Krieg endet " + (abstandMs / 60000) + " min neben dem Zielzeitpunkt (anderer Kampftag)";
	}

	private void handleCWLDayEvent(Clan clan) {
		if (!clan.isCWLActive()) {
			// Wie beim CW: keine Antwort ist nicht „keine CWL“ (Review 09.12.2026).
			if (clan.didApiRequestFail()) {
				throw new IllegalStateException("CWL-Status für " + clan.getTag() + " nicht abrufbar (API-Ausfall)");
			}
			return;
		}
		if (getActionType() == ACTIONTYPE.CWDONATOR) {
			handleCWDonator(clan);
			return;
		}

		// Get CWL group data
		org.json.JSONObject cwlJson = clan.getCWLJson();
		if (!cwlJson.has("rounds") || cwlJson.isNull("rounds")) {
			if (clan.didApiRequestFail()) {
				throw new IllegalStateException("CWL-Gruppe für " + clan.getTag() + " nicht abrufbar (API-Ausfall)");
			}
			return;
		}
		org.json.JSONArray rounds = cwlJson.getJSONArray("rounds");
		boolean abrufGescheitert = false;

		// Find the target round to report
		// If a round is in progress (inWar), that's our target (for reminders)
		// If we find an active round, the selection is finalized
		int targetRound = -1;
		String targetWarTag = null;
		org.json.JSONObject cachedWarData = null;
		long minDiff = Long.MAX_VALUE;
		long targetTimeMillis = System.currentTimeMillis() + getDurationUntilEnd();

		for (int r = 0; r < rounds.length(); r++) {
			org.json.JSONArray warTags = rounds.getJSONObject(r).getJSONArray("warTags");

			for (int w = 0; w < warTags.length(); w++) {
				String warTag = warTags.getString(w);
				if (warTag.equals("#0"))
					continue;

				try {
					org.json.JSONObject warData = Clan.getCWLDayJson(warTag);
					if (warData == null || !warData.has("clan") || !warData.has("opponent")) {
						// getCWLDayJson liefert bei Ausfall {"state":"warNotFound"}: das
						// könnte gerade unser heutiger Krieg sein.
						abrufGescheitert = true;
						continue;
					}

					org.json.JSONObject clanData = warData.getJSONObject("clan");
					org.json.JSONObject opponentData = warData.getJSONObject("opponent");
					boolean isOurWar = clanData.getString("tag").equals(clan.getTag())
							|| opponentData.getString("tag").equals(clan.getTag());

					if (isOurWar) {
						String state = warData.getString("state");

						if ((state.equals("inWar") || state.equals("warEnded")) && warData.has("endTime") && !warData.isNull("endTime")) {
							String endTimeStr = warData.getString("endTime");
							DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
							Instant endInstant = Instant.from(formatter.parse(endTimeStr));
							long endTimeMillis = endInstant.toEpochMilli();
							
							long diff = Math.abs(endTimeMillis - targetTimeMillis);
							if (diff < minDiff) {
								minDiff = diff;
								targetRound = r;
								targetWarTag = warTag;
								cachedWarData = warData;
							}
						}
					}
				} catch (JSONException e) {
					// Skip war tags whose data can't be loaded
				}
			}
		}

		String unpassend = cwlRundenWahlPruefen(cachedWarData == null ? -1 : targetRound, minDiff, abrufGescheitert,
				clan.getTag());
		if (unpassend != null) {
			System.out.println("CWL-Day-Event " + getId() + " für " + clan.getTag() + ": nichts ausgewertet, " + unpassend);
			return;
		}

		try {
			// Determine which object contains our clan's data
			org.json.JSONObject clanData = cachedWarData.getJSONObject("clan");
			org.json.JSONObject opponentData = cachedWarData.getJSONObject("opponent");
			org.json.JSONObject ourClanData = clanData.getString("tag").equals(clan.getTag()) ? clanData
					: opponentData;

			String finalState = cachedWarData.getString("state");

			if (getActionType() == ACTIONTYPE.STARFAILS || getActionType() == ACTIONTYPE.STARFAILS_KICKPOINT) {
				if (finalState.equals("inWar") || finalState.equals("warEnded")) {
					handleCWLDayBadAttacks(clan, ourClanData, cachedWarData, targetRound, targetWarTag);
				}
				return;
			}

			// Build initial message with missed attacks data
			CWMissedAttacksResult result = buildCWLDayMissedAttacksMessage(clan, ourClanData,
					cachedWarData, targetRound, false);

			// Determine if this is an end-of-war event (duration = 0)
			boolean isEndOfWarEvent = getDurationUntilEnd() <= 0;

			if (isEndOfWarEvent && result.hasMissedAttacks) {
				// At end of war: send initial message, then verify once the API reports warEnded
				final long frist = System.currentTimeMillis() + CWL_PRUEFFRIST_MS;
				Message sentMessage = sendMessageToChannelAndReturn(result.message + cwlPruefHinweis(frist));

				{ // Review 09.12.2026: Prüfung auch ohne gesendete Meldung (Block war „if (sentMessage != null)“)
					final String clanTag = clan.getTag();
					final int finalCompletedRound = targetRound;
					final String finalWarTag = targetWarTag;
					final long messageId = nachpruefNachrichtId(sentMessage);
					final String channelId = getChannelID();
					final ListeningEvent thisEvent = this;
					final String originalMessage = result.message;

					lostmanager.Bot.activeVerificationTasks.incrementAndGet();
					cwlNachpruefen(Executors.newSingleThreadScheduledExecutor(), 300,
							() -> handleCWLDayMissedAttacksDelayedVerification(clanTag, finalCompletedRound,
									finalWarTag, messageId, channelId, thisEvent, originalMessage, frist));
				}
			} else {
				// It's a reminder (inWar or warEnded but not duration 0)
				if (result.hasMissedAttacks) {
					sendMessageInChunks(result.message);
				}
			}
		} catch (JSONException e) {
			System.err.println("Error processing target CWL round: " + e.getMessage());
		}
	}

	/**
	 * Builds the CWL day missed attacks message from the war data.
	 * 
	 * @param clan                The clan
	 * @param ourClanData         The JSON object containing our clan's war data
	 * @param warData             The full war JSON data (contains endTime)
	 * @param roundNumber         The round number (0-indexed)
	 * @param isVerificationPhase Whether this is the 5-minute verification phase
	 * @return CWMissedAttacksResult containing the message and list of players
	 */
	private CWMissedAttacksResult buildCWLDayMissedAttacksMessage(Clan clan, org.json.JSONObject ourClanData,
			org.json.JSONObject warData, int roundNumber, boolean isVerificationPhase) {

		org.json.JSONArray members = ourClanData.getJSONArray("members");

		// Calculate time remaining from war end time
		String endTimeStr = warData.getString("endTime");
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
		Instant endInstant = Instant.from(formatter.parse(endTimeStr));
		long millisRemaining = endInstant.toEpochMilli() - System.currentTimeMillis();

		// Gather clan/sideclan info for footnotes
		String eventClanTag = clan.getTag();
		String warClanName = ourClanData.getString("name");
		String belongsTo1 = DBUtil.getValueFromSQL("SELECT belongs_to FROM sideclans WHERE clan_tag = ?", String.class, eventClanTag);
		String belongsTo2 = DBUtil.getValueFromSQL("SELECT belongs_to_2 FROM sideclans WHERE clan_tag = ?", String.class, eventClanTag);

		StringBuilder message = new StringBuilder();
		message.append("## CWL Day ").append(roundNumber + 1);

		if (isVerificationPhase || millisRemaining <= 0) {
			message.append(" - Verpasste Angriffe - **Krieg beendet.**\n\n");
		} else {
			message.append(" - Offene Hits - ");

			// Use configured duration for a cleaner display (e.g., "6h" instead of "5h 58m
			// 40s")
			long durationToShow = getDurationUntilEnd();
			if (durationToShow <= 0) {
				// Fallback to actual remaining time if duration is not available or -1
				durationToShow = millisRemaining;
			}

			int secondsLeft = (int) (durationToShow / 1000);
			int minutesLeft = secondsLeft / 60;
			int hoursLeft = minutesLeft / 60;

			secondsLeft = secondsLeft % 60;
			minutesLeft = minutesLeft % 60;

			if (hoursLeft > 0) {
				message.append("**").append(hoursLeft).append("h**");
			}
			if (minutesLeft > 0) {
				if (hoursLeft > 0) message.append(" ");
				message.append("**").append(minutesLeft).append("m**");
			}
			if (secondsLeft > 0 && hoursLeft == 0) {
				if (minutesLeft > 0) message.append(" ");
				message.append("**").append(secondsLeft).append("s**");
			}
			message.append(" verbleibend\n\n");
		}

		// Global footnote: clan name and sideclan parent(s)
		message.append("-# Clan: ").append(warClanName);
		if (belongsTo1 != null && !belongsTo1.isEmpty()) {
			Clan mainClan1 = new Clan(belongsTo1);
			String mainName1 = mainClan1.getNameDB();
			message.append(" | Gehört zu: ").append(mainName1 != null ? mainName1 : belongsTo1);
			if (belongsTo2 != null && !belongsTo2.isEmpty()) {
				Clan mainClan2 = new Clan(belongsTo2);
				String mainName2 = mainClan2.getNameDB();
				message.append(", ").append(mainName2 != null ? mainName2 : belongsTo2);
			}
		}
		message.append("\n\n");

		boolean hasMissedAttacks = false;
		ArrayList<PlayerMissedAttacks> playersWithMissedAttacks = new ArrayList<>();

		for (int i = 0; i < members.length(); i++) {
			org.json.JSONObject member = members.getJSONObject(i);
			String tag = member.getString("tag");
			String name = member.getString("name");

			int attacks = 0;
			if (member.has("attacks")) {
				attacks = member.getJSONArray("attacks").length();
			}

			if (attacks < 1) { // CWL has 1 attack per member
				Player p = new Player(tag);
				// Skip hidden co-leaders
				if (p.isHiddenColeader()) {
					continue;
				}

				// Skip signed-off members
				MemberSignoff signoff = new MemberSignoff(tag);
				if (signoff.isActive() && !signoff.isReceivePings()) {
					continue;
				}

				hasMissedAttacks = true;
				message.append("- ").append(name).append(" (").append(tag).append(")");

				// Only include Discord mentions if not in verification phase
				if (!isVerificationPhase && p.getUser() != null) {
					message.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				message.append("\n");

				// Footnote: warn if player won't receive a kickpoint
				if (getActionType() == ACTIONTYPE.KICKPOINT) {
					Clan playerClanDB = p.getClanDB();
					boolean matchesEventClan = false;
					if (playerClanDB != null) {
						String pct = playerClanDB.getTag();
						matchesEventClan = pct.equals(eventClanTag)
								|| (belongsTo1 != null && !belongsTo1.isEmpty() && pct.equals(belongsTo1))
								|| (belongsTo2 != null && !belongsTo2.isEmpty() && pct.equals(belongsTo2));
					}
					if (!matchesEventClan) {
						if (playerClanDB != null) {
							String foundName = playerClanDB.getNameDB();
							message.append("-# Kein Kickpunkt – gefunden in: ")
									.append(foundName != null ? foundName : playerClanDB.getTag()).append("\n");
						} else {
							message.append("-# Kein Kickpunkt – nicht in Datenbank\n");
						}
					}
				}

				playersWithMissedAttacks.add(new PlayerMissedAttacks(p, attacks));
			}
		}

		return new CWMissedAttacksResult(message.toString(), hasMissedAttacks, playersWithMissedAttacks);
	}

	/**
	 * Handles the delayed verification of CWL day missed attacks after 5 minutes.
	 * Fetches fresh data, updates the message, and processes kickpoints if
	 * appropriate.
	 */
	private boolean handleCWLDayMissedAttacksDelayedVerification(String clanTag, int roundNumber, String warTag,
			long messageId, String channelId, ListeningEvent event, String originalMessage, long frist) {

		System.out
				.println("Starting CWL day verification for clan " + clanTag + " round " + (roundNumber + 1));

		try {
			// Fetch fresh CWL war data
			org.json.JSONObject warData = Clan.getCWLDayJson(warTag);
			String currentState = warData.getString("state");

			// Check if war data is still available (state is warEnded)
			boolean dataIsReliable = currentState.equals("warEnded");
			if (!dataIsReliable && System.currentTimeMillis() < frist) {
				// Der Hinweis "Vorläufig ... spätestens" steht schon seit dem Versand in der Meldung
				System.out.println("CWL day verification for clan " + clanTag + ": state=" + currentState
						+ ", neuer Versuch in " + CWL_PRUEF_ABSTAND_S + "s");
				return false;
			}

			String updatedMessage;
			boolean shouldProcessKickpoints;
			CWMissedAttacksResult result = null;

			if (dataIsReliable) {
				// Data is reliable - build updated message with fresh data
				Clan clan = new Clan(clanTag);

				// Determine which object contains our clan's data
				org.json.JSONObject clanData = warData.getJSONObject("clan");
				org.json.JSONObject opponentData = warData.getJSONObject("opponent");
				org.json.JSONObject ourClanData = clanData.getString("tag").equals(clanTag) ? clanData : opponentData;

				result = buildCWLDayMissedAttacksMessage(clan, ourClanData, warData, roundNumber, true);
				
				boolean isPerfectWar = ourClanData.has("stars") && warData.has("teamSize") &&
									   ourClanData.getInt("stars") == warData.getInt("teamSize") * 3;
				// Optional per-event override, same as for regular clan wars
				boolean ignorePerfectWar = event.getFlag(SETTING_IGNORE_PERFECT_WAR, false);

				if (isPerfectWar && !ignorePerfectWar) {
					updatedMessage = result.message + "\n*Daten nach Kriegsende überprüft*\n**Perfekter Krieg erreicht! Keine Kickpunkte verteilt.**";
					shouldProcessKickpoints = false;
				} else {
					updatedMessage = result.message + "\n*Daten nach Kriegsende überprüft*";
					if (isPerfectWar) {
						updatedMessage += "\n**Perfekter Krieg – Kickpunkte werden dennoch vergeben (Einstellung).**";
					}
					shouldProcessKickpoints = result.hasMissedAttacks && event.getActionType() == ACTIONTYPE.KICKPOINT;
				}
			} else {
				// War state changed (shouldn't happen in CWL but handle anyway)
				updatedMessage = originalMessage
						+ "\n\n*Daten sind möglicherweise nicht zuverlässig*";
				shouldProcessKickpoints = false;
			}

			// Edit the original message
			editMessageInChannel(channelId, messageId, updatedMessage);

			// Process kickpoints if appropriate
			if (shouldProcessKickpoints && result != null) {
				for (PlayerMissedAttacks pma : result.playersWithMissedAttacks) {
					addKickpointForPlayer(pma.player, "CWL Angriff verpasst (Day " + (roundNumber + 1) + ")");
				}
			}

			System.out.println("Completed CWL day verification for clan " + clanTag + " (dataReliable="
					+ dataIsReliable + ", kickpoints=" + shouldProcessKickpoints + ")");
			return true;

		} catch (JSONException e) {
			System.err.println("Error in CWL day delayed verification for clan " + clanTag + ": " + e.getMessage());
			// On error, try to update the message with an error note appended to original
			try {
				editMessageInChannel(channelId, messageId, originalMessage
						+ "\n\n*Fehler bei der Überprüfung. Daten möglicherweise nicht aktuell.*");
			} catch (Exception e2) {
				System.err.println("Failed to update message with error: " + e2.getMessage());
			}
			return true;
		}
	}

	/**
	 * Wie lange nach Kriegsende auf "warEnded" gewartet wird. Supercell liefert laufende
	 * CWL-Kriege bis zu zehn Minuten aus dem Cache (Cache-Control max-age=600). Am
	 * 07.10.2026 kam die feste 5-Minuten-Prüfung deshalb noch mit "inWar" zurück, und die
	 * Meldung blieb "möglicherweise nicht zuverlässig". Jonas: höchstens 30 Minuten.
	 */
	private static final long CWL_PRUEFFRIST_MS = TimeUnit.MINUTES.toMillis(30);
	private static final long CWL_PRUEF_ABSTAND_S = 150;

	private static String cwlPruefHinweis(long frist) {
		return "\n\n*Vorläufig – Prüfung läuft noch, bis die Clash-API den Krieg als beendet meldet (spätestens <t:"
				+ (frist / 1000) + ":t>).*";
	}

	/** Wiederholt die Prüfung (CWL-Tag wie Clankrieg), bis sie true liefert; dann Zähler runter und Scheduler aus. */
	private static void cwlNachpruefen(ScheduledExecutorService scheduler, long verzoegerungSek,
			java.util.function.BooleanSupplier pruefung) {
		scheduler.schedule(() -> {
			boolean fertig = true;
			try {
				fertig = pruefung.getAsBoolean();
			} catch (Exception e) {
				System.err.println("Error in delayed CWL verification: " + e.getMessage());
			} finally {
				if (fertig) {
					Bot.activeVerificationTasks.decrementAndGet();
					scheduler.shutdown();
				} else {
					cwlNachpruefen(scheduler, CWL_PRUEF_ABSTAND_S, pruefung);
				}
			}
		}, verzoegerungSek, TimeUnit.SECONDS);
	}

	/**
	 * Erkennt die Ersatzantwort, die {@link Clan#getRaidJson()} bei einem fehlgeschlagenen
	 * Abruf liefert ({@code {"items":[{"state":"ended"}]}}): ein echter Raid-Eintrag trägt
	 * immer eine Startzeit. Ein Clan ganz ohne Raids (leere Liste) ist kein Ausfall.
	 */
	static boolean raidDatenFehlen(org.json.JSONObject raidJson) {
		if (raidJson == null) return true;
		org.json.JSONArray items = raidJson.optJSONArray("items");
		if (items == null || items.length() == 0) return false;
		org.json.JSONObject erster = items.optJSONObject(0);
		return erster == null || !erster.has("startTime");
	}

	void handleRaidEvent(Clan clan) {
		// Get raid status - we need to handle both ongoing and recently ended raids
		org.json.JSONObject raidJson = clan.getRaidJsonFull();
		// Bei API-Ausfall liefert getRaidJsonFull {"items":[{"state":"ended"}]}: das las sich
		// als beendeter Raid, die District-Analyse fand kein attackLog und das Event endete
		// still als „fired“ – ohne Nachprüfung, ohne Kickpunkte (Review 09.12.2026).
		// Werfen → executeEventWithRetry wiederholt.
		if (raidDatenFehlen(raidJson)) {
			throw new IllegalStateException("Raid-Daten für " + clan.getTag() + " nicht abrufbar (API-Ausfall)");
		}
		org.json.JSONArray items = raidJson.getJSONArray("items");
		if (items.length() == 0) {
			return;
		}

		org.json.JSONObject currentRaid = items.getJSONObject(0);
		String state = currentRaid.getString("state");
		boolean isRaidActive = state.equals("ongoing");
		boolean isRaidEnded = state.equals("ended");

		if (!isRaidActive && !isRaidEnded) {
			return; // No valid raid state
		}

		// Handle CUSTOMMESSAGE action type - post custom message with raid header
		if (getActionType() == ACTIONTYPE.CUSTOMMESSAGE) {
			handleRaidCustomMessage(isRaidActive);
			return;
		}

		// Handle RAIDFAILS action type - district analysis only
		// The event fires exactly at raid end, so the API may still report "ongoing"
		// at this point. Post immediately with current data, then verify after 5
		// minutes with fresh data (kickpoints are only added after verification).
		if (getActionType() == ACTIONTYPE.RAIDFAILS) {
			// Legacy events may still be configured with a duration > 0 - the district
			// analysis needs final data, so it only runs for end-of-raid events
			// (creation now enforces duration 0)
			if (getDurationUntilEnd() != 0) {
				System.out.println("Skipping RAIDFAILS event " + getId() + " - duration must be 0 (configured: "
						+ getDurationUntilEnd() + ")");
				return;
			}

			// Parse district thresholds from action values
			Integer capitalPeakMax = null;
			Integer otherDistrictsMax = null;
			Integer penalizeBoth = null;

			ArrayList<ActionValue> actionValues = getActionValues();
			if (actionValues != null) {
				int valueCount = 0;
				for (ActionValue av : actionValues) {
					if (av.getSaved() == ActionValue.kind.value) {
						valueCount++;
						switch (valueCount) {
							case 1 -> capitalPeakMax = av.getValue().intValue();
							case 2 -> otherDistrictsMax = av.getValue().intValue();
							case 3 -> penalizeBoth = av.getValue().intValue();
							default -> { }
						}
					}
				}
			}

			// Use default values if not configured
			if (capitalPeakMax == null)
				capitalPeakMax = 10;
			if (otherDistrictsMax == null)
				otherDistrictsMax = 6;
			if (penalizeBoth == null)
				penalizeBoth = 1;

			handleRaidDistrictAnalysis(clan, capitalPeakMax, otherDistrictsMax, penalizeBoth);
			return; // RAIDFAILS only handles district analysis
		}

		// INFOMESSAGE und KICKPOINT: fehlende Angriffe ("Fehlende Hits")
		RaidTeilnahmeErgebnis ergebnis = baueRaidTeilnahme(clan, isRaidActive);
		boolean kickpunkte = getActionType() == ACTIONTYPE.KICKPOINT;

		// Ein Kickpunkt-Event zum Raid-Ende vergibt nichts auf dem Stand von 07:00:00. Wer in
		// den letzten Minuten angreift, steht dann noch mit 5/6 oder gar nicht in der API, und
		// Angriffe, die vor dem Ende begonnen haben, laufen noch aus. Die Meldung geht sofort
		// raus, die Kickpunkte vergibt die Nachprüfung mit frischen Daten - dieselbe, die die
		// Distrikt-Analyse (RAIDFAILS) benutzt, und dieselben 5 Minuten wie bei CW und CWL.
		if (kickpunkte && getDurationUntilEnd() <= 0) {
			raidTeilnahmeMitNachpruefung(clan, ergebnis);
			return;
		}

		// Erinnerungen während des Raids (Dauer > 0): wie bisher sofort
		if (ergebnis.hasMissedAttacks) {
			sendMessageToChannel(ergebnis.message);
		}
		if (kickpunkte) {
			for (RaidKickpunkt k : ergebnis.kickpunkte) {
				addKickpointForPlayer(k.player(), k.reason(), k.detail());
			}
		}
	}

	/** Ein Kickpunkt, den eine Raid-Auswertung vergeben würde. */
	record RaidKickpunkt(Player player, String reason, String detail) {
	}

	/** Nachricht und Kickpunkte der Teilnahme-Auswertung (nicht teilgenommen / Angriffe offen). */
	private static final class RaidTeilnahmeErgebnis {
		final String message;
		final boolean hasMissedAttacks;
		final ArrayList<RaidKickpunkt> kickpunkte;

		RaidTeilnahmeErgebnis(String message, boolean hasMissedAttacks, ArrayList<RaidKickpunkt> kickpunkte) {
			this.message = message;
			this.hasMissedAttacks = hasMissedAttacks;
			this.kickpunkte = kickpunkte;
		}
	}

	/**
	 * Ergebnis der reinen Teilnahme-Auswertung eines Raid-Stands, siehe
	 * {@link #raidTeilnahmeAuswerten}.
	 */
	static final class RaidTeilnahme {
		/** Tags ohne Eintrag im Raid, in der Reihenfolge der Mitgliederliste. */
		final java.util.List<String> nichtDabei = new ArrayList<>();
		/** Tag -> {Angriffe, Maximum}, in der Reihenfolge der Mitgliederliste. */
		final java.util.LinkedHashMap<String, int[]> offen = new java.util.LinkedHashMap<>();
	}

	/**
	 * Reine Teilnahme-Auswertung: wer von den pflichtigen Mitgliedern gar nicht im Raid
	 * steht, und wer seine Angriffe nicht ausgeschöpft hat (Angriffe &lt; attackLimit +
	 * bonusAttackLimit). Liest die Felder wie {@link Clan#getRaidMemberList()}.
	 */
	static RaidTeilnahme raidTeilnahmeAuswerten(java.util.List<String> mitgliederTags, JSONObject raidJson) {
		java.util.Map<String, int[]> stand = new HashMap<>();
		org.json.JSONArray items = raidJson == null ? null : raidJson.optJSONArray("items");
		if (items != null && items.length() > 0) {
			JSONObject raid = items.optJSONObject(0);
			org.json.JSONArray members = raid == null ? null : raid.optJSONArray("members");
			if (members != null) {
				for (int i = 0; i < members.length(); i++) {
					JSONObject m = members.getJSONObject(i);
					int attacks = m.optInt("attacks", m.optInt("attackCount", 0));
					int max = m.optInt("attackLimit", 6) + m.optInt("bonusAttackLimit", 0);
					stand.put(m.getString("tag"), new int[] { attacks, max });
				}
			}
		}
		RaidTeilnahme t = new RaidTeilnahme();
		for (String tag : mitgliederTags) {
			int[] s = stand.get(tag);
			if (s == null) {
				t.nichtDabei.add(tag);
			} else if (s[0] < s[1]) {
				t.offen.put(tag, s);
			}
		}
		return t;
	}

	/**
	 * Baut die Raid-Meldung (nicht teilgenommen, in anderem LOST-Clan angegriffen, offene
	 * Angriffe) auf dem Stand, den {@code clan} gerade liefert, samt der Kickpunkte, die ein
	 * KICKPOINT-Event dafür vergäbe. Vergibt selbst nichts.
	 *
	 * @throws IllegalStateException wenn die Raid-Daten dieses oder eines anderen LOST-Clans
	 *                               fehlen (API-Ausfall) - lieber wiederholen als falsch strafen
	 */
	private RaidTeilnahmeErgebnis baueRaidTeilnahme(Clan clan, boolean isRaidActive) {
		ArrayList<Player> raidMembers = clan.getRaidMemberList();
		// Ohne echte Raid-Daten wäre die Teilnehmerliste leer und JEDES Mitglied gälte als
		// „nicht teilgenommen“ (bei KICKPOINT: Strafe für den ganzen Clan). Werfen → Wiederholung.
		if (raidDatenFehlen(clan.getRaidJsonFull())) {
			throw new IllegalStateException("Raid-Daten für " + clan.getTag() + " nicht abrufbar (API-Ausfall)");
		}
		ArrayList<Player> dbMembers = clan.getPlayersDB();

		StringBuilder message = new StringBuilder();
		message.append("## Raid Weekend - ");

		boolean ended = !(isRaidActive && getDurationUntilEnd() > 0);
		// Show time remaining if raid is active, or "ended" if not (like CW)
		if (isRaidActive && getDurationUntilEnd() > 0) {
			int secondsLeft = (int) (getDurationUntilEnd() / 1000);
			int minutesLeft = secondsLeft / 60;
			int hoursLeft = minutesLeft / 60;

			secondsLeft = secondsLeft % 60;
			minutesLeft = minutesLeft % 60;

			if (hoursLeft > 0) {
				message.append(" **").append(hoursLeft).append("h**");
			}
			if (minutesLeft > 0) {
				message.append(" **").append(minutesLeft).append("m**");
			}
			if (secondsLeft > 0) {
				message.append(" **").append(secondsLeft).append("s**");
			}
			message.append(" verbleibend\n");
		} else {
			message.append("**Raid beendet.**\n");
		}
		message.append("\n");

		boolean hasMissedAttacks = false;
		ArrayList<RaidKickpunkt> kickpunkte = new ArrayList<>();

		// Pflichtige Mitglieder: ohne versteckte Vize und ohne Abgemeldete (ohne Pings)
		ArrayList<Player> pflichtig = new ArrayList<>();
		for (Player dbPlayer : dbMembers) {
			if (dbPlayer.isHiddenColeader()) {
				continue;
			}
			MemberSignoff signoff = new MemberSignoff(dbPlayer.getTag());
			if (signoff.isActive() && !signoff.isReceivePings()) {
				continue;
			}
			pflichtig.add(dbPlayer);
		}
		ArrayList<String> pflichtTags = new ArrayList<>();
		for (Player p : pflichtig) {
			pflichtTags.add(p.getTag());
		}
		RaidTeilnahme teilnahme = raidTeilnahmeAuswerten(pflichtTags, clan.getRaidJsonFull());

		ArrayList<Player> notDone = new ArrayList<>();
		ArrayList<Player> notFinished = new ArrayList<>();
		for (Player dbPlayer : pflichtig) {
			if (teilnahme.nichtDabei.contains(dbPlayer.getTag())) {
				notDone.add(dbPlayer);
			} else if (teilnahme.offen.containsKey(dbPlayer.getTag())) {
				for (Player raidPlayer : raidMembers) {
					if (raidPlayer.getTag().equals(dbPlayer.getTag())) {
						notFinished.add(raidPlayer);
						break;
					}
				}
			}
		}

		// Check if players not in current raid are raiding in other clans
		if (!notDone.isEmpty()) {
			ArrayList<String> allClantags = DBManager.getAllClans();
			ArrayList<Clan> allClans = new ArrayList<>();
			for (String s : allClantags) {
				Clan c = new Clan(s);
				c.getRaidMemberList(); // load from API
				// Fehlt die Antwort eines anderen LOST-Clans, sähe aus wie „hat nirgends
				// geraidet“, wer dort angegriffen hat. Lieber wiederholen als falsch strafen.
				if (raidDatenFehlen(c.getRaidJsonFull())) {
					throw new IllegalStateException("Raid-Daten für " + s + " nicht abrufbar (API-Ausfall)");
				}
				allClans.add(c);
			}
			for (int i = 0; i < notDone.size(); i++) {
				Player p = notDone.get(i);
				for (Clan c : allClans) {
					ArrayList<Player> raidMemberList = c.getRaidMemberList();
					for (Player t : raidMemberList) {
						if (t.getTag().equals(p.getTag())) {
							if (!message.toString().contains("In")) {
								message.append("### In einem anderen Lost-Clan angegriffen:\n");
							}
							message.append(t.getNameAPI()).append(" in ").append(c.getNameDB()).append(": ")
									.append(t.getCurrentRaidAttacks()).append("/")
									.append(t.getCurrentRaidAttackLimit() + t.getCurrentRaidbonusAttackLimit())
									.append("\n");
							hasMissedAttacks = true;
							notDone.remove(p);
							i--;
							break;
						}
					}
				}
			}
		}

		// Report players who didn't raid at all
		if (!notDone.isEmpty()) {
			if (!message.toString().contains("icht angegriffen")) {
				message.append("### Nicht angegriffen:\n");
			}
			for (Player p : notDone) {
				hasMissedAttacks = true;
				message.append(p.getNameAPI());
				if (p.getUser() != null && !ended) {
					message.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				message.append("\n");

				kickpunkte.add(new RaidKickpunkt(p, "Raid nicht teilgenommen", "nicht teilgenommen"));
			}
		}

		// Report players who didn't finish their attacks
		if (!notFinished.isEmpty()) {
			if (!message.toString().contains("Angriffe")) {
				message.append("### Noch offene Angriffe:\n");
			}
			for (Player p : notFinished) {
				hasMissedAttacks = true;
				int[] s = teilnahme.offen.get(p.getTag());
				int attacks = s[0];
				int maxAttacks = s[1];
				message.append(p.getNameAPI());
				if (p.getUser() != null) {
					message.append(" (<@").append(p.getUser().getUserID()).append(">)");
				}
				message.append(": ").append(attacks).append("/").append(maxAttacks).append("\n");

				kickpunkte.add(new RaidKickpunkt(p, "Raid Angriffe verpasst (" + attacks + "/" + maxAttacks + ")",
						attacks + "/" + maxAttacks + " Angriffe"));
			}
		}

		return new RaidTeilnahmeErgebnis(message.toString(), hasMissedAttacks, kickpunkte);
	}

	/** Hinweis unter der sofortigen Raid-Meldung eines Kickpunkt-Events, bis die Nachprüfung lief. */
	static final String RAID_VORLAEUFIG_HINWEIS = "\n*Vorläufig – Kickpunkte werden erst nach der Überprüfung in 5 Minuten vergeben.*";

	/**
	 * Raid-Ende bei einem Kickpunkt-Event: Meldung sofort, Kickpunkte erst in der
	 * Nachprüfung (siehe {@link #raidNachpruefen}).
	 */
	private void raidTeilnahmeMitNachpruefung(Clan clan, RaidTeilnahmeErgebnis ergebnis) {
		if (!ergebnis.hasMissedAttacks) {
			// Später kann es nur besser werden (Angriffe kommen dazu, keine weg) - nichts zu prüfen
			System.out.println("Raid participation for clan " + clan.getTag() + " (event " + getId()
					+ "): alle haben angegriffen, keine Nachprüfung nötig");
			return;
		}

		JSONObject raid = clan.getRaidJsonFull().getJSONArray("items").getJSONObject(0);
		String raidStart = raid.optString("startTime", "");
		String raidEnde = raid.optString("endTime", "");

		// Höchstens eine Nachprüfung je Event und Raid - auch wenn der Lauf wiederholt wird
		if (!raidAuswertungBeanspruchen("plan", getId(), raidStart, raidEnde)) {
			System.out.println("Raid participation verification for event " + getId() + " (Raid " + raidStart
					+ " bis " + raidEnde + ") ist schon eingeplant, dieser Lauf tut nichts");
			return;
		}

		Message sentMessage = sendMessageToChannelAndReturn(
				truncateForDiscord(ergebnis.message, RAID_VORLAEUFIG_HINWEIS));
		RaidNachpruefung np = new RaidNachpruefung(true, this, clan.getTag(),
				sentMessage != null ? sentMessage.getIdLong() : null, getChannelID(), ergebnis.message, raidStart,
				raidEnde, 0, 0, 0, true);
		scheduleRaidVerification(np, 0);
	}
	/** Liest den Text einer benutzerdefinierten Nachricht aus den gespeicherten Aktionswerten. */
	static String parseCustomMessage(String customMessageJson) {
		if (customMessageJson == null || customMessageJson.isEmpty()) {
			return "";
		}
		try {
			ObjectMapper mapper = new ObjectMapper();
			java.util.Map<String, String> messageMap = mapper.readValue(customMessageJson,
					new TypeReference<java.util.HashMap<String, String>>() {
					});
			return messageMap.getOrDefault("message", "");
		} catch (JsonProcessingException e) {
			System.err.println("Error parsing custom message: " + e.getMessage());
			return "";
		}
	}

	/**
	 * Baut die Nachricht: Kopf ("## ... - "), dann Restzeit (bei Dauer &gt; 0) oder der
	 * Endetext, dann der eigene Text. Ohne Kopf nur der eigene Text.
	 */
	static String buildCustomMessage(String kopf, boolean laeuftNoch, long durationUntilEndMs, String endeText,
			String customMessage) {
		StringBuilder message = new StringBuilder();
		if (kopf != null) {
			message.append(kopf);
			if (laeuftNoch && durationUntilEndMs == -1) {
				// Auslöser „start“ (nur bei CW möglich): der Krieg hat gerade begonnen.
				// Bis 21.11.2026 stand hier der Endetext, also „Krieg beendet.“ zum Kriegsbeginn.
				message.append("**Krieg gestartet.**\n\n");
			} else if (laeuftNoch && durationUntilEndMs > 0) {
				int secondsLeft = (int) (durationUntilEndMs / 1000);
				int minutesLeft = secondsLeft / 60;
				int hoursLeft = minutesLeft / 60;

				secondsLeft = secondsLeft % 60;
				minutesLeft = minutesLeft % 60;

				if (hoursLeft > 0) {
					message.append("**").append(hoursLeft).append("h** ");
				}
				if (minutesLeft > 0) {
					message.append("**").append(minutesLeft).append("m** ");
				}
				if (secondsLeft > 0) {
					message.append("**").append(secondsLeft).append("s** ");
				}
				message.append("verbleibend\n\n");
			} else {
				message.append(endeText).append("\n\n");
			}
		}
		message.append(customMessage);
		return message.toString();
	}

	private String loadCustomMessage() {
		return parseCustomMessage(DBUtil.getValueFromSQL("SELECT actionvalues FROM listening_events WHERE id = ?",
				String.class, getId()));
	}

	private void handleRaidCustomMessage(boolean isRaidActive) {
		sendMessageToChannel(buildCustomMessage("## Raid - ", isRaidActive, getDurationUntilEnd(),
				"**Raid beendet.**", loadCustomMessage()));
	}

	/**
	 * Clanname für Meldungsköpfe, ohne dass ein Ausfall von {@code /clans/{tag}} die
	 * Meldung kippt: zuerst aus den schon vorliegenden Kriegsdaten, dann aus der API,
	 * dann aus der Datenbank, zuletzt der Tag. {@link Clan#getNameAPI()} wirft bei
	 * fehlender Antwort eine NullPointerException.
	 *
	 * @param kriegsSeite die eigene Seite aus den Kriegsdaten ({@code clan}), darf null sein
	 */
	static String clanName(Clan clan, org.json.JSONObject kriegsSeite) {
		String name = kriegsSeite != null ? kriegsSeite.optString("name", "") : "";
		if (!name.isEmpty()) {
			return name;
		}
		try {
			name = clan.getNameAPI();
		} catch (final RuntimeException e) {
			name = null;
		}
		if (name != null && !name.isEmpty()) {
			return name;
		}
		String db = clan.getDisplayName();
		return db != null ? db : clan.getTag();
	}

	/**
	 * Eigene Nachricht für alle Nicht-Raid-Typen. Bei CW/CWL mit Kriegskopf wie die
	 * anderen Kriegsmeldungen; Dauer 0 heißt: Ereignis am Ende.
	 */
	private void handleCustomMessage(Clan clan, LISTENINGTYPE type) {
		String text = loadCustomMessage();
		if (text.isBlank()) {
			System.err.println("Custom message event " + getId() + " has no message text - nothing to post");
			return;
		}
		String kopf;
		String ende;
		switch (type) {
			case CW -> {
				kopf = "## " + clanName(clan, null) + " Clankrieg - ";
				ende = "**Krieg beendet.**";
			}
			case CWLDAY -> {
				kopf = "## " + clanName(clan, null) + " CWL - ";
				ende = "**Kriegstag beendet.**";
			}
			case CS -> {
				kopf = "## Clan Games - " + clan.getInfoString() + "\n";
				ende = "**Clan Games beendet.**";
			}
			default -> {
				kopf = null;
				ende = "";
			}
		}
		sendMessageToChannel(buildCustomMessage(kopf, true, getDurationUntilEnd(), ende, text));
	}

	/**
	 * Helper class to store a single raid district violation (player to penalize)
	 */
	private static class RaidDistrictFail {
		Player player;
		String districtName;
		int totalAttacks;
		int attacks;
		int threshold;

		RaidDistrictFail(Player player, String districtName, int totalAttacks, int attacks, int threshold) {
			this.player = player;
			this.districtName = districtName;
			this.totalAttacks = totalAttacks;
			this.attacks = attacks;
			this.threshold = threshold;
		}

		/** Description used when the event has no kickpoint reason configured. */
		String describe() {
			return "Zu viele Angriffe auf " + districtName + " (" + attacks + "/" + threshold + ")";
		}

		/** Suffix appended to the configured kickpoint reason, see addKickpointForPlayer. */
		String detail() {
			return districtName + " " + totalAttacks + "/" + threshold + ", davon " + attacks + " selbst";
		}
	}

	/**
	 * Helper class to store the raid district analysis result
	 */
	private static class RaidDistrictAnalysisResult {
		String message;
		boolean hasFails;
		ArrayList<RaidDistrictFail> penalizedPlayers;

		RaidDistrictAnalysisResult(String message, boolean hasFails, ArrayList<RaidDistrictFail> penalizedPlayers) {
			this.message = message;
			this.hasFails = hasFails;
			this.penalizedPlayers = penalizedPlayers;
		}
	}

	/**
	 * Builds the raid district analysis from the raid attackLog. Does NOT add
	 * kickpoints itself - candidates are collected in the result so they can be
	 * processed after the 5-minute verification.
	 *
	 * @return the analysis result, or null if no usable raid data is available
	 */
	@SuppressWarnings("null")
	private RaidDistrictAnalysisResult buildRaidDistrictAnalysisResult(Clan clan, int capitalPeakMax,
			int otherDistrictsMax, int penalizeBoth, boolean shouldAddKickpoints) {

		org.json.JSONObject raidJson = clan.getRaidJsonFull();
		org.json.JSONArray items = raidJson.getJSONArray("items");
		if (items.length() == 0) {
			return null;
		}

		org.json.JSONObject currentRaid = items.getJSONObject(0);

		// Check if attackLog exists
		if (!currentRaid.has("attackLog") || currentRaid.isNull("attackLog")) {
			return null;
		}

		org.json.JSONArray attackLog = currentRaid.getJSONArray("attackLog");

		StringBuilder message = new StringBuilder();
		message.append("## Raidfails - District-Analyse\n\n");

		boolean hasFails = false;
		ArrayList<RaidDistrictFail> penalizedPlayers = new ArrayList<>();

		// Process each defender (enemy clan) in the attack log
		for (int i = 0; i < attackLog.length(); i++) {
			org.json.JSONObject defenderEntry = attackLog.getJSONObject(i);

			if (!defenderEntry.has("districts") || defenderEntry.isNull("districts")) {
				continue;
			}

			org.json.JSONArray districts = defenderEntry.getJSONArray("districts");

			// Process each district
			for (int j = 0; j < districts.length(); j++) {
				org.json.JSONObject district = districts.getJSONObject(j);
				String districtName = district.getString("name");

				if (!district.has("attacks") || district.isNull("attacks")) {
					continue;
				}

				org.json.JSONArray attacks = district.getJSONArray("attacks");
				int totalAttacks = attacks.length();

				// Determine threshold based on district name
				int threshold = districtName.equals("Capital Peak") ? capitalPeakMax : otherDistrictsMax;

				if (totalAttacks <= threshold) {
					continue;
				}

				hasFails = true;

				// Count attacks per player
				java.util.Map<String, Integer> attacksByPlayer = new java.util.HashMap<>();
				java.util.Map<String, String> playerNames = new java.util.HashMap<>();

				for (int k = 0; k < attacks.length(); k++) {
					org.json.JSONObject attack = attacks.getJSONObject(k);
					org.json.JSONObject attacker = attack.getJSONObject("attacker");
					String attackerTag = attacker.getString("tag");
					String attackerName = attacker.getString("name");

					attacksByPlayer.put(attackerTag, attacksByPlayer.getOrDefault(attackerTag, 0) + 1);
					playerNames.put(attackerTag, attackerName);
				}

				// Find max attacks
				int maxAttacks = attacksByPlayer.values().stream().max(Integer::compareTo).orElse(0);

				// Find players with max attacks
				java.util.List<String> topAttackers = new java.util.ArrayList<>();
				for (java.util.Map.Entry<String, Integer> entry : attacksByPlayer.entrySet()) {
					if (entry.getValue() == maxAttacks) {
						topAttackers.add(entry.getKey());
					}
				}

				message.append("### ").append(districtName).append("\n");
				message.append("**Schwellenwert:** ").append(threshold).append(" – **Tatsächliche Angriffe:** ")
						.append(totalAttacks).append("\n");

				if (!shouldAddKickpoints) {
					// Info mode - show all attackers on the over-attacked district
					message.append("**Alle Angreifer auf diesem Distrikt:**\n");
					for (java.util.Map.Entry<String, Integer> entry : attacksByPlayer.entrySet()) {
						String tag = entry.getKey();
						int playerAttacks = entry.getValue();
						String name = playerNames.get(tag);
						message.append("- ").append(name).append(": ").append(playerAttacks).append(" Angriffe");

						// Try to find discord user
						try {
							Player p = new Player(tag);
							if (p.getUser() != null) {
								message.append(" (<@").append(p.getUser().getUserID()).append(">)");
							}
						} catch (Exception e) {
							// Player might not be in database
						}
						message.append("\n");
					}
				} else if (topAttackers.size() > 1 && penalizeBoth == 2) {
					// Multiple players tied and penalizeBoth is 2 (No) - skip penalizing
					message.append("**Mehrere Spieler mit gleicher Anzahl an Angriffen (").append(maxAttacks)
							.append("), keine Bestrafung gemäß Einstellung.**\n");
					for (String tag : topAttackers) {
						String name = playerNames.get(tag);
						message.append("- ").append(name).append(": ").append(maxAttacks).append(" Angriffe");
						try {
							Player p = new Player(tag);
							if (p.getUser() != null) {
								message.append(" (<@").append(p.getUser().getUserID()).append(">)");
							}
						} catch (Exception e) {
							// Player might not be in database
						}
						message.append("\n");
					}
				} else {
					// Penalize all top attackers (kickpoints are added after verification)
					message.append("**Bestrafte Spieler (").append(maxAttacks).append(" Angriffe):**\n");
					for (String tag : topAttackers) {
						String name = playerNames.get(tag);
						message.append("- ").append(name);

						try {
							Player p = new Player(tag);
							if (p.getUser() != null) {
								message.append(" (<@").append(p.getUser().getUserID()).append(">)");
							}
							// A player the kickpoint cannot be booked on would otherwise be
							// listed as penalized while nothing happens for them
							KickpointTarget target = resolveKickpointTarget(p);
							if (target.isSkipped()) {
								message.append(" - **kein Kickpunkt:** ").append(target.skipReason);
							} else {
								penalizedPlayers
										.add(new RaidDistrictFail(p, districtName, totalAttacks, maxAttacks, threshold));
							}
						} catch (Exception e) {
							message.append(" (nicht in Datenbank gefunden)");
						}
						message.append("\n");
					}
				}
				message.append("\n");
			}
		}

		return new RaidDistrictAnalysisResult(message.toString(), hasFails, penalizedPlayers);
	}

	/**
	 * Truncates a message to fit into a single Discord message (2000 char limit)
	 * so it can be posted and later edited during verification.
	 */
	static String truncateForDiscord(String message) {
		return truncateForDiscord(message, "");
	}

	/**
	 * Truncates a message to fit into a single Discord message (2000 char limit).
	 * The footer (e.g. verification status notes) is always kept - only the body
	 * is shortened.
	 */
	static String truncateForDiscord(String message, String footer) {
		if (message.length() + footer.length() <= 1900) {
			return message + footer;
		}
		String marker = "\n*… gekürzt*";
		int bodyLimit = 1900 - footer.length() - marker.length();
		return message.substring(0, bodyLimit) + marker + footer;
	}

	private void handleRaidDistrictAnalysis(Clan clan, int capitalPeakMax, int otherDistrictsMax, int penalizeBoth) {
		try {
			// Determine if we should add kickpoints based on configured kickpoint reason
			boolean shouldAddKickpoints = false;
			for (ActionValue av : getActionValues()) {
				if (av.getSaved() == ActionValue.kind.reason && av.getReason() != null) {
					shouldAddKickpoints = true;
					break;
				}
			}

			RaidDistrictAnalysisResult result = buildRaidDistrictAnalysisResult(clan, capitalPeakMax,
					otherDistrictsMax, penalizeBoth, shouldAddKickpoints);
			if (result == null) {
				return;
			}

			// Capture start and end of the analyzed raid to make sure the verification
			// still looks at the same raid
			org.json.JSONObject currentRaid = clan.getRaidJsonFull().getJSONArray("items").getJSONObject(0);
			final String raidStartTimeStr = currentRaid.optString("startTime", "");
			final String raidEndTimeStr = currentRaid.optString("endTime", "");

			// Höchstens eine Nachprüfung je Event und Raid - auch wenn der Lauf wiederholt wird
			if (!raidAuswertungBeanspruchen("plan", getId(), raidStartTimeStr, raidEndTimeStr)) {
				System.out.println("Raid district verification for event " + getId() + " (Raid " + raidStartTimeStr
						+ " bis " + raidEndTimeStr + ") ist schon eingeplant, dieser Lauf tut nichts");
				return;
			}

			// Post immediately if there are fails; the verification can still post a new
			// message if fails only show up in the fresh data (API cache at raid end)
			Message sentMessage = null;
			if (result.hasFails) {
				sentMessage = sendMessageToChannelAndReturn(truncateForDiscord(result.message));
			}

			// Schedule the delayed verification (kickpoints only after verification).
			// The first check runs after 5 minutes because attacks can still resolve for
			// up to ~3 minutes past the raid end.
			RaidNachpruefung np = new RaidNachpruefung(false, this, clan.getTag(),
					sentMessage != null ? sentMessage.getIdLong() : null, getChannelID(), result.message,
					raidStartTimeStr, raidEndTimeStr, capitalPeakMax, otherDistrictsMax, penalizeBoth,
					shouldAddKickpoints);
			scheduleRaidVerification(np, 0);
		} catch (JSONException e) {
			System.err.println("Error analyzing raid districts: " + e.getMessage());
		}
	}

	/**
	 * Delays in minutes between the raid end and each verification attempt. The
	 * first attempt is never earlier than 5 minutes, because attacks that were
	 * started before the raid ended can still resolve for a few minutes afterwards.
	 * Later attempts exist because the API sometimes keeps reporting the raid as
	 * "ongoing" well past its own end time.
	 */
	static final int[] RAID_VERIFICATION_DELAYS_MINUTES = { 5, 5, 10, 10 };

	/**
	 * Time after the raid's own end time from which no further attacks can land, so
	 * the attack log can be treated as final.
	 */
	static final long RAID_END_GRACE_MS = 5 * 60 * 1000L;

	/**
	 * Eine eingeplante Raid-Nachprüfung. Dieselbe Bauart für beide Auswertungen: die
	 * Distrikt-Analyse eines RAIDFAILS-Events und die Teilnahme (nicht teilgenommen /
	 * Angriffe offen) eines KICKPOINT-Events. Beide prüfen erst, ob die frischen Daten
	 * zum selben Raid gehören und endgültig sind, und vergeben erst dann Kickpunkte.
	 */
	private static final class RaidNachpruefung {
		/** true = Teilnahme/Angriffe (KICKPOINT), false = Distrikte (RAIDFAILS) */
		final boolean teilnahme;
		final ListeningEvent event;
		final String clanTag;
		final Long messageId;
		final String channelId;
		final String originalMessage;
		final String raidStartTimeStr;
		final String raidEndTimeStr;
		final int capitalPeakMax;
		final int otherDistrictsMax;
		final int penalizeBoth;
		final boolean shouldAddKickpoints;

		RaidNachpruefung(boolean teilnahme, ListeningEvent event, String clanTag, Long messageId, String channelId,
				String originalMessage, String raidStartTimeStr, String raidEndTimeStr, int capitalPeakMax,
				int otherDistrictsMax, int penalizeBoth, boolean shouldAddKickpoints) {
			this.teilnahme = teilnahme;
			this.event = event;
			this.clanTag = clanTag;
			this.messageId = messageId;
			this.channelId = channelId;
			this.originalMessage = originalMessage;
			this.raidStartTimeStr = raidStartTimeStr;
			this.raidEndTimeStr = raidEndTimeStr;
			this.capitalPeakMax = capitalPeakMax;
			this.otherDistrictsMax = otherDistrictsMax;
			this.penalizeBoth = penalizeBoth;
			this.shouldAddKickpoints = shouldAddKickpoints;
		}

		/** Name im Journal; lostmanager-neustart.sh sucht "Scheduled/Completed ... verification for clan #". */
		String art() {
			return teilnahme ? "raid participation" : "raid district";
		}
	}

	/**
	 * Merkt sich, welche Raid-Auswertung je Event und Raid schon eingeplant bzw. vergeben
	 * ist. Kickpunkte dürfen je Spieler und Raid nur einmal entstehen; ein wiederholter
	 * Lauf (Retry in Bot.executeEventWithRetry, doppelt eingeplantes Event) darf keine
	 * zweite Nachprüfung und keine zweite Vergabe auslösen. Lebt nur im Speicher - wie die
	 * Nachprüfung selbst.
	 */
	private static final java.util.Set<String> RAID_AUSWERTUNG_BEANSPRUCHT = java.util.concurrent.ConcurrentHashMap
			.newKeySet();

	/**
	 * @param schritt "plan" (Nachprüfung einplanen) oder "vergabe" (Kickpunkte vergeben)
	 * @return true genau beim ersten Aufruf für diesen Schritt, dieses Event und diesen Raid
	 */
	static boolean raidAuswertungBeanspruchen(String schritt, Long eventId, String raidStart, String raidEnde) {
		return RAID_AUSWERTUNG_BEANSPRUCHT.add(schritt + "|" + eventId + "|" + raidStart + "|" + raidEnde);
	}

	/** Was mit einem frisch geholten Raid-Stand in der Nachprüfung geschieht. */
	enum RaidPruefEntscheid {
		/** Selber Raid, endgültig - auswerten und Kickpunkte vergeben. */
		AUSWERTEN,
		/** Noch nicht verlässlich, es bleiben Versuche. */
		WIEDERHOLEN,
		/** Noch nicht verlässlich, keine Versuche mehr. */
		AUFGEBEN
	}

	/** Entscheidung samt der Größen, die sie begründen (fürs Journal). */
	record RaidPruefung(RaidPruefEntscheid entscheid, String state, String startTime, String endTime,
			boolean sameRaid, boolean overByClock) {
	}

	/**
	 * Reine Entscheidung der Raid-Nachprüfung. Verlässlich ist ein Stand, wenn er zum
	 * selben Raid gehört (Start- und Endzeit wie beim Feuern; eine leere erwartete Zeit
	 * wird nicht verglichen) und endgültig ist: die API meldet "ended", oder die Uhr steht
	 * mindestens {@link #RAID_END_GRACE_MS} hinter dem Raid-Ende - die API kippt "state"
	 * erst mit ihrer eigenen Auffrischung, die weit hinter dem Ende liegen kann.
	 *
	 * @param versuchNr 1-basiert
	 */
	static RaidPruefung raidPruefEntscheid(JSONObject frisch, String erwarteterStart, String erwartetesEnde,
			long jetzt, int versuchNr, int versuche) {
		JSONObject raid = null;
		org.json.JSONArray items = frisch == null ? null : frisch.optJSONArray("items");
		if (items != null && items.length() > 0) {
			raid = items.optJSONObject(0);
		}
		String state = raid == null ? "" : raid.optString("state", "");
		String startTime = raid == null ? "" : raid.optString("startTime", "");
		String endTime = raid == null ? "" : raid.optString("endTime", "");

		// Eine leere Endzeit ist die Ersatzantwort bei API-Ausfall und nie verlässlich
		boolean sameRaid = !endTime.isEmpty()
				&& (erwartetesEnde == null || erwartetesEnde.isEmpty() || endTime.equals(erwartetesEnde))
				&& (erwarteterStart == null || erwarteterStart.isEmpty() || startTime.equals(erwarteterStart));
		Long endMillis = parseRaidEndTime(endTime);
		boolean overByClock = endMillis != null && jetzt >= endMillis + RAID_END_GRACE_MS;

		RaidPruefEntscheid e;
		if (sameRaid && (state.equals("ended") || overByClock)) {
			e = RaidPruefEntscheid.AUSWERTEN;
		} else if (versuchNr < versuche) {
			e = RaidPruefEntscheid.WIEDERHOLEN;
		} else {
			e = RaidPruefEntscheid.AUFGEBEN;
		}
		return new RaidPruefung(e, state, startTime, endTime, sameRaid, overByClock);
	}

	/**
	 * Ob ein Raid-Event zum Raid-Ende (Dauer 0) noch feuern darf, obwohl die API den Raid
	 * schon als "ended" meldet: ja, wenn das gemeldete Ende zur Feuerzeit gehört. Ohne das
	 * fiel die Endauswertung still aus (condition_gone), sobald die API um 07:00:00 schon
	 * umgeschaltet hatte. Raid-Enden liegen eine Woche auseinander; eine Stunde Spielraum
	 * trennt "dieser Raid" sicher von "der letzte".
	 *
	 * @param apiEndMillis Ende des Raids laut API, null wenn unbekannt
	 * @param fireTarget   berechnete Feuerzeit des Events (bei Dauer 0 = erwartetes Ende)
	 */
	public static boolean raidEndauswertungZulassen(long durationUntilEnd, Long apiEndMillis, long fireTarget) {
		if (durationUntilEnd > 0 || apiEndMillis == null) {
			return false;
		}
		return Math.abs(apiEndMillis - (fireTarget + durationUntilEnd)) <= RAID_GLEICHES_ENDE_TOLERANZ_MS;
	}

	static final long RAID_GLEICHES_ENDE_TOLERANZ_MS = 60 * 60 * 1000L;

	/**
	 * Schedules attempt number {@code attempt} of a raid verification. Each attempt
	 * either finishes the verification or schedules the next one.
	 */
	private void scheduleRaidVerification(RaidNachpruefung np, int attempt) {
		if (attempt >= RAID_VERIFICATION_DELAYS_MINUTES.length) {
			return;
		}

		int delayMinutes = RAID_VERIFICATION_DELAYS_MINUTES[attempt];

		lostmanager.Bot.activeVerificationTasks.incrementAndGet();
		ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
		scheduler.schedule(() -> {
			try {
				raidNachpruefen(np, attempt);
			} catch (Exception e) {
				System.err.println("Error in " + np.art() + " verification for clan " + np.clanTag + ": "
						+ e.getMessage());
			} finally {
				lostmanager.Bot.activeVerificationTasks.decrementAndGet();
				scheduler.shutdown();
			}
		}, delayMinutes, TimeUnit.MINUTES);

		System.out.println("Scheduled " + np.art() + " verification attempt " + (attempt + 1) + "/"
				+ RAID_VERIFICATION_DELAYS_MINUTES.length + " for clan " + np.clanTag + " in " + delayMinutes
				+ " minutes");
	}

	/**
	 * Parses a raid end time as reported by the API.
	 *
	 * @return the end time in epoch millis, or null if it cannot be parsed
	 */
	static Long parseRaidEndTime(String endTimeStr) {
		if (endTimeStr == null || endTimeStr.isEmpty()) {
			return null;
		}
		try {
			DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
					.withZone(ZoneOffset.UTC);
			return Instant.from(formatter.parse(endTimeStr)).toEpochMilli();
		} catch (Exception e) {
			System.err.println("Could not parse raid end time '" + endTimeStr + "': " + e.getMessage());
			return null;
		}
	}

	/** Ergebnis einer Auswertung auf frischen Daten, gleich für Distrikte und Teilnahme. */
	private record RaidAuswertung(String message, boolean hasFails, java.util.List<RaidKickpunkt> kickpunkte) {
	}

	/**
	 * Wertet den frischen Stand aus. Kickpunkte nur, wenn das Event welche vergibt:
	 * RAIDFAILS mit Grund für Distrikte, KICKPOINT für Teilnahme/Angriffe.
	 *
	 * @return null, wenn der Stand keine auswertbaren Distrikt-Daten enthält
	 */
	private RaidAuswertung raidAuswerten(RaidNachpruefung np, Clan clan) {
		if (np.teilnahme) {
			RaidTeilnahmeErgebnis t = baueRaidTeilnahme(clan, false);
			boolean vergeben = np.event.getActionType() == ACTIONTYPE.KICKPOINT;
			return new RaidAuswertung(t.message, t.hasMissedAttacks,
					vergeben ? t.kickpunkte : java.util.List.of());
		}
		RaidDistrictAnalysisResult result = buildRaidDistrictAnalysisResult(clan, np.capitalPeakMax,
				np.otherDistrictsMax, np.penalizeBoth, np.shouldAddKickpoints);
		if (result == null) {
			return null;
		}
		ArrayList<RaidKickpunkt> kickpunkte = new ArrayList<>();
		if (np.shouldAddKickpoints && result.hasFails && np.event.getActionType() == ACTIONTYPE.RAIDFAILS) {
			for (RaidDistrictFail fail : result.penalizedPlayers) {
				kickpunkte.add(new RaidKickpunkt(fail.player, fail.describe(), fail.detail()));
			}
		}
		return new RaidAuswertung(result.message, result.hasFails, kickpunkte);
	}

	/**
	 * Die Raid-Nachprüfung (5 min nach Raid-Ende, bis zu vier Versuche): holt frische
	 * Daten, prüft, ob sie zum selben Raid gehören und endgültig sind, aktualisiert (oder
	 * postet) die Meldung und vergibt erst dann die Kickpunkte - genau einmal.
	 */
	private void raidNachpruefen(RaidNachpruefung np, int attempt) {
		int attemptNumber = attempt + 1;
		int totalAttempts = RAID_VERIFICATION_DELAYS_MINUTES.length;
		System.out.println("Starting " + np.art() + " verification attempt " + attemptNumber + "/" + totalAttempts
				+ " for clan " + np.clanTag);

		Clan clan = new Clan(np.clanTag);
		RaidPruefung pruefung = raidPruefEntscheid(clan.getRaidJsonFull(), np.raidStartTimeStr, np.raidEndTimeStr,
				System.currentTimeMillis(), attemptNumber, totalAttempts);

		String kopf = np.teilnahme ? "Raid participation" : "Raid district";
		System.out.println(kopf + " verification for clan "
				+ np.clanTag + " (attempt " + attemptNumber + "/" + totalAttempts + "): state='" + pruefung.state()
				+ "', startTime='" + pruefung.startTime() + "', endTime='" + pruefung.endTime()
				+ "', expectedStartTime='" + np.raidStartTimeStr + "', expectedEndTime='" + np.raidEndTimeStr
				+ "', sameRaid=" + pruefung.sameRaid() + ", overByClock=" + pruefung.overByClock() + ", reliable="
				+ (pruefung.entscheid() == RaidPruefEntscheid.AUSWERTEN));

		switch (pruefung.entscheid()) {
			case WIEDERHOLEN -> {
				// Try again later - the API often catches up within the next few minutes
				raidNochmal(np, attemptNumber, "\n*Daten noch nicht bestätigt - weitere Überprüfung läuft*");
				return;
			}
			case AUFGEBEN -> {
				if (np.teilnahme) {
					if (np.messageId != null) {
						editMessageInChannel(np.channelId, np.messageId, truncateForDiscord(np.originalMessage,
								"\n*Daten sind nicht zuverlässig - keine Kickpunkte vergeben*"));
					}
					System.out.println("Completed " + np.art() + " verification for clan " + np.clanTag
							+ " (dataReliable=false, kickpoints=false)");
				} else {
					// All attempts used up - fall back to the data from the raid end if the
					// event is configured to do so
					handleRaidDistrictVerificationGiveUp(np.clanTag, np.messageId, np.channelId, np.event,
							np.originalMessage, np.capitalPeakMax, np.otherDistrictsMax, np.penalizeBoth,
							np.shouldAddKickpoints);
				}
				return;
			}
			case AUSWERTEN -> {
				// weiter unten
			}
		}

		RaidAuswertung auswertung;
		try {
			auswertung = raidAuswerten(np, clan);
		} catch (Exception e) {
			// API-Ausfall bei diesem oder einem anderen LOST-Clan: lieber später nochmal als falsch strafen
			System.err.println(kopf + " verification for clan " + np.clanTag + ": Auswertung fehlgeschlagen ("
					+ e.getMessage() + ")");
			if (attemptNumber < totalAttempts) {
				raidNochmal(np, attemptNumber, "\n*Daten noch nicht abrufbar - weitere Überprüfung läuft*");
			} else {
				if (np.messageId != null) {
					editMessageInChannel(np.channelId, np.messageId, truncateForDiscord(np.originalMessage,
							"\n*Fehler bei der Überprüfung - keine Kickpunkte vergeben.*"));
				}
				System.err.println("Error in " + np.art() + " verification for clan " + np.clanTag
						+ ": alle Versuche fehlgeschlagen, keine Kickpunkte vergeben");
			}
			return;
		}

		if (auswertung == null) {
			System.out.println("Completed " + np.art() + " verification for clan " + np.clanTag
					+ " (keine auswertbaren Daten, kickpoints=false)");
			return;
		}

		String footer = "\n*Daten überprüft (" + attemptNumber + ". Versuch)*";
		if (np.messageId != null) {
			// Update the original message with verified data
			String updatedMessage = auswertung.hasFails()
					? truncateForDiscord(auswertung.message(), footer)
					: (np.teilnahme
							? "## Raid Weekend - **Raid beendet.**\n\nNach Überprüfung haben alle ihre Angriffe gemacht.\n"
							: "## Raidfails - District-Analyse\n\nKeine Verstöße nach Überprüfung gefunden.\n")
							+ footer;
			editMessageInChannel(np.channelId, np.messageId, updatedMessage);
		} else if (auswertung.hasFails()) {
			// Nothing was posted at fire time, but the fresh data shows violations
			sendMessageToChannel(truncateForDiscord(auswertung.message(), footer));
		}

		boolean vergeben = !auswertung.kickpunkte().isEmpty()
				&& raidAuswertungBeanspruchen("vergabe", np.event.getId(), np.raidStartTimeStr, np.raidEndTimeStr);
		if (vergeben) {
			for (RaidKickpunkt k : auswertung.kickpunkte()) {
				addKickpointForPlayer(k.player(), k.reason(), k.detail());
			}
		} else if (!auswertung.kickpunkte().isEmpty()) {
			System.err.println(kopf + " verification for clan " + np.clanTag + ": Kickpunkte für Event "
					+ np.event.getId() + " und diesen Raid wurden schon vergeben, keine zweite Vergabe");
		}

		System.out.println("Completed " + np.art() + " verification for clan " + np.clanTag + " on attempt "
				+ attemptNumber + " (dataReliable=true, kickpoints=" + vergeben + ")");
	}

	/** Vermerk an der Meldung und nächsten Versuch einplanen. */
	private void raidNochmal(RaidNachpruefung np, int naechsterVersuch, String vermerk) {
		if (np.messageId != null) {
			editMessageInChannel(np.channelId, np.messageId, truncateForDiscord(np.originalMessage,
					(np.teilnahme ? RAID_VORLAEUFIG_HINWEIS : "") + vermerk));
		}
		scheduleRaidVerification(np, naechsterVersuch);
	}

	/**
	 * Called when every verification attempt failed to confirm the raid data.
	 * Without the fallback setting nothing happens beyond a note on the message;
	 * with it enabled the kickpoints are handed out based on the analysis made at
	 * raid end.
	 */
	private void handleRaidDistrictVerificationGiveUp(String clanTag, Long messageId, String channelId,
			ListeningEvent event, String originalMessage, int capitalPeakMax, int otherDistrictsMax,
			int penalizeBoth, boolean shouldAddKickpoints) {

		boolean forceKickpoints = event.getFlag(SETTING_RAID_FORCE_KICKPOINTS, false);
		boolean shouldProcessKickpoints = forceKickpoints && shouldAddKickpoints
				&& event.getActionType() == ACTIONTYPE.RAIDFAILS;

		if (!shouldProcessKickpoints) {
			if (messageId != null) {
				editMessageInChannel(channelId, messageId, truncateForDiscord(originalMessage,
						"\n*Daten sind nicht zuverlässig - keine Kickpunkte vergeben*"));
			}
			System.out.println("Completed raid district verification for clan " + clanTag
					+ " (dataReliable=false, kickpoints=false)");
			return;
		}

		// Re-run the analysis on the data as it was at raid end. A fresh Clan instance
		// would fetch the same unverifiable data, so the fire-time result is rebuilt
		// from the already posted message instead.
		Clan clan = new Clan(clanTag);
		RaidDistrictAnalysisResult result = buildRaidDistrictAnalysisResult(clan, capitalPeakMax, otherDistrictsMax,
				penalizeBoth, shouldAddKickpoints);

		if (result == null || !result.hasFails) {
			if (messageId != null) {
				editMessageInChannel(channelId, messageId, truncateForDiscord(originalMessage,
						"\n*Daten sind nicht zuverlässig - keine Kickpunkte vergeben*"));
			}
			System.out.println("Completed raid district verification for clan " + clanTag
					+ " (dataReliable=false, fallback active but no fails found)");
			return;
		}

		if (messageId != null) {
			editMessageInChannel(channelId, messageId, truncateForDiscord(result.message,
					"\n*Daten konnten nicht bestätigt werden - Kickpunkte auf Basis der Daten bei Raid-Ende vergeben (Fallback aktiv)*"));
		}

		for (RaidDistrictFail fail : result.penalizedPlayers) {
			addKickpointForPlayer(fail.player, fail.describe(), fail.detail());
		}

		System.out.println("Completed raid district verification for clan " + clanTag
				+ " (dataReliable=false, kickpoints=true via fallback)");
	}

	/**
	 * Outcome of checking whether an automatic kickpoint can be handed out for a
	 * player: either the clan it would be booked on, or the reason it is skipped.
	 */
	private static class KickpointTarget {
		final String clanTag;
		final String skipReason;

		private KickpointTarget(String clanTag, String skipReason) {
			this.clanTag = clanTag;
			this.skipReason = skipReason;
		}

		static KickpointTarget of(String clanTag) {
			return new KickpointTarget(clanTag, null);
		}

		static KickpointTarget skip(String reason) {
			return new KickpointTarget(null, reason);
		}

		boolean isSkipped() {
			return clanTag == null;
		}
	}

	/**
	 * Resolves the clan an automatic kickpoint for this player would be booked on.
	 * Callers that name their penalized players in a message before the kickpoints
	 * are handed out use this to mark the ones that end up being skipped, instead
	 * of reporting a punishment that silently never happens.
	 */
	private KickpointTarget resolveKickpointTarget(Player player) {
		// Signed off members are exempt from automatic kickpoints
		if (MemberSignoff.isSignedOff(player.getTag())) {
			return KickpointTarget.skip("Spieler ist abgemeldet");
		}

		// Get the event's configured clan
		String eventClanTag = getClanTag();

		// Resolve potential sideclan mappings (belongs_to and belongs_to_2)
		String belongsTo1 = DBUtil.getValueFromSQL("SELECT belongs_to FROM sideclans WHERE clan_tag = ?", String.class,
				eventClanTag);
		String belongsTo2 = DBUtil.getValueFromSQL("SELECT belongs_to_2 FROM sideclans WHERE clan_tag = ?",
				String.class, eventClanTag);

		// Candidate clans in priority order: eventClanTag, belongsTo1, belongsTo2
		String chosenClanTag = null;

		Clan playerClanDB = player.getClanDB();
		if (playerClanDB != null) {
			String playerClanTag = playerClanDB.getTag();

			if (playerClanTag.equals(eventClanTag)) {
				chosenClanTag = eventClanTag;
			} else if (belongsTo1 != null && !belongsTo1.isEmpty() && playerClanTag.equals(belongsTo1)) {
				chosenClanTag = belongsTo1;
			} else if (belongsTo2 != null && !belongsTo2.isEmpty() && playerClanTag.equals(belongsTo2)) {
				chosenClanTag = belongsTo2;
			}
		}

		if (chosenClanTag == null) {
			return KickpointTarget.skip("nicht in der Clan-Datenbank");
		}

		// Verify the chosen clan exists in DB before proceeding
		if (!new Clan(chosenClanTag).ExistsDB()) {
			return KickpointTarget.skip("Clan " + chosenClanTag + " nicht in der Datenbank");
		}

		return KickpointTarget.of(chosenClanTag);
	}

	private void addKickpointForPlayer(Player player, String reason) {
		addKickpointForPlayer(player, reason, null);
	}

	/**
	 * @param reason description used when the event has no kickpoint reason
	 *               configured
	 * @param detail short description of the concrete violation. A configured
	 *               kickpoint reason replaces {@code reason} entirely, so without
	 *               this the stored description would no longer say which violation
	 *               an event covering several of them actually punished - the raid
	 *               event hands out kickpoints both for missing the raid and for
	 *               leaving attacks open.
	 */
	private void addKickpointForPlayer(Player player, String reason, String detail) {
		// Ein Fehler bei EINEM Spieler (API-Ausfall beim Clannamen, Discord, DB) darf die Schleife
		// des Aufrufers nicht abbrechen – sonst gingen alle folgenden Spieler straffrei aus.
		try {
			kickpunktVergeben(player, reason, detail);
		} catch (Exception e) {
			System.err.println("Error: Kickpunkt für " + (player != null ? player.getTag() : "?") + " (Event "
					+ getId() + ") fehlgeschlagen, übrige Spieler werden weiter geprüft: " + e);
		}
	}

	private void kickpunktVergeben(Player player, String reason, String detail) {
		KickpointTarget target = resolveKickpointTarget(player);
		if (target.isSkipped()) {
			System.out.println("Skipping automatic kickpoint for player " + player.getTag() + " - "
					+ target.skipReason + " (event clan: " + getClanTag() + ")");
			return;
		}

		// Get kickpoint reason from action values if specified
		KickpointReason kpReason = null;
		for (ActionValue av : getActionValues()) {
			if (av.getSaved() == ActionValue.kind.reason) {
				kpReason = av.getReason();
				break;
			}
		}

		int amount = 1; // Default
		if (kpReason != null && kpReason.Exists()) {
			amount = (int) kpReason.getAmount();
			reason = kpReason.getName();
			if (detail != null && !detail.isEmpty()) {
				reason = reason + " (" + detail + ")";
			}
		}

		// kickpoints.description is varchar(100) - an overlong text would abort the
		// insert and the kickpoint would be lost without anyone noticing
		if (reason.length() > 100) {
			reason = reason.substring(0, 97) + "...";
		}

		Clan clan = new Clan(target.clanTag);

		Integer daysExpire = clan.getDaysKickpointsExpireAfter();
		// Default to 30 days if not configured
		if (daysExpire == null) {
			daysExpire = 30;
		}

		java.sql.Timestamp now = java.sql.Timestamp.from(java.time.Instant.now());
		java.sql.Timestamp expires = lostmanager.util.KickpunktAblauf.ablaufAb(now.toInstant(), daysExpire);

		final int menge = amount;
		final String grund = reason;
		final String botId = Bot.getJda().getSelfUser().getId();
		// über die gemeinsame Stelle: prüft danach die DM-Schwelle des Clans (KickpunktSchwelle)
		Tuple<Long, Integer> result = lostmanager.util.KickpunktSchwelle.aendern(player.getTag(), () -> DBUtil.executeUpdate(
				"INSERT INTO kickpoints (player_tag, date, amount, description, created_by_discord_id, created_at, expires_at, clan_tag, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
				player.getTag(), now, menge, grund, botId, now, expires,
				clan.getTag(), now));

		if (result == null) {
			System.err.println("Error: Failed to add kickpoint for player " + player.getTag() +
					" in clan " + clan.getTag() + " - database error occurred");
			return;
		}

		Long kickpointId = result.getFirst();

		String desc = "### Es wurde ein Kickpunkt automatisch hinzugefügt.\n";
		// Use API name for external clan players since they may not be in DB
		// Der Kickpunkt steht ab hier in der Datenbank. Die Namen kommen teils von der API;
		// fällt die aus, geht die Benachrichtigung trotzdem raus (dann mit Tag statt Name).
		String playerName = player.getNameDB();
		if (playerName == null) {
			try {
				playerName = player.getNameAPI();
			} catch (Exception e) {
				playerName = null;
			}
		}
		String clanInfo;
		try {
			clanInfo = clan.getInfoString();
		} catch (Exception e) {
			String name = clan.getDisplayName();
			clanInfo = (name != null ? name + " " : "") + "(" + clan.getTag() + ")";
		}
		desc += "Spieler: " + MessageUtil.unformat((playerName != null ? playerName + " " : "") + "(" + player.getTag() + ")") + "\n";
		desc += "Clan: " + clanInfo + "\n";
		desc += "Anzahl: " + amount + "\n";
		desc += "Grund: " + reason + "\n";
		desc += "ID: " + kickpointId + "\n";

		sendMessageToChannel(desc);
	}

	/**
	 * Schickt eine Meldung in den Kanal des Events. Geht seit 21.11.2026 immer über
	 * {@link #sendMessageInChunks}: eine eigene Nachricht darf laut Formular 2000 Zeichen
	 * haben, mit Kopfzeile davor war sie zu lang, JDA warf beim Bau, und das Event galt als
	 * gefeuert, ohne dass etwas im Kanal stand.
	 */
	private void sendMessageToChannel(String message) {
		sendMessageInChunks(message);
	}

	/** Luft unter den 2000 Zeichen einer Discord-Nachricht. */
	static final int TEIL_MAX = 1900;

	/**
	 * Teilt eine Meldung an Zeilengrenzen. Vorher wurde stur alle 1900 Zeichen geschnitten -
	 * mitten in der Zeile, also auch mitten durch eine Erwähnung ({@code <@123…} | {@code …456>}),
	 * die dann niemanden mehr erreicht.
	 */
	static java.util.List<String> teileFuerDiscord(String message) {
		return lostmanager.util.LangeListe.teileNachZeilen(message, TEIL_MAX);
	}

	@SuppressWarnings("null")
	private void sendMessageInChunks(String message) {
		String channelId = getChannelID();
		if (message == null || message.isBlank()) {
			// Nothing goes out, so nothing may be recorded as delivered
			return;
		}
		if (channelId != null && !channelId.isEmpty()) {
			try {
				MessageChannelUnion channel = MessageUtil.getChannelById(channelId);
				if (channel != null) {
					// Stagger sends with a small, non-blocking delay to avoid rate limiting
					long delayMs = 0;
					for (String chunk : teileFuerDiscord(message)) {
						channel.sendMessage(chunk).queueAfter(delayMs, TimeUnit.MILLISECONDS);
						delayMs += 100;
					}
					markMessageSent();
				}
			} catch (Exception e) {
				System.err.println("Failed to send chunked message to channel " + channelId + ": " + e.getMessage());
			}
		}
	}

	/**
	 * Initialize and synchronize cwdonator lists for a clan (for listening events)
	 */
	private void initializeAndSyncListsForEvent(String clanTag, Clan clan) {
		try {
			// Check if lists exist
			String checkSql = "SELECT list_a, list_b FROM cwdonator_lists WHERE clan_tag = ?";
			// Geteilte Verbindung des ganzen Bots: nie schließen (nur die Statements).
			java.sql.Connection conn = lostmanager.dbutil.Connection.getConnection();
			try (java.sql.PreparedStatement stmt = conn.prepareStatement(checkSql)) {
				stmt.setString(1, clanTag);
				java.sql.ResultSet rs = stmt.executeQuery();

				ArrayList<String> listA = new ArrayList<>();
				ArrayList<String> listB = new ArrayList<>();
				boolean exists = false;

				if (rs.next()) {
					exists = true;
					java.sql.Array listAArray = rs.getArray("list_a");
					java.sql.Array listBArray = rs.getArray("list_b");
					if (listAArray != null) {
						String[] listAData = (String[]) listAArray.getArray();
                                                listA.addAll(Arrays.asList(listAData));
					}
					if (listBArray != null) {
						String[] listBData = (String[]) listBArray.getArray();
						listB.addAll(Arrays.asList(listBData));
					}
				}

				// Get current clan members
				ArrayList<Player> clanMembers = clan.getPlayersDB();
				ArrayList<String> currentTags = new ArrayList<>();
				for (Player p : clanMembers) {
					if (!p.isHiddenColeader()) {
						currentTags.add(p.getTag());
					}
				}

				if (!exists) {
					// Create new lists with all current members in List A
					listA.addAll(currentTags);
					String insertSql = "INSERT INTO cwdonator_lists (clan_tag, list_a, list_b) VALUES (?, ?::text[], ?::text[])";
					try (java.sql.PreparedStatement insertStmt = conn.prepareStatement(insertSql)) {
						insertStmt.setString(1, clanTag);
						insertStmt.setArray(2, conn.createArrayOf("text", listA.toArray()));
						insertStmt.setArray(3, conn.createArrayOf("text", new String[0]));
						insertStmt.executeUpdate();
					}
				} else {
					// Sync lists with current members
					// Add missing players to List A
					for (String tag : currentTags) {
						if (!listA.contains(tag) && !listB.contains(tag)) {
							listA.add(tag);
						}
					}

					// Remove players not in clan from both lists
					listA.removeIf(tag -> !currentTags.contains(tag));
					listB.removeIf(tag -> !currentTags.contains(tag));

					// Update database
					String updateSql = "UPDATE cwdonator_lists SET list_a = ?::text[], list_b = ?::text[] WHERE clan_tag = ?";
					try (java.sql.PreparedStatement updateStmt = conn.prepareStatement(updateSql)) {
						updateStmt.setArray(1, conn.createArrayOf("text", listA.toArray()));
						updateStmt.setArray(2, conn.createArrayOf("text", listB.toArray()));
						updateStmt.setString(3, clanTag);
						updateStmt.executeUpdate();
					}
				}
			}
		} catch (SQLException e) {
			System.err.println("Error initializing/syncing cwdonator lists for event: " + e.getMessage());		}
	}

	/**
	 * Pick a player from List A and move him to List B. If nobody in List A can
	 * donate for this range, List B is merged back into List A once to start a new
	 * cycle. Returns null if no eligible donator exists at all.
	 */
	private Player pickPlayerFromListAForEvent(String clanTag, ArrayList<Player> warMemberList,
			lostmanager.util.Tuple<Integer, Integer> map, boolean excludeLeaders, Integer minTh) {
		try {
			// Geteilte Verbindung des ganzen Bots: nie schließen (nur die Statements).
			java.sql.Connection conn = lostmanager.dbutil.Connection.getConnection();
			// Get current lists
			String selectSql = "SELECT list_a, list_b FROM cwdonator_lists WHERE clan_tag = ?";
			ArrayList<String> listA = new ArrayList<>();
			ArrayList<String> listB = new ArrayList<>();

			try (java.sql.PreparedStatement stmt = conn.prepareStatement(selectSql)) {
				stmt.setString(1, clanTag);
				java.sql.ResultSet rs = stmt.executeQuery();
				if (rs.next()) {
					java.sql.Array listAArray = rs.getArray("list_a");
					java.sql.Array listBArray = rs.getArray("list_b");
					if (listAArray != null) {
						String[] listAData = (String[]) listAArray.getArray();
						listA.addAll(Arrays.asList(listAData));
					}
					if (listBArray != null) {
						String[] listBData = (String[]) listBArray.getArray();
						listB.addAll(Arrays.asList(listBData));
					}
				}
			}

			// Build a list of eligible players from warMemberList that are in List A
			ArrayList<Player> eligiblePlayers = collectEligibleFromListForEvent(warMemberList, listA, map,
					excludeLeaders, minTh);

			// Nobody in List A can donate for this range (list empty, everybody in the
			// range itself, opted out, signed off, ...) => merge List B back into List A
			// and start a new cycle. This happens at most once per pick, so it can never
			// loop, no matter how many ineligible tags are stuck in List A.
			if (eligiblePlayers.isEmpty() && !listB.isEmpty()) {
				lostmanager.commands.coc.util.clanutils.cwdonator.neueRunde(listA, listB, warMemberList, minTh);
				eligiblePlayers = collectEligibleFromListForEvent(warMemberList, listA, map, excludeLeaders, minTh);
			}

			if (eligiblePlayers.isEmpty()) {
				return null; // no eligible donator, leave the lists untouched
			}

			Collections.shuffle(eligiblePlayers);
			Player chosen = eligiblePlayers.get(0);

			// Move chosen player from List A to List B
			listA.remove(chosen.getTag());
			listB.add(chosen.getTag());

			// Update database
			String updateSql = "UPDATE cwdonator_lists SET list_a = ?::text[], list_b = ?::text[] WHERE clan_tag = ?";
			try (PreparedStatement updateStmt = conn.prepareStatement(updateSql)) {
				updateStmt.setArray(1, conn.createArrayOf("text", listA.toArray()));
				updateStmt.setArray(2, conn.createArrayOf("text", listB.toArray()));
				updateStmt.setString(3, clanTag);
				updateStmt.executeUpdate();
			}

			return chosen;
		} catch (Exception e) {
			System.err.println("Error picking player from List A for event: " + e.getMessage());
			// Fallback: ignore the lists and pick a random eligible player
			return pickRandomEligibleForEvent(warMemberList, map, excludeLeaders, minTh);
		}
	}

	/**
	 * All war members that are still in List A and may donate for the given range
	 */
	private ArrayList<Player> collectEligibleFromListForEvent(ArrayList<Player> warMemberList, ArrayList<String> listA,
			lostmanager.util.Tuple<Integer, Integer> map, boolean excludeLeaders, Integer minTh) {
		ArrayList<Player> eligiblePlayers = new ArrayList<>();
		for (Player p : warMemberList) {
			if (listA.contains(p.getTag()) && isEligibleDonatorForEvent(p, map, excludeLeaders, minTh)) {
				eligiblePlayers.add(p);
			}
		}
		return eligiblePlayers;
	}

	/**
	 * Pick a random eligible donator without using the A/B lists. Returns null if
	 * nobody is eligible.
	 */
	private Player pickRandomEligibleForEvent(ArrayList<Player> warMemberList,
			lostmanager.util.Tuple<Integer, Integer> map, boolean excludeLeaders, Integer minTh) {
		ArrayList<Player> candidates = new ArrayList<>(warMemberList);
		Collections.shuffle(candidates);
		for (Player p : candidates) {
			if (isEligibleDonatorForEvent(p, map, excludeLeaders, minTh)) {
				return p;
			}
		}
		return null;
	}

	/**
	 * A player may donate for a range if he is not in that range himself, did not
	 * opt out of the war and - if requested - is no (co-)leader
	 */
	private boolean isEligibleDonatorForEvent(Player player, lostmanager.util.Tuple<Integer, Integer> map,
			boolean excludeLeaders, Integer minTh) {
		int mapposition = player.getWarMapPosition();
		if (mapposition >= map.getFirst() && mapposition <= map.getSecond()) {
			return false; // would donate for himself
		}
		// Wie /cwdonator (4eee6d8): ohne Profil aus der API warf getWarPreference eine NPE
		// und brach die ganze Auslosung des Events ab. Nicht prüfbar = nicht losbar.
		if (!lostmanager.commands.coc.util.clanutils.cwdonator.kriegsbereit(player)) {
			return false; // opted out of the war (or not readable)
		}
		if (excludeLeaders && isLeaderOrCoLeaderForEvent(player)) {
			return false;
		}
		if (minTh != null) {
			Integer th = player.getWarThLevel();
			return th != null && th >= minTh;
		}
		return true;
	}

	/**
	 * Check if a player is a leader or co-leader (for listening events)
	 */
	private boolean isLeaderOrCoLeaderForEvent(Player player) {
		Player.RoleType roleDB = player.getRoleDB();
		return roleDB == Player.RoleType.LEADER || roleDB == Player.RoleType.COLEADER;
	}

	/**
	 * Get the required attacks count from the event's action values configuration.
	 * For CW events, this value is always configured via the modal and stored in
	 * action values.
	 * Falls back to the API's attacksPerMember only if no configured value is found
	 * (legacy events).
	 * 
	 * @param cwJson The clan war JSON containing the API's attacksPerMember value
	 * @return The configured required attacks count
	 */
	private int getRequiredAttacksFromConfig(org.json.JSONObject cwJson) {
		// Look for the configured required attacks in action values
		ArrayList<ActionValue> actionValues = getActionValues();
		if (actionValues != null) {
			for (ActionValue av : actionValues) {
				// Check saved field first (correct way), but also handle legacy/malformed data
				// by checking if we have a non-null value that isn't a reason or type
				boolean isValueField = av.getSaved() == ActionValue.kind.value;
				boolean looksLikeValue = av.getValue() != null && av.getReason() == null && av.getType() == null;

				if (isValueField && av.getValue() != null) {
					int configuredValue = av.getValue().intValue();
					System.out.println(
							"CW Event " + getId() + ": Using configured required attacks = " + configuredValue);
					return configuredValue;
				} else if (!isValueField && looksLikeValue) {
					// Handle legacy/malformed data where saved field is wrong but value is clearly
					// a numeric value
					int configuredValue = av.getValue().intValue();
					System.out.println("CW Event " + getId()
							+ ": WARNING - Using configured required attacks from malformed ActionValue = "
							+ configuredValue);
					return configuredValue;
				}
			}
		}

		// Fallback for legacy events that don't have a configured value
		// (this should not happen for newly created events)
		int attacksPerMember = cwJson.getInt("attacksPerMember");
		System.out.println("CW Event " + getId()
				+ ": WARNING - No configured required attacks found, falling back to API value = " + attacksPerMember);
		return attacksPerMember;
	}

	// Returns the configured target star count (0/1/2) for starfails events, or -1 if not set.
	private int getConfiguredStarCount() {
		ArrayList<ActionValue> avs = getActionValues();
		if (avs == null) return -1;
		for (ActionValue av : avs) {
			if (av.getSaved() == ActionValue.kind.value && av.getValue() != null)
				return av.getValue().intValue();
		}
		return -1;
	}

	// Returns the configured punishment mode (1/2/3) for starfails events, defaulting to 1.
	private int getConfiguredPunishmentMode() {
		ArrayList<ActionValue> avs = getActionValues();
		if (avs == null) return 1;
		int count = 0;
		for (ActionValue av : avs) {
			if (av.getSaved() == ActionValue.kind.value && av.getValue() != null) {
				count++;
				if (count == 2) return av.getValue().intValue();
			}
		}
		return 1;
	}

	private static class PlayerBadAttack {
		Player player;
		int stars;
		int attackIndex;
		int destructionPct;
		/** Covered by the free-hits budget, so reported but not punished. */
		boolean free;

		PlayerBadAttack(Player player, int stars, int attackIndex, int destructionPct) {
			this.player = player;
			this.stars = stars;
			this.attackIndex = attackIndex;
			this.destructionPct = destructionPct;
		}
	}

	/** Number of free bad attacks configured for this event (0 = punish all). */
	private int getConfiguredFreeHits() {
		Long value = getSetting(SETTING_STARFAILS_FREE_HITS, 0L);
		return value != null && value > 0 ? value.intValue() : 0;
	}

	/**
	 * Counts, per player tag, how many bad attacks were already made in the rounds
	 * of this CWL before {@code beforeRound}.
	 *
	 * The count is recomputed from the API rather than stored, so it stays correct
	 * even if an event was missed or runs twice - there is no counter that could
	 * drift out of sync with reality.
	 */
	private java.util.Map<String, Integer> countPreviousCWLBadAttacks(Clan clan, int beforeRound, int targetStars) {
		java.util.Map<String, Integer> counts = new java.util.HashMap<>();
		if (beforeRound <= 0) {
			return counts;
		}

		try {
			org.json.JSONObject cwlJson = clan.getCWLJson();
			if (!cwlJson.has("rounds") || cwlJson.isNull("rounds")) {
				return counts;
			}
			org.json.JSONArray rounds = cwlJson.getJSONArray("rounds");

			for (int r = 0; r < beforeRound && r < rounds.length(); r++) {
				org.json.JSONArray warTags = rounds.getJSONObject(r).getJSONArray("warTags");

				for (int w = 0; w < warTags.length(); w++) {
					String warTag = warTags.getString(w);
					if (warTag.equals("#0")) {
						continue;
					}

					try {
						org.json.JSONObject warData = Clan.getCWLDayJson(warTag);
						if (warData == null || !warData.has("clan") || !warData.has("opponent")) {
							continue;
						}

						org.json.JSONObject clanData = warData.getJSONObject("clan");
						org.json.JSONObject opponentData = warData.getJSONObject("opponent");
						org.json.JSONObject ourData;
						if (clanData.getString("tag").equals(clan.getTag())) {
							ourData = clanData;
						} else if (opponentData.getString("tag").equals(clan.getTag())) {
							ourData = opponentData;
						} else {
							continue; // Not our war
						}

						org.json.JSONArray members = ourData.getJSONArray("members");
						for (int i = 0; i < members.length(); i++) {
							org.json.JSONObject member = members.getJSONObject(i);
							if (!member.has("attacks")) {
								continue;
							}
							org.json.JSONArray attacks = member.getJSONArray("attacks");
							for (int a = 0; a < attacks.length(); a++) {
								if (attacks.getJSONObject(a).optInt("stars", 0) == targetStars) {
									String tag = member.getString("tag");
									counts.put(tag, counts.getOrDefault(tag, 0) + 1);
								}
							}
						}

						break; // Our war for this round was found, no need to check the rest
					} catch (JSONException e) {
						// Skip war tags whose data cannot be loaded
					}
				}
			}
		} catch (JSONException e) {
			System.err.println("Error counting previous CWL bad attacks for clan " + clan.getTag() + ": "
					+ e.getMessage());
		}

		return counts;
	}

	private static class CWBadAttacksResult {
		String message;
		boolean hasBadAttacks;
		ArrayList<PlayerBadAttack> badAttacks;

		CWBadAttacksResult(String message, boolean hasBadAttacks, ArrayList<PlayerBadAttack> badAttacks) {
			this.message = message;
			this.hasBadAttacks = hasBadAttacks;
			this.badAttacks = badAttacks;
		}
	}

	private CWBadAttacksResult buildCWBadAttacksResult(Clan clan, org.json.JSONObject cwJson,
			int targetStars, int mode, boolean isVerificationPhase) {

		org.json.JSONObject clanData = cwJson.getJSONObject("clan");
		org.json.JSONArray members = clanData.getJSONArray("members");

		int freeHits = getConfiguredFreeHits();

		StringBuilder message = new StringBuilder();
		// Name aus dem Krieg wie bei den verpassten Angriffen (61871d0): getNameAPI ist ein
		// eigener Abruf, dessen Ausfall (NPE) Meldung und Kickpunkte kippte.
		message.append("## ").append(clanName(clan, clanData))
				.append(" Clankrieg – Schlechte Angriffe (").append(targetStars).append(" ★)\n");
		if (freeHits > 0) {
			message.append("-# Freie Fehlversuche pro Spieler in diesem Krieg: ").append(freeHits).append("\n");
		}

		if (isVerificationPhase || getDurationUntilEnd() <= 0) {
			message.append("**Krieg beendet.**\n\n");
		} else {
			int secondsLeft = (int) (getDurationUntilEnd() / 1000);
			int minutesLeft = secondsLeft / 60;
			int hoursLeft = minutesLeft / 60;
			secondsLeft = secondsLeft % 60;
			minutesLeft = minutesLeft % 60;
			if (hoursLeft > 0) message.append("**").append(hoursLeft).append("h** ");
			if (minutesLeft > 0) message.append("**").append(minutesLeft).append("m** ");
			if (secondsLeft > 0 && hoursLeft == 0) message.append("**").append(secondsLeft).append("s** ");
			message.append("verbleibend\n\n");
		}

		boolean hasBadAttacks = false;
		ArrayList<PlayerBadAttack> punishableAttacks = new ArrayList<>();

		for (int i = 0; i < members.length(); i++) {
			org.json.JSONObject member = members.getJSONObject(i);
			String tag = member.getString("tag");
			String name = member.getString("name");

			if (!member.has("attacks")) continue;
			org.json.JSONArray attacks = member.getJSONArray("attacks");
			if (attacks.length() == 0) continue;

			// Collect this member's bad attacks
			ArrayList<PlayerBadAttack> memberBad = new ArrayList<>();
			Player p = null;
			boolean skipMember = false;

			for (int a = 0; a < attacks.length(); a++) {
				org.json.JSONObject attack = attacks.getJSONObject(a);
				int stars = attack.optInt("stars", 0);
				if (stars == targetStars) {
					if (p == null) {
						p = new Player(tag);
						// Signed-off members cannot receive kickpoints anyway
						// (see addKickpointForPlayer), so they are left out of the
						// report entirely instead of being listed without consequence.
						if (p.isHiddenColeader() || MemberSignoff.isSignedOff(tag)) {
							skipMember = true;
							break;
						}
					}
					memberBad.add(new PlayerBadAttack(p, stars,
							attack.optInt("order", a + 1),
							attack.optInt("destructionPercentage", 0)));
				}
			}

			if (skipMember || p == null || memberBad.isEmpty()) continue;

			// Mode 3: only punish if ALL attacks were bad (stars == targetStars)
			if (mode == 3) {
				boolean allBad = true;
				for (int a = 0; a < attacks.length(); a++) {
					if (attacks.getJSONObject(a).optInt("stars", 0) != targetStars) {
						allBad = false;
						break;
					}
				}
				if (!allBad) continue;
			}

			// The free hits are used up by the earliest bad attacks of this war
			for (int b = 0; b < memberBad.size(); b++) {
				memberBad.get(b).free = b < freeHits;
			}

			hasBadAttacks = true;
			for (PlayerBadAttack pba : memberBad) {
				message.append("- ").append(name).append(" (").append(tag).append(")")
						.append(" – Angriff ").append(pba.attackIndex).append(": ")
						.append(pba.stars).append(" ★ (").append(pba.destructionPct).append("%)");
				if (pba.free) {
					message.append(" – *frei*");
				}
				message.append("\n");
			}

			// Only attacks beyond the free budget can be punished
			ArrayList<PlayerBadAttack> punishable = new ArrayList<>();
			for (PlayerBadAttack pba : memberBad) {
				if (!pba.free) punishable.add(pba);
			}
			if (punishable.isEmpty()) continue;

			// Determine which attacks to punish based on mode
			if (mode == 1) {
				// Once per player – only the first punishable bad attack
				punishableAttacks.add(punishable.get(0));
			} else {
				// Mode 2 or 3 – each bad attack (mode 3 already filtered above)
				punishableAttacks.addAll(punishable);
			}
		}

		return new CWBadAttacksResult(message.toString(), hasBadAttacks, punishableAttacks);
	}

	private CWBadAttacksResult buildCWLDayBadAttacksResult(Clan clan, org.json.JSONObject ourClanData,
			org.json.JSONObject warData, int roundNumber, boolean isVerificationPhase, int targetStars) {

		org.json.JSONArray members = ourClanData.getJSONArray("members");

		// Gather clan/sideclan info for footnotes
		String eventClanTag = clan.getTag();
		String warClanName = ourClanData.getString("name");
		String belongsTo1 = DBUtil.getValueFromSQL("SELECT belongs_to FROM sideclans WHERE clan_tag = ?", String.class, eventClanTag);
		String belongsTo2 = DBUtil.getValueFromSQL("SELECT belongs_to_2 FROM sideclans WHERE clan_tag = ?", String.class, eventClanTag);

		int freeHits = getConfiguredFreeHits();
		// The budget spans the whole CWL, so the bad attacks of the previous rounds
		// decide how much of it is left today
		java.util.Map<String, Integer> previousBadAttacks = freeHits > 0
				? countPreviousCWLBadAttacks(clan, roundNumber, targetStars)
				: java.util.Collections.emptyMap();

		StringBuilder message = new StringBuilder();
		message.append("## CWL Day ").append(roundNumber + 1)
				.append(" – Schlechte Angriffe (").append(targetStars).append(" ★)\n");
		if (freeHits > 0) {
			message.append("-# Freie Fehlversuche pro Spieler in dieser CWL: ").append(freeHits).append("\n");
		}

		String endTimeStr = warData.getString("endTime");
		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);
		Instant endInstant = Instant.from(formatter.parse(endTimeStr));
		long millisRemaining = endInstant.toEpochMilli() - System.currentTimeMillis();

		if (isVerificationPhase || millisRemaining <= 0) {
			message.append("**Krieg beendet.**\n\n");
		} else {
			long durationToShow = getDurationUntilEnd() > 0 ? getDurationUntilEnd() : millisRemaining;
			int secondsLeft = (int) (durationToShow / 1000);
			int minutesLeft = secondsLeft / 60;
			int hoursLeft = minutesLeft / 60;
			secondsLeft = secondsLeft % 60;
			minutesLeft = minutesLeft % 60;
			if (hoursLeft > 0) message.append("**").append(hoursLeft).append("h** ");
			if (minutesLeft > 0) message.append("**").append(minutesLeft).append("m** ");
			if (secondsLeft > 0 && hoursLeft == 0) message.append("**").append(secondsLeft).append("s** ");
			message.append("verbleibend\n\n");
		}

		// Global footnote: clan name and sideclan parent(s)
		message.append("-# Clan: ").append(warClanName);
		if (belongsTo1 != null && !belongsTo1.isEmpty()) {
			Clan mainClan1 = new Clan(belongsTo1);
			String mainName1 = mainClan1.getNameDB();
			message.append(" | Gehört zu: ").append(mainName1 != null ? mainName1 : belongsTo1);
			if (belongsTo2 != null && !belongsTo2.isEmpty()) {
				Clan mainClan2 = new Clan(belongsTo2);
				String mainName2 = mainClan2.getNameDB();
				message.append(", ").append(mainName2 != null ? mainName2 : belongsTo2);
			}
		}
		message.append("\n\n");

		boolean hasBadAttacks = false;
		ArrayList<PlayerBadAttack> punishableAttacks = new ArrayList<>();

		for (int i = 0; i < members.length(); i++) {
			org.json.JSONObject member = members.getJSONObject(i);
			String tag = member.getString("tag");
			String name = member.getString("name");

			if (!member.has("attacks")) continue;
			org.json.JSONArray attacks = member.getJSONArray("attacks");
			if (attacks.length() == 0) continue;

			// CWL has exactly 1 attack per member
			org.json.JSONObject attack = attacks.getJSONObject(0);
			int stars = attack.optInt("stars", 0);
			if (stars != targetStars) continue;

			Player p = new Player(tag);
			// Signed-off members cannot receive kickpoints anyway
			// (see addKickpointForPlayer), so they are left out of the report entirely
			// instead of being listed without consequence.
			if (p.isHiddenColeader() || MemberSignoff.isSignedOff(tag)) continue;

			// Today's bad attack is the (previous + 1)-th of this CWL, so it is still
			// covered as long as the earlier ones have not used up the budget
			int previousCount = previousBadAttacks.getOrDefault(tag, 0);
			boolean isFree = previousCount < freeHits;

			hasBadAttacks = true;
			message.append("- ").append(name).append(" (").append(tag).append(")")
					.append(" – ").append(stars).append(" ★ (")
					.append(attack.optInt("destructionPercentage", 0)).append("%)");
			if (isFree) {
				message.append(" – *frei* (").append(previousCount + 1).append("./").append(freeHits).append(")");
			}
			message.append("\n");

			if (isFree) {
				continue; // Reported, but within the free budget
			}

			// Footnote: warn if player won't receive a kickpoint
			if (getActionType() == ACTIONTYPE.STARFAILS_KICKPOINT) {
				Clan playerClanDB = p.getClanDB();
				boolean matchesEventClan = false;
				if (playerClanDB != null) {
					String pct = playerClanDB.getTag();
					matchesEventClan = pct.equals(eventClanTag)
							|| (belongsTo1 != null && !belongsTo1.isEmpty() && pct.equals(belongsTo1))
							|| (belongsTo2 != null && !belongsTo2.isEmpty() && pct.equals(belongsTo2));
				}
				if (!matchesEventClan) {
					if (playerClanDB != null) {
						String foundName = playerClanDB.getNameDB();
						message.append("-# Kein Kickpunkt – gefunden in: ")
								.append(foundName != null ? foundName : playerClanDB.getTag()).append("\n");
					} else {
						message.append("-# Kein Kickpunkt – nicht in Datenbank\n");
					}
				}
			}

			punishableAttacks.add(new PlayerBadAttack(p, stars,
					attack.optInt("order", 1),
					attack.optInt("destructionPercentage", 0)));
		}

		return new CWBadAttacksResult(message.toString(), hasBadAttacks, punishableAttacks);
	}

	private void handleCWBadAttacks(Clan clan, org.json.JSONObject cwJson) {
		int targetStars = getConfiguredStarCount();
		if (targetStars < 0) return;
		int mode = getConfiguredPunishmentMode();

		CWBadAttacksResult result = buildCWBadAttacksResult(clan, cwJson, targetStars, mode, false);
		if (!result.hasBadAttacks) return;

		boolean isEndOfWarEvent = getDurationUntilEnd() <= 0;

		if (isEndOfWarEvent) {
			Message sentMessage = sendMessageToChannelAndReturn(result.message);
			{ // Review 09.12.2026: Prüfung auch ohne gesendete Meldung (Block war „if (sentMessage != null)“)
				final String clanTag = clan.getTag();
				final long messageId = nachpruefNachrichtId(sentMessage);
				final String channelId = getChannelID();
				final ListeningEvent thisEvent = this;
				final String originalMessage = result.message;
				final String endTimeStr = cwJson.has("endTime") ? cwJson.getString("endTime") : "";

				Bot.activeVerificationTasks.incrementAndGet();
				ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
				scheduler.schedule(() -> {
					try {
						handleCWBadAttacksDelayedVerification(clanTag, messageId, channelId, thisEvent,
								originalMessage, endTimeStr);
					} catch (Exception e) {
						System.err.println("Error in delayed CW bad attacks verification: " + e.getMessage());					} finally {
						Bot.activeVerificationTasks.decrementAndGet();
						scheduler.shutdown();
					}
				}, 5, TimeUnit.MINUTES);
			}
		} else {
			sendMessageInChunks(result.message);
		}
	}

	private void handleCWBadAttacksDelayedVerification(String clanTag, long messageId, String channelId,
			ListeningEvent event, String originalMessage, String endTimeStr) {

		System.out.println("Starting 5-minute CW bad attacks verification for clan " + clanTag);

		try {
			Clan clan = new Clan(clanTag);
			org.json.JSONObject cwJson = clan.getCWJson();
			if (cwJson == null) {
				// Same as the missed attacks verification: without fresh data nothing is
				// verified and nothing is punished, and it is said out loud rather than
				// dying on an NPE.
				System.err.println("CW bad attacks verification for clan " + clanTag
						+ " could not fetch war data, leaving the original message in place");
				editMessageInChannel(channelId, messageId, originalMessage
						+ "\n\n*Daten konnten nach 5min nicht überprüft werden (API nicht erreichbar)*");
				return;
			}
			String currentState = cwJson.getString("state");
			boolean dataIsReliable = currentState.equals("warEnded");
			boolean sameWar = dataIsReliable && cwJson.has("endTime")
					&& cwJson.getString("endTime").equals(endTimeStr);

			int targetStars = event.getConfiguredStarCount();
			int mode = event.getConfiguredPunishmentMode();

			String updatedMessage;
			boolean shouldProcessKickpoints = false;
			CWBadAttacksResult result = null;

			if (dataIsReliable && sameWar) {
				result = buildCWBadAttacksResult(clan, cwJson, targetStars, mode, true);
				updatedMessage = result.message + "\n\n*Daten nach 5min überprüft*";
				shouldProcessKickpoints = result.hasBadAttacks
						&& event.getActionType() == ACTIONTYPE.STARFAILS_KICKPOINT;
			} else {
				updatedMessage = originalMessage
						+ "\n\n*Daten sind nicht zuverlässig, da Krieg direkt wieder gestartet wurde*";
			}

			editMessageInChannel(channelId, messageId, updatedMessage);

			if (shouldProcessKickpoints && result != null) {
				for (PlayerBadAttack pba : result.badAttacks) {
					addKickpointForPlayer(pba.player,
							"CW Angriff " + pba.attackIndex + ": " + pba.stars + "★");
				}
			}

			System.out.println("Completed 5-minute CW bad attacks verification for clan " + clanTag
					+ " (dataReliable=" + (dataIsReliable && sameWar) + ", kickpoints=" + shouldProcessKickpoints + ")");

		} catch (JSONException e) {
			System.err.println("Error in CW bad attacks delayed verification for clan " + clanTag + ": " + e.getMessage());			try {
				editMessageInChannel(channelId, messageId,
						originalMessage + "\n\n*Fehler bei der 5-Minuten-Überprüfung.*");
			} catch (Exception e2) {
				System.err.println("Failed to update message with error: " + e2.getMessage());
			}
		}
	}

	private void handleCWLDayBadAttacks(Clan clan, org.json.JSONObject ourClanData,
			org.json.JSONObject warData, int roundNumber, String warTag) {

		int targetStars = getConfiguredStarCount();
		if (targetStars < 0) return;

		CWBadAttacksResult result = buildCWLDayBadAttacksResult(clan, ourClanData, warData, roundNumber, false, targetStars);
		if (!result.hasBadAttacks) return;

		boolean isEndOfWarEvent = getDurationUntilEnd() <= 0;

		if (isEndOfWarEvent) {
			final long frist = System.currentTimeMillis() + CWL_PRUEFFRIST_MS;
			Message sentMessage = sendMessageToChannelAndReturn(result.message + cwlPruefHinweis(frist));
			{ // Review 09.12.2026: Prüfung auch ohne gesendete Meldung (Block war „if (sentMessage != null)“)
				final String clanTag = clan.getTag();
				final long messageId = nachpruefNachrichtId(sentMessage);
				final String channelId = getChannelID();
				final ListeningEvent thisEvent = this;
				final String originalMessage = result.message;
				final int finalRound = roundNumber;
				final String finalWarTag = warTag;

				Bot.activeVerificationTasks.incrementAndGet();
				cwlNachpruefen(Executors.newSingleThreadScheduledExecutor(), 300,
						() -> handleCWLDayBadAttacksDelayedVerification(clanTag, finalRound, finalWarTag,
								messageId, channelId, thisEvent, originalMessage, frist));
			}
		} else {
			sendMessageInChunks(result.message);
		}
	}

	private boolean handleCWLDayBadAttacksDelayedVerification(String clanTag, int roundNumber, String warTag,
			long messageId, String channelId, ListeningEvent event, String originalMessage, long frist) {

		System.out.println("Starting CWL bad attacks verification for clan " + clanTag
				+ " round " + (roundNumber + 1));

		try {
			org.json.JSONObject warData = Clan.getCWLDayJson(warTag);
			String currentState = warData.getString("state");
			boolean dataIsReliable = currentState.equals("warEnded");
			if (!dataIsReliable && System.currentTimeMillis() < frist) {
				// Der Hinweis "Vorläufig ... spätestens" steht schon seit dem Versand in der Meldung
				System.out.println("CWL bad attacks verification for clan " + clanTag + ": state=" + currentState
						+ ", neuer Versuch in " + CWL_PRUEF_ABSTAND_S + "s");
				return false;
			}

			int targetStars = event.getConfiguredStarCount();

			String updatedMessage;
			boolean shouldProcessKickpoints = false;
			CWBadAttacksResult result = null;

			if (dataIsReliable) {
				Clan clan = new Clan(clanTag);
				org.json.JSONObject clanData = warData.getJSONObject("clan");
				org.json.JSONObject opponentData = warData.getJSONObject("opponent");
				org.json.JSONObject ourClanData = clanData.getString("tag").equals(clanTag) ? clanData : opponentData;

				result = buildCWLDayBadAttacksResult(clan, ourClanData, warData, roundNumber, true, targetStars);
				updatedMessage = result.message + "\n*Daten nach Kriegsende überprüft*";
				shouldProcessKickpoints = result.hasBadAttacks
						&& event.getActionType() == ACTIONTYPE.STARFAILS_KICKPOINT;
			} else {
				updatedMessage = originalMessage + "\n\n*Daten sind möglicherweise nicht zuverlässig*";
			}

			editMessageInChannel(channelId, messageId, updatedMessage);

			if (shouldProcessKickpoints && result != null) {
				for (PlayerBadAttack pba : result.badAttacks) {
					addKickpointForPlayer(pba.player,
							"CWL Angriff: " + pba.stars + "★ (Day " + (roundNumber + 1) + ")");
				}
			}

			System.out.println("Completed CWL bad attacks verification for clan " + clanTag
					+ " (dataReliable=" + dataIsReliable + ", kickpoints=" + shouldProcessKickpoints + ")");
			return true;

		} catch (JSONException e) {
			System.err.println("Error in CWL bad attacks delayed verification for clan " + clanTag + ": " + e.getMessage());			try {
				editMessageInChannel(channelId, messageId,
						originalMessage + "\n\n*Fehler bei der Überprüfung.*");
			} catch (Exception e2) {
				System.err.println("Failed to update message with error: " + e2.getMessage());
			}
			return true;
		}
	}

}
