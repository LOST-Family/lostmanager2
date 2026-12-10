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

public class kpremovereason extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("kpremovereason"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
			String title = "Kickpunkt-Grund Vorlage";

			OptionMapping clanOption = event.getOption("clan");
			OptionMapping reasonoption = event.getOption("reason");

			if (clanOption == null || reasonoption == null) {
				event.getHook().editOriginalEmbeds(
						MessageUtil.buildEmbed(title, "Alle Parameter sind erforderlich!", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			String reason = reasonoption.getAsString();
			String clantag = clanOption.getAsString();

			User userexecuted = new User(event.getUser().getId());
			if (!userexecuted.isColeaderOrHigherInClan(clantag)) {
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
						"Du musst mindestens Vize-Anführer des Clans sein, um diesen Befehl ausführen zu können.",
						MessageUtil.EmbedType.ERROR)).queue();
				return;
			}

			Clan clan = new Clan(clantag);

			if (!clan.ExistsDB()) {
				event.getHook().editOriginalEmbeds(
						MessageUtil.buildEmbed(title, "Dieser Clan existiert nicht.", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			KickpointReason kpreason = new KickpointReason(reason, clantag);

			if (!kpreason.Exists()) {
				event.getHook().editOriginalEmbeds(
						MessageUtil.buildEmbed(title, "Diese Begründung existiert nicht.", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			var geloescht = DBUtil.executeUpdate("DELETE FROM kickpoint_reasons WHERE name = ? AND clan_tag = ?", reason,
					clantag);
			if (geloescht == null || geloescht.getSecond() == null || geloescht.getSecond() < 1) {
				// DBUtil.executeUpdate schluckt SQL-Fehler und liefert null: nicht "gelöscht" melden
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
						"Löschen gescheitert (Datenbankfehler).", MessageUtil.EmbedType.ERROR)).queue();
				return;
			}

			String desc = "Der Kickpunkt-Grund wurde als Vorlage gelöscht.\n";
			desc += "Grund: " + reason + "\n";
			desc += "Clan: " + clan.getInfoString() + "\n";

			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
					.queue();

		}, "KpremovereasonCommand-" + event.getUser().getId()).start();

	}

	@SuppressWarnings("null")
	@Override
	public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("kpremovereason"))
			return;

		new Thread(() -> {

			String focused = event.getFocusedOption().getName();
			String input = event.getFocusedOption().getValue();

			if (focused.equals("clan")) {
				List<Command.Choice> choices = DBManager.getClansAutocomplete(input);

				event.replyChoices(choices).queue();
			}
			if (focused.equals("reason")) {
				if (event.getOption("clan") != null) {
					List<Command.Choice> choices = DBManager.getKPReasonsAutocomplete(input,
							event.getOption("clan").getAsString());

					event.replyChoices(choices).queue(_ -> {
					}, _ -> {
					});
				}
			}
		}, "KpremovereasonAutocomplete-" + event.getUser().getId()).start();
	}
}
