package lostmanager.datawrapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;

public class GiveawayEntry {

    /**
     * Add an entry for a user to a giveaway.
     * @return true if the entry was added, false if the user already entered (duplicate PK).
     */
    public static boolean addEntry(long giveawayId, String discordId) {
        var result = DBUtil.executeUpdate(
            "INSERT INTO giveaway_entries (giveaway_id, discord_id) VALUES (?, ?)",
            giveawayId, discordId
        );
        return result != null && result.getSecond() != null && result.getSecond() > 0;
    }

    /**
     * Remove an entry for a user from a giveaway.
     * @return true if the entry was removed, false if it didn't exist.
     */
    public static boolean removeEntry(long giveawayId, String discordId) {
        var result = DBUtil.executeUpdate(
            "DELETE FROM giveaway_entries WHERE giveaway_id = ? AND discord_id = ?",
            giveawayId, discordId
        );
        return result != null && result.getSecond() != null && result.getSecond() > 0;
    }

    /**
     * Check if a user has already entered a giveaway.
     */
    public static boolean hasEntry(long giveawayId, String discordId) {
        Long count = DBUtil.getValueFromSQL(
            "SELECT COUNT(*) FROM giveaway_entries WHERE giveaway_id = ? AND discord_id = ?",
            Long.class, giveawayId, discordId
        );
        return count != null && count > 0;
    }

    /**
     * Get all discord IDs that entered a giveaway.
     */
    public static ArrayList<String> getEntries(long giveawayId) {
        return DBUtil.getArrayListFromSQL(
            "SELECT discord_id FROM giveaway_entries WHERE giveaway_id = ?",
            String.class, giveawayId
        );
    }

    // ─── Teilnahmeregeln: entfernen, merken, zurückholen ─────────────
    // Alle teilen sich EINE Datenbankverbindung; setAutoCommit(false) träfe fremde Abfragen mit.
    // Darum je Vorgang eine einzige Anweisung (WITH …) – die ist für sich schon eine Transaktion.

    /**
     * Wie {@link #getEntries}, aber {@code null} bei einem Datenbankfehler: „keine Teilnehmer“
     * hieße für die Vorschau „betrifft niemanden“, und die Regel gälte ohne Rückfrage.
     */
    public static List<String> laden(long giveawayId) {
        return ids("SELECT discord_id FROM giveaway_entries WHERE giveaway_id = ? ORDER BY entered_at, discord_id",
                giveawayId, null);
    }

    /**
     * Trägt Teilnehmer wegen einer Regel aus und merkt sie sich samt Beitrittszeit. Nur bei
     * laufenden Giveaways.
     * @return die wirklich Entfernten; {@code null} = Fehler, nichts geändert
     */
    public static List<String> entfernenUndMerken(long giveawayId, Collection<String> discordIds) {
        if (discordIds.isEmpty()) return List.of();
        GiveawayRegel.sicherstellen();
        return ids("WITH weg AS (DELETE FROM giveaway_entries e USING giveaways g WHERE g.id = e.giveaway_id "
                + "AND g.is_ended IS NOT TRUE AND e.giveaway_id = ? AND e.discord_id = ANY(?) "
                + "RETURNING e.giveaway_id, e.discord_id, e.entered_at) "
                + "INSERT INTO giveaway_entfernt (giveaway_id, discord_id, entered_at) SELECT * FROM weg "
                + "ON CONFLICT (giveaway_id, discord_id) DO UPDATE SET entered_at = EXCLUDED.entered_at, entfernt_am = now() "
                + "RETURNING discord_id", giveawayId, discordIds);
    }

    /** Wer durch Regeln entfernt wurde und noch nicht zurück ist; {@code null} = Fehler. */
    public static List<String> entfernte(long giveawayId) {
        GiveawayRegel.sicherstellen();
        return ids("SELECT discord_id FROM giveaway_entfernt WHERE giveaway_id = ? ORDER BY entered_at, discord_id",
                giveawayId, null);
    }

    /**
     * Trägt gemerkte Teilnehmer mit ihrer alten Beitrittszeit wieder ein. Nur bei laufenden Giveaways.
     * @return die wirklich Zurückgeholten (wer selbst schon wieder dabei ist, fehlt); {@code null} = Fehler
     */
    public static List<String> zurueckholen(long giveawayId, Collection<String> discordIds) {
        if (discordIds.isEmpty()) return List.of();
        return ids("WITH zurueck AS (DELETE FROM giveaway_entfernt e USING giveaways g WHERE g.id = e.giveaway_id "
                + "AND g.is_ended IS NOT TRUE AND e.giveaway_id = ? AND e.discord_id = ANY(?) "
                + "RETURNING e.giveaway_id, e.discord_id, e.entered_at) "
                + "INSERT INTO giveaway_entries (giveaway_id, discord_id, entered_at) SELECT * FROM zurueck "
                + "ON CONFLICT (giveaway_id, discord_id) DO NOTHING RETURNING discord_id", giveawayId, discordIds);
    }

    /**
     * Vergisst einen Entfernten: Wer von Hand entfernt wird, kommt nicht automatisch zurück.
     * @return true, wenn er gemerkt war
     */
    public static boolean vergessen(long giveawayId, String discordId) {
        GiveawayRegel.sicherstellen();
        var result = DBUtil.executeUpdate(
            "DELETE FROM giveaway_entfernt WHERE giveaway_id = ? AND discord_id = ?", giveawayId, discordId);
        return result != null && result.getSecond() != null && result.getSecond() > 0;
    }

    private static List<String> ids(String sql, long giveawayId, Collection<String> discordIds) {
        List<String> l = new ArrayList<>();
        try {
            java.sql.Connection c = Connection.getConnection();
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, giveawayId);
                if (discordIds != null) {
                    ps.setArray(2, c.createArrayOf("varchar", discordIds.toArray()));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        l.add(rs.getString(1));
                    }
                }
            }
        } catch (SQLException e) {
            System.err.println("Giveaway-Teilnehmer für " + giveawayId + ": " + e.getMessage());
            return null;
        }
        return l;
    }
}
