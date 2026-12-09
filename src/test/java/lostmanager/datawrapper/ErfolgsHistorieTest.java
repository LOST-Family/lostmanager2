package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Review 09.12.2026: ein SQL-Fehler beim Lesen der Erfolgs-Historie galt als
 * „keine Zeile“; der nächste addAchievementDataToDB überschrieb die ganze
 * Historie mit einem einzigen Punkt. Gegen die WEGWERF-Datenbank.
 */
class ErfolgsHistorieTest {

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			Connection.getConnection().close();
		}
	}

	@Test
	void lesefehlerIstNichtKeineZeile() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("DROP TABLE IF EXISTS achievements");
		assertThrows(IllegalStateException.class, () -> Player.achievementJsonLesen("#HIST1"),
				"Tabelle fehlt = Lesefehler, nicht „noch keine Historie“");
		assertThrows(IllegalStateException.class, () -> new Player("#HIST1").getAchievementDatasDB());

		// Wie dbutil.Connection sie anlegt.
		DBUtil.executeUpdate("CREATE TABLE achievements (tag TEXT PRIMARY KEY, data JSONB NOT NULL, "
				+ "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
		assertNull(Player.achievementJsonLesen("#HIST1"), "keine Zeile");
		DBUtil.executeUpdate("INSERT INTO achievements (tag, data) VALUES ('#HIST1', '{\"WINS\":[]}'::jsonb)");
		assertEquals("{\"WINS\": []}", Player.achievementJsonLesen("#HIST1"));
		DBUtil.executeUpdate("DELETE FROM achievements WHERE tag = '#HIST1'");
	}
}
