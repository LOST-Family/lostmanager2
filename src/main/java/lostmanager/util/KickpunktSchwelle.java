package lostmanager.util;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import lostmanager.Bot;
import lostmanager.datawrapper.Clan;
import lostmanager.datawrapper.Player;
import lostmanager.dbutil.Connection;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;

/**
 * DM an den Spieler, sobald seine aktiven Kickpunkte eine je Clan einstellbare Schwelle erreichen
 * (Wunsch Schinzii/LOST 6, Jonas' Ja 27.12.2026: je Clan einstellbar, Vorgabe aus).
 *
 * <p><b>Eine Stelle für alle Wege.</b> Jeder Schreibzugriff auf {@code kickpoints} (/kpadd, /kpedit, /kpremove,
 * Listening-Events, Website-Verwaltung) läuft über {@link #aendern}: unter einer Sperre je Spieler wird die aktive
 * Summe vor dem Schreiben gemessen, dann geschrieben, dann neu gemessen. Nur der Übergang „unter der Schwelle →
 * auf/über der Schwelle“ löst aus. Wer schon darüber lag und noch einen Punkt bekommt, bekommt keine zweite DM.
 *
 * <p><b>Aktiv</b> heißt {@code date <= jetzt < expires_at}: ein vordatierter Kickpunkt zählt erst ab seinem Datum,
 * ein abgelaufener nicht mehr. Weil beides ohne Schreibzugriff passiert, schaut {@link #rundlauf} alle zehn Minuten
 * nach (Übergänge seit dem letzten Rundlauf, Zurücksetzen nach Ablauf).
 *
 * <p><b>Genau einmal.</b> Der Merker steht in {@code kickpunkt_dm} (übersteht Neustarts) und wird gelöscht, sobald
 * die Summe wieder unter die Schwelle fällt. Beim Einschalten/Senken der Schwelle ({@link #schwelleGesetzt}) und
 * beim allerersten Rundlauf werden alle, die schon darüber liegen, still vorgemerkt – keine DM-Welle.
 *
 * <p>Der Versand läuft nebenläufig; ein Fehler (kein verknüpfter Nutzer, DMs zu, Discord-Störung) hinterlässt nur
 * eine Logzeile und berührt die Kickpunkt-Vergabe nie. Die bestehende Höchstzahl-Warnung bleibt, wo sie ist.
 */
public final class KickpunktSchwelle {

	private KickpunktSchwelle() {
	}

	/** Spalte in {@code clan_settings}; 0 = aus. */
	public static final String SPALTE = "kickpoint_dm_threshold";

	/** Höchste einstellbare Schwelle (Schutz vor Tippfehlern). */
	public static final int SCHWELLE_MAX = 1000;

	/** Längengrenze einer Discord-Nachricht ist 2000; Luft für Sonderzeichen. */
	static final int TEXT_MAX = 1900;

	private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
	private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMANY);

	// ------------------------------------------------------------------ Versand (Test-Naht)

	/** Stellt eine DM zu. {@code ergebnis} bekommt {@code null} bei Erfolg, sonst den Fehler. */
	public interface Zusteller {
		void senden(String discordId, String text, Consumer<Throwable> ergebnis);
	}

	/** Echter Weg über JDA – asynchron, ohne Erwähnungen. */
	public static final Zusteller JDA_ZUSTELLER = (discordId, text, ergebnis) -> {
		JDA jda = Bot.getJda();
		if (jda == null) {
			ergebnis.accept(new IllegalStateException("JDA nicht bereit"));
			return;
		}
		jda.retrieveUserById(discordId).flatMap(u -> u.openPrivateChannel())
				.flatMap(ch -> ch.sendMessage(text).setAllowedMentions(EnumSet.noneOf(Message.MentionType.class)))
				.queue(m -> ergebnis.accept(null), ergebnis::accept);
	};

	private static volatile Zusteller zusteller = JDA_ZUSTELLER;

	/** Nur für Tests: Attrappe statt echter DMs. {@code null} setzt den echten Weg zurück. */
	public static void setzeZustellerFuerTests(Zusteller z) {
		zusteller = z == null ? JDA_ZUSTELLER : z;
	}

	/** Baut Text und schickt ab – eigener Faden, damit kein Befehl auf Discord wartet. */
	private static final ExecutorService VERSAND = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "KickpunktDm");
		t.setDaemon(true);
		return t;
	});

	/** Nur für Tests: wartet, bis alle eingereihten Versandaufträge durch sind. */
	public static void versandAbwarten() throws Exception {
		VERSAND.submit(() -> {
		}).get(10, TimeUnit.SECONDS);
	}

	// ------------------------------------------------------------------ Schema

	private static final AtomicBoolean SCHEMA = new AtomicBoolean();

	/** Nur ergänzend: neue Spalte mit Vorgabe 0 (aus), zwei neue Tabellen. Alter Code läuft unverändert weiter. */
	public static final String[] MIGRATIONEN = {
			"ALTER TABLE clan_settings ADD COLUMN IF NOT EXISTS " + SPALTE + " INTEGER NOT NULL DEFAULT 0",
			"CREATE TABLE IF NOT EXISTS kickpunkt_dm (player_tag TEXT PRIMARY KEY, clan_tag TEXT, "
					+ "schwelle INTEGER NOT NULL, summe BIGINT NOT NULL, gesetzt_am TIMESTAMPTZ NOT NULL DEFAULT now(), "
					+ "mit_dm BOOLEAN NOT NULL, zugestellt BOOLEAN)",
			"CREATE TABLE IF NOT EXISTS kickpunkt_dm_lauf (id INTEGER PRIMARY KEY CHECK (id = 1), zuletzt TIMESTAMPTZ NOT NULL)",
			// zuletzt von einem Schreibweg auf/über der Schwelle gesehen (Rundlauf wertet nur Abläufe danach)
			"ALTER TABLE kickpunkt_dm ADD COLUMN IF NOT EXISTS geprueft_am TIMESTAMPTZ", };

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

	// ------------------------------------------------------------------ Sperre je Spieler

	private static final ConcurrentHashMap<String, Object> SPERREN = new ConcurrentHashMap<>();

	/** Tags stehen in allen Tabellen so, wie sie gespeichert wurden (Großschrift); nur Leerraum weg. */
	private static String norm(String tag) {
		return tag == null ? null : tag.trim();
	}

	private static Object sperre(String tag) {
		return SPERREN.computeIfAbsent(norm(tag).toUpperCase(Locale.ROOT), k -> new Object());
	}

	// ------------------------------------------------------------------ Einstieg für alle Schreibwege

	/**
	 * Führt einen Schreibzugriff auf die Kickpunkte von {@code playerTag} aus und prüft danach die Schwelle. Die
	 * Prüfung wirft nie: ein Fehler darin kostet höchstens die DM, nie den Kickpunkt.
	 *
	 * @return was {@code schreiben} liefert
	 */
	public static <R> R aendern(String playerTag, Supplier<R> schreiben) {
		if (playerTag == null) {
			return schreiben.get();
		}
		synchronized (sperre(playerTag)) {
			Long vorher = null;
			try {
				sicherstellen();
				vorher = aktiveSumme(playerTag, null);
			} catch (Throwable t) {
				System.err.println("Kickpunkt-Schwelle: Messung vor dem Schreiben für " + playerTag + " gescheitert: " + t);
			}
			R r = schreiben.get();
			if (vorher != null) {
				try {
					pruefen(playerTag, vorher, false);
				} catch (Throwable t) {
					System.err.println("Kickpunkt-Schwelle: Prüfung für " + playerTag + " gescheitert: " + t);
				}
			}
			return r;
		}
	}

	/** Ergebnis einer Prüfung – für Tests und Logzeilen. */
	public enum Ausgang {
		AUS, UNTER, DM, STILL_VORGEMERKT, SCHON_VORGEMERKT
	}

	/**
	 * Kern: entscheidet anhand der Summe vorher/jetzt. Muss unter der Sperre des Spielers laufen.
	 *
	 * @param rundlauf im Rundlauf zählt ein vorhandener Merker immer (er könnte von einem Schreibweg seit dem letzten
	 *                 Rundlauf stammen); bei einem Schreibweg ist er veraltet, wenn die Summe davor unter der Schwelle
	 *                 lag (abgelaufen, ohne dass der Rundlauf schon da war) – dann gilt der Übergang.
	 */
	static Ausgang pruefen(String playerTag, long vorher, boolean rundlauf) {
		return pruefen(playerTag, vorher, rundlauf, false);
	}

	/** @param merkerVeraltet im Rundlauf: die Summe lag seit dem letzten Lauf zwischendurch unter der Schwelle */
	static Ausgang pruefen(String playerTag, long vorher, boolean rundlauf, boolean merkerVeraltet) {
		String tag = norm(playerTag);
		String clanTag = clanVon(tag);
		int schwelle = clanTag == null ? 0 : schwelle(clanTag);
		if (schwelle <= 0) {
			DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag = ?", tag);
			return Ausgang.AUS;
		}
		long jetzt = aktiveSumme(tag, null);
		if (jetzt < schwelle) {
			DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag = ?", tag);
			return Ausgang.UNTER;
		}
		boolean merker = hatMerker(tag);
		if (vorher >= schwelle || (rundlauf && merker && !merkerVeraltet)) {
			if (merker) {
				if (!rundlauf) {
					// echter Stand vor und nach dem Schreiben auf/über der Schwelle: ein vom Rundlauf aus heutigen Zeilen
					// nachgerechneter Tiefstand davor (gekürzte/gelöschte Kickpunkte zählen dort schon neu) gilt nicht
					DBUtil.executeUpdate("UPDATE kickpunkt_dm SET geprueft_am = now() WHERE player_tag = ?", tag);
				}
				return Ausgang.SCHON_VORGEMERKT;
			}
			vormerken(tag, clanTag, schwelle, jetzt, false);
			return Ausgang.STILL_VORGEMERKT;
		}
		// Übergang: unter → auf/über der Schwelle. Ein vorhandener Merker ist hier veraltet.
		DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag = ?", tag);
		if (!vormerken(tag, clanTag, schwelle, jetzt, true)) {
			System.err.println("Kickpunkt-DM: Merker für " + tag + " nicht gespeichert, keine DM (sonst ginge sie bei jeder Prüfung neu raus)");
			return Ausgang.SCHON_VORGEMERKT;
		}
		final String c = clanTag;
		final long summe = jetzt;
		final int s = schwelle;
		VERSAND.execute(() -> verschicken(tag, c, summe, s));
		return Ausgang.DM;
	}

	private static boolean vormerken(String tag, String clanTag, int schwelle, long summe, boolean mitDm) {
		var r = DBUtil.executeUpdate(
				"INSERT INTO kickpunkt_dm (player_tag, clan_tag, schwelle, summe, mit_dm) VALUES (?, ?, ?, ?, ?) ON CONFLICT (player_tag) DO NOTHING",
				tag, clanTag, schwelle, summe, mitDm);
		return r != null && r.getSecond() != null && r.getSecond() > 0;
	}

	private static boolean hatMerker(String tag) {
		Long n = DBUtil.getValueFromSQL("SELECT count(*) FROM kickpunkt_dm WHERE player_tag = ?", Long.class, tag);
		return n != null && n > 0;
	}

	// ------------------------------------------------------------------ Abfragen

	/** Clan des Spielers laut Datenbank (wie {@code Player.getClanDB}). */
	static String clanVon(String tag) {
		Clan c = new Player(tag).getClanDB();
		return c == null ? null : c.getTag();
	}

	/** Schwelle des Clans; 0, wenn aus, nicht eingestellt oder die Spalte (noch) fehlt. */
	public static int schwelle(String clanTag) {
		Integer v = DBUtil.getValueFromSQL("SELECT " + SPALTE + " FROM clan_settings WHERE clan_tag = ?", Integer.class,
				clanTag);
		return v == null ? 0 : v;
	}

	/**
	 * Summe der zum Zeitpunkt {@code zu} aktiven Kickpunkte ({@code null} = jetzt, Uhr der Datenbank). Für einen
	 * vergangenen Zeitpunkt zählen nur Kickpunkte, die damals schon eingetragen waren.
	 */
	static long aktiveSumme(String tag, Timestamp zu) {
		Long v;
		if (zu == null) {
			v = DBUtil.getValueFromSQL(
					"SELECT COALESCE(SUM(amount), 0)::bigint FROM kickpoints WHERE player_tag = ? AND date <= now() AND expires_at > now()",
					Long.class, norm(tag));
		} else {
			v = DBUtil.getValueFromSQL(
					"SELECT COALESCE(SUM(amount), 0)::bigint FROM kickpoints WHERE player_tag = ? AND date <= ? AND expires_at > ? "
							+ "AND (created_at IS NULL OR created_at <= ?)",
					Long.class, norm(tag), zu, zu, zu);
		}
		if (v == null) {
			throw new IllegalStateException("Summe der Kickpunkte nicht lesbar");
		}
		return v;
	}

	// ------------------------------------------------------------------ Schwelle geändert

	/**
	 * Nach dem Speichern einer Schwelle: wer jetzt schon auf/über ihr liegt, wird still vorgemerkt (keine DM-Welle),
	 * alle übrigen Merker des Clans fallen weg. Bei 0 (aus) fallen alle Merker des Clans weg.
	 *
	 * @return Anzahl still vorgemerkter Spieler
	 */
	public static int schwelleGesetzt(String clanTag) {
		sicherstellen();
		int schwelle = schwelle(clanTag);
		int vorgemerkt = 0;
		Set<String> tags = new LinkedHashSet<>(
				DBUtil.getArrayListFromSQL("SELECT player_tag FROM clan_members WHERE clan_tag = ?", String.class, clanTag));
		tags.addAll(DBUtil.getArrayListFromSQL("SELECT player_tag FROM kickpunkt_dm WHERE clan_tag = ?", String.class, clanTag));
		for (String t : tags) {
			synchronized (sperre(t)) {
				try {
					String c = clanVon(t);
					if (c == null || !c.equals(clanTag)) {
						// Merker aus der Zeit in diesem Clan: sein jetziger Clan entscheidet beim nächsten Rundlauf
						continue;
					}
					long summe = schwelle > 0 ? aktiveSumme(t, null) : 0;
					if (schwelle > 0 && summe >= schwelle) {
						if (!hatMerker(norm(t)) && vormerken(norm(t), clanTag, schwelle, summe, false)) {
							vorgemerkt++;
						}
					} else {
						DBUtil.executeUpdate("DELETE FROM kickpunkt_dm WHERE player_tag = ?", norm(t));
					}
				} catch (Throwable e) {
					System.err.println("Kickpunkt-Schwelle: Vormerken für " + t + " gescheitert: " + e);
				}
			}
		}
		System.out.println("Kickpunkt-DM: Schwelle für " + clanTag + " jetzt " + (schwelle > 0 ? schwelle : "aus") + ", "
				+ vorgemerkt + " Spieler still vorgemerkt (schon darüber, keine DM)");
		return vorgemerkt;
	}

	// ------------------------------------------------------------------ Rundlauf

	private static final ScheduledExecutorService TAKT = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "KickpunktSchwelle-Takt");
		t.setDaemon(true);
		return t;
	});

	/** Startet den Rundlauf (alle 10 min, erster nach 2 min). Aus {@code Bot.startScheduler}. */
	public static void start() {
		TAKT.scheduleAtFixedRate(TaktSchutz.sicher("Kickpunkt-Schwelle", KickpunktSchwelle::rundlauf), 2, 10,
				TimeUnit.MINUTES);
	}

	/**
	 * Erfasst, was ohne Schreibzugriff passiert: vordatierte Kickpunkte werden aktiv (Übergang seit dem letzten
	 * Rundlauf → DM), abgelaufene fallen weg (Merker zurücksetzen). Der erste Rundlauf überhaupt merkt nur vor.
	 *
	 * @return Anzahl ausgelöster DMs
	 */
	/** Liegt der letzte Rundlauf länger zurück (Ausfall, Rückweg auf ein altes Jar), wird nur still vorgemerkt. */
	static final long LUECKE_MAX_MINUTEN = 120;

	private static final AtomicBoolean NACHGELIEFERT = new AtomicBoolean();

	/** Merker ab hier stammen von diesem Prozess – deren DM ist unterwegs, nie nachliefern. */
	private static volatile Timestamp prozessStart = new Timestamp(System.currentTimeMillis());

	public static int rundlauf() {
		sicherstellen();
		if (NACHGELIEFERT.compareAndSet(false, true)) {
			nachliefern();
		}
		Timestamp jetzt = DBUtil.getValueFromSQL("SELECT now()::timestamptz", Timestamp.class);
		if (jetzt == null) {
			System.err.println("Kickpunkt-Schwelle: Rundlauf ohne Datenbank, übersprungen");
			return 0;
		}
		Timestamp zuletzt = DBUtil.getValueFromSQL("SELECT zuletzt FROM kickpunkt_dm_lauf WHERE id = 1", Timestamp.class);
		if (zuletzt != null && jetzt.getTime() - zuletzt.getTime() > LUECKE_MAX_MINUTEN * 60_000L) {
			// lieber eine DM verpassen als Tage später eine Welle verschicken (z. B. nach Rückweg auf das alte Jar,
			// das Kickpunkte ohne Merker vergab)
			System.out.println("Kickpunkt-DM: letzter Rundlauf vor über " + LUECKE_MAX_MINUTEN
					+ " min, merke diesmal nur still vor");
			zuletzt = null;
		}
		Set<String> tags = new LinkedHashSet<>(DBUtil.getArrayListFromSQL(
				"SELECT DISTINCT m.player_tag FROM clan_members m JOIN clan_settings s ON s.clan_tag = m.clan_tag WHERE s."
						+ SPALTE + " > 0",
				String.class));
		tags.addAll(DBUtil.getArrayListFromSQL("SELECT player_tag FROM kickpunkt_dm", String.class));
		int dms = 0;
		for (String t : tags) {
			synchronized (sperre(t)) {
				try {
					// erster Lauf: "vorher" = jetzt → niemand gilt als frisch übergetreten
					// "vorher" = Tiefststand seit dem letzten Lauf (Stand damals und nach jedem Ablauf seitdem): auch
					// ein Ablauf unter die Schwelle mit anschließendem Aufstieg ist ein Übergang
					long vorher = zuletzt == null ? aktiveSumme(t, null)
							: Math.min(aktiveSumme(t, zuletzt), tiefstandNachAblaeufen(t, zuletzt, jetzt));
					// nur Abläufe nach dem Setzen des Merkers zählen – ein früherer Tiefstand gehört zur Überschreitung,
					// für die der Merker gerade gesetzt wurde
					Timestamp gesetzt = DBUtil.getValueFromSQL(
							"SELECT GREATEST(gesetzt_am, geprueft_am) FROM kickpunkt_dm WHERE player_tag = ?", Timestamp.class, t);
					Timestamp ab = gesetzt == null ? null : (gesetzt.after(zuletzt == null ? gesetzt : zuletzt) ? gesetzt : zuletzt);
					boolean veraltet = zuletzt != null && ab != null
							&& tiefstandNachAblaeufen(t, ab, jetzt) < schwelleVon(t);
					if (pruefen(t, vorher, true, veraltet) == Ausgang.DM) {
						dms++;
					}
				} catch (Throwable e) {
					System.err.println("Kickpunkt-Schwelle: Rundlauf für " + t + " gescheitert: " + e);
				}
			}
		}
		DBUtil.executeUpdate(
				"INSERT INTO kickpunkt_dm_lauf (id, zuletzt) VALUES (1, ?) ON CONFLICT (id) DO UPDATE SET zuletzt = EXCLUDED.zuletzt",
				jetzt);
		if (dms > 0) {
			System.out.println("Kickpunkt-DM: Rundlauf hat " + dms + " Übergang/Übergänge erkannt");
		}
		return dms;
	}

	/**
	 * Kleinste Summe direkt nach einem Ablauf in ({@code von}, {@code bis}] ({@code Long.MAX_VALUE}: keiner). Läuft ein
	 * Kickpunkt ab und wird danach ein vordatierter aktiv, ohne Schreibzugriff und ohne Rundlauf dazwischen, wäre der
	 * Merker sonst veraltet und die neue Überschreitung bliebe ohne DM.
	 */
	static long tiefstandNachAblaeufen(String tag, Timestamp von, Timestamp bis) {
		long tief = Long.MAX_VALUE;
		for (Timestamp t : DBUtil.getArrayListFromSQL(
				"SELECT DISTINCT expires_at FROM kickpoints WHERE player_tag = ? AND expires_at > ? AND expires_at <= ?",
				Timestamp.class, norm(tag), von, bis)) {
			tief = Math.min(tief, aktiveSumme(tag, t));
		}
		return tief;
	}

	private static int schwelleVon(String tag) {
		String c = clanVon(norm(tag));
		return c == null ? 0 : schwelle(c);
	}

	/**
	 * Einmal nach dem Start: DMs, deren Merker steht, die aber nie abgeschickt wurden (Neustart, während sie in der
	 * Warteschlange lagen). Nur die der letzten Stunde, und nur wenn die Summe noch auf/über der Schwelle liegt.
	 */
	static int nachliefern() {
		int n = 0;
		for (String t : DBUtil.getArrayListFromSQL(
				"SELECT player_tag FROM kickpunkt_dm WHERE mit_dm AND zugestellt IS NULL AND gesetzt_am > now() - interval '1 hour' "
						+ "AND gesetzt_am < ?",
				String.class, prozessStart)) {
			synchronized (sperre(t)) {
				try {
					String c = clanVon(t);
					int s = c == null ? 0 : schwelle(c);
					long summe = aktiveSumme(t, null);
					if (s > 0 && summe >= s) {
						System.out.println("Kickpunkt-DM für " + t + ": beim letzten Lauf nicht abgeschickt, liefere nach");
						VERSAND.execute(() -> verschicken(t, c, summe, s));
						n++;
					}
				} catch (Throwable e) {
					System.err.println("Kickpunkt-DM: Nachliefern für " + t + " gescheitert: " + e);
				}
			}
		}
		return n;
	}

	/** Nur für Tests: als wäre der Prozess frisch gestartet (Nachliefern beim nächsten Rundlauf). */
	public static void neuerStartFuerTests() {
		NACHGELIEFERT.set(false);
		prozessStart = new Timestamp(System.currentTimeMillis());
	}

	// ------------------------------------------------------------------ Nachricht

	/** Ein aktiver Kickpunkt, wie ihn die DM zeigt (ohne Ersteller). */
	public record Punkt(String grund, long menge, OffsetDateTime datum, OffsetDateTime ablauf) {
	}

	private static List<Punkt> aktivePunkte(String tag) {
		List<Punkt> l = new ArrayList<>();
		String sql = "SELECT description, amount, date, expires_at FROM kickpoints WHERE player_tag = ? AND date <= now() "
				+ "AND expires_at > now() ORDER BY date, id";
		// geteilte Verbindung des Bots: nur das Statement schließen
		try (PreparedStatement ps = Connection.getConnection().prepareStatement(sql)) {
			ps.setString(1, tag);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					l.add(new Punkt(rs.getString(1), rs.getLong(2), rs.getObject(3, OffsetDateTime.class),
							rs.getObject(4, OffsetDateTime.class)));
				}
			}
		} catch (SQLException e) {
			System.err.println("Kickpunkt-DM: Gründe für " + tag + " nicht lesbar: " + e.getMessage());
		}
		return l;
	}

	private static String tag(OffsetDateTime t) {
		return t == null ? "?" : t.atZoneSameInstant(BERLIN).format(TAG);
	}

	/**
	 * Text der DM. Rein (ohne DB), damit er sich prüfen lässt. Bleibt unter {@link #TEXT_MAX}: zu viele oder zu lange
	 * Gründe werden zu „… und N weitere“ gekürzt.
	 */
	public static String text(String spielerName, String spielerTag, String clanName, long summe, Long hoechstzahl,
			List<Punkt> punkte) {
		String name = MessageUtil.unformat(spielerName == null || spielerName.isBlank() ? spielerTag : spielerName);
		StringBuilder kopf = new StringBuilder();
		kopf.append("Hallo!\n\n");
		kopf.append("Kurzer Hinweis vom LOST Manager: Dein Account **").append(name).append("** (")
				.append(MessageUtil.unformat(spielerTag)).append(") im Clan **")
				.append(MessageUtil.unformat(clanName == null ? "?" : clanName)).append("** hat gerade **").append(summe)
				.append(summe == 1 ? " aktiven Kickpunkt" : " aktive Kickpunkte").append("**");
		if (hoechstzahl != null && hoechstzahl > 0) {
			kopf.append(" (Höchstzahl im Clan: ").append(hoechstzahl).append(")");
		}
		kopf.append(".\n\n");
		if (!punkte.isEmpty()) {
			kopf.append("Deine aktiven Kickpunkte:\n");
		}
		String fuss = "\nSchau doch, dass du wieder etwas aktiver dabei bist. Die Punkte laufen mit der Zeit von selbst "
				+ "wieder ab. Wenn du Fragen hast, melde dich gern bei deiner Clanführung.";

		StringBuilder liste = new StringBuilder();
		int platz = TEXT_MAX - kopf.length() - fuss.length();
		int gezeigt = 0;
		for (Punkt p : punkte) {
			String grund = p.grund() == null || p.grund().isBlank() ? "ohne Grund" : p.grund().replace('\n', ' ');
			String zeile = "• " + tag(p.datum()) + ": " + MessageUtil.unformat(grund) + " – " + p.menge()
					+ (p.menge() == 1 ? " Punkt" : " Punkte") + ", läuft ab am " + tag(p.ablauf()) + "\n";
			int rest = punkte.size() - gezeigt - 1;
			int reserve = rest > 0 ? 40 : 0; // Platz für "… und N weitere"
			if (liste.length() + zeile.length() + reserve > platz) {
				break;
			}
			liste.append(zeile);
			gezeigt++;
		}
		if (gezeigt < punkte.size()) {
			liste.append("… und ").append(punkte.size() - gezeigt).append(" weitere\n");
		}
		String t = kopf.toString() + liste + fuss;
		if (t.length() > TEXT_MAX) {
			// Notbremse (riesiger Name o. Ä.): lieber abgeschnitten als gar nicht zugestellt
			t = t.substring(0, TEXT_MAX - 1) + "…";
		}
		return t;
	}

	private static void verschicken(String tag, String clanTag, long summe, int schwelle) {
		try {
			Player p = new Player(tag);
			String discordId = DBUtil.getValueFromSQL("SELECT discord_id FROM players WHERE coc_tag = ?", String.class, tag);
			if (discordId == null || discordId.isBlank()) {
				System.out.println("Kickpunkt-DM für " + tag + " (" + clanTag + ", " + summe + "/" + schwelle
						+ "): kein verknüpfter Discord-Nutzer, keine DM");
				zugestellt(tag, false);
				return;
			}
			Clan c = new Clan(clanTag);
			String text = text(p.getNameDB(), tag, c.getDisplayName(), summe, c.getMaxKickpoints(), aktivePunkte(tag));
			zusteller.senden(discordId, text, fehler -> {
				if (fehler == null) {
					System.out.println("Kickpunkt-DM an " + discordId + " für " + tag + " (" + clanTag + ", " + summe
							+ "/" + schwelle + ") zugestellt");
					zugestellt(tag, true);
				} else {
					System.out.println("Kickpunkt-DM an " + discordId + " für " + tag + " nicht zugestellt: "
							+ fehlerText(fehler));
					zugestellt(tag, false);
				}
			});
		} catch (Throwable t) {
			System.err.println("Kickpunkt-DM für " + tag + " gescheitert: " + t);
			zugestellt(tag, false);
		}
	}

	private static String fehlerText(Throwable t) {
		if (t instanceof net.dv8tion.jda.api.exceptions.ErrorResponseException e) {
			return e.getErrorResponse() + " (" + e.getErrorCode() + ")";
		}
		return t.getClass().getSimpleName();
	}

	private static void zugestellt(String tag, boolean ok) {
		DBUtil.executeUpdate("UPDATE kickpunkt_dm SET zugestellt = ? WHERE player_tag = ? AND mit_dm", ok, tag);
	}
}
