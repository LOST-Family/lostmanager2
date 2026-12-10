package lostmanager.datawrapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import lostmanager.dbutil.DBUtil;

public class MemberSignoff {
    private Long id;
    private final String playerTag;
    private Timestamp startDate;
    private Timestamp endDate; // null = unlimited
    private String reason;
    private String createdByDiscordId;
    private Timestamp createdAt;

    private boolean receivePings;

    public MemberSignoff(String playerTag) {
        this.playerTag = playerTag;
        loadFromDB();
    }

    private void loadFromDB() {
        String sql = "SELECT id, start_date, end_date, reason, created_by_discord_id, created_at, receive_pings FROM member_signoffs WHERE player_tag = ?";
        try (PreparedStatement pstmt = lostmanager.dbutil.Connection.getConnection().prepareStatement(sql)) {
            pstmt.setString(1, playerTag);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    this.id = rs.getLong("id");
                    this.startDate = rs.getTimestamp("start_date");
                    this.endDate = rs.getTimestamp("end_date");
                    this.reason = rs.getString("reason");
                    this.createdByDiscordId = rs.getString("created_by_discord_id");
                    this.createdAt = rs.getTimestamp("created_at");
                    this.receivePings = rs.getBoolean("receive_pings");
                }
            }
        } catch (final SQLException e) {
            System.out.println(e.getMessage());
        }
    }

    public boolean exists() {
        return id != null;
    }

    public boolean isActive() {
        if (!exists()) {
            return false;
        }
        
        Timestamp now = Timestamp.from(Instant.now());
        // Must have started already
        if (startDate != null && startDate.after(now)) {
            return false;
        }

        // If end_date is null, it's unlimited/permanent
        if (endDate == null) {
            return true;
        }
        // Otherwise check if current time is before end date
        return now.before(endDate);
    }

    /**
     * Static method to check if a player is signed off without creating a full
     * instance.
     * More efficient for quick checks.
     */
    /**
     * Aktiv oder noch geplant (Start liegt in der Zukunft) – also eine Abmeldung,
     * die man ansehen, verlängern oder beenden können muss.
     */
    public boolean isActiveOrPlanned() {
        if (!exists()) {
            return false;
        }
        return endDate == null || Timestamp.from(Instant.now()).before(endDate);
    }

    public boolean isPlanned() {
        return exists() && startDate != null && startDate.after(Timestamp.from(Instant.now()));
    }

    /*
     * Zeitbasis: die Spalten sind „timestamp without time zone“ und werden wie
     * NOW() der Datenbank (Etc/UTC) als UTC-Wanduhr geführt – isSignedOff und die
     * F2P-CWL-Abfragen vergleichen direkt mit NOW(). Eingaben und Anzeigen sind
     * aber Berliner Zeit; deshalb laufen beide Richtungen über diese zwei Helfer.
     */
    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    public static Timestamp ausBerlin(LocalDateTime berlinerZeit) {
        return Timestamp.from(berlinerZeit.atZone(BERLIN).toInstant());
    }

    public static LocalDateTime inBerlin(Timestamp ts) {
        return ts.toInstant().atZone(BERLIN).toLocalDateTime();
    }

    public static String berlin(Timestamp ts, String muster) {
        return inBerlin(ts).format(DateTimeFormatter.ofPattern(muster));
    }

    public static boolean isSignedOff(String playerTag) {
        // Query database directly without loading full object
        String sql = "SELECT COUNT(*) FROM member_signoffs WHERE player_tag = ? AND start_date <= NOW() AND (end_date IS NULL OR end_date > NOW())";
        Long count = DBUtil.getValueFromSQL(sql, Long.class, playerTag);
        return count != null && count > 0;
    }

    public Long getId() {
        return id;
    }

    public String getPlayerTag() {
        return playerTag;
    }

    public Timestamp getStartDate() {
        return startDate;
    }

    public Timestamp getEndDate() {
        return endDate;
    }

    public String getReason() {
        return reason;
    }

    public String getCreatedByDiscordId() {
        return createdByDiscordId;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public boolean isReceivePings() {
        return receivePings;
    }

    public boolean isUnlimited() {
        return exists() && endDate == null;
    }

    public static boolean create(String playerTag, Timestamp startDate, Timestamp endDate, String reason, String createdByDiscordId,
            boolean receivePings) {
        // Vor dem Schreiben: beim allerersten Mal übernimmt der Verlauf den Bestand, und
        // der soll die alte Abmeldung enthalten, nicht schon die neue.
        verlaufSicherstellen();
        String sql = "INSERT INTO member_signoffs (player_tag, start_date, end_date, reason, created_by_discord_id, receive_pings) "
            + "VALUES (?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (player_tag) DO UPDATE SET "
            + "start_date = EXCLUDED.start_date, "
            + "end_date = EXCLUDED.end_date, "
            + "reason = EXCLUDED.reason, "
            + "created_by_discord_id = EXCLUDED.created_by_discord_id, "
            + "receive_pings = EXCLUDED.receive_pings, "
            + "created_at = NOW()";
        boolean ok = DBUtil.executeUpdate(sql, playerTag, startDate, endDate, reason, createdByDiscordId, receivePings) != null;
        if (ok && verlaufSicherstellen()) {
            // Eine bestehende Abmeldung wurde gerade ersetzt (ON CONFLICT): ihren Zeitraum
            // abschließen - er steht nur im Verlauf, nicht mehr in member_signoffs.
            verlaufAbschliessen(playerTag);
            DBUtil.executeUpdate("INSERT INTO " + VERLAUF + " (player_tag, start_date, end_date, receive_pings) "
                    + "SELECT player_tag, start_date, end_date, COALESCE(receive_pings, false) FROM member_signoffs "
                    + "WHERE player_tag = ?", playerTag);
        }
        return ok;
    }

    public static boolean remove(String playerTag) {
        verlaufAbschliessen(playerTag);
        String sql = "DELETE FROM member_signoffs WHERE player_tag = ?";
        return DBUtil.executeUpdate(sql, playerTag) != null;
    }

    public boolean update(Timestamp newEndDate) {
        if (!exists()) {
            return false;
        }
        String sql = "UPDATE member_signoffs SET end_date = ? WHERE player_tag = ?";
        boolean result = DBUtil.executeUpdate(sql, newEndDate, playerTag) != null;
        if (result) {
            this.endDate = newEndDate;
            if (verlaufSicherstellen()) {
                DBUtil.executeUpdate("UPDATE " + VERLAUF + " SET end_date = ? WHERE id = (SELECT max(id) FROM "
                        + VERLAUF + " WHERE player_tag = ? AND NOT abgeschlossen)", newEndDate, playerTag);
            }
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Verlauf (Backlog 16.11.2026, Frage 1)
    //
    // member_signoffs hält je Spieler nur die aktuelle Abmeldung; wird sie beendet
    // oder ersetzt, ist die alte weg. Eine Monatsauswertung kann deshalb nur fragen
    // „ist er JETZT abgemeldet?“. Der Verlauf schreibt jeden Zeitraum mit, damit
    // die Vize auch eine Regel über den ganzen Monat wählen können (AbmeldeRegel).
    // Zeitbasis wie member_signoffs: UTC-Wanduhr, verglichen mit NOW().
    // -------------------------------------------------------------------------

    static final String VERLAUF = "member_signoff_verlauf";
    private static volatile boolean verlaufBereit;

    /**
     * Legt den Verlauf an, falls nötig, und übernimmt beim ersten Mal den heutigen
     * Bestand (auch abgelaufene, noch nicht ersetzte Abmeldungen).
     *
     * @return false, wenn die Datenbank nicht mitspielt - der Verlauf fehlt dann,
     *         die Abmeldung selbst klappt trotzdem
     */
    static boolean verlaufSicherstellen() {
        if (verlaufBereit) {
            return true;
        }
        synchronized (MemberSignoff.class) {
            if (verlaufBereit) {
                return true;
            }
            if (DBUtil.executeUpdate("CREATE TABLE IF NOT EXISTS " + VERLAUF + " (id BIGSERIAL PRIMARY KEY, "
                    + "player_tag TEXT NOT NULL, start_date TIMESTAMP NOT NULL, end_date TIMESTAMP, "
                    + "receive_pings BOOLEAN NOT NULL DEFAULT false, abgeschlossen BOOLEAN NOT NULL DEFAULT false, "
                    + "erfasst_am TIMESTAMP DEFAULT CURRENT_TIMESTAMP)") == null) {
                return false;
            }
            DBUtil.executeUpdate("CREATE INDEX IF NOT EXISTS idx_" + VERLAUF + "_player ON " + VERLAUF + " (player_tag)");
            DBUtil.executeUpdate("INSERT INTO " + VERLAUF + " (player_tag, start_date, end_date, receive_pings) "
                    + "SELECT player_tag, start_date, end_date, COALESCE(receive_pings, false) FROM member_signoffs "
                    + "WHERE NOT EXISTS (SELECT 1 FROM " + VERLAUF + ")");
            verlaufBereit = true;
            return true;
        }
    }

    /** Nur für Tests: nach einem Tabellenwechsel neu prüfen. */
    static void verlaufVergessen() {
        verlaufBereit = false;
    }

    /**
     * Schließt den offenen Zeitraum eines Spielers ab: hatte er schon begonnen, endet
     * er spätestens jetzt; war er nur geplant, hat es ihn nie gegeben.
     */
    static void verlaufAbschliessen(String playerTag) {
        if (!verlaufSicherstellen()) {
            return;
        }
        DBUtil.executeUpdate("DELETE FROM " + VERLAUF + " WHERE player_tag = ? AND NOT abgeschlossen AND start_date > NOW()",
                playerTag);
        DBUtil.executeUpdate("UPDATE " + VERLAUF + " SET abgeschlossen = true, "
                + "end_date = LEAST(COALESCE(end_date, NOW()), NOW()) WHERE player_tag = ? AND NOT abgeschlossen",
                playerTag);
    }

    /**
     * Abmeldezeiträume OHNE Pings, die [von, bis) berühren - nur solche nehmen von
     * Auswertungen aus (wie {@code isActive() && !isReceivePings()}).
     *
     * @return null, wenn der Verlauf nicht lesbar ist
     */
    public static java.util.List<lostmanager.util.AbmeldeRegel.Zeitraum> zeitraeume(String playerTag, Timestamp von,
            Timestamp bis) {
        if (!verlaufSicherstellen()) {
            return null;
        }
        String sql = "SELECT start_date, end_date FROM " + VERLAUF + " WHERE player_tag = ? AND NOT receive_pings "
                + "AND start_date < ? AND (end_date IS NULL OR end_date > ?)";
        java.util.List<lostmanager.util.AbmeldeRegel.Zeitraum> liste = new java.util.ArrayList<>();
        try (PreparedStatement pstmt = lostmanager.dbutil.Connection.getConnection().prepareStatement(sql)) {
            pstmt.setString(1, playerTag);
            pstmt.setTimestamp(2, bis);
            pstmt.setTimestamp(3, von);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    Timestamp ende = rs.getTimestamp(2);
                    liste.add(new lostmanager.util.AbmeldeRegel.Zeitraum(rs.getTimestamp(1).getTime(),
                            ende == null ? null : ende.getTime()));
                }
            }
        } catch (final SQLException e) {
            System.err.println("Abmeldeverlauf für " + playerTag + " nicht lesbar: " + e.getMessage());
            return null;
        }
        return liste;
    }
}
