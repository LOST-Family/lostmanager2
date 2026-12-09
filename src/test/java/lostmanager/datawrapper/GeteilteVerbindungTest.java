package lostmanager.datawrapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.commands.coc.util.clanutils.cwdonator;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.Tuple;

/**
 * Review 09.12.2026: Der Bot hält EINE Datenbankverbindung für alle Threads
 * (dbutil.Connection). Die Listen des CW-Spenders holten sie per
 * try-with-resources und schlossen sie danach – mitten in fremde Abfragen
 * (Journal 18.11.2026 13:35 UTC: „Error picking player from List A for event:
 * This connection has been closed.“, während 14 CW-Start-Events gleichzeitig
 * feuerten). DBUtil schluckt solche Fehler: Kickpunkte, Abmeldungen und
 * Event-Ansprüche gingen dann still verloren.
 *
 * Gegen die WEGWERF-Datenbank (LEGEND_TEST_DB_URL), überspringt sich ohne.
 */
class GeteilteVerbindungTest {

	static final String CLAN = "#2TESTVRB";

	@BeforeEach
	void aufbau() {
		assumeTrue(F2PCwlNachtragTest.verbinden(), "keine Wegwerf-Datenbank (LEGEND_TEST_DB_URL)");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS cwdonator_lists (clan_tag TEXT PRIMARY KEY, "
				+ "list_a TEXT[] DEFAULT '{}', list_b TEXT[] DEFAULT '{}')");
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS clan_members (clan_tag TEXT, player_tag TEXT PRIMARY KEY, "
				+ "clan_role TEXT, added_by_discord_id TEXT, joined_at TIMESTAMP)");
		DBUtil.executeUpdate("DELETE FROM cwdonator_lists WHERE clan_tag = ?", CLAN);
	}

	@AfterAll
	static void trennen() throws Exception {
		if (System.getenv("LEGEND_TEST_DB_URL") != null) {
			Connection.getConnection().close();
		}
	}

	private static Object rufe(Object ziel, String name, Object... args) throws Exception {
		for (Method m : ziel.getClass().getDeclaredMethods()) {
			if (m.getName().equals(name) && m.getParameterCount() == args.length) {
				m.setAccessible(true);
				return m.invoke(ziel, args);
			}
		}
		throw new NoSuchMethodException(name);
	}

	private static void pruefeOffen(java.sql.Connection vorher, String wo) throws Exception {
		assertFalse(vorher.isClosed(), wo + " hat die geteilte Verbindung geschlossen");
		assertSame(vorher, Connection.getConnection(), wo + ": geteilte Verbindung wurde ersetzt");
	}

	@Test
	void listenDesSpenderEventsLassenDieVerbindungOffen() throws Exception {
		ListeningEvent le = new ListeningEvent(1);
		java.sql.Connection conn = Connection.getConnection();
		rufe(le, "initializeAndSyncListsForEvent", CLAN, new Clan(CLAN));
		pruefeOffen(conn, "initializeAndSyncListsForEvent");
		assertEquals(1, DBUtil.getValueFromSQL("SELECT count(*) FROM cwdonator_lists WHERE clan_tag = ?",
				Long.class, CLAN).intValue(), "Listen wurden nicht angelegt");
		rufe(le, "pickPlayerFromListAForEvent", CLAN, new ArrayList<Player>(), new Tuple<>(1, 5), false, null);
		pruefeOffen(conn, "pickPlayerFromListAForEvent");
	}

	@Test
	void listenDesSpenderBefehlsLassenDieVerbindungOffen() throws Exception {
		cwdonator befehl = new cwdonator();
		java.sql.Connection conn = Connection.getConnection();
		rufe(befehl, "initializeAndSyncLists", CLAN, new Clan(CLAN));
		pruefeOffen(conn, "initializeAndSyncLists");
		rufe(befehl, "pickPlayerFromListA", CLAN, new ArrayList<Player>(), new Tuple<>(1, 5), false, null);
		pruefeOffen(conn, "pickPlayerFromListA");
	}
}
