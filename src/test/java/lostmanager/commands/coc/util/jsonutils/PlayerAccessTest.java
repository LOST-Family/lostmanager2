package lostmanager.commands.coc.util.jsonutils;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.stream.Collectors;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;

/** Wer darf wessen JSON sehen: Zugriff und Autocomplete müssen für jede Rolle dasselbe ergeben. */
class PlayerAccessTest extends RollenBasis {

	static final String NUTZER = "9100000000000000071";
	static final String ANDERER = "9100000000000000072";
	static final String EIGEN = "#RTPAEIGEN", CLAN1_M = "#RTPACEINS", CLAN2_M = "#RTPACZWEI", OHNE = "#RTPAOHNE";
	static final List<String> ALLE = List.of(EIGEN, CLAN1_M, CLAN2_M, OHNE);

	@BeforeEach
	void daten() {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS userjsons (userid TEXT NOT NULL, tag TEXT NOT NULL, json JSONB NOT NULL, "
				+ "timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (userid, tag))");
		user(ANDERER, false);
		spieler(CLAN1_M, ANDERER, CLAN1, "member");
		spieler(CLAN2_M, ANDERER, CLAN2, "member");
		for (String tag : ALLE) {
			DBUtil.executeUpdate("DELETE FROM userjsons WHERE tag = ?", tag);
			DBUtil.executeUpdate("INSERT INTO userjsons (userid, tag, json) VALUES (?, ?, '{}')", ANDERER, tag);
		}
	}

	@AfterEach
	void wegraeumen() {
		for (String tag : ALLE) {
			DBUtil.executeUpdate("DELETE FROM userjsons WHERE tag = ?", tag);
		}
	}

	/** Prüft beide Wege auf einmal. */
	private void sieht(String nutzer, String... tags) {
		Set<String> soll = Set.of(tags);
		assertEquals(soll, ALLE.stream().filter(t -> PlayerAccess.canAccess(new User(nutzer), t)).collect(Collectors.toSet()),
				"Zugriff");
		assertEquals(soll, PlayerAccess.choices(new User(nutzer), "#RTPA").stream().map(c -> c.getAsString())
				.filter(ALLE::contains).collect(Collectors.toSet()), "Vorschläge");
	}

	@Test
	void mitgliedUndAeltesterSehenNurEigene() {
		user(NUTZER, false);
		spieler(EIGEN, NUTZER, CLAN1, "admin");
		sieht(NUTZER, EIGEN);
	}

	@Test
	void vizeSiehtNurDenEigenenClan() {
		user(NUTZER, false);
		spieler(EIGEN, NUTZER, CLAN1, "coLeader");
		sieht(NUTZER, EIGEN, CLAN1_M);
	}

	@Test
	void versteckterVizeUndAnfuehrerWieVize() {
		user(NUTZER, false);
		spieler(EIGEN, NUTZER, CLAN1, "hiddencoleader");
		sieht(NUTZER, EIGEN, CLAN1_M);
		DBUtil.executeUpdate("UPDATE clan_members SET clan_role = 'leader' WHERE player_tag = ?", EIGEN);
		sieht(NUTZER, EIGEN, CLAN1_M);
	}

	@Test
	void vizeInZweiClansSiehtBeideAberNieSpielerOhneClan() {
		user(NUTZER, false);
		spieler(EIGEN, NUTZER, CLAN1, "coLeader");
		spieler("#RTPAZWEIT", NUTZER, CLAN2, "leader");
		sieht(NUTZER, EIGEN, CLAN1_M, CLAN2_M);
	}

	@Test
	void adminUndAusnahmeSehenAlle() {
		user(NUTZER, true);
		sieht(NUTZER, EIGEN, CLAN1_M, CLAN2_M, OHNE);
		sieht(PlayerAccess.UNRESTRICTED_USER_ID, EIGEN, CLAN1_M, CLAN2_M, OHNE);
	}

	@Test
	void unbekannterNutzerSiehtNichts() {
		user(NUTZER, false);
		sieht(NUTZER);
		assertFalse(PlayerAccess.canAccess(new User(NUTZER), null));
	}
}
