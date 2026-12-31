package lostmanager.datawrapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Teilnahmeregeln eines Giveaways (Wunsch Keksi, 31.12.2026): Sperren für Nutzer und Rollen
 * ({@code /giveaway block}) und eine Erlaubt-Liste aus Rollen und Nutzern
 * ({@code /giveaway restrict} bzw. Option {@code rolle} bei {@code create}).
 *
 * Eine Tabelle für beides, damit die Prüfung an einer Stelle alle Regeln auf einmal lädt.
 * Ein Giveaway ohne Zeilen hier verhält sich genau wie vor der Einführung – darauf beruht,
 * dass die alten Giveaways ohne Umstellung weiterlaufen.
 */
public final class GiveawayRegel {

	public enum Art {
		SPERRE_NUTZER("sperre_nutzer"), SPERRE_ROLLE("sperre_rolle"), ERLAUBT_ROLLE("erlaubt_rolle"),
		ERLAUBT_NUTZER("erlaubt_nutzer");

		public final String db;

		Art(String db) {
			this.db = db;
		}

		static Art ausDb(String s) {
			for (Art a : values()) {
				if (a.db.equals(s)) {
					return a;
				}
			}
			return null;
		}
	}

	private static final String ART_CHECK = "CHECK (art IN ('sperre_nutzer', 'sperre_rolle', 'erlaubt_rolle', 'erlaubt_nutzer'))";

	/** Wiederholbar; läuft beim Start mit (Connection.addMissingColumns) und vor jedem Zugriff einmal. */
	public static final String[] MIGRATIONEN = {
			"CREATE TABLE IF NOT EXISTS giveaway_regeln (giveaway_id BIGINT NOT NULL REFERENCES giveaways(id) ON DELETE CASCADE, "
					+ "art TEXT NOT NULL " + ART_CHECK + ", "
					+ "ziel_id VARCHAR(20) NOT NULL, angelegt_von VARCHAR(20), "
					+ "angelegt_am TIMESTAMPTZ NOT NULL DEFAULT now(), PRIMARY KEY (giveaway_id, art, ziel_id))",
			// Tabellen vom 31.12.2026 früh kennen erlaubt_nutzer noch nicht. Erst im Katalog nachsehen:
			// ALTER TABLE sperrt die Tabelle, das soll nicht bei jedem Start passieren. Ein DO-Block ist
			// eine Transaktion – die Tabelle steht nie ohne CHECK da.
			"DO $$ DECLARE c RECORD; BEGIN "
					+ "IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'giveaway_regeln'::regclass "
					+ "AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%erlaubt_nutzer%') THEN "
					+ "PERFORM set_config('lock_timeout', '5s', true); "
					+ "FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = 'giveaway_regeln'::regclass "
					+ "AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%sperre_nutzer%' LOOP "
					+ "EXECUTE format('ALTER TABLE giveaway_regeln DROP CONSTRAINT %I', c.conname); END LOOP; "
					+ "ALTER TABLE giveaway_regeln ADD CONSTRAINT giveaway_regeln_art_check " + ART_CHECK + "; "
					+ "END IF; END $$",
			// Durch Regeln entfernte Teilnehmer (nicht die von Hand entfernten), siehe GiveawayEntry
			"CREATE TABLE IF NOT EXISTS giveaway_entfernt (giveaway_id BIGINT NOT NULL REFERENCES giveaways(id) ON DELETE CASCADE, "
					+ "discord_id VARCHAR(20) NOT NULL, entered_at TIMESTAMPTZ, "
					+ "entfernt_am TIMESTAMPTZ NOT NULL DEFAULT now(), PRIMARY KEY (giveaway_id, discord_id))", };

	private static final AtomicBoolean SCHEMA = new AtomicBoolean();

	private GiveawayRegel() {
	}

	/** Legt die Tabellen an bzw. zieht sie nach, falls nötig. Schlägt es fehl, wird beim nächsten Zugriff erneut versucht. */
	public static void sicherstellen() {
		if (SCHEMA.get()) {
			return;
		}
		boolean ok = true;
		for (String m : MIGRATIONEN) {
			if (DBUtil.executeUpdate(m) == null) {
				ok = false;
			}
		}
		if (ok) {
			SCHEMA.set(true);
		}
	}

	/** Eine Regel: Art und Nutzer- bzw. Rollen-ID. */
	public record Eintrag(Art art, String zielId) {
	}

	/** Alle Regeln eines Giveaways auf einmal. */
	public record Regeln(Set<String> gesperrteNutzer, Set<String> gesperrteRollen, Set<String> erlaubteRollen,
			Set<String> erlaubteNutzer) {

		public static final Regeln KEINE = new Regeln(Set.of(), Set.of(), Set.of(), Set.of());

		public boolean leer() {
			return gesperrteNutzer.isEmpty() && gesperrteRollen.isEmpty() && !beschraenkt();
		}

		/** Ob es eine Erlaubt-Liste gibt – dann darf nur, wer als Rolle oder Nutzer darauf steht. */
		public boolean beschraenkt() {
			return !erlaubteRollen.isEmpty() || !erlaubteNutzer.isEmpty();
		}

		/** Ob für die Prüfung die Rollen (und damit die Mitgliedschaft) gebraucht werden. */
		public boolean brauchtRollen() {
			return !gesperrteRollen.isEmpty() || !erlaubteRollen.isEmpty();
		}

		/** Diese Regeln samt weiterer Einträge – für die Vorschau, ohne etwas zu speichern. */
		public Regeln mit(Collection<Eintrag> neu) {
			Set<String> sn = new LinkedHashSet<>(gesperrteNutzer);
			Set<String> sr = new LinkedHashSet<>(gesperrteRollen);
			Set<String> er = new LinkedHashSet<>(erlaubteRollen);
			Set<String> en = new LinkedHashSet<>(erlaubteNutzer);
			for (Eintrag e : neu) {
				(switch (e.art()) {
				case SPERRE_NUTZER -> sn;
				case SPERRE_ROLLE -> sr;
				case ERLAUBT_ROLLE -> er;
				case ERLAUBT_NUTZER -> en;
				}).add(e.zielId());
			}
			return new Regeln(Collections.unmodifiableSet(sn), Collections.unmodifiableSet(sr),
					Collections.unmodifiableSet(er), Collections.unmodifiableSet(en));
		}
	}

	/**
	 * Lädt die Regeln. {@code null}, wenn die Datenbank nicht antwortet – der Aufrufer darf dann
	 * NICHT so tun, als gäbe es keine Regeln.
	 */
	public static Regeln laden(long giveawayId) {
		sicherstellen();
		List<Eintrag> eintraege = new ArrayList<>();
		// Eigene Abfrage statt DBUtil.getArrayListFromSQL: die liefert bei einem Fehler still eine
		// leere Liste – und „keine Regeln“ hieße hier, eine Sperre würde übergangen.
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(
				"SELECT art, ziel_id FROM giveaway_regeln WHERE giveaway_id = ? ORDER BY angelegt_am, ziel_id")) {
			ps.setLong(1, giveawayId);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					Art art = Art.ausDb(rs.getString(1));
					if (art != null) {
						eintraege.add(new Eintrag(art, rs.getString(2)));
					}
				}
			}
		} catch (SQLException e) {
			if ("42P01".equals(e.getSQLState())) {
				// Tabelle gibt es (noch) nicht – dann kann auch keine Regel gespeichert sein. So laufen
				// alle Giveaways wie vorher weiter, falls das Anlegen beim Start scheitert; Speichern
				// einer Regel meldet dann einen Fehler.
				return Regeln.KEINE;
			}
			System.err.println("Giveaway-Regeln für " + giveawayId + " nicht ladbar: " + e.getMessage());
			return null;
		}
		return eintraege.isEmpty() ? Regeln.KEINE : Regeln.KEINE.mit(eintraege);
	}

	/**
	 * Trägt mehrere Regeln in einem Zug ein (alle oder keine) – nur bei einem laufenden Giveaway.
	 *
	 * @return die neu eingetragenen (leer = gab es alle schon oder das Giveaway ist beendet);
	 *         {@code null} = Fehler, nichts gespeichert
	 */
	public static Set<Eintrag> hinzufuegenAlle(long giveawayId, Collection<Eintrag> eintraege, String vonDiscordId) {
		sicherstellen();
		Set<Eintrag> neu = new LinkedHashSet<>();
		try {
			java.sql.Connection c = Connection.getConnection();
			try (PreparedStatement ps = c.prepareStatement(
					"INSERT INTO giveaway_regeln (giveaway_id, art, ziel_id, angelegt_von) "
							+ "SELECT g.id, x.art, x.ziel, ? FROM giveaways g, unnest(?::text[], ?::text[]) AS x(art, ziel) "
							+ "WHERE g.id = ? AND g.is_ended IS NOT TRUE "
							+ "ON CONFLICT (giveaway_id, art, ziel_id) DO NOTHING RETURNING art, ziel_id")) {
				ps.setString(1, vonDiscordId);
				ps.setArray(2, c.createArrayOf("text", eintraege.stream().map(e -> e.art().db).toArray()));
				ps.setArray(3, c.createArrayOf("text", eintraege.stream().map(Eintrag::zielId).toArray()));
				ps.setLong(4, giveawayId);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						neu.add(new Eintrag(Art.ausDb(rs.getString(1)), rs.getString(2)));
					}
				}
			}
		} catch (SQLException e) {
			System.err.println("Giveaway-Regeln für " + giveawayId + " nicht speicherbar: " + e.getMessage());
			return null;
		}
		return neu;
	}

	/**
	 * Trägt eine Regel ein.
	 *
	 * @return 1 = neu eingetragen, 0 = gab es schon, -1 = Fehler
	 */
	public static int hinzufuegen(long giveawayId, Art art, String zielId, String vonDiscordId) {
		sicherstellen();
		var r = DBUtil.executeUpdate(
				"INSERT INTO giveaway_regeln (giveaway_id, art, ziel_id, angelegt_von) VALUES (?, ?, ?, ?) "
						+ "ON CONFLICT (giveaway_id, art, ziel_id) DO NOTHING",
				giveawayId, art.db, zielId, vonDiscordId);
		if (r == null || r.getSecond() == null) {
			return -1;
		}
		return r.getSecond() > 0 ? 1 : 0;
	}

	/**
	 * Entfernt eine Regel.
	 *
	 * @return 1 = entfernt, 0 = gab es nicht, -1 = Fehler
	 */
	public static int entfernen(long giveawayId, Art art, String zielId) {
		sicherstellen();
		var r = DBUtil.executeUpdate("DELETE FROM giveaway_regeln WHERE giveaway_id = ? AND art = ? AND ziel_id = ?",
				giveawayId, art.db, zielId);
		if (r == null || r.getSecond() == null) {
			return -1;
		}
		return r.getSecond() > 0 ? 1 : 0;
	}

	/**
	 * Hebt die ganze Erlaubt-Liste auf (Rollen und Nutzer in einem Zug).
	 *
	 * @return Anzahl entfernter Zeilen, -1 = Fehler
	 */
	public static int erlaubtListeEntfernen(long giveawayId) {
		sicherstellen();
		var r = DBUtil.executeUpdate("DELETE FROM giveaway_regeln WHERE giveaway_id = ? AND art IN (?, ?)", giveawayId,
				Art.ERLAUBT_ROLLE.db, Art.ERLAUBT_NUTZER.db);
		if (r == null || r.getSecond() == null) {
			return -1;
		}
		return r.getSecond();
	}
}
