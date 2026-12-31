package lostmanager.commands.discord.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

import lostmanager.datawrapper.GiveawayRegel.Regeln;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.ISnowflake;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;

/**
 * Die EINE Prüfstelle „darf an diesem Giveaway teilnehmen“ (Wunsch Keksi, 31.12.2026).
 *
 * Knopf „Teilnehmen“, {@code /giveaway addparticipant}, die Ziehung und {@code reroll} rufen
 * alle {@link #pruefe} auf – wer eine Regel ändert, ändert sie hier, nicht in einem Befehl.
 *
 * Reihenfolge: Nutzersperre, dann (nur wenn Rollenregeln bestehen) Mitgliedschaft und Rollen;
 * eine Rollensperre schlägt jede Erlaubnis. Erlaubt ist, wer eine erlaubte Rolle hat ODER selbst
 * als Nutzer auf der Erlaubt-Liste steht. Ohne Regeln wird nichts nachgeschlagen – alte
 * Giveaways verhalten sich genau wie vorher, auch wer den Server verlassen hat, bleibt im Topf.
 */
public final class GiveawayTeilnahme {

	private GiveawayTeilnahme() {
	}

	public enum Ergebnis {
		/** Darf teilnehmen. */
		ERLAUBT,
		/** Nutzer selbst oder eine seiner Rollen ist gesperrt. */
		GESPERRT,
		/** Es gibt eine Erlaubt-Liste, und er steht weder mit einer Rolle noch als Nutzer darauf. */
		NICHT_ERLAUBT,
		/** Rollenregeln bestehen, er ist aber nicht (mehr) auf dem Server. */
		KEIN_MITGLIED,
		/** Rollenregeln bestehen, seine Rollen ließen sich gerade nicht laden. Nie als „erlaubt“ werten. */
		UNBEKANNT;

		public boolean darf() {
			return this == ERLAUBT;
		}
	}

	/** Was über die Mitgliedschaft eines Nutzers bekannt ist. */
	public record Rollenstand(Status status, Set<String> rollen) {
		public enum Status {
			MITGLIED, KEIN_MITGLIED, UNBEKANNT
		}

		public static Rollenstand mitglied(Member m) {
			return new Rollenstand(Status.MITGLIED,
					m.getRoles().stream().map(ISnowflake::getId).collect(Collectors.toUnmodifiableSet()));
		}

		public static Rollenstand mitglied(Set<String> rollen) {
			return new Rollenstand(Status.MITGLIED, Set.copyOf(rollen));
		}

		public static Rollenstand keinMitglied() {
			return new Rollenstand(Status.KEIN_MITGLIED, Set.of());
		}

		public static Rollenstand unbekannt() {
			return new Rollenstand(Status.UNBEKANNT, Set.of());
		}
	}

	/** Zählt, wie oft Rollen nachgeschlagen wurden (für den Test „ohne Regeln keine Abfrage“). */
	static final java.util.concurrent.atomic.AtomicLong NACHGESCHLAGEN = new java.util.concurrent.atomic.AtomicLong();

	/**
	 * Die Prüfung.
	 *
	 * @param regeln {@code null} = Regeln nicht ladbar (Datenbank) → {@link Ergebnis#UNBEKANNT}
	 * @param rollen wird nur aufgerufen, wenn Rollenregeln bestehen
	 */
	public static Ergebnis pruefe(Regeln regeln, String discordId, Function<String, Rollenstand> rollen) {
		if (regeln == null) {
			return Ergebnis.UNBEKANNT;
		}
		if (regeln.gesperrteNutzer().contains(discordId)) {
			return Ergebnis.GESPERRT;
		}
		boolean alsNutzerErlaubt = regeln.erlaubteNutzer().contains(discordId);
		if (alsNutzerErlaubt && regeln.gesperrteRollen().isEmpty()) {
			return Ergebnis.ERLAUBT; // seine Rollen spielen keine Rolle
		}
		if (!regeln.brauchtRollen()) {
			return regeln.beschraenkt() ? Ergebnis.NICHT_ERLAUBT : Ergebnis.ERLAUBT;
		}
		NACHGESCHLAGEN.incrementAndGet();
		Rollenstand stand = rollen.apply(discordId);
		if (stand == null || stand.status() == Rollenstand.Status.UNBEKANNT) {
			return Ergebnis.UNBEKANNT;
		}
		if (stand.status() == Rollenstand.Status.KEIN_MITGLIED) {
			return Ergebnis.KEIN_MITGLIED;
		}
		for (String r : stand.rollen()) {
			if (regeln.gesperrteRollen().contains(r)) {
				return Ergebnis.GESPERRT;
			}
		}
		if (alsNutzerErlaubt || !regeln.beschraenkt()) {
			return Ergebnis.ERLAUBT;
		}
		for (String r : stand.rollen()) {
			if (regeln.erlaubteRollen().contains(r)) {
				return Ergebnis.ERLAUBT;
			}
		}
		return Ergebnis.NICHT_ERLAUBT;
	}

	/** Prüft viele auf einmal, Reihenfolge bleibt erhalten. */
	public static Map<String, Ergebnis> pruefeAlle(Regeln regeln, List<String> discordIds,
			Function<String, Rollenstand> rollen) {
		Map<String, Ergebnis> m = new LinkedHashMap<>();
		for (String id : discordIds) {
			m.put(id, pruefe(regeln, id, rollen));
		}
		return m;
	}

	/** Die, die teilnehmen dürfen, in der gegebenen Reihenfolge. */
	public static List<String> berechtigte(Map<String, Ergebnis> ergebnisse) {
		List<String> l = new ArrayList<>();
		ergebnisse.forEach((id, e) -> {
			if (e.darf()) {
				l.add(id);
			}
		});
		return l;
	}

	public static List<String> mit(Map<String, Ergebnis> ergebnisse, Ergebnis gesucht) {
		List<String> l = new ArrayList<>();
		ergebnisse.forEach((id, e) -> {
			if (e == gesucht) {
				l.add(id);
			}
		});
		return l;
	}

	/** Wartezeit je REST-Abfrage eines Mitglieds, das nicht im Zwischenspeicher liegt. */
	static long abfrageSekunden = 10;

	/**
	 * Rollen eines Nutzers aus Discord: erst der Mitglieder-Zwischenspeicher (der Bot hält alle
	 * Mitglieder vor), sonst eine REST-Abfrage. „Unknown Member“ heißt sicher nicht auf dem
	 * Server; jeder andere Fehler (Zeitüberschreitung, Discord gestört) heißt UNBEKANNT – dann
	 * wird nicht gezogen.
	 */
	public static Rollenstand ausDiscord(Guild guild, String discordId) {
		if (guild == null) {
			return Rollenstand.unbekannt();
		}
		Member m;
		try {
			m = guild.getMemberById(discordId);
		} catch (RuntimeException e) {
			return Rollenstand.unbekannt();
		}
		if (m != null) {
			return Rollenstand.mitglied(m);
		}
		try {
			m = guild.retrieveMemberById(discordId).submit().get(abfrageSekunden, TimeUnit.SECONDS);
			return m != null ? Rollenstand.mitglied(m) : Rollenstand.keinMitglied();
		} catch (ExecutionException e) {
			Throwable c = e.getCause();
			if (c instanceof ErrorResponseException ere && (ere.getErrorResponse() == ErrorResponse.UNKNOWN_MEMBER
					|| ere.getErrorResponse() == ErrorResponse.UNKNOWN_USER)) {
				return Rollenstand.keinMitglied();
			}
			return Rollenstand.unbekannt();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Rollenstand.unbekannt();
		} catch (TimeoutException | RuntimeException e) {
			return Rollenstand.unbekannt();
		}
	}
}
