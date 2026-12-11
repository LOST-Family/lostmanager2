package lostmanager.commands.coc.util.playerutils;

import static org.junit.jupiter.api.Assertions.*;

import java.time.YearMonth;
import java.time.ZoneId;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;

/**
 * /wins von außen: Parameterprüfung, Einzelspieler, Clanliste. CoC-API als lokale
 * Attrappe (Profil mit „Conqueror“), Wegwerf-DB.
 */
class WinsBefehlTest extends RollenBasis {

	static final String NUTZER = "9100000000000000801";
	static final String AKTUELL = YearMonth.now(ZoneId.of("Europe/Berlin")).toString();

	/**
	 * achievements wie in der echten Datenbank (data TEXT, pg_dump vom 10.12.2026). Der
	 * ErfolgsHistorieTest legt die Tabelle in der gemeinsamen Wegwerf-DB als JSONB an
	 * (Form aus dbutil.Connection) – darin scheitert jedes Schreiben des Bots still.
	 */
	@org.junit.jupiter.api.BeforeEach
	void achievementsWieProduktiv() {
		DBUtil.executeUpdate("DROP TABLE IF EXISTS achievements");
		DBUtil.executeUpdate("CREATE TABLE achievements (tag text PRIMARY KEY, data text)");
	}

	@AfterEach
	void achievementsWeg() {
		if (System.getenv("LEGEND_TEST_DB_URL") != null && lostmanager.datawrapper.F2PCwlNachtragTest.verbinden()) {
			DBUtil.executeUpdate("DELETE FROM achievements WHERE tag LIKE '#RT%'");
			DBUtil.executeUpdate("DELETE FROM achievement_data WHERE player_tag LIKE '#RT%'");
		}
	}

	static void profil(String tag, int siege) {
		API.put("/players/" + tag, new JSONObject().put("tag", tag).put("name", "Name " + tag).put("achievements",
				new JSONArray().put(new JSONObject().put("name", "Conqueror").put("value", siege))).toString());
	}

	/** Stand zum Monatsbeginn (Berlin) speichern, wie es das Saisonende-Event tut; danach {@code jetzt} Siege. */
	static void monatsanfang(String tag, int anfang, int jetzt) {
		profil(tag, anfang);
		java.sql.Timestamp beginn = java.sql.Timestamp.from(YearMonth.now(ZoneId.of("Europe/Berlin")).atDay(1)
				.atStartOfDay(ZoneId.of("Europe/Berlin")).plusMinutes(1).toInstant());
		new lostmanager.datawrapper.Player(tag).addAchievementDataToDB(lostmanager.datawrapper.AchievementData.Type.WINS,
				beginn);
		profil(tag, jetzt);
	}

	String wins(String... optionen) throws Exception {
		Lauf l = befehl("wins", NUTZER, optionen);
		new wins().onSlashCommandInteraction(l.event);
		return l.antwort();
	}

	@Test
	void parameterPruefung() throws Exception {
		user(NUTZER, false);
		assertTrue(wins().contains("Einer der beiden Parameter"));
		assertTrue(wins("clan", CLAN1, "player", "#RTX").contains("nur einen Parameter"));
		assertTrue(wins("clan", CLAN1).contains("Season Parameter ist erforderlich"));
		assertTrue(wins("clan", CLAN1, "season", "Sommer").contains("Unbekannte Season"));
	}

	@Test
	void unverlinkterSpieler() throws Exception {
		user(NUTZER, false);
		assertTrue(wins("player", "#RTUNBEKANNT", "season", AKTUELL).contains("nicht verifiziert"));
	}

	@Test
	void einzelspielerErsterStandMitWarnung() throws Exception {
		user(NUTZER, false);
		spieler("#RTW1", NUTZER, CLAN1, "member");
		monatsanfang("#RTW1", 1000, 1042);
		String a = wins("player", "#RTW1", "season", AKTUELL);
		assertTrue(a.contains("**42** Wins in dieser Season"), a);
		assertFalse(a.contains("⚠️"), "Stand vom Monatsbeginn: keine Warnung: " + a);
	}

	@Test
	void clanlisteMitVielenMitgliedernBleibtImEmbed() throws Exception {
		user(NUTZER, false);
		// clan_members wird nur per Befehl gepflegt (Austritte bemerkt der Bot nicht): der
		// Bestand eines Clans kann deutlich über 50 liegen.
		for (int i = 0; i < 120; i++) {
			String tag = "#RTWINSLANG" + i;
			DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", tag, NUTZER,
					"Ein_recht_langer_Name" + i);
			DBUtil.executeUpdate("INSERT INTO clan_members (player_tag, clan_tag, clan_role) VALUES (?, ?, 'member')",
					tag, CLAN1);
			monatsanfang(tag, 1000, 1000 + i);
		}
		String a = wins("clan", CLAN1, "season", AKTUELL);
		assertFalse(a.contains("Fehler aufgetreten"), a);
		assertTrue(a.length() <= 4096, "Embed-Grenze: " + a.length());
		assertTrue(a.contains("1. Ein\\_recht\\_langer\\_Name119"), "meiste Wins zuerst: " + a);
		assertTrue(a.contains(" weitere"), "gekürzt mit Hinweis: " + a);
	}

	@Test
	void clanOhneMitglieder() throws Exception {
		user(NUTZER, false);
		String a = wins("clan", CLAN2, "season", AKTUELL);
		assertTrue(a.contains("Keine Mitglieder gefunden."), a);
	}
}
