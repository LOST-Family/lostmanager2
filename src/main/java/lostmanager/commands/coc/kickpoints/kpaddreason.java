package lostmanager.commands.coc.kickpoints;

import java.util.List;

import lostmanager.datawrapper.Clan;
import lostmanager.datawrapper.KickpointReason;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.MessageUtil;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class kpaddreason extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("kpaddreason"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
		String title = "Kickpunkt-Grund Vorlage";

		OptionMapping clanOption = event.getOption("clan");
		OptionMapping reasonoption = event.getOption("reason");
		OptionMapping amountoption = event.getOption("amount");

		if (clanOption == null || reasonoption == null || amountoption == null) {
			event.getHook().editOriginalEmbeds(
					MessageUtil.buildEmbed(title, "Alle Parameter sind erforderlich!", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		String reason = reasonoption.getAsString();
		String clantag = clanOption.getAsString();
		int amount = amountoption.getAsInt();

		if (reason.length() > lostmanager.dbutil.DBManager.GRUND_MAX) {
			// Alte Registrierung ohne Höchstlänge (Review 09.12.2026): ein längerer Grund
			// ließ das Autocomplete des Clans für alle Gründe ausfallen.
			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
					"Der Grund darf höchstens " + lostmanager.dbutil.DBManager.GRUND_MAX + " Zeichen lang sein.",
					MessageUtil.EmbedType.ERROR)).queue();
			return;
		}

		User userexecuted = new User(event.getUser().getId());
		if (!userexecuted.isColeaderOrHigherInClan(clantag)) {
			event.getHook()
			.editOriginalEmbeds(MessageUtil.buildEmbed(title,
					"Du musst mindestens Vize-Anführer des Clans sein, um diesen Befehl ausführen zu können.",
					MessageUtil.EmbedType.ERROR)).queue();
			return;
		}

		Clan clan = new Clan(clantag);

		if (!clan.ExistsDB()) {
			event.getHook()
					.editOriginalEmbeds(
							MessageUtil.buildEmbed(title, "Dieser Clan existiert nicht.", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		KickpointReason kpreason = new KickpointReason(reason, clantag);

		if (kpreason.Exists()) {
			event.getHook().editOriginalEmbeds(
					MessageUtil.buildEmbed(title, "Diese Begründung existiert schon.", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		if (DBUtil.executeUpdate("INSERT INTO kickpoint_reasons (name, clan_tag, amount) VALUES (?, ?, ?)", reason,
				clantag, amount) == null) {
			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
					"Speichern gescheitert (Datenbankfehler).", MessageUtil.EmbedType.ERROR)).queue();
			return;
		}

		String desc = "Der Kickpunkt-Grund wurde als Vorlage hinzugefügt.\n";
		desc += "Grund: " + reason + "\n";
		desc += "Clan: " + clan.getInfoString() + "\n";
		desc += "Anzahl: " + amount;

		event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS)).queue();

		}, "KpaddreasonCommand-" + event.getUser().getId()).start();

	}
	@SuppressWarnings("null")
	@Override
	public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("kpaddreason"))
			return;

		new Thread(() -> {

		String focused = event.getFocusedOption().getName();
		String input = event.getFocusedOption().getValue();

		if (focused.equals("clan")) {
			List<Command.Choice> choices = DBManager.getClansAutocomplete(input);

			event.replyChoices(choices).queue(_ ->{}, _ -> {});
		}
		}, "KpaddreasonAutocomplete-" + event.getUser().getId()).start();
	}
}
