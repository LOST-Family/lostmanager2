package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;

/** /kpadd: Formular, Rechte, Ablauf, Fehlerwege – gegen die Wegwerf-Datenbank, Discord als Attrappe. */
class KpAddTest extends KpBasis {

	static Map<String, String> felder(String grund, String menge, String datum, String tag) {
		return Map.of("reason", grund, "amount", menge, "date", datum, "tag", tag);
	}

	@Test
	void slashZeigtFormularMitVorgaben() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('CW vergessen', ?, 3)",
				CLAN_A);
		Lauf l = befehl("kpadd", VIZE_A, "player", SPIELER_A, "reason", "CW vergessen");
		new kpadd().onSlashCommandInteraction(l.slash);
		assertNotNull(l.modal, "Formular erwartet, bekam: " + l.antworten);
		assertEquals("3", l.feld("amount"), "Anzahl aus der Vorlage");
		assertEquals("CW vergessen", l.feld("reason"));
		assertEquals(SPIELER_A, l.feld("tag"));
		// Berliner Datum wie im Code (vorher JVM-Zone UTC: zwischen 23 und 24 Uhr UTC rot)
		assertEquals(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Berlin")).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")),
				l.feld("date"));
	}

	@Test
	void slashOhneVorlageLaesstAnzahlLeer() throws Exception {
		Lauf l = befehl("kpadd", VIZE_A, "player", SPIELER_A);
		new kpadd().onSlashCommandInteraction(l.slash);
		assertNotNull(l.modal);
		assertNull(l.feld("amount"));
	}

	@Test
	void slashFremderBefehlWirdIgnoriert() {
		Lauf l = befehl("kpedit", VIZE_A, "player", SPIELER_A);
		new kpadd().onSlashCommandInteraction(l.slash);
		assertNull(l.modal);
		assertTrue(l.antworten.isEmpty());
	}

	@Test
	void slashRechtePruefungNachClan() throws Exception {
		// Vize des anderen Clans, einfaches Mitglied: beide abgewiesen
		for (String wer : new String[] { VIZE_B, MITGLIED_A }) {
			Lauf l = befehl("kpadd", wer, "player", SPIELER_A);
			new kpadd().onSlashCommandInteraction(l.slash);
			assertNull(l.modal, wer);
			assertTrue(l.antworten.get(0).contains("Vize-Anführer"), l.antworten.toString());
		}
		// Admin darf in jedem Clan
		Lauf a = befehl("kpadd", ADMIN, "player", SPIELER_B);
		new kpadd().onSlashCommandInteraction(a.slash);
		assertNotNull(a.modal);
	}

	@Test
	void slashSpielerOhneClanUndClanOhneEinstellungen() throws Exception {
		Lauf l = befehl("kpadd", VIZE_A, "player", SPIELER_OHNE_CLAN);
		new kpadd().onSlashCommandInteraction(l.slash);
		assertTrue(l.antworten.get(0).contains("in keinem Clan"));
		assertNull(l.modal);
		Lauf o = befehl("kpadd", ADMIN, "player", SPIELER_OHNE);
		new kpadd().onSlashCommandInteraction(o.slash);
		assertTrue(o.antworten.get(0).contains("clanconfig"), o.antworten.toString());
		assertNull(o.modal);
		Lauf k = befehl("kpadd", VIZE_A);
		new kpadd().onSlashCommandInteraction(k.slash);
		assertTrue(k.antworten.get(0).contains("verpflichtend"));
	}

	@Test
	void formularLegtKickpunktAn() throws Exception {
		Lauf l = formular("kpadd", VIZE_A, felder("CW vergessen", "2", "10.12.2026", SPIELER_A));
		new kpadd().onModalInteraction(l.modalEvent);
		String text = l.antwort();
		assertTrue(text.contains("wurde hinzugefügt"), text);
		assertTrue(text.contains("Anzahl: 2"), text);
		assertEquals(1, zahl("SELECT count(*) FROM kickpoints WHERE player_tag = ? AND amount = 2 AND clan_tag = ?",
				SPIELER_A, CLAN_A));
		assertEquals(VIZE_A, DBUtil.getValueFromSQL("SELECT created_by_discord_id FROM kickpoints WHERE player_tag = ?",
				String.class, SPIELER_A));
		assertEquals(Instant.parse("2026-12-09T23:00:00Z").getEpochSecond(),
				zahl("SELECT extract(epoch FROM date)::bigint FROM kickpoints WHERE player_tag = ?", SPIELER_A),
				"Datum = Berliner Mitternacht");
	}

	/** Beleg für den Zeitzonenfehler: Ablauf = Berliner Mitternacht, auch wenn die JVM in UTC läuft. */
	@Test
	void formularAblaufIstBerlinerMitternachtInUtcJvm() throws Exception {
		TimeZone vorher = TimeZone.getDefault();
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			// Clan A: 30 Tage. Winter: 10.12.2026 + 30 = 09.01.2027 00:00 Berlin = 08.01. 23:00 UTC
			Lauf w = formular("kpadd", VIZE_A, felder("Winter", "1", "10.12.2026", SPIELER_A));
			new kpadd().onModalInteraction(w.modalEvent);
			w.antwort();
			assertEquals(Instant.parse("2027-01-08T23:00:00Z").getEpochSecond(),
					zahl("SELECT extract(epoch FROM expires_at)::bigint FROM kickpoints WHERE description = 'Winter'"));
			// Sommer: 15.07.2026 + 30 = 14.08.2026 00:00 CEST = 13.08. 22:00 UTC
			Lauf s = formular("kpadd", VIZE_A, felder("Sommer", "1", "15.07.2026", SPIELER_A));
			new kpadd().onModalInteraction(s.modalEvent);
			s.antwort();
			assertEquals(Instant.parse("2026-08-13T22:00:00Z").getEpochSecond(),
					zahl("SELECT extract(epoch FROM expires_at)::bigint FROM kickpoints WHERE description = 'Sommer'"));
		} finally {
			TimeZone.setDefault(vorher);
		}
	}

	@Test
	void formularMeldetBereitsAbgelaufenUndMaximum() throws Exception {
		Lauf alt = formular("kpadd", VIZE_A, felder("Alt", "1", "01.01.2020", SPIELER_A));
		new kpadd().onModalInteraction(alt.modalEvent);
		assertTrue(alt.antwort().contains("bereits abgelaufen"));
		Lauf voll = formular("kpadd", VIZE_A, felder("Viel", "6", java.time.LocalDate.now()
				.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")), SPIELER_A));
		new kpadd().onModalInteraction(voll.modalEvent);
		assertTrue(voll.antwort().contains("maximale Anzahl"), voll.antwort());
	}

	@Test
	void formularMeldetAbmeldung() throws Exception {
		DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS member_signoffs (id bigserial PRIMARY KEY, "
				+ "player_tag text NOT NULL UNIQUE, start_date timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, "
				+ "end_date timestamp, reason text, created_by_discord_id text NOT NULL, "
				+ "created_at timestamp DEFAULT CURRENT_TIMESTAMP, receive_pings boolean DEFAULT false)");
		DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag = ?", SPIELER_A);
		DBUtil.executeUpdate(
				"INSERT INTO member_signoffs (player_tag, start_date, end_date, created_by_discord_id) VALUES (?, now() - interval '1 day', NULL, ?)",
				SPIELER_A, VIZE_A);
		try {
			Lauf l = formular("kpadd", VIZE_A, felder("Weg", "1", "10.12.2026", SPIELER_A));
			new kpadd().onModalInteraction(l.modalEvent);
			assertTrue(l.antwort().contains("abgemeldet"), l.antwort());
			assertTrue(l.antwort().contains("unbegrenzt"));
		} finally {
			DBUtil.executeUpdate("DELETE FROM member_signoffs WHERE player_tag = ?", SPIELER_A);
		}
	}

	@Test
	void formularFehlerwegeSchreibenNichts() throws Exception {
		String[][] faelle = {
				{ "x", "abc", "10.12.2026", SPIELER_A, "eine Zahl" },
				{ "x", "1", "2026-12-10", SPIELER_A, "Ungültiges Format" },
				{ "x", "1", "10.12.2026", SPIELER_OHNE_CLAN, "in keinem Clan" },
				{ "x", "1", "10.12.2026", SPIELER_OHNE, "clanconfig" },
		};
		for (String[] f : faelle) {
			Lauf l = formular("kpadd", ADMIN, felder(f[0], f[1], f[2], f[3]));
			new kpadd().onModalInteraction(l.modalEvent);
			assertTrue(l.antwort().contains(f[4]), f[2] + " / " + f[3] + ": " + l.antwort());
		}
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE clan_tag LIKE '#KPT%'"));
	}

	/** Das Tag im Formular ist frei änderbar: Recht gegen den Clan des eingetragenen Spielers prüfen. */
	@Test
	void formularRechtGegenGeaendertesTag() throws Exception {
		Lauf l = formular("kpadd", VIZE_B, felder("Fremd", "1", "10.12.2026", SPIELER_A));
		new kpadd().onModalInteraction(l.modalEvent);
		assertTrue(l.antwort().contains("Vize-Anführer"), l.antwort());
		Lauf m = formular("kpadd", MITGLIED_A, felder("Fremd", "1", "10.12.2026", SPIELER_A));
		new kpadd().onModalInteraction(m.modalEvent);
		assertTrue(m.antwort().contains("Vize-Anführer"));
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE clan_tag LIKE '#KPT%'"));
	}

	/** Das gleiche für ein Tag, das auf einen Clan ohne Einstellungen zeigt: Antwort, kein Hänger, nichts geschrieben. */
	@Test
	void formularClanOhneEinstellungenHaengtNicht() throws Exception {
		Lauf l = formular("kpadd", ADMIN, felder("CW", "1", "10.12.2026", SPIELER_OHNE));
		new kpadd().onModalInteraction(l.modalEvent);
		assertTrue(l.antwort().contains("clanconfig"));
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE clan_tag LIKE '#KPT%'"));
	}

	@Test
	void formularZuLangerGrundWirdDeutlichAbgewiesen() throws Exception {
		Lauf l = formular("kpadd", VIZE_A, felder("x".repeat(101), "1", "10.12.2026", SPIELER_A));
		new kpadd().onModalInteraction(l.modalEvent);
		String text = l.antwort();
		assertTrue(text.contains("100"), "Meldung nennt die Grenze: " + text);
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE clan_tag LIKE '#KPT%'"));
	}

	/**
	 * Die Kickpunkt-ID ist eine Identity-Spalte der Datenbank (kein getAvailableKPID wie in CR/BS):
	 * gleichzeitige Einträge dürfen keine ID doppelt vergeben und keinen Eintrag verlieren.
	 */
	@Test
	void gleichzeitigeEintraegeVerlierenNichts() throws Exception {
		int n = 40;
		List<Lauf> laeufe = new ArrayList<>();
		List<Thread> threads = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Lauf l = formular("kpadd", VIZE_A, felder("Rennen " + i, "1", "10.12.2026", SPIELER_A));
			laeufe.add(l);
			threads.add(new Thread(() -> new kpadd().onModalInteraction(l.modalEvent)));
		}
		threads.forEach(Thread::start);
		for (Thread t : threads) {
			t.join();
		}
		for (Lauf l : laeufe) {
			assertTrue(l.antwort().contains("wurde hinzugefügt"), l.antwort());
		}
		assertEquals(n, zahl("SELECT count(*) FROM kickpoints WHERE description LIKE 'Rennen %'"));
		assertEquals(n, zahl("SELECT count(DISTINCT id) FROM kickpoints WHERE description LIKE 'Rennen %'"));
		long ids = laeufe.stream().map(l -> l.antworten.get(0).replaceAll("(?s).*ID: (\\d+).*", "$1")).distinct().count();
		assertEquals(n, ids, "jede Erfolgsmeldung nennt eine andere ID");
	}
}
