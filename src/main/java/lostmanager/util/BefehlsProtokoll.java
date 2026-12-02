package lostmanager.util;

import java.util.List;
import java.util.stream.Collectors;

import javax.annotation.Nonnull;

import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

/**
 * Eine Journalzeile je Slash-Befehl: wer, welcher Befehl, wo, mit welchen Optionen.
 *
 * Vorher schrieb der Bot über die Nutzung von Befehlen nichts ins Journal; Nachkontrollen
 * wie „hat /cwdonator in der CWL funktioniert?“ oder „was hat /checkroles getan?“ ließen
 * sich nicht einmal einem Zeitpunkt zuordnen (Eigeninitiative 02.12.2026).
 *
 * Bewusst nur die Namen der Optionen, nie ihre Werte: Kickpunkt-Gründe, Nachrichten und
 * Freitexte gehören nicht ins Journal, das andere Läufe (über lm-journal.sh) lesen.
 * Der Listener antwortet nicht und greift nicht ein; die eigentlichen Befehle hören
 * unabhängig davon selbst auf das Ereignis.
 */
public class BefehlsProtokoll extends ListenerAdapter {

	@Override
	public void onSlashCommandInteraction(@Nonnull SlashCommandInteractionEvent event) {
		try {
			System.out.println(zeile(event.getFullCommandName(), event.getUser().getId(),
					event.isFromGuild() ? event.getGuild().getId() : null, event.getChannelId(),
					event.getOptions().stream().map(o -> o.getName()).collect(Collectors.toList())));
		} catch (RuntimeException e) {
			// Das Protokoll darf nie einen Befehl stören.
		}
	}

	static String zeile(String befehl, String nutzer, String server, String kanal, List<String> optionen) {
		StringBuilder sb = new StringBuilder("Befehl /").append(befehl).append(" von ").append(nutzer)
				.append(server == null ? " per DM" : " auf " + server).append(" in ").append(kanal);
		if (optionen != null && !optionen.isEmpty()) {
			sb.append(" [").append(String.join(", ", optionen)).append(']');
		}
		return sb.toString();
	}
}
