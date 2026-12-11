package lostmanager.commands.discord.admin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import lostmanager.datawrapper.User;
import lostmanager.util.MessageUtil;
import lostmanager.util.PhishTrap;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

/**
 * /spam nutzer:@x [grund] – löst die Reaktion der Phishing-Falle von Hand aus
 * (Jonas 11.12.2026): 1 h Timeout und alles, was der Account in den letzten
 * 30 Minuten serverweit geschrieben hat, wird gelöscht. Die Logik liegt in
 * {@link PhishTrap}, hier stehen nur die Prüfungen und die Antwort.
 *
 * Rechte wie die anderen Moderationsbefehle (/deletemessages, /reactionsrole,
 * /restart): Admin laut Datenbank. Zusätzlich ist der Befehl auf Discord nur für
 * Mitglieder mit „Mitglieder moderieren“ sichtbar (default_member_permissions).
 */
public class spam extends ListenerAdapter {

	static final String TITEL = "Spam";
	private static final String LOG_PREFIX = "Spam command";

	/** Warum ein Ziel abgelehnt wird – null heißt: darf. */
	static String pruefeZiel(boolean zielIstBot, boolean zielIstSelbst, boolean zielIstAdmin,
			boolean zielIstMitglied, boolean ausfuehrerStehtUeber, boolean botStehtUeber) {
		if (zielIstBot) {
			return "Bots kann man damit nicht belegen.";
		}
		if (zielIstSelbst) {
			return "Du kannst dich nicht selbst als Spammer markieren.";
		}
		if (zielIstAdmin) {
			return "Admins kann man damit nicht belegen.";
		}
		if (!zielIstMitglied) {
			// Ohne Mitgliedschaft gibt es keinen Timeout und keine Rollenprüfung – lieber
			// gar nichts tun, als ungeprüft serverweit zu löschen.
			return "Der Nutzer ist nicht (mehr) auf diesem Server.";
		}
		if (!ausfuehrerStehtUeber) {
			return "Der Nutzer hat eine gleich hohe oder höhere Rolle als du.";
		}
		if (!botStehtUeber) {
			return "Der Nutzer steht über dem Bot, ihn kann der Bot nicht stummschalten.";
		}
		return null;
	}

	/** Text für den Audit-Log; der Grund steht nur dort, nie im Journal. */
	static String auditGrund(String ausfuehrerName, String grund) {
		String text = "Spam (/spam von " + ausfuehrerName + ")";
		if (grund != null && !grund.isBlank()) {
			text += ": " + grund.strip();
		}
		return text.length() > 512 ? text.substring(0, 512) : text;
	}

	static String ergebnisText(String zielName, boolean timeoutOk, PhishTrap.SweepResult sweep) {
		StringBuilder sb = new StringBuilder();
		sb.append("**").append(zielName).append("**\n");
		sb.append(timeoutOk ? "✅ Timeout für " + PhishTrap.TIMEOUT_DURATION.toHours() + " h gesetzt."
				: "❌ Timeout hat nicht geklappt.");
		sb.append("\n");
		if (sweep == null) {
			sb.append("❌ Nachrichten konnten nicht gelöscht werden.");
		} else {
			sb.append("🗑️ ").append(sweep.deleted()).append(" Nachricht(en) der letzten ")
					.append(PhishTrap.DELETE_WINDOW.toMinutes()).append(" Minuten gelöscht.");
			if (sweep.failed() > 0) {
				sb.append("\n⚠️ ").append(sweep.failed()).append(" Nachricht(en) ließen sich nicht löschen.");
			}
			if (sweep.unreachableChannels() > 0) {
				sb.append("\n⚠️ ").append(sweep.unreachableChannels())
						.append(" Kanal/Kanäle ohne Rechte des Bots übersprungen.");
			}
		}
		return sb.toString();
	}

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("spam"))
			return;
		event.deferReply(true).queue();

		new Thread(() -> {
			try {
				ausfuehren(event);
			} catch (Throwable t) {
				// Auch Errors abfangen, sonst bleibt „denkt nach…“ stehen.
				System.err.println(LOG_PREFIX + ": " + t);
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(TITEL,
						"Unerwarteter Fehler, bitte im Journal nachsehen.", MessageUtil.EmbedType.ERROR)).queue();
			}
		}, "SpamCommand-" + event.getUser().getId()).start();
	}

	@SuppressWarnings("null")
	private void ausfuehren(SlashCommandInteractionEvent event) {
		Guild guild = event.getGuild();
		Member ausfuehrer = event.getMember();
		if (guild == null || ausfuehrer == null) {
			fehler(event, "Der Befehl geht nur auf einem Server.");
			return;
		}

		if (!new User(event.getUser().getId()).isAdmin()) {
			fehler(event, "Du musst Admin sein, um diesen Befehl ausführen zu können.");
			return;
		}

		OptionMapping nutzerOption = event.getOption("nutzer");
		if (nutzerOption == null) {
			fehler(event, "Gib einen Nutzer an.");
			return;
		}
		net.dv8tion.jda.api.entities.User zielUser = nutzerOption.getAsUser();
		Member ziel = nutzerOption.getAsMember();
		OptionMapping grundOption = event.getOption("grund");
		String grund = grundOption == null ? null : grundOption.getAsString();

		boolean zielIstMitglied = ziel != null;
		boolean zielIstAdmin = new User(zielUser.getId()).isAdmin()
				|| (ziel != null && (ziel.isOwner() || ziel.hasPermission(Permission.ADMINISTRATOR)));
		String ablehnung = pruefeZiel(zielUser.isBot() || zielUser.isSystem(),
				zielUser.getIdLong() == ausfuehrer.getIdLong(), zielIstAdmin, zielIstMitglied,
				ziel != null && ausfuehrer.canInteract(ziel), ziel != null && guild.getSelfMember().canInteract(ziel));
		if (ablehnung != null) {
			fehler(event, ablehnung);
			return;
		}

		System.out.println(LOG_PREFIX + " triggered by " + ausfuehrer.getId() + " against " + zielUser.getName()
				+ " (" + zielUser.getId() + ")");

		CompletableFuture<Boolean> timeout = PhishTrap.timeout(ziel, auditGrund(ausfuehrer.getUser().getName(), grund),
				LOG_PREFIX);
		CompletableFuture<PhishTrap.SweepResult> sweep = PhishTrap.purgeRecentMessages(guild, zielUser.getIdLong(),
				LOG_PREFIX);

		boolean timeoutOk;
		try {
			timeoutOk = Boolean.TRUE.equals(timeout.get(30, TimeUnit.SECONDS));
		} catch (Exception e) {
			System.err.println(LOG_PREFIX + ": timeout did not answer - " + e);
			timeoutOk = false;
		}
		PhishTrap.SweepResult ergebnis;
		try {
			ergebnis = sweep.get(5, TimeUnit.MINUTES);
		} catch (Exception e) {
			System.err.println(LOG_PREFIX + ": sweep did not finish - " + e);
			ergebnis = null;
		}

		event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(TITEL,
				ergebnisText(zielUser.getName(), timeoutOk, ergebnis),
				timeoutOk && ergebnis != null ? MessageUtil.EmbedType.SUCCESS : MessageUtil.EmbedType.ERROR))
				.queue();
	}

	private void fehler(SlashCommandInteractionEvent event, String text) {
		event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(TITEL, text, MessageUtil.EmbedType.ERROR))
				.queue();
	}
}
