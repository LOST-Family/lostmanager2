package lostmanager.verwaltung;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.regex.Pattern;

import org.json.JSONObject;

import lostmanager.Bot;
import lostmanager.apiutil.ApiResponse;
import lostmanager.apiutil.ApiUtil;
import lostmanager.datawrapper.AchievementData;
import lostmanager.datawrapper.Player;
import lostmanager.dbutil.DBUtil;

/**
 * Einen Clash-of-Clans-Account mit einem Discord-Nutzer verknüpfen – geprüft über den
 * API-Token aus dem Spiel. Eine Stelle für beide Wege: {@code /verify} auf LOST Family und
 * der lokale Endpunkt {@code POST /api/verknuepfen}, über den der Ticket-Bot Bewerber im
 * Ticket verifiziert (Auftrag ticket-verify, 26.12.2026).
 *
 * Was hier NICHT passiert: Rollen und Spitznamen. Die setzt der jeweilige Weg auf seinem
 * Server selbst ({@code /verify} auf LOST Family, der Ticket-Bot auf dem Bewerbungsserver).
 *
 * <b>Der API-Token des Spielers</b> geht nur in den Rumpf der Anfrage an Supercell. Er wird
 * nie geloggt, nie gespeichert und steht in keiner Meldung – auch nicht in einer Ausnahme
 * (die Antwort von {@code verifytoken} enthält ihn, deshalb wird ihr Rumpf nie ausgegeben).
 */
public final class Verknuepfung {

	public enum Ergebnis {
		/** Neu verknüpft. */
		VERKNUEPFT,
		/** War schon mit genau diesem Nutzer verknüpft – zählt als Erfolg. */
		SCHON_DEINER,
		/** Token stimmt, aber der Account gehört in der Datenbank schon jemand anderem. */
		ANDERER,
		TOKEN_FALSCH,
		TAG_UNBEKANNT,
		/** Supercell gestört, Wartung, Key-Problem, Zeitüberschreitung. */
		API_GESTOERT,
		/** Eingabe unvollständig (kein Tag, keine Nutzer-ID). */
		UNGUELTIG,
		/** Datenbank hat nicht mitgespielt. */
		INTERN;

		public boolean erfolg() {
			return this == VERKNUEPFT || this == SCHON_DEINER;
		}
	}

	/**
	 * @param tag           normalisierter Tag (oder die Eingabe, wenn sie unbrauchbar war)
	 * @param name          Name laut API, sonst null
	 * @param rathaus       Rathauslevel laut API, sonst null
	 * @param anzahlKonten  verknüpfte Accounts des Nutzers danach (für „erster Account“ bei /verify)
	 * @param verknuepftMit Discord-ID des bisherigen Inhabers bei {@link Ergebnis#ANDERER}; nur für
	 *                      {@code /verify}, der Endpunkt gibt sie nie heraus
	 */
	public record Antwort(Ergebnis ergebnis, String tag, String name, Integer rathaus, int anzahlKonten,
			String verknuepftMit) {
	}

	/** Die beiden Abfragen bei Supercell – austauschbar für Tests. */
	public interface Api {
		ApiResponse spieler(String tag);

		ApiResponse tokenPruefen(String tag, String token);
	}

	/**
	 * Form eines Spieler-Tags nach dem Normalisieren. Bewusst nur Großbuchstaben und Ziffern statt
	 * Supercells Alphabet (0289PYLQGRJCUV): was die API nicht kennt, beantwortet sie mit 404 – hier
	 * geht es nur darum, dass nichts anderes als ein Tag in die Adresse gerät.
	 */
	private static final Pattern TAG = Pattern.compile("#[0-9A-Z]{3,15}");
	/** Spieler-Tokens sind kurze Buchstaben-/Ziffernfolgen; alles andere geht gar nicht erst raus. */
	private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9]{1,64}");
	private static final Pattern SNOWFLAKE = Pattern.compile("\\d{15,20}");

	private static volatile Api api = new EchteApi();

	private Verknuepfung() {
	}

	/** Nur für Tests: CoC-API durch eine Attrappe ersetzen (null = echte API). */
	public static void setzeApiFuerTests(Api attrappe) {
		api = attrappe == null ? new EchteApi() : attrappe;
	}

	/** Wie bei {@code /verify}: groß, O → 0, mit #, ohne Leerzeichen. */
	public static String normalisiereTag(String roh) {
		if (roh == null) {
			return "";
		}
		String t = roh.strip().replaceAll("\\s+", "").toUpperCase().replace('O', '0');
		if (!t.isEmpty() && !t.startsWith("#")) {
			t = "#" + t;
		}
		return t;
	}

	/**
	 * Prüft Tag und Token und verknüpft. Langsam (bis zu zwei API-Abfragen) – nie im
	 * Gateway-Thread aufrufen.
	 */
	public static Antwort pruefeUndVerknuepfe(String tagRoh, String token, String discordId) {
		final String tag = normalisiereTag(tagRoh);
		if (tag.isEmpty() || discordId == null || !SNOWFLAKE.matcher(discordId).matches()) {
			return new Antwort(Ergebnis.UNGUELTIG, tag, null, null, 0, null);
		}
		if (!TAG.matcher(tag).matches()) {
			return new Antwort(Ergebnis.TAG_UNBEKANNT, tag, null, null, 0, null);
		}
		final String tok = token == null ? "" : token.strip();

		// 1. Gibt es den Account?
		if (ApiUtil.PAUSE.gesperrt()) {
			return new Antwort(Ergebnis.API_GESTOERT, tag, null, null, 0, null);
		}
		final ApiResponse profil = api.spieler(tag);
		if (profil.status() == 404 || profil.status() == 400) {
			ApiUtil.PAUSE.erfolg();
			return new Antwort(Ergebnis.TAG_UNBEKANNT, tag, null, null, 0, null);
		}
		if (profil.status() != 200) {
			stoerungMerken(profil.status());
			return new Antwort(Ergebnis.API_GESTOERT, tag, null, null, 0, null);
		}
		ApiUtil.PAUSE.erfolg();
		final String name;
		final Integer rathaus;
		try {
			final JSONObject j = new JSONObject(profil.body());
			name = j.getString("name");
			rathaus = j.has("townHallLevel") ? j.getInt("townHallLevel") : null;
		} catch (RuntimeException e) {
			return new Antwort(Ergebnis.API_GESTOERT, tag, null, null, 0, null);
		}

		// 2. Schon mit genau diesem Nutzer verknüpft? Dann ist nichts zu tun – ohne Token.
		final String bisher = inhaber(tag);
		if (discordId.equals(bisher)) {
			return new Antwort(Ergebnis.SCHON_DEINER, tag, name, rathaus, anzahlKonten(discordId), null);
		}

		// 3. Gehört er dem Nutzer? Erst danach verraten wir, dass er schon jemand anderem zugeordnet ist.
		if (!TOKEN.matcher(tok).matches()) {
			return new Antwort(Ergebnis.TOKEN_FALSCH, tag, name, rathaus, 0, null);
		}
		final ApiResponse pruefung = api.tokenPruefen(tag, tok);
		if (pruefung.status() != 200) {
			// 400/404 bei verifytoken: kein gültiger Token für diesen Tag
			if (pruefung.status() == 400 || pruefung.status() == 404) {
				ApiUtil.PAUSE.erfolg();
				return new Antwort(Ergebnis.TOKEN_FALSCH, tag, name, rathaus, 0, null);
			}
			stoerungMerken(pruefung.status());
			return new Antwort(Ergebnis.API_GESTOERT, tag, name, rathaus, 0, null);
		}
		final String status;
		try {
			status = new JSONObject(pruefung.body()).optString("status", "");
		} catch (RuntimeException e) {
			return new Antwort(Ergebnis.API_GESTOERT, tag, name, rathaus, 0, null);
		}
		if (!"ok".equals(status)) {
			return new Antwort(Ergebnis.TOKEN_FALSCH, tag, name, rathaus, 0, null);
		}
		if (bisher != null) {
			return new Antwort(Ergebnis.ANDERER, tag, name, rathaus, 0, bisher);
		}

		// 4. Verknüpfen. ON CONFLICT statt vorher fragen: zwei gleichzeitige Versuche für denselben
		// Tag ergeben genau eine Zeile, der zweite liest danach den Inhaber neu.
		final var ergebnis = DBUtil.executeUpdate(
				"INSERT INTO players (coc_tag, discord_id, name, townhall) VALUES (?, ?, ?, ?) ON CONFLICT (coc_tag) DO NOTHING",
				tag, discordId, name, rathaus);
		final String jetzt = inhaber(tag);
		if (jetzt == null) {
			return new Antwort(Ergebnis.INTERN, tag, name, rathaus, 0, null);
		}
		if (!discordId.equals(jetzt)) {
			return new Antwort(Ergebnis.ANDERER, tag, name, rathaus, 0, jetzt);
		}
		final boolean neu = ergebnis != null && ergebnis.getSecond() != null && ergebnis.getSecond() > 0;
		if (!neu) {
			return new Antwort(Ergebnis.SCHON_DEINER, tag, name, rathaus, anzahlKonten(discordId), null);
		}
		// Wie bisher bei /verify: Startwert der Wins für den neu verknüpften Spieler
		try {
			new Player(tag).addAchievementDataToDB(AchievementData.Type.WINS, new Timestamp(System.currentTimeMillis()));
		} catch (Exception e) {
			System.err.println("Startwert der Wins für " + tag + " nicht gespeichert: " + e.getClass().getSimpleName());
		}
		return new Antwort(Ergebnis.VERKNUEPFT, tag, name, rathaus, anzahlKonten(discordId), null);
	}

	private static void stoerungMerken(int status) {
		if (status < 0 || status >= 500) {
			ApiUtil.PAUSE.ausfall(status);
		}
	}

	private static String inhaber(String tag) {
		return DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, tag);
	}

	private static int anzahlKonten(String discordId) {
		final Long n = DBUtil.getValueFromSQL("SELECT COUNT(*) FROM players WHERE discord_id = ?", Long.class, discordId);
		return n == null ? 0 : n.intValue();
	}

	/** Die echte Supercell-API, mit Frist. Rümpfe werden nie geloggt (verifytoken enthält den Token). */
	static final class EchteApi implements Api {
		private static final Duration FRIST = Duration.ofSeconds(15);

		private static HttpClient client() {
			return Bot.httpClient != null ? Bot.httpClient : HttpClient.newHttpClient();
		}

		private static String pfad(String tag) {
			return ApiUtil.basisUrl() + "/players/" + URLEncoder.encode(tag, StandardCharsets.UTF_8);
		}

		@Override
		public ApiResponse spieler(String tag) {
			return senden(HttpRequest.newBuilder(URI.create(pfad(tag))).GET());
		}

		@Override
		public ApiResponse tokenPruefen(String tag, String token) {
			final String rumpf = new JSONObject().put("token", token).toString();
			return senden(HttpRequest.newBuilder(URI.create(pfad(tag) + "/verifytoken"))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(rumpf)));
		}

		private static ApiResponse senden(HttpRequest.Builder b) {
			try {
				final HttpResponse<String> r = client().send(b.timeout(FRIST)
						.header("Authorization", "Bearer " + ApiUtil.apiKey())
						.header("Accept", "application/json").build(), HttpResponse.BodyHandlers.ofString());
				return new ApiResponse(r.statusCode(), r.body());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return new ApiResponse(-1, null);
			} catch (Exception e) {
				// Bewusst nur die Klasse: die Meldung könnte Teile der Anfrage enthalten.
				System.err.println("Verknüpfung: CoC-API nicht erreichbar (" + e.getClass().getSimpleName() + ")");
				return new ApiResponse(-1, null);
			}
		}
	}
}
