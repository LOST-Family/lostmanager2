package lostmanager.datawrapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

/**
 * Teilnahmeregeln eines Giveaways (Wunsch Keksi, 31.12.2026): Sperren für Nutzer und Rollen
 * ({@code /giveaway block}) und eine Erlaubt-Liste aus Rollen ({@code /giveaway restrict} bzw.
 * Option {@code rolle} bei {@code create}).
 *
 * Eine Tabelle für beides, damit die Prüfung an einer Stelle alle Regeln auf einmal lädt.
 * Ein Giveaway ohne Zeilen hier verhält sich genau wie vor der Einführung – darauf beruht,
 * dass die alten Giveaways ohne Umstellung weiterlaufen.
 */
public final class GiveawayRegel {

	public enum Art {
		SPERRE_NUTZER("sperre_nutzer"), SPERRE_ROLLE("sperre_rolle"), ERLAUBT_ROLLE("erlaubt_rolle");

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

	/** Nur ergänzend; läuft beim Start mit (Connection.addMissingColumns) und vor jedem Zugriff einmal. */
	public static final String[] MIGRATIONEN = {
			"CREATE TABLE IF NOT EXISTS giveaway_regeln (giveaway_id BIGINT NOT NULL REFERENCES giveaways(id) ON DELETE CASCADE, "
					+ "art TEXT NOT NULL CHECK (art IN ('sperre_nutzer', 'sperre_rolle', 'erlaubt_rolle')), "
					+ "ziel_id VARCHAR(20) NOT NULL, angelegt_von VARCHAR(20), "
					+ "angelegt_am TIMESTAMPTZ NOT NULL DEFAULT now(), PRIMARY KEY (giveaway_id, art, ziel_id))", };

	private static final AtomicBoolean SCHEMA = new AtomicBoolean();

	private GiveawayRegel() {
	}

	/** Legt die Tabelle an, falls nötig. Schlägt es fehl, wird beim nächsten Zugriff erneut versucht. */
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

	/** Alle Regeln eines Giveaways auf einmal. */
	public record Regeln(Set<String> gesperrteNutzer, Set<String> gesperrteRollen, Set<String> erlaubteRollen) {

		public static final Regeln KEINE = new Regeln(Set.of(), Set.of(), Set.of());

		public boolean leer() {
			return gesperrteNutzer.isEmpty() && gesperrteRollen.isEmpty() && erlaubteRollen.isEmpty();
		}

		/** Ob für die Prüfung die Rollen (und damit die Mitgliedschaft) gebraucht werden. */
		public boolean brauchtRollen() {
			return !gesperrteRollen.isEmpty() || !erlaubteRollen.isEmpty();
		}
	}

	/**
	 * Lädt die Regeln. {@code null}, wenn die Datenbank nicht antwortet – der Aufrufer darf dann
	 * NICHT so tun, als gäbe es keine Regeln.
	 */
	public static Regeln laden(long giveawayId) {
		sicherstellen();
		Set<String> nutzer = new LinkedHashSet<>();
		Set<String> sperrRollen = new LinkedHashSet<>();
		Set<String> erlaubt = new LinkedHashSet<>();
		// Eigene Abfrage statt DBUtil.getArrayListFromSQL: die liefert bei einem Fehler still eine
		// leere Liste – und „keine Regeln“ hieße hier, eine Sperre würde übergangen.
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(
				"SELECT art, ziel_id FROM giveaway_regeln WHERE giveaway_id = ? ORDER BY angelegt_am, ziel_id")) {
			ps.setLong(1, giveawayId);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					Art art = Art.ausDb(rs.getString(1));
					String ziel = rs.getString(2);
					if (art == null) {
						continue;
					}
					switch (art) {
					case SPERRE_NUTZER -> nutzer.add(ziel);
					case SPERRE_ROLLE -> sperrRollen.add(ziel);
					case ERLAUBT_ROLLE -> erlaubt.add(ziel);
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
		if (nutzer.isEmpty() && sperrRollen.isEmpty() && erlaubt.isEmpty()) {
			return Regeln.KEINE;
		}
		return new Regeln(Collections.unmodifiableSet(nutzer), Collections.unmodifiableSet(sperrRollen),
				Collections.unmodifiableSet(erlaubt));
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
	 * Entfernt alle Regeln einer Art.
	 *
	 * @return Anzahl entfernter Zeilen, -1 = Fehler
	 */
	public static int alleEntfernen(long giveawayId, Art art) {
		sicherstellen();
		var r = DBUtil.executeUpdate("DELETE FROM giveaway_regeln WHERE giveaway_id = ? AND art = ?", giveawayId,
				art.db);
		if (r == null || r.getSecond() == null) {
			return -1;
		}
		return r.getSecond();
	}

	/** Alle Ziel-IDs einer Art, in Eintragsreihenfolge. */
	public static List<String> ziele(Regeln regeln, Art art) {
		return new ArrayList<>(switch (art) {
		case SPERRE_NUTZER -> regeln.gesperrteNutzer();
		case SPERRE_ROLLE -> regeln.gesperrteRollen();
		case ERLAUBT_ROLLE -> regeln.erlaubteRollen();
		});
	}
}
