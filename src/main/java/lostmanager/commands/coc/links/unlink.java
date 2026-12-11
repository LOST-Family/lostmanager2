package lostmanager.commands.coc.links;

import java.util.List;

import lostmanager.datawrapper.Player;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.MessageUtil;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class unlink extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("unlink"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
			String title = "User-Link";

			User userexecuted = new User(event.getUser().getId());
			if (!userexecuted.isColeaderOrHigher()) {
				event.getHook()
						.editOriginalEmbeds(MessageUtil.buildEmbed(title,
								"Du musst mindestens Vize-Anführer eines Clans sein, um diesen Befehl ausführen zu können.",
								MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			OptionMapping tagOption = event.getOption("tag");

			if (tagOption == null) {
				event.getHook().editOriginalEmbeds(
						MessageUtil.buildEmbed(title, "Der Parameter ist erforderlich!", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			String tag = tagOption.getAsString().trim().toUpperCase().replace("O", "0");
			// Wie /link: ohne „#“ fand /unlink den Account nie und meldete „bereits nicht mehr verknüpft“.
			if (!tag.startsWith("#")) {
				tag = "#" + tag;
			}
			Player p = new Player(tag);

			if (p.IsLinked()) {
				if (p.getClanDB() == null) {
					DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag = ?", tag);
					String desc = "Die Verknüpfung des Spielers mit dem Tag " + tag + " wurde erfolgreich gelöscht.";
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
							.queue();
				} else {
					String desc = "Der Spieler ist noch in einen Clan eingetragen. Entferne ihn dort erst.";
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
							.queue();
				}
			} else {
				String desc = "Der Spieler mit dem Tag " + tag + " ist bereits nicht mehr verknüpft.";
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
						.queue();
			}
		}, "UnlinkCommand-" + event.getUser().getId()).start();

	}

	@SuppressWarnings("null")
	@Override
	public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("unlink"))
			return;

		new Thread(() -> {
			String focused = event.getFocusedOption().getName();
			String input = event.getFocusedOption().getValue();

			if (focused.equals("tag")) {
				List<Command.Choice> choices = DBManager.getPlayerlistAutocomplete(input, DBManager.InClanType.ALL);

				event.replyChoices(choices).queue(_ -> {
				}, _ -> {
				});
			}
		}, "UnlinkAutocomplete-" + event.getUser().getId()).start();
	}

}
