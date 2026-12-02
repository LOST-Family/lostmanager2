package lostmanager.verwaltung;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import lostmanager.datawrapper.F2PCwlRoster;
import lostmanager.datawrapper.F2PCwlSeason;
import lostmanager.datawrapper.F2PCwlTeam;
import lostmanager.datawrapper.Roster;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Roster-Listen und F2P-CWL-Aufstellung bearbeiten – der Weg der Website.
 *
 * Wunsch der Vize (30.11.2026): was bisher nur per {@code /roster force_signup}
 * und {@code /f2pcwl verschiebe} ging, auch auf lost-family.de. Die Website
 * entscheidet dabei nichts; sie reicht nur durch, wer handelt (siehe
 * {@code Website/backend/src/manage.rs}). Geprüft wird hier, und zwar dasselbe
 * wie bei den Slash-Befehlen:
 * <ul>
 * <li>Recht: {@link User#isColeaderOrHigher()} – wie {@code /roster} und {@code /f2pcwl}.</li>
 * <li>Roster: existiert, nicht geschlossen, Spieler bekannt, Mindest-Rathaus beim Anmelden –
 * wie {@code /roster force_signup}. Die Discord-ID ist die verlinkte des Spielers, sonst die
 * des Handelnden.</li>
 * <li>F2P-CWL: Team konfiguriert (wie {@code /f2pcwl verschiebe}), Herkunft/Heimatclan/Vorteam
 * nach {@link F2PCwlRoster#herkunft} (wie der gespeicherte Vorschlag), Entferntes landet wie
 * bei {@code cwl-planung/aendere.py} in {@code f2pcwl_roster_geloescht}.</li>
 * <li>Teamrollen setzt die Website nie. Das bleibt bei {@code /f2pcwl uebernehmen}, das
 * Trockenlauf und scharf selbst unterscheidet.</li>
 * </ul>
 *
 * <b>Gleichzeitige Änderungen:</b> jede Schreibaktion nennt den Stand, den der Nutzer
 * gesehen hat ({@code von}: Team bzw. Status). Geschrieben wird in einer einzigen
 * SQL-Anweisung nur, wenn dieser Stand noch gilt; sonst kommt 409 mit dem echten Stand
 * zurück. Was ein anderer (Bot oder zweiter Browser) inzwischen geändert hat, wird so nie
 * still überschrieben.
 *
 * Jede Änderung geht als eine Zeile nach System.out – damit ins Journal und über den
 * Log-Spiegel in den Log-Kanal des LOST Managers. Das Website-Backend schreibt zusätzlich
 * ins Protokoll seines Webhooks.
 */
public final class Aufstellung {

	private Aufstellung() {
	}

	/** CoC-Tags bestehen nur aus diesen Zeichen – wie in aendere.py. */
	static final Pattern TAG = Pattern.compile("#[0289PYLQGRJCUV]{3,12}");
	static final Pattern SAISON = Pattern.compile("20[0-9]{2}-(0[1-9]|1[0-2])");
	static final int GRUND_MAX = 300;
	/**
	 * Die Probe-Saison von {@code werkzeug/aufstellung-probe.py} und der Tests. Sie sortiert
	 * ganz unten und ist von der Monatssperre in {@link #vorbei} ausgenommen.
	 */
	static final String PROBE_SAISON = "2000-01";

	// ------------------------------------------------------------------
	// Einstieg
	// ------------------------------------------------------------------

	/** Aktionen, die nur lesen. Das Website-Backend protokolliert sie nicht. */
	public static final List<String> LESEN = List.of("roster/uebersicht", "roster/liste", "f2pcwl/uebersicht",
			"spieler/suche");

	public static boolean kennt(String aktion) {
		return LESEN.contains(aktion) || switch (aktion) {
			case "roster/eintragen", "roster/status", "roster/entfernen", "roster/verschieben",
					"f2pcwl/hinzufuegen", "f2pcwl/verschieben", "f2pcwl/entfernen" -> true;
			default -> false;
		};
	}

	/**
	 * Führt eine Aktion aus. Das Ergebnis hat {@code success} und bei Fehlern
	 * {@code error} und {@code statusCode} – das Format des ManagementApiHandler.
	 */
	public static JSONObject ausfuehren(String aktion, JSONObject json) {
		String wer = json.optString("discordUserId", null);
		if (wer == null || !wer.matches("[0-9]{15,21}")) {
			return fehler("discordUserId fehlt", 400);
		}
		if (!new User(wer).refreshData().isColeaderOrHigher()) {
			return fehler("Dafür musst du Vize-Anführer sein!", 403);
		}
		try {
			return switch (aktion) {
				case "roster/uebersicht" -> rosterUebersicht();
				case "roster/liste" -> rosterListe(json.optString("name", ""));
				case "spieler/suche" -> spielerSuche(json.optString("q", ""));
				case "f2pcwl/uebersicht" -> f2pUebersicht(json.optString("season", null));
				case "roster/eintragen" -> rosterEintragen(wer, json);
				case "roster/status" -> rosterStatus(wer, json);
				case "roster/entfernen" -> rosterEntfernen(wer, json);
				case "roster/verschieben" -> rosterVerschieben(wer, json);
				case "f2pcwl/hinzufuegen" -> f2pHinzufuegen(wer, json);
				case "f2pcwl/verschieben" -> f2pVerschieben(wer, json);
				case "f2pcwl/entfernen" -> f2pEntfernen(wer, json);
				default -> fehler("Unbekannte Aktion", 404);
			};
		} catch (Abbruch a) {
			return alsAntwort(a);
		} catch (Konflikt k) {
			return fehler(k.getMessage(), 409).put("konflikt", true);
		} catch (SQLException e) {
			System.err.println("Aufstellung " + aktion + ": " + e.getMessage());
			// 23505: ein paralleler Eintrag kam in derselben Millisekunde zuvor.
			if ("23505".equals(e.getSQLState())) {
				return fehler("Inzwischen hat jemand anderes denselben Eintrag angelegt. Bitte neu laden.", 409)
						.put("konflikt", true);
			}
			return fehler("Datenbankfehler – nichts geändert.", 500);
		}
	}

	// ------------------------------------------------------------------
	// Roster lesen
	// ------------------------------------------------------------------

	static JSONObject rosterUebersicht() throws SQLException {
		JSONArray liste = new JSONArray();
		String sql = "SELECT r.name, r.min_th, r.is_closed, r.only_signoff, r.delete_at, "
				+ "count(*) FILTER (WHERE p.status = 'signup') AS dabei, "
				+ "count(*) FILTER (WHERE p.status = 'signoff') AS ab "
				+ "FROM rosters r LEFT JOIN roster_participants p ON p.roster_name = r.name "
				+ "GROUP BY r.name, r.min_th, r.is_closed, r.only_signoff, r.delete_at ORDER BY r.name";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql);
				ResultSet rs = ps.executeQuery()) {
			while (rs.next()) {
				String name = rs.getString("name");
				liste.put(new JSONObject()
						.put("name", name)
						.put("minTh", rs.getInt("min_th"))
						.put("geschlossen", rs.getBoolean("is_closed"))
						.put("nurAbmelden", rs.getBoolean("only_signoff"))
						.put("loeschtAm", rs.getTimestamp("delete_at") == null ? JSONObject.NULL
								: rs.getTimestamp("delete_at").toInstant().toString())
						.put("dabei", rs.getInt("dabei"))
						.put("abgemeldet", rs.getInt("ab"))
						.put("clans", clans(Roster.getClans(name))));
			}
		}
		return ok().put("rosters", liste);
	}

	static JSONObject rosterListe(String name) throws SQLException {
		Roster r = Roster.getRoster(name);
		if (r == null) {
			return fehler("Dieser Roster existiert nicht.", 404);
		}
		JSONArray teilnehmer = new JSONArray();
		String sql = "SELECT rp.account_tag, rp.status, rp.th_level, rp.discord_id, p.name, p.townhall, "
				+ "c.name AS clan_name FROM roster_participants rp "
				+ "LEFT JOIN players p ON p.coc_tag = rp.account_tag "
				+ "LEFT JOIN clan_members cm ON cm.player_tag = rp.account_tag "
				+ "LEFT JOIN clans c ON c.tag = cm.clan_tag "
				+ "WHERE rp.roster_name = ? ORDER BY lower(COALESCE(NULLIF(p.name, ''), rp.account_tag))";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, name);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					String tag = rs.getString("account_tag");
					String pname = rs.getString("name");
					Integer th = rs.getObject("townhall") == null ? null : rs.getInt("townhall");
					teilnehmer.put(new JSONObject()
							.put("tag", tag)
							.put("name", pname == null || pname.isEmpty() ? tag : pname)
							.put("status", rs.getString("status"))
							.put("th", th != null ? th : rs.getInt("th_level"))
							.put("clan", rs.getString("clan_name") == null ? JSONObject.NULL : rs.getString("clan_name"))
							.put("discordId", rs.getString("discord_id") == null ? JSONObject.NULL
									: rs.getString("discord_id")));
				}
			}
		}
		return ok().put("roster", new JSONObject()
				.put("name", r.getName())
				.put("minTh", r.getMinTh())
				.put("geschlossen", r.isClosed())
				.put("nurAbmelden", r.isOnlySignoff())
				.put("clans", clans(Roster.getClans(name))))
				.put("teilnehmer", teilnehmer);
	}

	/** Spieler für die Auswahl beim Eintragen: Name enthält oder Tag beginnt mit. */
	static JSONObject spielerSuche(String q) throws SQLException {
		String such = q == null ? "" : q.trim();
		JSONArray treffer = new JSONArray();
		if (such.length() < 2) {
			return ok().put("spieler", treffer);
		}
		String tagSuche = such.toUpperCase().startsWith("#") ? such.toUpperCase() : "#" + such.toUpperCase();
		String sql = "SELECT p.coc_tag, p.name, p.townhall, c.name AS clan_name FROM players p "
				+ "LEFT JOIN clan_members cm ON cm.player_tag = p.coc_tag "
				+ "LEFT JOIN clans c ON c.tag = cm.clan_tag "
				+ "WHERE p.name ILIKE ? ESCAPE '\\' OR p.coc_tag LIKE ? ESCAPE '\\' "
				+ "ORDER BY (c.name IS NULL), lower(p.name) LIMIT 20";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, "%" + like(such) + "%");
			ps.setString(2, like(tagSuche) + "%");
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					String tag = rs.getString("coc_tag");
					String name = rs.getString("name");
					treffer.put(new JSONObject()
							.put("tag", tag)
							.put("name", name == null || name.isEmpty() ? tag : name)
							.put("th", rs.getInt("townhall"))
							.put("clan", rs.getString("clan_name") == null ? JSONObject.NULL
									: rs.getString("clan_name")));
				}
			}
		}
		return ok().put("spieler", treffer);
	}

	// ------------------------------------------------------------------
	// Roster schreiben
	// ------------------------------------------------------------------

	static JSONObject rosterEintragen(String wer, JSONObject json) throws SQLException {
		String name = json.optString("name", "");
		String tag = tag(json.optString("tag", ""));
		String status = status(json.optString("status", ""));
		if (tag == null || status == null) {
			return fehler("Spieler-Tag oder Status ungültig.", 400);
		}
		Roster r = offenerRoster(name);
		Spieler sp = spieler(tag);
		if (sp == null) {
			return fehler("Der ausgewählte Spieler wurde nicht gefunden.", 404);
		}
		if (status.equals("signup") && sp.th() < r.getMinTh()) {
			return fehler("Der Spieler erfüllt nicht die minimale Rathaus-Anforderung (" + r.getMinTh() + ")!", 400);
		}
		String discordId = sp.discordId() != null ? sp.discordId() : wer;
		String neu = wert("INSERT INTO roster_participants (roster_name, discord_id, account_tag, status, th_level) "
				+ "VALUES (?, ?, ?, ?, ?) ON CONFLICT (roster_name, account_tag) DO NOTHING RETURNING status",
				name, discordId, tag, status, sp.th());
		if (neu == null) {
			String jetzt = DBUtil.getValueFromSQL(
					"SELECT status FROM roster_participants WHERE roster_name = ? AND account_tag = ?",
					String.class, name, tag);
			throw new Konflikt(sp.name() + " steht schon im Roster (" + statusText(jetzt) + ").");
		}
		protokoll(wer, "roster/eintragen", "Roster `" + name + "`: " + sp.name() + " " + tag + " " + statusText(status));
		return ok().put("meldung", sp.name() + " ist jetzt " + statusText(status) + ".");
	}

	static JSONObject rosterStatus(String wer, JSONObject json) throws SQLException {
		String name = json.optString("name", "");
		String tag = tag(json.optString("tag", ""));
		String von = status(json.optString("von", ""));
		String nach = status(json.optString("nach", ""));
		if (tag == null || von == null || nach == null) {
			return fehler("Spieler-Tag oder Status ungültig.", 400);
		}
		Roster r = offenerRoster(name);
		if (von.equals(nach)) {
			return ok().put("meldung", "Nichts zu tun.");
		}
		Spieler sp = spieler(tag);
		int th = sp != null ? sp.th() : 0;
		if (nach.equals("signup") && sp != null && th < r.getMinTh()) {
			return fehler("Der Spieler erfüllt nicht die minimale Rathaus-Anforderung (" + r.getMinTh() + ")!", 400);
		}
		String neu = wert("UPDATE roster_participants SET status = ? "
				+ "WHERE roster_name = ? AND account_tag = ? AND status = ? RETURNING status", nach, name, tag, von);
		String anzeige = sp != null ? sp.name() : tag;
		if (neu == null) {
			throw new Konflikt(rosterKonflikt(name, tag, anzeige));
		}
		protokoll(wer, "roster/status", "Roster `" + name + "`: " + anzeige + " " + tag + " " + statusText(von)
				+ " → " + statusText(nach));
		return ok().put("meldung", anzeige + " ist jetzt " + statusText(nach) + ".");
	}

	static JSONObject rosterEntfernen(String wer, JSONObject json) throws SQLException {
		String name = json.optString("name", "");
		String tag = tag(json.optString("tag", ""));
		String von = status(json.optString("von", ""));
		if (tag == null || von == null) {
			return fehler("Spieler-Tag oder Status ungültig.", 400);
		}
		offenerRoster(name);
		Spieler sp = spieler(tag);
		String anzeige = sp != null ? sp.name() : tag;
		String weg = wert("DELETE FROM roster_participants WHERE roster_name = ? AND account_tag = ? AND status = ? "
				+ "RETURNING status", name, tag, von);
		if (weg == null) {
			throw new Konflikt(rosterKonflikt(name, tag, anzeige));
		}
		protokoll(wer, "roster/entfernen", "Roster `" + name + "`: " + anzeige + " " + tag + " entfernt (war "
				+ statusText(von) + ")");
		return ok().put("meldung", anzeige + " ist aus dem Roster entfernt.");
	}

	/** In einen anderen Roster umhängen, Status bleibt. Eine Anweisung: weg hier, rein dort. */
	static JSONObject rosterVerschieben(String wer, JSONObject json) throws SQLException {
		String name = json.optString("name", "");
		String ziel = json.optString("ziel", "");
		String tag = tag(json.optString("tag", ""));
		String von = status(json.optString("von", ""));
		if (tag == null || von == null) {
			return fehler("Spieler-Tag oder Status ungültig.", 400);
		}
		if (name.equals(ziel)) {
			return fehler("Quell- und Ziel-Roster sind derselbe.", 400);
		}
		offenerRoster(name);
		Roster z = offenerRoster(ziel);
		Spieler sp = spieler(tag);
		String anzeige = sp != null ? sp.name() : tag;
		if (von.equals("signup") && sp != null && sp.th() < z.getMinTh()) {
			return fehler("Der Spieler erfüllt nicht die minimale Rathaus-Anforderung von `" + ziel + "` ("
					+ z.getMinTh() + ")!", 400);
		}
		String drin = DBUtil.getValueFromSQL(
				"SELECT status FROM roster_participants WHERE roster_name = ? AND account_tag = ?", String.class,
				ziel, tag);
		if (drin != null) {
			throw new Konflikt(anzeige + " steht in `" + ziel + "` schon (" + statusText(drin) + ").");
		}
		// Ein Statement: scheitert das Einfügen (paralleler Eintrag im Ziel → 23505),
		// bleibt auch das Löschen ungeschehen.
		String neu = wert("WITH weg AS (DELETE FROM roster_participants "
				+ "WHERE roster_name = ? AND account_tag = ? AND status = ? RETURNING *) "
				+ "INSERT INTO roster_participants (roster_name, discord_id, account_tag, status, th_level) "
				+ "SELECT ?, discord_id, account_tag, status, th_level FROM weg RETURNING status",
				name, tag, von, ziel);
		if (neu == null) {
			throw new Konflikt(rosterKonflikt(name, tag, anzeige));
		}
		protokoll(wer, "roster/verschieben", anzeige + " " + tag + " (" + statusText(von) + ") `" + name + "` → `"
				+ ziel + "`");
		return ok().put("meldung", anzeige + " steht jetzt in `" + ziel + "`.");
	}

	private static String rosterKonflikt(String name, String tag, String anzeige) {
		String jetzt = DBUtil.getValueFromSQL(
				"SELECT status FROM roster_participants WHERE roster_name = ? AND account_tag = ?", String.class,
				name, tag);
		return jetzt == null
				? anzeige + " steht inzwischen nicht mehr im Roster – jemand anderes war schneller."
				: anzeige + " ist inzwischen " + statusText(jetzt) + " – jemand anderes war schneller.";
	}

	private static Roster offenerRoster(String name) {
		Roster r = Roster.getRoster(name);
		if (r == null) {
			throw new Abbruch("Dieser Roster existiert nicht.", 404);
		}
		if (r.isClosed()) {
			throw new Abbruch("Dieser Roster ist mittlerweile geschlossen.", 400);
		}
		return r;
	}

	// ------------------------------------------------------------------
	// F2P-CWL
	// ------------------------------------------------------------------

	static JSONObject f2pUebersicht(String gewuenscht) throws SQLException {
		List<String> saisons = F2PCwlSeason.getAllSeasons();
		if (saisons.isEmpty()) {
			return fehler("Es gibt noch keine Saison.", 404);
		}
		// Ohne Angabe die neueste – wie die Slash-Befehle.
		String season = gewuenscht != null && !gewuenscht.isEmpty() ? gewuenscht : saisons.get(0);
		F2PCwlSeason s = F2PCwlSeason.get(season);
		if (s == null) {
			return fehler("Saison " + season + " gibt es nicht.", 404);
		}

		JSONArray saisonListe = new JSONArray();
		for (String x : saisons) {
			F2PCwlSeason sx = F2PCwlSeason.get(x);
			saisonListe.put(new JSONObject().put("season", x).put("state", sx == null ? JSONObject.NULL
					: vorbei(x) ? F2PCwlSeason.STATE_ABGESCHLOSSEN : sx.getState()));
		}

		JSONArray teams = new JSONArray();
		for (F2PCwlTeam t : F2PCwlTeam.getAll()) {
			String clanName = t.getHostClanTag() == null ? null
					: DBUtil.getValueFromSQL("SELECT name FROM clans WHERE tag = ?", String.class, t.getHostClanTag());
			if (clanName == null && t.getHostClanTag() != null) {
				clanName = DBUtil.getValueFromSQL("SELECT name FROM sideclans WHERE clan_tag = ?", String.class,
						t.getHostClanTag());
			}
			teams.put(new JSONObject()
					.put("teamNo", t.getTeamNo())
					.put("clanTag", t.getHostClanTag() == null ? JSONObject.NULL : t.getHostClanTag())
					.put("clanName", clanName == null ? JSONObject.NULL : clanName)
					.put("sollGroesse", t.getSizeTarget())
					.put("maxKader", t.getMaxRoster())
					.put("minTh", t.getMinTh()));
		}

		JSONArray spieler = new JSONArray();
		String sql = "SELECT r.player_tag, r.team_no, r.origin, r.home_clan_tag, r.prev_team_no, "
				+ "COALESCE(NULLIF(p.name, ''), r.player_tag) AS name, p.townhall, p.discord_id, "
				+ "hc.name AS heim_name FROM f2pcwl_roster r "
				+ "LEFT JOIN players p ON p.coc_tag = r.player_tag "
				+ "LEFT JOIN clans hc ON hc.tag = r.home_clan_tag "
				+ "WHERE r.season = ? ORDER BY r.team_no, lower(COALESCE(NULLIF(p.name, ''), r.player_tag))";
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, season);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					Integer prev = rs.getObject("prev_team_no") == null ? null : rs.getInt("prev_team_no");
					Integer th = rs.getObject("townhall") == null ? null : rs.getInt("townhall");
					spieler.put(new JSONObject()
							.put("tag", rs.getString("player_tag"))
							.put("name", rs.getString("name"))
							.put("team", rs.getInt("team_no"))
							.put("herkunft", rs.getString("origin"))
							.put("heimatclan", rs.getString("heim_name") != null ? rs.getString("heim_name")
									: rs.getString("home_clan_tag") == null ? JSONObject.NULL
											: rs.getString("home_clan_tag"))
							.put("vorteam", prev == null ? JSONObject.NULL : prev)
							.put("th", th == null ? JSONObject.NULL : th)
							.put("verlinkt", rs.getString("discord_id") != null));
				}
			}
		}
		return ok()
				.put("season", season)
				.put("state", vorbei(season) ? F2PCwlSeason.STATE_ABGESCHLOSSEN : s.getState())
				.put("trockenlauf", F2PCwlSeason.isDryRun(season))
				.put("bearbeitbar", !F2PCwlSeason.STATE_ABGESCHLOSSEN.equals(s.getState()) && !vorbei(season))
				.put("saisons", saisonListe)
				.put("teams", teams)
				.put("spieler", spieler);
	}

	static JSONObject f2pHinzufuegen(String wer, JSONObject json) throws SQLException {
		String season = bearbeitbareSaison(json.optString("season", ""));
		String tag = tag(json.optString("tag", ""));
		int team = json.optInt("team", 0);
		if (tag == null) {
			return fehler("Spieler-Tag ungültig.", 400);
		}
		F2PCwlTeam t = team(team);
		Spieler sp = spieler(tag);
		if (sp == null) {
			return fehler("Der ausgewählte Spieler wurde nicht gefunden.", 404);
		}
		F2PCwlRoster.Herkunft h = F2PCwlRoster.herkunft(season, tag);
		String neu = wert("INSERT INTO f2pcwl_roster (season, player_tag, team_no, origin, home_clan_tag, prev_team_no) "
				+ "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (season, player_tag) DO NOTHING RETURNING team_no::text",
				season, tag, (short) team, h.origin(), h.homeClanTag(),
				h.prevTeamNo() == null ? null : h.prevTeamNo().shortValue());
		if (neu == null) {
			Integer jetzt = DBUtil.getValueFromSQL(
					"SELECT team_no::int FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", Integer.class,
					season, tag);
			throw new Konflikt(sp.name() + " steht schon in Team " + jetzt + ".");
		}
		protokoll(wer, "f2pcwl/hinzufuegen", "F2P-CWL " + season + ": " + sp.name() + " " + tag + " → T" + team
				+ " (" + h.origin() + ")");
		return ok().put("meldung", sp.name() + " steht jetzt in Team " + team + ".")
				.put("hinweise", hinweise(season, t, sp));
	}

	static JSONObject f2pVerschieben(String wer, JSONObject json) throws SQLException {
		String season = bearbeitbareSaison(json.optString("season", ""));
		String tag = tag(json.optString("tag", ""));
		int von = json.optInt("von", 0);
		int nach = json.optInt("nach", 0);
		if (tag == null) {
			return fehler("Spieler-Tag ungültig.", 400);
		}
		F2PCwlTeam t = team(nach);
		Spieler sp = spieler(tag);
		String anzeige = sp != null ? sp.name() : tag;
		if (von == nach) {
			return ok().put("meldung", "Nichts zu tun.");
		}
		String neu = wert("UPDATE f2pcwl_roster SET team_no = ? WHERE season = ? AND player_tag = ? AND team_no = ? "
				+ "RETURNING team_no::text", (short) nach, season, tag, (short) von);
		if (neu == null) {
			throw new Konflikt(f2pKonflikt(season, tag, anzeige));
		}
		protokoll(wer, "f2pcwl/verschieben", "F2P-CWL " + season + ": " + anzeige + " " + tag + " T" + von + " → T"
				+ nach);
		return ok().put("meldung", anzeige + " steht jetzt in Team " + nach + ".")
				.put("hinweise", hinweise(season, t, sp));
	}

	static JSONObject f2pEntfernen(String wer, JSONObject json) throws SQLException {
		String season = bearbeitbareSaison(json.optString("season", ""));
		String tag = tag(json.optString("tag", ""));
		int von = json.optInt("von", 0);
		if (tag == null) {
			return fehler("Spieler-Tag ungültig.", 400);
		}
		// einzeilig halten, wie in aendere.py: ein Zeilenumbruch wäre eine erfundene Protokollzeile
		String grund = String.join(" ", json.optString("grund", "").trim().split("\\s+")).trim();
		if (grund.length() > GRUND_MAX) {
			grund = grund.substring(0, GRUND_MAX);
		}
		String vermerk = "Website <@" + wer + ">" + (grund.isEmpty() ? "" : ": " + grund);
		Spieler sp = spieler(tag);
		String anzeige = sp != null ? sp.name() : tag;
		String weg = wert("WITH weg AS (DELETE FROM f2pcwl_roster WHERE season = ? AND player_tag = ? AND team_no = ? "
				+ "RETURNING *) INSERT INTO f2pcwl_roster_geloescht "
				+ "SELECT weg.*, now(), ? FROM weg RETURNING team_no::text", season, tag, (short) von, vermerk);
		if (weg == null) {
			throw new Konflikt(f2pKonflikt(season, tag, anzeige));
		}
		protokoll(wer, "f2pcwl/entfernen", "F2P-CWL " + season + ": " + anzeige + " " + tag + " aus T" + von
				+ " entfernt" + (grund.isEmpty() ? "" : " (" + grund + ")"));
		JSONArray hinweise = new JSONArray();
		if (!F2PCwlSeason.isDryRun(season)) {
			hinweise.put(SCHARF_HINWEIS);
		}
		return ok().put("meldung", anzeige + " ist aus der Aufstellung entfernt.").put("hinweise", hinweise);
	}

	static final String SCHARF_HINWEIS = "Die Saison ist scharf: Die Teamrollen auf Discord gleicht der Bot erst "
			+ "mit /f2pcwl uebernehmen an.";

	private static JSONArray hinweise(String season, F2PCwlTeam t, Spieler sp) {
		JSONArray h = new JSONArray();
		Long n = DBUtil.getValueFromSQL("SELECT count(*) FROM f2pcwl_roster WHERE season = ? AND team_no = ?",
				Long.class, season, (short) t.getTeamNo());
		if (n != null && t.getMaxRoster() > 0 && n > t.getMaxRoster()) {
			h.put("Team " + t.getTeamNo() + " hat jetzt " + n + " Spieler – mehr als der Kader fasst ("
					+ t.getMaxRoster() + ").");
		}
		if (sp != null && sp.th() > 0 && sp.th() < t.getMinTh()) {
			h.put(sp.name() + " hat Rathaus " + sp.th() + ", Team " + t.getTeamNo() + " verlangt mindestens "
					+ t.getMinTh() + ".");
		}
		if (!F2PCwlSeason.isDryRun(season)) {
			h.put(SCHARF_HINWEIS);
		}
		return h;
	}

	private static String f2pKonflikt(String season, String tag, String anzeige) {
		Integer jetzt = DBUtil.getValueFromSQL(
				"SELECT team_no::int FROM f2pcwl_roster WHERE season = ? AND player_tag = ?", Integer.class, season,
				tag);
		return jetzt == null
				? anzeige + " steht inzwischen nicht mehr in der Aufstellung – jemand anderes war schneller."
				: anzeige + " steht inzwischen in Team " + jetzt + " – jemand anderes war schneller.";
	}

	private static String bearbeitbareSaison(String season) {
		if (season == null || !SAISON.matcher(season).matches()) {
			throw new Abbruch("Saison bitte als JJJJ-MM.", 400);
		}
		F2PCwlSeason s = F2PCwlSeason.get(season);
		if (s == null) {
			throw new Abbruch("Saison " + season + " gibt es nicht.", 404);
		}
		if (F2PCwlSeason.STATE_ABGESCHLOSSEN.equals(s.getState()) || vorbei(season)) {
			throw new Abbruch("Saison " + season + " ist abgeschlossen und bleibt, wie sie war.", 400);
		}
		return season;
	}

	/**
	 * Liegt der Monat der Saison vor dem laufenden (UTC)? Dann gilt sie hier als abgeschlossen,
	 * egal was in {@code f2pcwl_seasons.state} steht: Kein Code setzt den Zustand je auf
	 * ABGESCHLOSSEN (am 02.12.2026 standen 2026-09 bis 2026-11 noch auf LAUFEND/ANMELDUNG
	 * und waren über die Saison-Auswahl der Website bearbeitbar). An einer alten Aufstellung
	 * hängen die Bilanz und das Vorteam der Folgesaison ({@link F2PCwlRoster#herkunft}).
	 * Die CWL läuft immer innerhalb ihres Monats; wer danach wirklich korrigieren muss, nimmt
	 * {@code /f2pcwl} oder {@code cwl-planung/aendere.py}.
	 */
	static boolean vorbei(String season) {
		if (PROBE_SAISON.equals(season)) {
			return false;
		}
		String jetzt = java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString();
		return season.compareTo(jetzt) < 0;
	}

	private static F2PCwlTeam team(int teamNo) {
		F2PCwlTeam t = F2PCwlTeam.get(teamNo);
		if (t == null) {
			throw new Abbruch("Team " + teamNo + " ist nicht konfiguriert.", 400);
		}
		return t;
	}

	// ------------------------------------------------------------------
	// Hilfen
	// ------------------------------------------------------------------

	record Spieler(String tag, String name, int th, String discordId) {
	}

	static Spieler spieler(String tag) throws SQLException {
		try (PreparedStatement ps = Connection.getConnection()
				.prepareStatement("SELECT name, townhall, discord_id FROM players WHERE coc_tag = ?")) {
			ps.setString(1, tag);
			try (ResultSet rs = ps.executeQuery()) {
				if (!rs.next()) {
					return null;
				}
				String name = rs.getString("name");
				return new Spieler(tag, name == null || name.isEmpty() ? tag : name, rs.getInt("townhall"),
						rs.getString("discord_id"));
			}
		}
	}

	static String tag(String roh) {
		if (roh == null) {
			return null;
		}
		String t = roh.trim().toUpperCase();
		if (!t.startsWith("#")) {
			t = "#" + t;
		}
		return TAG.matcher(t).matches() ? t : null;
	}

	static String status(String s) {
		return "signup".equals(s) || "signoff".equals(s) ? s : null;
	}

	static String statusText(String status) {
		return "signup".equals(status) ? "angemeldet" : "signoff".equals(status) ? "abgemeldet" : "unbekannt";
	}

	private static String like(String s) {
		return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static JSONArray clans(List<String> tags) {
		JSONArray a = new JSONArray();
		for (String t : tags) {
			String n = DBUtil.getValueFromSQL("SELECT name FROM clans WHERE tag = ?", String.class, t);
			if (n == null) {
				n = DBUtil.getValueFromSQL("SELECT name FROM sideclans WHERE clan_tag = ?", String.class, t);
			}
			a.put(new JSONObject().put("tag", t).put("name", n == null ? t : n));
		}
		return a;
	}

	/** Eine Anweisung mit RETURNING; erste Spalte als Text oder null. Fehler werden geworfen, nicht geschluckt. */
	static String wert(String sql, Object... params) throws SQLException {
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				ps.setObject(i + 1, params[i]);
			}
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	private static void protokoll(String wer, String aktion, String text) {
		System.out.println("📝 Website " + aktion + " von " + wer + ": " + text);
	}

	private static JSONObject ok() {
		return new JSONObject().put("success", true);
	}

	static JSONObject fehler(String text, int status) {
		return new JSONObject().put("success", false).put("error", text).put("statusCode", status);
	}

	/** Der Stand, den der Nutzer gesehen hat, gilt nicht mehr. */
	static final class Konflikt extends RuntimeException {
		Konflikt(String text) {
			super(text);
		}
	}

	/** Eine Prüfung schlägt fehl; nichts geändert. */
	static final class Abbruch extends RuntimeException {
		final int status;

		Abbruch(String text, int status) {
			super(text);
			this.status = status;
		}
	}

	/** Für Tests: Abbruch in das Antwortformat übersetzen. */
	static JSONObject alsAntwort(Abbruch a) {
		return fehler(a.getMessage(), a.status);
	}

	static List<String> alleAktionen() {
		List<String> l = new ArrayList<>(LESEN);
		l.addAll(List.of("roster/eintragen", "roster/status", "roster/entfernen", "roster/verschieben",
				"f2pcwl/hinzufuegen", "f2pcwl/verschieben", "f2pcwl/entfernen"));
		return l;
	}
}
