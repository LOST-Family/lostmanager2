package lostmanager.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nonnull;

import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

/**
 * DM-Assistent fuer alle (Jonas, 05.12.2026): Schreibt irgendjemand dem Bot
 * eine Direktnachricht, haengt diese Klasse eine Zeile an
 * ~/lost/dm-assistent/klingel.log. Ein Python-Dienst holt die Nachricht dann
 * per REST und antwortet. Geantwortet wird von dort, nicht von hier.
 *
 * Die bestehenden Sonderwege haben Vorrang: Jonas ({@link JonasDm}) sowie
 * Keksi und die DM-Kontakte aus KLINGEL_ERLAUBT ({@link Klingel}) loesen hier
 * kein Signal aus.
 *
 * Die Zeile ist nur ein Signal: Nutzer-, Kanal- und Nachrichten-ID, kein
 * Text und kein Name. Was jemand geschrieben hat, steht damit in keinem Log.
 * Der eigentliche An/Aus-Schalter des Assistenten liegt im Python-Teil;
 * DM_ASSISTENT_SIGNAL_AUS=1 schaltet nur das Signal hier ab.
 *
 * Flutschutz: je Nutzer hoechstens {@link #HOECHSTENS_JE_MINUTE} Zeilen pro
 * Minute. Der Python-Teil holt ohnehin alles nach seinem Marker per REST, ein
 * verworfenes Signal geht also nicht verloren.
 */
public class AssistentDm extends ListenerAdapter {

	/** An, solange DM_ASSISTENT_SIGNAL_AUS nicht gesetzt ist. */
	static final boolean AUS = "1".equals(System.getenv("DM_ASSISTENT_SIGNAL_AUS"));

	/** Wohin das Signal geht. */
	private static final Path DATEI = Paths.get(
			System.getenv().getOrDefault("DM_ASSISTENT_DATEI",
					System.getProperty("user.home") + "/lost/dm-assistent/klingel.log"));

	static final int HOECHSTENS_JE_MINUTE = 10;

	private static final long FENSTER_MS = 60_000L;

	/** Ab dieser Groesse werden beim Einfuegen abgelaufene Eintraege entfernt. */
	private static final int AUFRAEUM_AB = 500;

	/** Zaehler je Nutzer: [Fensterbeginn, Anzahl im Fenster]. */
	private static final ConcurrentHashMap<String, long[]> FENSTER = new ConcurrentHashMap<>();

	private static final DateTimeFormatter ZEIT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
			.withZone(ZoneOffset.UTC);

	/**
	 * Ob diese Nachricht ein Signal ausloest: eingeschaltet, Direktnachricht,
	 * kein Bot, nicht Jonas und nicht Keksi/DM-Kontakt (die haben ihren Weg).
	 */
	static boolean betrifft(boolean aus, boolean ausGuild, boolean istBot, String userId) {
		return !aus && !ausGuild && !istBot && userId != null && !JonasDm.JONAS.equals(userId)
				&& !Klingel.darfKlingeln(userId);
	}

	/** Zaehlt die Nachricht; true, solange der Nutzer unter der Grenze der Minute bleibt. */
	static boolean innerhalbGrenze(String userId, long jetzt) {
		if (FENSTER.size() > AUFRAEUM_AB) {
			FENSTER.entrySet().removeIf(e -> jetzt - e.getValue()[0] >= FENSTER_MS);
		}
		final long[] stand = FENSTER.compute(userId, (k, alt) -> {
			if (alt == null || jetzt - alt[0] >= FENSTER_MS) {
				return new long[] { jetzt, 1L };
			}
			return new long[] { alt[0], alt[1] + 1L };
		});
		return stand[1] <= HOECHSTENS_JE_MINUTE;
	}

	private static String ziffern(String s) {
		return s == null ? "" : s.replaceAll("[^0-9]", "");
	}

	/** Die Signalzeile: Zeit (UTC) und nur Ziffern-IDs, kein Text, kein Name. */
	static String zeile(String userId, String kanalId, String nachrichtId, Instant zeit) {
		return ZEIT.format(zeit) + " | DM-Assistent, nutzer " + ziffern(userId) + ", kanal " + ziffern(kanalId)
				+ ", id " + ziffern(nachrichtId);
	}

	@Override
	public void onMessageReceived(@Nonnull MessageReceivedEvent event) {
		try {
			final String userId = event.getAuthor().getId();
			if (!betrifft(AUS, event.isFromGuild(), event.getAuthor().isBot(), userId)) {
				return;
			}
			if (!innerhalbGrenze(userId, System.currentTimeMillis())) {
				return;
			}
			final Path ordner = DATEI.getParent();
			if (ordner != null) {
				Files.createDirectories(ordner);
			}
			Files.writeString(DATEI,
					zeile(userId, event.getChannel().getId(), event.getMessageId(), Instant.now()) + "\n",
					StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException | RuntimeException e) {
			// Nie werfen: ein kaputtes Signal darf den Bot nicht stoeren.
			System.err.println("AssistentDm: konnte " + DATEI + " nicht schreiben: " + e.getMessage());
		}
	}
}
