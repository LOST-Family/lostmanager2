package lostmanager.commands.coc.kickpoints;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;

/** /kpedit, /kpremove und die Gründe-Befehle: Rechte, Ergebnis in der DB, Schreibfehler. */
class KpBearbeitenTest extends KpBasis {

	/** Kickpunkt mit festem Datum/Ablauf (UTC-Zeitpunkte). */
	static long fest(String spieler, String clan, String datum, String ablauf) {
		return DBUtil.executeUpdate(
				"INSERT INTO kickpoints (player_tag, clan_tag, date, amount, description, created_by_discord_id, created_at, expires_at) "
						+ "VALUES (?, ?, ?::timestamptz, 2, 'Alt', ?, now(), ?::timestamptz)",
				spieler, clan, datum, VIZE_A, ablauf).getFirst();
	}

	long epoch(String spalte, long id) {
		return zahl("SELECT extract(epoch FROM " + spalte + ")::bigint FROM kickpoints WHERE id = ?", id);
	}

	@BeforeEach
	void trigger() {
		// Schreibfehler nur für Zeilen mit Namen/Beschreibung 'SPERRE' (und clan_settings von Clan B)
		DBUtil.executeUpdate("CREATE OR REPLACE FUNCTION kpt_sperre() RETURNS trigger AS $$ BEGIN "
				+ "RAISE EXCEPTION 'kpt: Schreibfehler erzwungen'; END $$ LANGUAGE plpgsql");
	}

	@AfterEach
	void triggerWeg() {
		DBUtil.executeUpdate("DROP TRIGGER IF EXISTS kpt_gruende ON kickpoint_reasons");
		DBUtil.executeUpdate("DROP TRIGGER IF EXISTS kpt_kp ON kickpoints");
		DBUtil.executeUpdate("DROP TRIGGER IF EXISTS kpt_cs ON clan_settings");
	}

	// ------------------------------------------------------------------ kpedit

	@Test
	void editSlashFormularUndRechte() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf ok = befehl("kpedit", VIZE_A, "id", id + "");
		new kpedit().onSlashCommandInteraction(ok.slash);
		assertNotNull(ok.modal, ok.antworten.toString());
		assertEquals("Alt", ok.feld("reason"));
		assertEquals("2", ok.feld("amount"));
		assertEquals("10.12.2026", ok.feld("date"), "Datum in Berliner Zeit");
		Lauf fremd = befehl("kpedit", VIZE_B, "id", id + "");
		new kpedit().onSlashCommandInteraction(fremd.slash);
		assertNull(fremd.modal);
		assertTrue(fremd.antworten.get(0).contains("Vize-Anführer"));
		Lauf weg = befehl("kpedit", VIZE_A, "id", "999999999");
		new kpedit().onSlashCommandInteraction(weg.slash);
		assertTrue(weg.antworten.get(0).contains("existiert nicht"));
		Lauf ohne = befehl("kpedit", VIZE_A);
		new kpedit().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antworten.get(0).contains("erforderlich"));
	}

	@Test
	void editSpielerOhneClanNurAdmin() throws Exception {
		long id = fest(SPIELER_OHNE_CLAN, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf vize = befehl("kpedit", VIZE_A, "id", id + "");
		new kpedit().onSlashCommandInteraction(vize.slash);
		assertNull(vize.modal);
		assertTrue(vize.antworten.get(0).contains("Nur ein Admin"));
		Lauf admin = befehl("kpedit", ADMIN, "id", id + "");
		new kpedit().onSlashCommandInteraction(admin.slash);
		assertNotNull(admin.modal);
	}

	@Test
	void editFormularVerschiebtAblaufMitDatum() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf l = formular("kpedit_" + id, VIZE_A, Map.of("reason", "Neu", "amount", "5", "date", "05.12.2026"));
		new kpedit().onModalInteraction(l.modalEvent);
		String text = l.antwort();
		assertTrue(text.contains("bearbeitet") && text.contains("mit dem Datum verschoben"), text);
		assertEquals("Neu", DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE id = ?", String.class, id));
		assertEquals(5, zahl("SELECT amount FROM kickpoints WHERE id = ?", id));
		assertEquals(Instant.parse("2026-12-04T23:00:00Z").getEpochSecond(), epoch("date", id));
		assertEquals(Instant.parse("2027-01-03T23:00:00Z").getEpochSecond(), epoch("expires_at", id),
				"Ablauf 5 Tage mit zurück");
	}

	@Test
	void editFormularFehlerwege() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf zahl = formular("kpedit_" + id, VIZE_A, Map.of("reason", "x", "amount", "?", "date", "05.12.2026"));
		new kpedit().onModalInteraction(zahl.modalEvent);
		assertTrue(zahl.antwort().contains("Zahl"));
		Lauf datum = formular("kpedit_" + id, VIZE_A, Map.of("reason", "x", "amount", "1", "date", "morgen"));
		new kpedit().onModalInteraction(datum.modalEvent);
		assertTrue(datum.antwort().contains("Ungültiges Format"));
		Lauf lang = formular("kpedit_" + id, VIZE_A, Map.of("reason", "x".repeat(101), "amount", "1", "date", "05.12.2026"));
		new kpedit().onModalInteraction(lang.modalEvent);
		assertTrue(lang.antwort().contains("nicht gespeichert"), lang.antwort());
		Lauf weg = formular("kpedit_99999999", VIZE_A, Map.of("reason", "x", "amount", "1", "date", "05.12.2026"));
		new kpedit().onModalInteraction(weg.modalEvent);
		assertTrue(weg.antwort().contains("nicht gespeichert"), weg.antwort());
		assertEquals("Alt", DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE id = ?", String.class, id));
	}

	/**
	 * Das Bearbeiten-Formular prüft das Recht nur beim Slash-Befehl. Discord liefert ein Formular nur an
	 * den, der es bekommen hat (die Modal-ID trägt die Kickpunkt-ID): der Test hält fest, was ein
	 * direkt abgeschicktes Formular eines fremden Vizes bewirkt (gemeldet, nicht geändert).
	 */
	@Test
	void editFormularPrueftRechtNichtNochmal() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf l = formular("kpedit_" + id, VIZE_B, Map.of("reason", "Fremd", "amount", "1", "date", "10.12.2026"));
		new kpedit().onModalInteraction(l.modalEvent);
		l.antwort();
		// aktuelles Verhalten festgehalten – siehe Bericht „Nur gemeldet“
		assertEquals("Fremd", DBUtil.getValueFromSQL("SELECT description FROM kickpoints WHERE id = ?", String.class, id));
	}

	// ---------------------------------------------------------------- kpremove

	@Test
	void removeLoeschtMitRechtUndWeistFremdeAb() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf fremd = befehl("kpremove", VIZE_B, "id", id + "");
		new kpremove().onSlashCommandInteraction(fremd.slash);
		assertTrue(fremd.antwort().contains("Vize-Anführer"));
		assertEquals(1, zahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		Lauf ok = befehl("kpremove", VIZE_A, "id", id + "");
		new kpremove().onSlashCommandInteraction(ok.slash);
		assertTrue(ok.antwort().contains("gelöscht"));
		assertEquals(0, zahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		Lauf nochmal = befehl("kpremove", VIZE_A, "id", id + "");
		new kpremove().onSlashCommandInteraction(nochmal.slash);
		assertTrue(nochmal.antwort().contains("existiert nicht"));
		Lauf ohne = befehl("kpremove", VIZE_A);
		new kpremove().onSlashCommandInteraction(ohne.slash);
		assertTrue(ohne.antwort().contains("erforderlich"));
	}

	@Test
	void removeSpielerOhneClanNurAdmin() throws Exception {
		long id = fest(SPIELER_OHNE_CLAN, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		Lauf vize = befehl("kpremove", VIZE_A, "id", id + "");
		new kpremove().onSlashCommandInteraction(vize.slash);
		assertTrue(vize.antwort().contains("Nur ein Admin"));
		assertEquals(1, zahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		Lauf admin = befehl("kpremove", ADMIN, "id", id + "");
		new kpremove().onSlashCommandInteraction(admin.slash);
		assertTrue(admin.antwort().contains("gelöscht"));
	}

	@Test
	void removeMeldetKeinenErfolgBeiSchreibfehler() throws Exception {
		long id = fest(SPIELER_A, CLAN_A, "2026-12-09T23:00:00Z", "2027-01-08T23:00:00Z");
		DBUtil.executeUpdate("CREATE TRIGGER kpt_kp BEFORE DELETE ON kickpoints FOR EACH ROW EXECUTE FUNCTION kpt_sperre()");
		Lauf l = befehl("kpremove", VIZE_A, "id", id + "");
		new kpremove().onSlashCommandInteraction(l.slash);
		String text = l.antwort();
		assertEquals(1, zahl("SELECT count(*) FROM kickpoints WHERE id = ?", id));
		assertFalse(text.contains("wurde gelöscht"), "Erfolgsmeldung trotz Schreibfehler: " + text);
	}

	// ------------------------------------------------------------ Gründe-Befehle

	@Test
	void grundHinzufuegenBearbeitenLoeschen() throws Exception {
		Lauf add = befehl("kpaddreason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt", "amount", "2");
		new kpaddreason().onSlashCommandInteraction(add.slash);
		assertTrue(add.antwort().contains("hinzugefügt"), add.antwort());
		assertEquals(2, zahl("SELECT amount FROM kickpoint_reasons WHERE name = 'Spende fehlt' AND clan_tag = ?", CLAN_A));
		Lauf dopp = befehl("kpaddreason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt", "amount", "1");
		new kpaddreason().onSlashCommandInteraction(dopp.slash);
		assertTrue(dopp.antwort().contains("existiert schon"));
		Lauf edit = befehl("kpeditreason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt", "amount", "4");
		new kpeditreason().onSlashCommandInteraction(edit.slash);
		assertTrue(edit.antwort().contains("bearbeitet"));
		assertEquals(4, zahl("SELECT amount FROM kickpoint_reasons WHERE name = 'Spende fehlt' AND clan_tag = ?", CLAN_A));
		Lauf del = befehl("kpremovereason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt");
		new kpremovereason().onSlashCommandInteraction(del.slash);
		assertTrue(del.antwort().contains("gelöscht"));
		assertEquals(0, zahl("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag = ?", CLAN_A));
		Lauf nochmal = befehl("kpremovereason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt");
		new kpremovereason().onSlashCommandInteraction(nochmal.slash);
		assertTrue(nochmal.antwort().contains("existiert nicht"));
		Lauf edit2 = befehl("kpeditreason", VIZE_A, "clan", CLAN_A, "reason", "Spende fehlt", "amount", "4");
		new kpeditreason().onSlashCommandInteraction(edit2.slash);
		assertTrue(edit2.antwort().contains("existiert nicht"));
	}

	/** Neuer Grund bekommt keinen Index (die Tabelle hat keine Spalte „index“): kein MAX(index)-Fehler wie in CR/BS. */
	@Test
	void mehrereGruendeHintereinanderAlleDa() throws Exception {
		for (int i = 0; i < 4; i++) {
			Lauf add = befehl("kpaddreason", VIZE_A, "clan", CLAN_A, "reason", "Grund " + i, "amount", "1");
			new kpaddreason().onSlashCommandInteraction(add.slash);
			assertTrue(add.antwort().contains("hinzugefügt"));
		}
		assertEquals(4, zahl("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag = ?", CLAN_A));
		assertEquals(0, zahl("SELECT count(*) FROM information_schema.columns WHERE table_name = 'kickpoint_reasons' AND column_name = 'index'"),
				"hätte die Tabelle eine Index-Spalte, müsste kpaddreason sie füllen");
	}

	@Test
	void gruendeRechteUndFehlerwege() throws Exception {
		for (String befehl : new String[] { "kpaddreason", "kpeditreason", "kpremovereason" }) {
			Lauf fremd = befehl(befehl, VIZE_B, "clan", CLAN_A, "reason", "X", "amount", "1");
			dispatch(befehl, fremd);
			assertTrue(fremd.antwort().contains("Vize-Anführer"), befehl + ": " + fremd.antwort());
			Lauf mitglied = befehl(befehl, MITGLIED_A, "clan", CLAN_A, "reason", "X", "amount", "1");
			dispatch(befehl, mitglied);
			assertTrue(mitglied.antwort().contains("Vize-Anführer"), befehl);
			Lauf leer = befehl(befehl, VIZE_A, "clan", CLAN_A);
			dispatch(befehl, leer);
			assertTrue(leer.antwort().contains("erforderlich"), befehl);
			Lauf kein = befehl(befehl, ADMIN, "clan", "#KPTNIE", "reason", "X", "amount", "1");
			dispatch(befehl, kein);
			assertTrue(kein.antwort().contains("Vize-Anführer") || kein.antwort().contains("Clan existiert nicht"),
					befehl + ": " + kein.antwort());
		}
		Lauf lang = befehl("kpaddreason", VIZE_A, "clan", CLAN_A, "reason", "y".repeat(101), "amount", "1");
		new kpaddreason().onSlashCommandInteraction(lang.slash);
		assertTrue(lang.antwort().contains("höchstens"));
		assertEquals(0, zahl("SELECT count(*) FROM kickpoint_reasons WHERE clan_tag LIKE '#KPT%'"));
	}

	private static void dispatch(String befehl, Lauf l) {
		switch (befehl) {
		case "kpaddreason" -> new kpaddreason().onSlashCommandInteraction(l.slash);
		case "kpeditreason" -> new kpeditreason().onSlashCommandInteraction(l.slash);
		default -> new kpremovereason().onSlashCommandInteraction(l.slash);
		}
	}

	@Test
	void grundBearbeitenUndLoeschenMeldenKeinenErfolgBeiSchreibfehler() throws Exception {
		DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES ('SPERRE', ?, 1)", CLAN_A);
		DBUtil.executeUpdate(
				"CREATE TRIGGER kpt_gruende BEFORE UPDATE OR DELETE ON kickpoint_reasons FOR EACH ROW EXECUTE FUNCTION kpt_sperre()");
		Lauf edit = befehl("kpeditreason", VIZE_A, "clan", CLAN_A, "reason", "SPERRE", "amount", "5");
		new kpeditreason().onSlashCommandInteraction(edit.slash);
		assertEquals(1, zahl("SELECT amount FROM kickpoint_reasons WHERE name = 'SPERRE'"));
		assertFalse(edit.antwort().contains("wurde bearbeitet"), edit.antwort());
		Lauf del = befehl("kpremovereason", VIZE_A, "clan", CLAN_A, "reason", "SPERRE");
		new kpremovereason().onSlashCommandInteraction(del.slash);
		assertEquals(1, zahl("SELECT count(*) FROM kickpoint_reasons WHERE name = 'SPERRE'"));
		assertFalse(del.antwort().contains("gelöscht"), del.antwort());
	}
}
