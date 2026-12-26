package lostmanager.webserver.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.json.JSONObject;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import lostmanager.verwaltung.Verknuepfung;

/**
 * {@code POST /api/verknuepfen} – der Ticket-Bot verifiziert darüber Bewerber im Ticket
 * (Auftrag ticket-verify, 26.12.2026). Dieselbe Logik wie {@code /verify}:
 * {@link Verknuepfung#pruefeUndVerknuepfe}.
 *
 * <ul>
 * <li>Nur von der Schleife (127.0.0.1/::1) – auch wenn {@code LOSTMANAGER_API_BIND} den Server
 * einmal nach außen legen sollte.</li>
 * <li>Eigenes Geheimnis aus einer Datei (Vorgabe {@code ~/.config/lost-verknuepfen/geheimnis},
 * nur für den Besitzer lesbar), nicht {@code REST_API_TOKEN}: das kennt auch das
 * Website-Backend, und die Website soll keine Accounts verknüpfen können. Fehlt die Datei
 * oder ist sie für andere lesbar, ist der Endpunkt zu (503).</li>
 * <li>Rumpf höchstens 4 KB, JSON {@code tag}, {@code token}, {@code discord_id}.</li>
 * <li>Der Spieler-Token wird nie geloggt. Die Antwort nennt nie, mit wem ein Account
 * verknüpft ist.</li>
 * <li>Bremse als Rückhalt hinter der des Ticket-Bots: höchstens {@link #MAX_VERSUCHE} Versuche
 * je Discord-Nutzer in zehn Minuten (429).</li>
 * </ul>
 */
public class VerknuepfenHandler implements HttpHandler {

	static final int MAX_RUMPF = 4096;
	static final int MAX_VERSUCHE = 10;
	static final long FENSTER_MS = 10 * 60_000L;
	/**
	 * Höchstens so viele Verknüpfungen gleichzeitig. Eine dauert mit CoC-API bis zu ~30 s und der
	 * REST-Server teilt sich zehn Fäden mit Website-Dashboard und Verwaltung – die sollen nie warten
	 * (Fremdprüfung 26.12.2026). Darüber hinaus 503, der Ticket-Bot sagt „gleich nochmal“.
	 */
	static final int GLEICHZEITIG = 3;

	private final java.util.concurrent.Semaphore plaetze = new java.util.concurrent.Semaphore(GLEICHZEITIG);

	private final Path geheimnisDatei;
	private final LongSupplier uhr;
	private final Map<String, Deque<Long>> versuche = new ConcurrentHashMap<>();

	public VerknuepfenHandler(Path geheimnisDatei) {
		this(geheimnisDatei, System::currentTimeMillis);
	}

	VerknuepfenHandler(Path geheimnisDatei, LongSupplier uhr) {
		this.geheimnisDatei = geheimnisDatei;
		this.uhr = uhr;
	}

	/** Pfad der Geheimnisdatei aus {@code VERKNUEPFEN_GEHEIMNIS_DATEI}, sonst die Vorgabe. */
	public static Path standardDatei() {
		final String env = System.getenv("VERKNUEPFEN_GEHEIMNIS_DATEI");
		if (env != null && !env.isBlank()) {
			return Path.of(env.strip());
		}
		return Path.of(System.getProperty("user.home"), ".config", "lost-verknuepfen", "geheimnis");
	}

	@Override
	public void handle(HttpExchange ex) throws IOException {
		try {
			final InetSocketAddress von = ex.getRemoteAddress();
			if (von == null || von.getAddress() == null || !von.getAddress().isLoopbackAddress()) {
				antwort(ex, 403, fehler("nur lokal"));
				return;
			}
			if (!"POST".equals(ex.getRequestMethod())) {
				antwort(ex, 405, fehler("nur POST"));
				return;
			}
			if (!"/api/verknuepfen".equals(ex.getRequestURI().getPath())) {
				antwort(ex, 404, fehler("unbekannt"));
				return;
			}
			final byte[] soll = geheimnis();
			if (soll == null) {
				antwort(ex, 503, fehler("Endpunkt nicht eingerichtet"));
				return;
			}
			final String kopf = ex.getRequestHeaders().getFirst("Authorization");
			final byte[] ist = kopf != null && kopf.startsWith("Bearer ")
					? kopf.substring(7).strip().getBytes(StandardCharsets.UTF_8) : new byte[0];
			if (!MessageDigest.isEqual(soll, ist)) {
				antwort(ex, 401, fehler("Geheimnis fehlt oder falsch"));
				return;
			}
			final byte[] rumpf = lesen(ex.getRequestBody());
			if (rumpf == null) {
				antwort(ex, 413, fehler("Rumpf zu groß"));
				return;
			}
			final JSONObject eingabe;
			try {
				eingabe = new JSONObject(new String(rumpf, StandardCharsets.UTF_8));
			} catch (RuntimeException e) {
				antwort(ex, 400, fehler("kein JSON"));
				return;
			}
			final String discordId = eingabe.optString("discord_id", "");
			if (!discordId.matches("\\d{15,20}")) {
				antwort(ex, 400, fehler("discord_id fehlt"));
				return;
			}
			if (!versuchErlaubt(discordId)) {
				System.out.println("Verknüpfung über Ticket-Bot: Nutzer " + discordId + " gebremst (zu viele Versuche)");
				antwort(ex, 429, fehler("zu viele Versuche"));
				return;
			}
			if (!plaetze.tryAcquire()) {
				antwort(ex, 503, fehler("beschäftigt"));
				return;
			}
			final Verknuepfung.Antwort a;
			try {
				a = Verknuepfung.pruefeUndVerknuepfe(eingabe.optString("tag", ""), eingabe.optString("token", ""),
						discordId);
			} finally {
				plaetze.release();
			}
			// Den Tag nur, wenn er nachweislich ein Account ist – wer Tag und Token vertauscht, hätte sonst
			// den Token im Journal (Fremdprüfung 26.12.2026).
			final boolean echterTag = a.ergebnis() == Verknuepfung.Ergebnis.VERKNUEPFT
					|| a.ergebnis() == Verknuepfung.Ergebnis.SCHON_DEINER || a.ergebnis() == Verknuepfung.Ergebnis.ANDERER;
			System.out.println("Verknüpfung über Ticket-Bot: Nutzer " + discordId + ", "
					+ (echterTag ? a.tag() : "<Tag nicht geprüft>") + " → " + a.ergebnis());
			final JSONObject aus = new JSONObject();
			aus.put("ergebnis", a.ergebnis().name());
			aus.put("tag", a.tag());
			if (a.name() != null) {
				aus.put("name", a.name());
			}
			if (a.rathaus() != null) {
				aus.put("rathaus", a.rathaus());
			}
			// a.verknuepftMit() bewusst NICHT: der Bewerber soll nicht erfahren, wem der Account gehört.
			antwort(ex, 200, aus.toString());
		} catch (Exception e) {
			// Nur die Klasse – nie Teile der Anfrage (dort steht der Token).
			System.err.println("Verknüpfung über Ticket-Bot: interner Fehler (" + e.getClass().getSimpleName() + ")");
			try {
				antwort(ex, 500, fehler("intern"));
			} catch (IOException ignoriert) {
				// Verbindung schon weg
			}
		} finally {
			ex.close();
		}
	}

	/** Liest das Geheimnis; null, wenn die Datei fehlt, leer ist oder andere sie lesen dürfen. */
	private byte[] geheimnis() {
		try {
			if (!Files.isRegularFile(geheimnisDatei)) {
				return null;
			}
			final Set<PosixFilePermission> rechte = Files.getPosixFilePermissions(geheimnisDatei);
			final boolean fremdeRechte = rechte.stream().anyMatch(r -> r.name().startsWith("GROUP_")
					|| r.name().startsWith("OTHERS_"));
			final String besitzer = Files.getOwner(geheimnisDatei).getName();
			if (fremdeRechte || !besitzer.equals(System.getProperty("user.name"))) {
				// Wer die Datei schreiben darf, kann sich sein eigenes Geheimnis setzen.
				System.err.println("Verknüpfung: " + geheimnisDatei + " gehört nicht allein diesem Dienst "
						+ "– Endpunkt bleibt zu (chown, chmod 600)");
				return null;
			}
			final String s = Files.readString(geheimnisDatei, StandardCharsets.UTF_8).strip();
			return s.length() < 32 ? null : s.getBytes(StandardCharsets.UTF_8);
		} catch (IOException | UnsupportedOperationException e) {
			return null;
		}
	}

	private boolean versuchErlaubt(String discordId) {
		final long jetzt = uhr.getAsLong();
		final Deque<Long> liste = versuche.computeIfAbsent(discordId, k -> new ArrayDeque<>());
		synchronized (liste) {
			while (!liste.isEmpty() && jetzt - liste.peekFirst() >= FENSTER_MS) {
				liste.pollFirst();
			}
			if (liste.size() >= MAX_VERSUCHE) {
				return false;
			}
			liste.addLast(jetzt);
			return true;
		}
	}

	private static byte[] lesen(InputStream in) throws IOException {
		final byte[] b = in.readNBytes(MAX_RUMPF + 1);
		return b.length > MAX_RUMPF ? null : b;
	}

	private static String fehler(String text) {
		return new JSONObject().put("fehler", text).toString();
	}

	private static void antwort(HttpExchange ex, int status, String json) throws IOException {
		final byte[] b = json.getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		ex.sendResponseHeaders(status, b.length);
		try (OutputStream os = ex.getResponseBody()) {
			os.write(b);
		}
	}
}
